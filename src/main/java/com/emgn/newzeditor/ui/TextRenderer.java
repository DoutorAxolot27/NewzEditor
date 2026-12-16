package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.model.Project;
import javafx.geometry.VPos;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import javafx.scene.shape.StrokeLineJoin;
import javafx.scene.text.Font;
import javafx.scene.text.FontPosture;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;

/**
 * Desenha um trecho de texto animado num quadro de W × H, no instante {@code tMs} contado do começo do trecho.
 * A mesma conta serve para a prévia e (no M3) para o MP4, para os dois ficarem iguais.
 */
public final class TextRenderer {
    private TextRenderer() {}

    public static final String DEFAULT_FONT = "Segoe UI";
    public static final double DEFAULT_SIZE = 8;

    /** Como o texto está naquele instante: transparência, deslocamento (em fração do quadro), escala e letras à mostra. */
    record State(double alpha, double dx, double dy, double scale, double chars) {}

    /** Estado da animação no instante t (ms desde o começo do trecho) de um trecho com a duração d. */
    static State state(Project.Clip c, long t, long d) {
        double alpha = 1, dx = 0, dy = 0, scale = 1, chars = 1;
        Project.Anim[] anims = {c.animIn, c.animOut};
        for (int i = 0; i < 2; i++) {
            Project.Anim a = anims[i];
            if (a == null || a.durationMs <= 0) continue;
            double p = i == 0 ? t / (double) a.durationMs : (d - t) / (double) a.durationMs;
            if (p >= 1) continue;
            p = Math.max(0, p);
            double e = 1 - Math.pow(1 - p, 3); // desacelera no fim
            double far = 1 - e;
            switch (a.type) {
                case "fade" -> alpha *= p;
                case "slide-up" -> { dy += far * 0.12; alpha *= p; }
                case "slide-down" -> { dy -= far * 0.12; alpha *= p; }
                case "slide-left" -> { dx += far * 0.15; alpha *= p; }
                case "slide-right" -> { dx -= far * 0.15; alpha *= p; }
                case "zoom" -> { scale *= 0.4 + 0.6 * e; alpha *= p; }
                case "pop" -> { scale *= backOut(p); alpha *= Math.min(1, p * 3); }
                case "typewriter" -> chars = Math.min(chars, p);
                default -> { }
            }
        }
        alpha *= c.fadeGain(t); // aba Fade: entrada e saída do texto
        return new State(Math.max(0, Math.min(1, alpha)), dx, dy, Math.max(0.01, scale), chars);
    }

    /** Passa um pouco do tamanho e volta (efeito "pop"). */
    private static double backOut(double p) {
        double s = 1.70158, x = p - 1;
        return Math.max(0, 1 + (s + 1) * x * x * x + s * x * x);
    }

    static Font font(Project.Text tx, double size) {
        String family = tx.font == null || tx.font.isBlank() ? DEFAULT_FONT : tx.font;
        return Font.font(family, Boolean.TRUE.equals(tx.bold) ? FontWeight.BOLD : FontWeight.NORMAL,
                Boolean.TRUE.equals(tx.italic) ? FontPosture.ITALIC : FontPosture.REGULAR, size);
    }

    /** Cor #RRGGBB ou #RRGGBBAA (null ou inválida = a cor padrão). */
    public static Color color(String s, Color def) {
        if (s == null || !s.matches("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})")) return def;
        try { return Color.web(s); } catch (IllegalArgumentException e) { return def; }
    }

    private static double width(String s, Font f) {
        javafx.scene.text.Text n = new javafx.scene.text.Text(s);
        n.setFont(f);
        return n.getLayoutBounds().getWidth();
    }

    /** Quanto a fase anda de uma letra para a seguinte no modo "por letra" (uma volta a cada ~12 letras). */
    static final double LETTER_PHASE = 1 / 12.0;

