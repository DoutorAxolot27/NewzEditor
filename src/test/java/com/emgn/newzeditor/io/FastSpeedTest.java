package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Velocidade até 100× de verdade: num vídeo em que o brilho diz o instante, a prévia e o MP4 mostram a hora certa. */
class FastSpeedTest {
    @TempDir static Path dir;
    private static final double SECONDS = 200;

    /** 200 s que vão do preto ao branco (um degrau de brilho a cada ~0,8 s), com um apito o tempo todo; quadro-chave a cada 0,5 s, como a cópia leve. */
    @BeforeAll
    static void video() throws Exception {
        assertEquals(0, new ProcessBuilder(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-y",
                "-f", "lavfi", "-i", "color=c=black:s=64x36:r=30:d=200,format=gray,geq=lum='16+219*T/200',format=yuv420p", "-f", "lavfi", "-i", "sine=f=440:d=200",
                "-c:v", "libx264", "-preset", "ultrafast", "-crf", "8", "-g", "15", "-c:a", "aac", "-shortest", "a.mp4").directory(dir.toFile()).inheritIO().start().waitFor());
    }

    /** O instante do original que este brilho (0 a 255) mostra, em segundos. */
    private static double at(double light) { return (light - 16) / 219 * SECONDS; }

    private static double light(byte[] bgra) {
        long sum = 0;
        for (int i = 0; i < bgra.length; i += 4) sum += bgra[i + 1] & 0xff;
        return sum / (bgra.length / 4.0);
    }

    @Test
    void aPreviaMostraAHoraCertaENaoAtrasa() throws Exception {
        for (double[] c : new double[][]{{100, 0}, {100, 60.3}, {50, 101}, {20, 30.7}, {8, 150}, {4, 20}, {100, 199.9}}) {
            double speed = c[0];
            long start = Math.round(c[1] * 1000);
            try (FrameReader r = new FrameReader(dir.resolve("a.mp4"), start, speed, false, 64)) {
                long t0 = System.nanoTime(), last = -1;
                while (!r.started() && System.nanoTime() - t0 < 10_000_000_000L) Thread.sleep(2);
                assertTrue(r.started(), speed + "× em " + c[1] + " s: nenhum quadro");
                t0 = System.nanoTime();
                int shown = 0;
                double worst = 0;
                // o relógio de verdade, como a prévia: 1,5 s de tela ou até o fim do arquivo
                for (long ms; (ms = (System.nanoTime() - t0) / 1_000_000) < 1500; Thread.sleep(8)) {
                    double src = start + ms * speed;
                    if (src > SECONDS * 1000 - 200) break;
                    FrameReader.Frame f = r.frameAt((long) src);
                    if (f == null) continue;
                    if (f.srcMs() != last) shown++;
                    last = f.srcMs();
                    if (ms > 200) worst = Math.max(worst, Math.abs(src - f.srcMs()) / speed); // atraso em tempo de tela
                    assertEquals(f.srcMs() / 1000.0, at(light(f.bgra())), 2.0, speed + "×: o quadro diz ser de outro instante");
                }
                System.out.printf("%.0f× a partir de %.1f s: %d quadros, maior atraso %.0f ms de tela%n", speed, c[1], shown, worst);
                assertTrue(worst < 250, speed + "×: a imagem ficou " + worst + " ms para trás");
            }
        }
    }

    @Test
    void noMp4OInstanteCertoOTrechoRapidoMudoEOSeguinteComSom() throws Exception {
        List<Problem> pr = new ArrayList<>();
        Project p = ProjectFile.parse("""
            {"format":"newzeditor-project","formatVersion":16,"timeUnit":"ms","media":[{"id":"m1","path":"a.mp4"}],
             "tracks":[{"id":"s1","kind":"any","clips":[{"id":"som","mediaId":"m1","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":30000,"speed":20}]},
                       {"id":"v1","kind":"video","main":true,"clips":[{"id":"c1","mediaId":"m1","sourceInMs":0,"sourceOutMs":200000,"speed":100},
                          {"id":"c2","mediaId":"m1","sourceInMs":50000,"sourceOutMs":51000},{"id":"c3","mediaId":"m1","sourceInMs":100000,"sourceOutMs":110000,"speed":10}]},
                       {"id":"t2","kind":"any","clips":[{"id":"z","mediaId":"m1","timelineStartMs":3200,"sourceInMs":0,"sourceOutMs":40000,"speed":50}]}],
             "captions":[]}""", pr);
        assertTrue(pr.isEmpty(), pr.toString());
        Path out = dir.resolve("rapido.mp4");
        new Exporter(p, dir, new Exporter.Settings(320, 180, 30, 18, "ultrafast", 0, false, "cpu", false)).export(out, MediaProbe.ffprobe(), x -> { });
        assertEquals(4000, MediaProbe.ffprobe().durationMs(out).orElse(-1), 60);

        byte[] light = run("-i", out.toString(), "-an", "-vf", "scale=1:1:flags=area", "-pix_fmt", "bgra", "-f", "rawvideo", "-");
        assertEquals(120, light.length / 4, 2, "quadros");
        for (int[] c : new int[][]{{1, 3}, {15, 50}, {30, 100}, {45, 150}, {58, 193}, {63, 50}, {85, 51}, {92, 101}, {105, 15}, {115, 32}})
            assertEquals(c[1], at(light[c[0] * 4] & 0xff), 5, "quadro " + c[0] + " do MP4");

        byte[] pcm = run("-i", out.toString(), "-vn", "-ac", "1", "-ar", "8000", "-f", "s16le", "-");
        assertTrue(loud(pcm, 0.1, 1.9) < 20, "acima de 10× fica mudo, na principal e na faixa de baixo: " + loud(pcm, 0.1, 1.9));
        assertTrue(loud(pcm, 2.1, 2.9) > 300, "o trecho seguinte tem som: " + loud(pcm, 2.1, 2.9));
        assertTrue(loud(pcm, 3.2, 3.9) > 300, "a 10× ainda tem som: " + loud(pcm, 3.2, 3.9));
    }

    private static byte[] run(String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error"));
        cmd.addAll(List.of(args));
        Process x = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        byte[] all = x.getInputStream().readAllBytes();
        assertEquals(0, x.waitFor());
        return all;
    }

    /** Volume médio (RMS) entre dois instantes, em segundos. */
    private static double loud(byte[] pcm, double from, double to) {
        var s = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        double sum = 0;
        int a = (int) (from * 8000), b = Math.min(s.limit(), (int) (to * 8000));
        for (int i = a; i < b; i++) sum += s.get(i) * (double) s.get(i);
        return Math.sqrt(sum / Math.max(1, b - a));
    }
}
