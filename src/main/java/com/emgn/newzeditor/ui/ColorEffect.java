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

    /** Aplica (ou tira, com null) o ajuste no vídeo ou na imagem da prévia; acompanha o tamanho dele. */
    static void apply(Node node, Project.ColorAdjust c) {
        Project.ColorAdjust adj = c == null || c.isNeutral() ? null : c.copy();
        Object old = node.getProperties().get(KEY);
        if (old == null && adj == null) { node.setOpacity(1); node.setEffect(null); return; }
        if (old == null) node.layoutBoundsProperty().addListener((o, a, b) -> rebuild(node));
        node.getProperties().put(KEY, adj == null ? Boolean.FALSE : adj);
        rebuild(node);
    }

    private static void rebuild(Node node) {
        Object v = node.getProperties().get(KEY);
        Project.ColorAdjust c = v instanceof Project.ColorAdjust a ? a : null;
        node.setOpacity(c == null ? 1 : ColorMath.opacity(c));
        node.setEffect(c == null ? null : effect(c, node.getLayoutBounds()));
    }

    /** O efeito para um retângulo do tamanho do vídeo (as cores de apoio cobrem só ele). */
    static Effect effect(Project.ColorAdjust c, Bounds b) {
        if (b.getWidth() <= 0 || b.getHeight() <= 0) return null;
        double s = ColorMath.saturation(c), br = ColorMath.brightness(c), k = ColorMath.contrast(c);
        double[] m = ColorMath.temperature(c);
        // exposição + contraste = A·v + B em cada canal
        double a = (br >= 0 ? 1 - br : 1 + br) * k;
        double bb = (br >= 0 ? br * k : 0) + 0.5 * (1 - k);
        Supplier<Effect> src = () -> Math.abs(s - 1) < 1e-4 ? null : new javafx.scene.effect.ColorAdjust(0, s - 1, 0, 0);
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
        Effect out = x.get();
        if (x == src) return out; // só a saturação (ou nada): o ColorAdjust já respeita o fundo transparente
        // só onde o vídeo/imagem existe (imagem com fundo transparente continua transparente)
        return blend(BlendMode.SRC_ATOP, null, out);
    }

    private static Effect blend(BlendMode mode, Effect bottom, Effect top) {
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
