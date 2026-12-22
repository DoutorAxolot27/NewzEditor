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

    public static final String DEFAULT_FONT = com.emgn.newzeditor.io.Fonts.DEFAULT;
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
        // letra que não está instalada: o JavaFX usa a do Windows (o validar e a lista de problemas avisam)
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

    // ---------- linhas: quebra o texto comprido e separa os emojis ----------

    /** Uma linha pronta: os pedaços (texto comum e emojis) e a largura. */
    private record Line(String text, java.util.List<ColorEmoji.Run> runs, double width) {}
    /** O texto inteiro medido para um quadro: tamanho da letra (menor que o pedido, se não cabia) e as linhas. */
    private record Layout(double size, Font font, java.util.List<Line> lines, double blockW, double blockH) {
        String joined() { return String.join("\n", lines.stream().map(Line::text).toList()); }
    }
    private record Key(String content, String font, Boolean bold, Boolean italic, Double sizePct, double w, double h) {}
    private static <K, V> java.util.Map<K, V> cache(int max) {
        return new java.util.LinkedHashMap<>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(java.util.Map.Entry<K, V> e) { return size() > max; }
        };
    }
    private static final java.util.Map<Key, Layout> LAYOUTS = cache(80);
    /** O texto passa das bordas a partir daqui; aí as linhas são quebradas para caber em {@link #WRAP_TO}. */
    static final double MAX_W = 0.98, WRAP_TO = 0.92, MAX_H = 0.96;

    private static Line line(String s, Font f, double size) {
        java.util.List<ColorEmoji.Run> runs = ColorEmoji.split(s);
        double w = 0;
        for (ColorEmoji.Run r : runs) w += r.emoji() == null ? width(r.text(), f) : ColorEmoji.width(r.emoji(), size);
        return new Line(s, runs, w);
    }

    private static synchronized Layout layout(Project.Text tx, double w, double h) {
        return LAYOUTS.computeIfAbsent(new Key(tx.content, tx.font, tx.bold, tx.italic, tx.sizePct, w, h), k -> {
            Wrapped wr = wrap(tx, Math.round(w / h * 100) / 100.0);
            double size = Math.max(4, (tx.sizePct == null ? DEFAULT_SIZE : tx.sizePct) / 100.0 * h * wr.factor());
            Font f = font(tx, size);
            java.util.List<Line> lines = wr.lines().stream().map(l -> line(l, f, size)).toList();
            return new Layout(size, f, lines, lines.stream().mapToDouble(Line::width).max().orElse(0), size * 1.2 * lines.size());
        });
    }

    /** As linhas depois da quebra e quanto a letra encolheu (1 = nada). */
    record Wrapped(java.util.List<String> lines, double factor) {}

    /**
     * Texto que não cabe na largura do vídeo: quebra nas palavras em linhas parecidas; se ainda não couber (palavra
     * enorme, linhas demais), diminui a letra. Quem cabe fica igual. A conta é sempre feita num quadro de 1080 de altura,
     * para a prévia (menor) e o MP4 quebrarem no mesmo lugar.
     */
    static Wrapped wrap(Project.Text tx, double aspect) {
        java.util.List<String> asked = java.util.List.of(tx.content.split("\n", -1));
        double h = 1080, w = aspect * h, base = Math.max(4, (tx.sizePct == null ? DEFAULT_SIZE : tx.sizePct) / 100.0 * h);
        if (longest(asked, tx, base) <= MAX_W * w) return new Wrapped(asked, 1);
        for (double k = 1; ; k *= 0.94) {
            double size = base * k;
            java.util.List<String> lines = new java.util.ArrayList<>();
            for (String l : asked) lines.addAll(breakLine(l, tx, size, WRAP_TO * w));
            if (k < 0.1 || (longest(lines, tx, size) <= MAX_W * w && lines.size() * size * 1.2 <= MAX_H * h)) return new Wrapped(lines, k);
        }
    }

    private static double longest(java.util.List<String> lines, Project.Text tx, double size) {
        Font f = font(tx, size);
        return lines.stream().mapToDouble(l -> line(l, f, size).width()).max().orElse(0);
    }

    /** Uma linha quebrada nas palavras para caber em max, com o menor número de linhas e todas de tamanho parecido. */
    private static java.util.List<String> breakLine(String l, Project.Text tx, double size, double max) {
        Font f = font(tx, size);
        if (line(l, f, size).width() <= max) return java.util.List.of(l);
        java.util.List<String> best = greedy(l, f, size, max);
        double lo = max / 2, hi = max;
        for (int i = 0; i < 10; i++) { // aperta a largura enquanto o número de linhas não aumenta
            double mid = (lo + hi) / 2;
            java.util.List<String> t = greedy(l, f, size, mid);
            if (t.size() <= best.size() && t.stream().allMatch(x -> line(x, f, size).width() <= max)) { best = t; hi = mid; } else lo = mid;
        }
        return best;
    }

    private static java.util.List<String> greedy(String l, Font f, double size, double max) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String cur = null;
        for (String word : l.trim().split(" +")) {
            String t = cur == null ? word : cur + " " + word;
            if (cur != null && line(t, f, size).width() > max) { out.add(cur); cur = word; } else cur = t;
        }
        if (cur != null) out.add(cur);
        return out;
    }

    /** Em quantas linhas o texto sai (para os testes). */
    static int linesForTest(Project.Text tx, double w, double h) { return layout(tx, w, h).lines().size(); }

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
        Layout lay = layout(tx, w, h);
        double blockW = lay.blockW(), blockH = lay.blockH(), pad = lay.size() * 0.3;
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

        // a largura do bloco é a do texto inteiro (a máquina de escrever não faz o bloco "andar")
        Layout lay = layout(tx, w, h);
        double size = lay.size(), blockW = lay.blockW(), blockH = lay.blockH(), lineH = size * 1.2;
        Font f = lay.font();
        java.util.List<Line> lines = lay.lines();
        if (st.chars() < 1) {
            String content = lay.joined();
            int n = (int) Math.round(content.codePointCount(0, content.length()) * st.chars());
            content = content.substring(0, content.offsetByCodePoints(0, Math.max(0, n)));
            if (content.isEmpty()) return;
            lines = java.util.Arrays.stream(content.split("\n", -1)).map(l -> line(l, f, size)).toList();
        }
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
        for (int i = 0; i < lines.size(); i++) {
            double fullW = lay.lines().get(i).width();
            double x = switch (align) {
                case "left" -> left;
                case "right" -> left + blockW - fullW;
                default -> -fullW / 2;
            };
            double y = top + lineH * (i + 0.5);
            java.util.List<ColorEmoji.Run> runs = lines.get(i).runs();
            if (outline != null) {
                g.setStroke(outline);
                g.setLineWidth(Math.max(1, size * 0.09));
                g.setLineJoin(StrokeLineJoin.ROUND);
                double rx = x;
                for (ColorEmoji.Run r : runs) {
                    if (r.emoji() == null) g.strokeText(r.text(), rx, y);
                    rx += r.emoji() == null ? width(r.text(), f) : ColorEmoji.width(r.emoji(), size);
                }
            }
            double rx = x;
            for (ColorEmoji.Run r : runs) {
                int codes = r.text().codePointCount(0, r.text().length());
                if (r.emoji() != null) {
                    // o emoji tem as cores dele; a linha de base fica onde o meio dele acompanha o meio das letras
                    ColorEmoji.draw(g, r.emoji(), rx, y + size * 0.35, size, tx.colorCycle == null ? fill : cycleColor(tx.colorCycle, t, letter, fill.getOpacity()));
                    rx += ColorEmoji.width(r.emoji(), size);
                } else {
                    text(g, tx, r.text(), rx, y, f, fill, t, letter);
                    rx += runs.size() == 1 ? 0 : width(r.text(), f);
                }
                letter += codes;
            }
        }
        g.restore();
    }

    /** Escreve um pedaço de texto comum com a cor dele (fixa, mudando com o tempo, ou letra por letra). */
    private static void text(GraphicsContext g, Project.Text tx, String s, double x, double y, Font f, Color fill, long t, int letter) {
        if (tx.colorCycle == null || !Boolean.TRUE.equals(tx.colorCycle.perLetter)) {
            g.setFill(tx.colorCycle == null ? fill : cycleColor(tx.colorCycle, t, 0, fill.getOpacity()));
            g.fillText(s, x, y);
            return;
        }
        // cada letra na sua fase: a onda de cor passa pelo texto
        for (int j = 0, k = 0; j < s.length(); k++) {
            int next = s.offsetByCodePoints(j, 1);
            g.setFill(cycleColor(tx.colorCycle, t, letter + k, fill.getOpacity()));
            g.fillText(s.substring(j, next), x + width(s.substring(0, j), f), y);
            j = next;
        }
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
