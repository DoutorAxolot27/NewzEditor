package com.emgn.newzeditor.ui;

import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;

import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.geom.PathIterator;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Emoji colorido no texto. O JavaFX desenha emoji como letra comum, de uma cor só. A fonte de emoji do Windows
 * (seguiemj.ttf) traz cada emoji também como uma pilha de formas, cada uma com a sua cor (tabelas COLR e CPAL):
 * aqui elas são lidas e pintadas uma por cima da outra. Sem essa fonte no computador, fica como antes.
 */
final class ColorEmoji {
    private static final double UNITS = 1000; // as formas são guardadas para uma letra deste tamanho
    /** Emojis da faixa de símbolos antigos que aparecem coloridos sem pedir (Unicode: Emoji_Presentation), mais o coração. */
    private static final int[][] SYMBOLS = {{0x231A, 0x231B}, {0x23E9, 0x23EC}, {0x23F0, 0x23F0}, {0x23F3, 0x23F3}, {0x25FD, 0x25FE},
            {0x2614, 0x2615}, {0x2648, 0x2653}, {0x267F, 0x267F}, {0x2693, 0x2693}, {0x26A1, 0x26A1}, {0x26AA, 0x26AB}, {0x26BD, 0x26BE},
            {0x26C4, 0x26C5}, {0x26CE, 0x26CE}, {0x26D4, 0x26D4}, {0x26EA, 0x26EA}, {0x26F2, 0x26F3}, {0x26F5, 0x26F5}, {0x26FA, 0x26FA},
            {0x26FD, 0x26FD}, {0x2705, 0x2705}, {0x270A, 0x270B}, {0x2728, 0x2728}, {0x274C, 0x274C}, {0x274E, 0x274E}, {0x2753, 0x2755},
            {0x2757, 0x2757}, {0x2764, 0x2764}, {0x2795, 0x2797}, {0x27B0, 0x27B0}, {0x27BF, 0x27BF}, {0x2B1B, 0x2B1C}, {0x2B50, 0x2B50}, {0x2B55, 0x2B55}};
    private static final int VS_TEXT = 0xFE0E, VS_EMOJI = 0xFE0F, ZWJ = 0x200D;

    /** Uma forma de uma cor (null = a cor do texto). */
    private record Layer(double[] path, Color color) {}
    /** Um emoji pronto para pintar: as formas (já na posição) e o quanto ele ocupa na linha, para uma letra de {@link #UNITS}. */
    record Emoji(List<Layer> layers, double advance) {}
    /** Um pedaço da linha: texto comum (emoji null) ou um emoji. */
    record Run(String text, Emoji emoji) {}

    private final Font font;
    private final ByteBuffer colr;
    private final int bases, baseAt, layerAt;
    private final Color[] palette;
    private final FontRenderContext frc = new FontRenderContext(null, true, true);
    private final Map<String, Emoji> cache = new ConcurrentHashMap<>();
    private static final Emoji NONE = new Emoji(List.of(), 0);

    private ColorEmoji(Path file) throws Exception {
        ByteBuffer d = ByteBuffer.wrap(Files.readAllBytes(file));
        int colrAt = 0, colrLen = 0, cpalAt = 0;
        for (int i = 0; i < d.getShort(4); i++) {
            int rec = 12 + 16 * i, tag = d.getInt(rec);
            if (tag == 0x434F4C52) { colrAt = d.getInt(rec + 8); colrLen = d.getInt(rec + 12); } // COLR
            if (tag == 0x4350414C) cpalAt = d.getInt(rec + 8); // CPAL
        }
        if (colrAt == 0 || cpalAt == 0) throw new IOException("fonte sem cores");
        bases = d.getShort(colrAt + 2) & 0xffff;
        baseAt = d.getInt(colrAt + 4);
        layerAt = d.getInt(colrAt + 8);
        if (bases == 0) throw new IOException("fonte sem camadas de cor");
        // só as tabelas simples do começo (v0) ficam na memória; a fonte inteira tem 13 MB
        int layers = d.getShort(colrAt + 12) & 0xffff;
        byte[] part = new byte[Math.min(colrLen, Math.max(baseAt + bases * 6, layerAt + layers * 4))];
        d.position(colrAt);
        d.get(part);
        colr = ByteBuffer.wrap(part);
        int colors = d.getShort(cpalAt + 2) & 0xffff, firstColor = d.getShort(cpalAt + 12) & 0xffff, at = cpalAt + d.getInt(cpalAt + 8);
        palette = new Color[colors];
        for (int i = 0; i < colors; i++) { // BGRA
            int p = at + (firstColor + i) * 4;
            palette[i] = Color.rgb(d.get(p + 2) & 0xff, d.get(p + 1) & 0xff, d.get(p) & 0xff, (d.get(p + 3) & 0xff) / 255.0);
        }
        font = Font.createFont(Font.TRUETYPE_FONT, file.toFile()).deriveFont((float) UNITS);
    }