    /**
     * Cor do texto colorido no instante t (ms no trecho), para a letra de número {@code letter} (0 = o texto todo).
     * A mesma conta serve para a prévia e para o MP4.
     */
    static Color cycleColor(Project.ColorCycle cc, long t, int letter, double opacity) {
        double phase = t / 1000.0 * cc.speedOrDefault() - letter * LETTER_PHASE;
        phase -= Math.floor(phase);
        if (cc.isRainbow() || cc.colors == null || cc.colors.size() < 2)
            return Color.hsb(phase * 360, 0.85, 1, opacity);
        int n = cc.colors.size();
        double pos = phase * n;
        int a = (int) Math.floor(pos) % n;
        double mix = pos - Math.floor(pos);
        mix = mix * mix * (3 - 2 * mix); // passa devagar por cada cor
        Color ca = color(cc.colors.get(a), Color.WHITE), cb = color(cc.colors.get((a + 1) % n), Color.WHITE);
        // mistura pela roda de cores (o caminho mais curto): azul → amarelo passa por cores vivas, não pelo cinza
        double ha = ca.getHue(), hb = cb.getHue(), dh = hb - ha;
        if (dh > 180) dh -= 360;
        if (dh < -180) dh += 360;
        if (ca.getSaturation() < 0.05) ha = hb; // branco, preto e cinza não têm matiz: só muda o brilho
        if (cb.getSaturation() < 0.05) { hb = ha; dh = 0; } else if (ca.getSaturation() < 0.05) dh = 0;
        double hue = ha + dh * mix;
        double sat = ca.getSaturation() + (cb.getSaturation() - ca.getSaturation()) * mix;
        double bri = ca.getBrightness() + (cb.getBrightness() - ca.getBrightness()) * mix;
        return Color.hsb((hue % 360 + 360) % 360, sat, bri, opacity);
    }

    /**
     * Retângulo que o texto do trecho c ocupa no instante t num quadro de w × h ({x, y, largura, altura}), ou null se
     * ele não aparece. Mesma conta do {@link #draw}: serve para clicar no texto da prévia e escolher ele.
     */
    public static double[] bounds(double w, double h, Project.Clip c, long t) {
        Project.Text tx = c.text;
        if (tx == null || tx.content == null || tx.content.isEmpty() || w <= 0 || h <= 0) return null;
        State st = state(c, t, c.durationMs());
        if (st.alpha() <= 0.001) return null;
        double size = Math.max(4, (tx.sizePct == null ? DEFAULT_SIZE : tx.sizePct) / 100.0 * h);
        Font f = font(tx, size);
        String[] full = tx.content.split("\n", -1);
        double blockW = 0;
        for (String l : full) blockW = Math.max(blockW, width(l, f));
        double blockH = size * 1.2 * full.length, pad = size * 0.3;
        double cx = (tx.x == null ? 0.5 : tx.x) * w + st.dx() * w;
        double cy = (tx.y == null ? 0.5 : tx.y) * h + st.dy() * h;
        double bw = (blockW + 2 * pad) * st.scale(), bh = (blockH + 1.2 * pad) * st.scale();
        return new double[] { cx - bw / 2, cy - bh / 2, bw, bh };
    }

