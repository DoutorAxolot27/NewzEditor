package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.model.ColorMath;
import com.emgn.newzeditor.model.Project;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;

import java.util.stream.IntStream;

/**
 * As cores num quadro de imagem ou GIF da prévia, ponto por ponto, com a mesma conta do MP4 ({@link ColorMath}). Os vídeos já
 * chegam coloridos do ffmpeg; nas imagens, os efeitos do JavaFX ({@link ColorEffect}) não fazem vibração, sombras, realces,
 * nitidez nem vinheta. A transparência e o desfoque ficam de fora (continuam no nó).
 */
final class ColorPixels {
    private ColorPixels() {}

    /** Precisa desta conta (algum ajuste da v15)? Os outros o JavaFX faz sozinho. */
    static boolean needed(Project.ColorAdjust c) { return c != null && c.hasNew(); }

    static Image render(Image src, Project.ColorAdjust c) {
        int w = (int) src.getWidth(), h = (int) src.getHeight();
        if (w < 1 || h < 1 || src.getPixelReader() == null) return src;
        int[] px = new int[w * h];
        src.getPixelReader().getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), px, 0, w);
        apply(px, w, h, c);
        WritableImage out = new WritableImage(w, h);
        out.getPixelWriter().setPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), px, 0, w);
        return out;
    }

    /** Muda as cores de px (ARGB, linha por linha) no lugar. */
    static void apply(int[] px, int w, int h, Project.ColorAdjust c) {
        IntStream.range(0, h).parallel().forEach(y -> {
            int before = 0, after = 0;
            boolean known = false;
            for (int i = y * w, end = i + w; i < end; i++) {
                int p = px[i];
                if (p >>> 24 == 0) continue; // transparente
                if (known && (p & 0xffffff) == before) { px[i] = p & 0xff000000 | after; continue; }
                double[] v = ColorMath.apply(c, (p >> 16 & 255) / 255.0, (p >> 8 & 255) / 255.0, (p & 255) / 255.0);
                before = p & 0xffffff;
                after = to8(v[0] * 255) << 16 | to8(v[1] * 255) << 8 | to8(v[2] * 255);
                known = true;
                px[i] = p & 0xff000000 | after;
            }
        });
        double sharp = ColorMath.sharpness(c), angle = ColorMath.vignetteAngle(c);
        if (sharp > 0) sharpen(px, w, h, sharp);
        if (angle > 0) vignette(px, w, h, angle);
    }

    /** O filtro cas do ffmpeg: puxa cada ponto para longe dos quatro vizinhos, menos onde já há contraste forte. */
    private static void sharpen(int[] px, int w, int h, double force) {
        int[] in = px.clone();
        double strength = -(16 + (4.03 - 16) * force);
        IntStream.range(0, h).parallel().forEach(y -> {
            int up = Math.max(0, y - 1) * w, mid = y * w, down = Math.min(h - 1, y + 1) * w;
            for (int x = 0; x < w; x++) {
                int l = Math.max(0, x - 1), r = Math.min(w - 1, x + 1), out = in[mid + x] & 0xff000000;
                for (int shift = 16; shift >= 0; shift -= 8) {
                    int a = in[up + l] >> shift & 255, b = in[up + x] >> shift & 255, c = in[up + r] >> shift & 255;
                    int d = in[mid + l] >> shift & 255, e = in[mid + x] >> shift & 255, f = in[mid + r] >> shift & 255;
                    int g = in[down + l] >> shift & 255, k = in[down + x] >> shift & 255, i = in[down + r] >> shift & 255;
                    int mn = Math.min(Math.min(Math.min(d, e), Math.min(f, b)), k), mx = Math.max(Math.max(Math.max(d, e), Math.max(f, b)), k);
                    mn += Math.min(mn, Math.min(Math.min(a, c), Math.min(g, i)));
                    mx += Math.max(mx, Math.max(Math.max(a, c), Math.max(g, i)));
                    double amp = mx == 0 ? 0 : Math.sqrt(Math.max(0, Math.min(1, Math.min(mn, 511 - mx) / (double) mx))), weight = amp / strength;
                    out |= to8(((b + d + f + k) * weight + e) / (1 + 4 * weight)) << shift;
                }
                px[mid + x] = out;
            }
        });
    }

    /** O filtro vignette do ffmpeg: escurece do meio para os cantos. */
    private static void vignette(int[] px, int w, int h, double angle) {
        double cx = w / 2.0, cy = h / 2.0, max = Math.hypot(cx, cy);
        IntStream.range(0, h).parallel().forEach(y -> {
            for (int x = 0; x < w; x++) {
                int p = px[y * w + x];
                if (p >>> 24 == 0) continue;
                double k = ColorMath.vignetteAt(angle, Math.hypot(x - cx, y - cy) / max);
                px[y * w + x] = p & 0xff000000 | (int) ((p >> 16 & 255) * k) << 16 | (int) ((p >> 8 & 255) * k) << 8 | (int) ((p & 255) * k);
            }
        });
    }

    private static int to8(double v) { return (int) Math.max(0, Math.min(255, Math.round(v))); }
}