    private static final class Holder {
        static final ColorEmoji IT = open();
        private static ColorEmoji open() {
            try {
                String win = System.getenv("WINDIR");
                Path f = Path.of(win == null ? "C:/Windows" : win, "Fonts", "seguiemj.ttf");
                return Files.isRegularFile(f) ? new ColorEmoji(f) : null;
            } catch (Exception | LinkageError e) {
                return null; // sem emoji colorido: o texto sai como o JavaFX desenha
            }
        }
    }

    static boolean available() { return Holder.IT != null; }

    /** A linha dividida em texto comum e emojis. Sem emoji (o normal), devolve a linha inteira e nem abre a fonte. */
    static List<Run> split(String line) {
        boolean any = false;
        for (int i = 0; i < line.length() && !any; i += Character.charCount(line.codePointAt(i))) any = starts(line, i);
        if (!any || Holder.IT == null) return List.of(new Run(line, null));
        List<Run> out = new ArrayList<>();
        int from = 0;
        for (int i = 0; i < line.length(); ) {
            int end = starts(line, i) ? end(line, i) : -1;
            Emoji e = end < 0 ? null : Holder.IT.emoji(line.substring(i, end));
            if (e == null) { i += Character.charCount(line.codePointAt(i)); continue; }
            if (i > from) out.add(new Run(line.substring(from, i), null));
            out.add(new Run(line.substring(i, end), e));
            from = i = end;
        }
        if (from < line.length()) out.add(new Run(line.substring(from), null));
        return out;
    }

    /** Começa um emoji aqui? */
    private static boolean starts(String s, int i) {
        int cp = s.codePointAt(i), next = i + Character.charCount(cp);
        int after = next < s.length() ? s.codePointAt(next) : 0;
        if (after == VS_TEXT) return false;
        if (cp >= 0x1F000 && cp < 0x20000) return true;
        if (after == VS_EMOJI && cp > 0xff) return true;
        for (int[] r : SYMBOLS) if (cp >= r[0] && cp <= r[1]) return true;
        return false;
    }

    /** Onde acaba o emoji que começa em i: leva junto o tom de pele, a junção (família, profissão) e o par da bandeira. */
    private static int end(String s, int i) {
        int cp = s.codePointAt(i), j = i + Character.charCount(cp);
        if (cp >= 0x1F1E6 && cp <= 0x1F1FF && j < s.length()) { // bandeira: duas letras
            int b = s.codePointAt(j);
            return b >= 0x1F1E6 && b <= 0x1F1FF ? j + Character.charCount(b) : j;
        }
        while (j < s.length()) {
            int c = s.codePointAt(j);
            if (c == VS_EMOJI || c >= 0x1F3FB && c <= 0x1F3FF) j += Character.charCount(c);
            else if (c == ZWJ && j + 1 < s.length()) { j += 1; j += Character.charCount(s.codePointAt(j)); }
            else break;
        }
        return j;
    }

    private Emoji emoji(String s) {
        Emoji e = cache.computeIfAbsent(s, this::build);
        return e == NONE ? null : e;
    }

