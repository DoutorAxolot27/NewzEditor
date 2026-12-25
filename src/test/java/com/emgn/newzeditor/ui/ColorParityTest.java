package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** As cores de uma imagem na prévia (ColorPixels) são as que o ffmpeg põe no MP4, ajuste por ajuste. */
class ColorParityTest {
    private static final int W = 96, H = 64;

    /** Um quadro com cores de todo tipo, em degradês suaves (o ffmpeg passa a saturação pelo YUV). */
    private static int[] frame() {
        int[] px = new int[W * H];
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int c = java.awt.Color.HSBtoRGB(x / (float) W, 0.15f + 0.6f * (y / 16) / 3f, 0.15f + 0.75f * (y % 16) / 15f);
            px[y * W + x] = 0xff000000 | c & 0xffffff;
        }
        return px;
    }

    private static int[] ffmpeg(int[] px, String filters) throws IOException, InterruptedException {
        byte[] in = new byte[px.length * 3];
        for (int i = 0; i < px.length; i++) { in[i * 3] = (byte) (px[i] >> 16); in[i * 3 + 1] = (byte) (px[i] >> 8); in[i * 3 + 2] = (byte) px[i]; }
        Process p = new ProcessBuilder(List.of(Exporter.ffmpegCommand(), "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", W + "x" + H, "-i", "-",
                "-vf", "format=yuv444p" + filters + ",format=rgb24", "-f", "rawvideo", "-")).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try (var o = p.getOutputStream()) { o.write(in); }
        byte[] out = p.getInputStream().readAllBytes();
        assertTrue(p.waitFor() == 0 && out.length == in.length, "o ffmpeg aceitou " + filters);
        int[] r = new int[px.length];
        for (int i = 0; i < r.length; i++) r[i] = (out[i * 3] & 255) << 16 | (out[i * 3 + 1] & 255) << 8 | out[i * 3 + 2] & 255;
        return r;
    }

    private static void same(String name, Consumer<Project.ColorAdjust> set, double mean) throws Exception {
        Project.ColorAdjust c = new Project.ColorAdjust();
        set.accept(c);
        int[] mine = frame(), theirs = ffmpeg(frame(), Exporter.previewColorFilters(c, H)), before = frame();
        ColorPixels.apply(mine, W, H, c);
        double sum = 0, changed = 0;
        for (int i = 0; i < mine.length; i++) for (int s = 16; s >= 0; s -= 8) {
            sum += Math.abs((mine[i] >> s & 255) - (theirs[i] >> s & 255));
            changed += Math.abs((mine[i] >> s & 255) - (before[i] >> s & 255));
        }
        int n = mine.length * 3;
        System.out.printf("%-12s diferença média %.2f (o ajuste muda %.1f)%n", name, sum / n, changed / n);
        assertTrue(changed / n > 1, name + " muda a imagem");
        assertTrue(sum / n < mean, name + ": prévia e MP4 iguais (diferença média " + sum / n + " de 255)");
    }

    @Test
    void cadaAjusteSaiIgualNaPreviaENoMp4() throws Exception {
        same("vibração", c -> c.vibrance = 80, 2);
        same("vibração -", c -> c.vibrance = -80, 2);
        same("sombras", c -> c.shadows = 100, 2);
        same("sombras -", c -> c.shadows = -100, 2);
        same("realces", c -> c.highlights = -100, 2);
        same("realces +", c -> c.highlights = 100, 2);
        same("matiz", c -> c.tint = 100, 2);
        same("matiz -", c -> c.tint = -100, 2);
        same("nitidez", c -> c.sharpness = 100, 4); // amplia o arredondamento do YUV; direto em RGB a diferença é 0,4
        same("vinheta", c -> c.vignette = 100, 2);
        same("girar", c -> { c.hue = 60; c.vibrance = 1; }, 3);
        same("tudo", c -> { c.saturation = 15; c.vibrance = 30; c.shadows = 40; c.highlights = -30; c.contrast = 15; c.tint = 10; c.vignette = 30; c.temperature = 10; }, 3);
    }
}