    /** Desenha o texto do trecho c no instante t (ms no trecho) num quadro de w × h. */
    public static void draw(GraphicsContext g, double w, double h, Project.Clip c, long t) {
        Project.Text tx = c.text;
        if (tx == null || tx.content == null || tx.content.isEmpty() || w <= 0 || h <= 0) return;
        State st = state(c, t, c.durationMs());
        if (st.alpha() <= 0.001) return;

        String content = tx.content;
        if (st.chars() < 1) {
            int n = (int) Math.round(content.codePointCount(0, content.length()) * st.chars());
            content = content.substring(0, content.offsetByCodePoints(0, Math.max(0, n)));
            if (content.isEmpty()) return;
        }
        double size = Math.max(4, (tx.sizePct == null ? DEFAULT_SIZE : tx.sizePct) / 100.0 * h);
        Font f = font(tx, size);
        String[] lines = content.split("\n", -1);
        // a largura do bloco é a do texto inteiro (a máquina de escrever não faz o bloco "andar")
        String[] full = tx.content.split("\n", -1);
        double[] widths = new double[lines.length];
        double blockW = 0;
        for (String l : full) blockW = Math.max(blockW, width(l, f));
        for (int i = 0; i < lines.length; i++) widths[i] = width(lines[i], f);
        double lineH = size * 1.2;
        double blockH = lineH * full.length;
        double cx = (tx.x == null ? 0.5 : tx.x) * w + st.dx() * w;
        double cy = (tx.y == null ? 0.5 : tx.y) * h + st.dy() * h;
        String align = tx.align == null ? "center" : tx.align;

        g.save();
        g.setGlobalAlpha(st.alpha());
        g.translate(cx, cy);
        g.scale(st.scale(), st.scale());
        double left = -blockW / 2, top = -blockH / 2;

        Color bg = color(tx.background, null);
        if (bg != null) {
            double pad = size * 0.3;
            g.setFill(bg);
            g.fillRoundRect(left - pad, top - pad * 0.6, blockW + 2 * pad, blockH + 1.2 * pad, size * 0.4, size * 0.4);
        }
        g.setFont(f);
        g.setTextBaseline(VPos.CENTER);
        g.setTextAlign(TextAlignment.LEFT);
        Color fill = color(tx.color, Color.WHITE);
        Color outline = color(tx.outlineColor, null);
        int letter = 0; // conta as letras de todas as linhas (a onda continua na linha de baixo)
        for (int i = 0; i < lines.length; i++) {
            double fullW = width(full[i], f);
            double x = switch (align) {
                case "left" -> left;
                case "right" -> left + blockW - fullW;
                default -> -fullW / 2;
            };
            double y = top + lineH * (i + 0.5);
            if (outline != null) {
                g.setStroke(outline);
                g.setLineWidth(Math.max(1, size * 0.09));
                g.setLineJoin(StrokeLineJoin.ROUND);
                g.strokeText(lines[i], x, y);
            }
            if (tx.colorCycle == null) {
                g.setFill(fill);
                g.fillText(lines[i], x, y);
            } else if (!Boolean.TRUE.equals(tx.colorCycle.perLetter)) {
                g.setFill(cycleColor(tx.colorCycle, t, 0, fill.getOpacity()));
                g.fillText(lines[i], x, y);
            } else { // cada letra na sua fase: a onda de cor passa pelo texto
                String ln = lines[i];
                int k = 0;
                for (int j = 0; j < ln.length(); ) {
                    int next = ln.offsetByCodePoints(j, 1);
                    double cxl = x + width(ln.substring(0, j), f);
                    g.setFill(cycleColor(tx.colorCycle, t, letter + k, fill.getOpacity()));
                    g.fillText(ln.substring(j, next), cxl, y);
                    j = next;
                    k++;
                }
            }
            letter += lines[i].codePointCount(0, lines[i].length());
        }
        g.restore();
    }

    /** Texto novo com o estilo padrão: branco, negrito, com contorno preto, no meio, entrando e saindo com fade de 0,3 s. */
    public static Project.Clip newTextClip(String id, long startMs, long durationMs, String content) {
        Project.Clip c = new Project.Clip();
        c.id = id;
        c.timelineStartMs = startMs;
        c.sourceInMs = 0;
        c.sourceOutMs = durationMs;
        Project.Text tx = new Project.Text();
        tx.content = content;
        tx.sizePct = DEFAULT_SIZE;
        tx.color = "#ffffff";
        tx.bold = true;
        tx.outlineColor = "#000000";
        c.text = tx;
        c.fadeInMs = 300L; // aba Fade
        c.fadeOutMs = 300L;
        return c;
    }

    static Project.Anim anim(String type, long ms) {
        Project.Anim a = new Project.Anim();
        a.type = type;
        a.durationMs = ms;
        return a;
    }
}