    private Emoji build(String s) {
        GlyphVector gv = font.layoutGlyphVector(frc, s.toCharArray(), 0, s.length(), Font.LAYOUT_LEFT_TO_RIGHT);
        List<Layer> out = new ArrayList<>();
        for (int g = 0; g < gv.getNumGlyphs(); g++) {
            int code = gv.getGlyphCode(g);
            if (code >= 0xfffe) continue; // letra que se juntou com a anterior
            double x = gv.getGlyphPosition(g).getX(), y = gv.getGlyphPosition(g).getY();
            int rec = base(code);
            if (rec < 0) return NONE; // um pedaço sem cor: deixa como texto comum
            int first = colr.getShort(rec + 2) & 0xffff, n = colr.getShort(rec + 4) & 0xffff;
            for (int k = first; k < first + n; k++) {
                int glyph = colr.getShort(layerAt + k * 4) & 0xffff, color = colr.getShort(layerAt + k * 4 + 2) & 0xffff;
                double[] path = path(font.createGlyphVector(frc, new int[] {glyph}).getOutline((float) x, (float) y).getPathIterator(null));
                if (path.length > 0) out.add(new Layer(path, color < palette.length ? palette[color] : null));
            }
        }
        return out.isEmpty() ? NONE : new Emoji(out, gv.getGlyphPosition(gv.getNumGlyphs()).getX());
    }

    /** Onde está, na tabela, o registro das camadas do desenho {@code glyph} (-1 = não tem cor). Ela é ordenada. */
    private int base(int glyph) {
        int lo = 0, hi = bases - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1, g = colr.getShort(baseAt + mid * 6) & 0xffff;
            if (g == glyph) return baseAt + mid * 6;
            if (g < glyph) lo = mid + 1; else hi = mid - 1;
        }
        return -1;
    }

    /** O contorno numa lista só de números: o tipo do passo e as coordenadas dele. */
    private static double[] path(PathIterator it) {
        List<Double> out = new ArrayList<>();
        double[] c = new double[6];
        for (; !it.isDone(); it.next()) {
            int t = it.currentSegment(c);
            int n = t == PathIterator.SEG_CLOSE ? 0 : t == PathIterator.SEG_QUADTO ? 4 : t == PathIterator.SEG_CUBICTO ? 6 : 2;
            out.add((double) t);
            for (int i = 0; i < n; i++) out.add(c[i]);
        }
        return out.stream().mapToDouble(Double::doubleValue).toArray();
    }

    /** Largura na linha para letras de {@code size}. */
    static double width(Emoji e, double size) { return e.advance() * size / UNITS; }

    /** Pinta o emoji com a linha de base em y; {@code text} é a cor do texto (para as formas sem cor própria). */
    static void draw(GraphicsContext g, Emoji e, double x, double baseY, double size, Color text) {
        double k = size / UNITS;
        for (Layer l : e.layers()) {
            g.setFill(l.color() == null ? text : l.color());
            g.beginPath();
            double[] p = l.path();
            for (int i = 0; i < p.length; ) {
                switch ((int) p[i++]) {
                    case PathIterator.SEG_MOVETO -> { g.moveTo(x + p[i] * k, baseY + p[i + 1] * k); i += 2; }
                    case PathIterator.SEG_LINETO -> { g.lineTo(x + p[i] * k, baseY + p[i + 1] * k); i += 2; }
                    case PathIterator.SEG_QUADTO -> { g.quadraticCurveTo(x + p[i] * k, baseY + p[i + 1] * k, x + p[i + 2] * k, baseY + p[i + 3] * k); i += 4; }
                    case PathIterator.SEG_CUBICTO -> { g.bezierCurveTo(x + p[i] * k, baseY + p[i + 1] * k, x + p[i + 2] * k, baseY + p[i + 3] * k, x + p[i + 4] * k, baseY + p[i + 5] * k); i += 6; }
                    default -> g.closePath();
                }
            }
            g.fill();
        }
    }
}
