package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.model.ColorMath;
import com.emgn.newzeditor.model.Project;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.effect.Blend;
import javafx.scene.effect.BlendMode;
import javafx.scene.effect.ColorInput;
import javafx.scene.effect.Effect;
import javafx.scene.paint.Color;

import java.util.function.Supplier;

/**
 * "Ajustar cores" (v4) na prévia, com as contas de {@link ColorMath} (as mesmas do MP4).
 * Exposição, contraste e temperatura saem exatos (somar, multiplicar e inverter cores); a saturação usa o ajuste
 * do JavaFX (bem parecido com o do ffmpeg). A transparência é a opacidade do vídeo.
 */
final class ColorEffect {
    private ColorEffect() {}

    private static final String KEY = "newz-cores";
    private static final String FADE = "newz-fade";
    private static final String CORNERS = "newz-cantos";
    private static final String LISTEN = "newz-ouvindo";

    /** Fade da imagem (0 a 1): multiplica a opacidade, junto com a transparência das cores. */
    static void setFade(Node node, double g) {
        g = Math.max(0, Math.min(1, g));
        Object old = node.getProperties().get(FADE);
        if (old instanceof Double d && Math.abs(d - g) < 1e-4) return;
        node.getProperties().put(FADE, g);
        Object v = node.getProperties().get(KEY);
        node.setOpacity((v instanceof Project.ColorAdjust a ? ColorMath.opacity(a) : 1) * g);
    }

    private static double fade(Node node) { return node.getProperties().get(FADE) instanceof Double d ? d : 1; }

    /** Aplica (ou tira, com null) o ajuste no vídeo ou na imagem da prévia; acompanha o tamanho dele. */
    static void apply(Node node, Project.ColorAdjust c) {
        Project.ColorAdjust adj = c == null || c.isNeutral() ? null : c.copy();
        Object old = node.getProperties().get(KEY);
        if (old == null && adj == null && !node.getProperties().containsKey(CORNERS)) { node.setOpacity(fade(node)); node.setEffect(null); track(node, false); return; }
        listen(node);
        node.getProperties().put(KEY, adj == null ? Boolean.FALSE : adj);
        rebuild(node);
    }

    /**
     * Vídeo com efeito: o JavaFX não redesenha o MediaView na tela a cada quadro novo (só quando outra coisa
     * por perto muda; ficava ~2 quadros por segundo). Enquanto o vídeo toca, um ajuste invisível no efeito
     * a cada quadro da janela obriga o redesenho.
     */
    private static final java.util.Set<Node> WITH_EFFECT = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static boolean flip;
    private static final javafx.animation.AnimationTimer POKE = new javafx.animation.AnimationTimer() {
        @Override public void handle(long now) {
            flip = !flip;
            for (Node n : WITH_EFFECT) {
                // a prévia da principal (ImageView com quadros escritos pelo leitor) também precisa: com efeito, a imagem
                // nova não aparecia (a prévia parecia travada ou estranha com saturação e outras cores)
                boolean playing = n instanceof javafx.scene.image.ImageView && n.isVisible()
                        || n instanceof javafx.scene.media.MediaView mv && mv.getMediaPlayer() != null
                        && mv.getMediaPlayer().getStatus() == javafx.scene.media.MediaPlayer.Status.PLAYING;
                if (!playing) continue;
                Effect e = n.getEffect();
                if (e instanceof Blend b) b.setOpacity(flip ? 1 : 0.99999);
                else if (e instanceof javafx.scene.effect.GaussianBlur gb) gb.setRadius(gb.getRadius() + (flip ? 1e-4 : -1e-4));
                else if (e instanceof javafx.scene.effect.ColorAdjust ca) ca.setHue(ca.getHue() + (flip ? 1e-6 : -1e-6));
                else if (e instanceof javafx.scene.effect.PerspectiveTransform pt) pt.setUlx(pt.getUlx() + (flip ? 1e-4 : -1e-4));
                pokes++;
            }
        }
    };
    private static long pokes;

    /** Só para o autoteste: quantas vezes o redesenho foi forçado. */
    static long pokesForTest() { return pokes; }

    private static void track(Node node, boolean on) {
        if (on) WITH_EFFECT.add(node); else WITH_EFFECT.remove(node);
        if (WITH_EFFECT.isEmpty()) POKE.stop(); else POKE.start();
    }

    private static void rebuild(Node node) {
        Object v = node.getProperties().get(KEY);
        Project.ColorAdjust c = v instanceof Project.ColorAdjust a ? a : null;
        node.setOpacity((c == null ? 1 : ColorMath.opacity(c)) * fade(node));
        Effect e = c == null ? null : effect(c, node.getLayoutBounds());
        if (node.getProperties().get(CORNERS) instanceof double[] q) e = perspective(e, q, node.getLayoutBounds());
        node.setEffect(e);
        track(node, node.getEffect() != null);
    }

    private static void listen(Node node) {
        if (node.getProperties().put(LISTEN, Boolean.TRUE) == null) node.layoutBoundsProperty().addListener((o, a, b) -> rebuild(node));
    }

    /**
     * Perspectiva / 4 cantos (v9; null tira): cada canto da imagem vai para o ponto pedido (em fração dela). Fica no
     * mesmo efeito das cores (as cores primeiro, depois a distorção), antes do tamanho, do giro e do espelho do nó.
     */
    static void setCorners(Node node, double[] corners) {
        Object old = node.getProperties().get(CORNERS);
        if (corners == null && old == null) return;
        if (corners != null && old instanceof double[] o && java.util.Arrays.equals(o, corners)) return;
        if (corners == null) node.getProperties().remove(CORNERS); else node.getProperties().put(CORNERS, corners.clone());
        listen(node);
        rebuild(node);
    }

    static Effect perspective(Effect input, double[] q, Bounds b) {
        if (b.getWidth() <= 0 || b.getHeight() <= 0) return input;
        double x = b.getMinX(), y = b.getMinY(), w = b.getWidth(), h = b.getHeight();
        javafx.scene.effect.PerspectiveTransform p = new javafx.scene.effect.PerspectiveTransform(
                x + q[0] * w, y + q[1] * h, x + q[2] * w, y + q[3] * h, x + q[4] * w, y + q[5] * h, x + q[6] * w, y + q[7] * h);
        p.setInput(input);
        return p;
    }

    /** O efeito para um retângulo do tamanho do vídeo (as cores de apoio cobrem só ele). */
    static Effect effect(Project.ColorAdjust c, Bounds b) {
        if (b.getWidth() <= 0 || b.getHeight() <= 0) return null;
        double s = ColorMath.saturation(c), br = ColorMath.brightness(c), k = ColorMath.contrast(c);
        double[] m = ColorMath.temperature(c);
        // exposição + contraste = A·v + B em cada canal
        double a = (br >= 0 ? 1 - br : 1 + br) * k;
        double bb = (br >= 0 ? br * k : 0) + 0.5 * (1 - k);
        double hue = ColorMath.hueDegrees(c) / 180.0; // girar a cor (v10), junto com a saturação
        Supplier<Effect> src = () -> Math.abs(s - 1) < 1e-4 && Math.abs(hue) < 1e-4 ? null : new javafx.scene.effect.ColorAdjust(hue, s - 1, 0, 0);
        Supplier<Effect> x = src;
        if (bb < -1e-4) { // tira antes de multiplicar (assim o "corta no 0" sai certo)
            Supplier<Effect> in = x;
            double sub = -bb / a;
            x = () -> blend(BlendMode.DIFFERENCE, blend(BlendMode.ADD, blend(BlendMode.DIFFERENCE, in.get(), color(b, 1, 1, 1)),
                    color(b, sub, sub, sub)), color(b, 1, 1, 1));
        }
        if (Math.abs(a - 1) > 1e-4) {
            Supplier<Effect> in = x;
            if (a <= 1) x = () -> blend(BlendMode.MULTIPLY, in.get(), color(b, a, a, a));
            else x = () -> blend(BlendMode.ADD, in.get(), blend(BlendMode.MULTIPLY, in.get(), color(b, a - 1, a - 1, a - 1)));
        }
        if (bb > 1e-4) {
            Supplier<Effect> in = x;
            x = () -> blend(BlendMode.ADD, in.get(), color(b, bb, bb, bb));
        }
        if (Math.abs(m[0] - 1) > 1e-4 || Math.abs(m[1] - 1) > 1e-4 || Math.abs(m[2] - 1) > 1e-4) {
            Supplier<Effect> in = x;
            x = () -> blend(BlendMode.MULTIPLY, in.get(), color(b, m[0], m[1], m[2]));
        }
        double sep = ColorMath.sepia(c);
        if (sep > 1e-4) { // amarelar (v10): o brilho vezes o tom sépia, por cima da cor com a força pedida
            Supplier<Effect> in = x;
            double[] tint = ColorMath.SEPIA_TINT;
            x = () -> {
                javafx.scene.effect.ColorAdjust gray = new javafx.scene.effect.ColorAdjust(0, -1, 0, 0);
                gray.setInput(in.get());
                Blend over = blend(BlendMode.SRC_OVER, in.get(), blend(BlendMode.MULTIPLY, gray, color(b, tint[0], tint[1], tint[2])));
                over.setOpacity(sep);
                return over;
            };
        }
        Effect out = x.get();
        // só onde o vídeo/imagem existe (imagem com fundo transparente continua transparente); só a saturação e o
        // giro de cor (ou nada): o ColorAdjust já respeita o fundo transparente
        if (x != src) out = blend(BlendMode.SRC_ATOP, null, out);
        double sigma = ColorMath.blurSigma(c) * b.getHeight();
        if (sigma > 0.05) { // desfoque (v10): o borrão do JavaFX tem raio de uns 3 sigmas (até 63)
            javafx.scene.effect.GaussianBlur g = new javafx.scene.effect.GaussianBlur(Math.min(63, sigma * 3));
            g.setInput(out);
            out = g;
        }
        return out;
    }

    private static Blend blend(BlendMode mode, Effect bottom, Effect top) {
        Blend bl = new Blend(mode);
        bl.setBottomInput(bottom);
        bl.setTopInput(top);
        return bl;
    }

    private static ColorInput color(Bounds b, double r, double g, double bl) {
        return new ColorInput(b.getMinX(), b.getMinY(), b.getWidth(), b.getHeight(),
                Color.color(clamp(r), clamp(g), clamp(bl)));
    }

    private static double clamp(double v) { return Math.max(0, Math.min(1, v)); }
}
