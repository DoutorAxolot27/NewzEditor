package com.emgn.newzeditor;

import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Compara a prévia (Timeline) com o MP4 exportado.
 * O clipe de teste toca 300 + 100 × segundo Hz: o tom revela de qual segundo do original veio o som.
 */
class ExportTest {
    @TempDir static Path tmp;
    static Path dir, mp4, source;
    static Project project;
    static long exportMs;
    static final List<String> REPORT = new ArrayList<>();

    @BeforeAll
    static void exportOnce() throws Exception {
        dir = ProjectCoreTest.copyExample(tmp);
        Path file = dir.resolve("projeto.newz.json");
        project = ProjectFile.read(file, MediaProbe.ffprobe()).project();
        source = dir.resolve("midia/clipe-teste.mp4");
        mp4 = Exporter.suggestedOutput(file);
        long t0 = System.nanoTime();
        List<Double> progress = new ArrayList<>();
        new Exporter(project, dir, Exporter.Settings.auto()).export(mp4, MediaProbe.ffprobe(), progress::add);
        exportMs = (System.nanoTime() - t0) / 1_000_000;
        assertEquals(1.0, progress.get(progress.size() - 1));
        REPORT.add("Exportado em " + exportMs + " ms: " + mp4.getFileName() + " (" + Files.size(mp4) + " bytes)");
    }

    @Test
    void duracaoDoMp4IgualAMontagem() {
        long expected = new Timeline(project).totalMs();
        long got = MediaProbe.ffprobe().durationMs(mp4).orElseThrow();
        REPORT.add("Duração: montagem " + expected + " ms, MP4 " + got + " ms");
        assertEquals(expected, got, 50);
    }

    @Test
    void somDoMp4VemDoTrechoCerto() throws Exception {
        Timeline tl = new Timeline(project);
        // pontos no meio de cada segundo, dos dois lados do corte
        long[] points = {500, 2500, 3500, 4500, 5500, 7500, 8500};
        for (long t : points) {
            long src = tl.locate(t).sourceMs();
            double expectedHz = 300 + 100 * Math.floor(src / 1000.0);
            double wrongHz = 300 + 100 * Math.floor(t / 1000.0); // o que tocaria sem o corte
            double hz = dominantHz(mp4, t);
            REPORT.add(String.format(Locale.ROOT, "Som em %5d ms da timeline: %.0f Hz (esperado %.0f, do original %d ms)", t, hz, expectedHz, src));
            assertEquals(expectedHz, hz, 25, "tom errado em " + t + " ms");
            if (t >= 4000) assertNotEquals(wrongHz, hz, 25);
        }
    }

    @Test
    void imagemDoMp4IgualAoOriginalNoPontoCerto() throws Exception {
        Timeline tl = new Timeline(project);
        // fora da legenda: 1,0 s (c1) e 7,5 s (c2, original 10,5 s)
        for (long t : new long[]{1000, 3700, 7500, 8700}) {
            long src = tl.locate(t).sourceMs();
            double right = diff(frame(mp4, t), frame(source, src));
            double wrong = diff(frame(mp4, t), frame(source, t + (t >= 4000 ? 1000 : 0) + 500));
            REPORT.add(String.format(Locale.ROOT, "Imagem em %d ms: diferença para o original %d ms = %.2f (outro ponto = %.2f)", t, src, right, wrong));
            assertTrue(right < 2.0, "quadro diferente do original em " + t + " ms: " + right);
            assertTrue(right < wrong, "não dá para distinguir o quadro certo em " + t + " ms");
        }
    }

    @Test
    void legendaQueimadaNoInstanteCerto() throws Exception {
        Timeline tl = new Timeline(project);
        Project.Caption c = project.captions.get(0);
        long s = tl.captionStartMs(c), e = tl.captionEndMs(c);
        // antes, durante e depois da legenda: compara só a faixa de baixo da imagem com o original
        double before = diffBottom(frame(mp4, s - 120), frame(source, tl.locate(s - 120).sourceMs()));
        double during = diffBottom(frame(mp4, s + 120), frame(source, tl.locate(s + 120).sourceMs()));
        double late = diffBottom(frame(mp4, e - 120), frame(source, tl.locate(e - 120).sourceMs()));
        double after = diffBottom(frame(mp4, e + 120), frame(source, tl.locate(e + 120).sourceMs()));
        REPORT.add(String.format(Locale.ROOT, "Legenda %d→%d ms: faixa de baixo antes %.1f, logo depois do início %.1f, perto do fim %.1f, depois %.1f",
                s, e, before, during, late, after));
        assertTrue(before < 3 && after < 3, "legenda fora do intervalo");
        assertTrue(during > 8 && late > 8, "legenda não apareceu no MP4");
    }

    @Test
    void corteSemEstaloNoSom() throws Exception {
        // 40 ms em volta do corte (4,000 s da timeline): o maior salto entre amostras seguidas
        long cut = new Timeline(project).clipStartMs(1);
        byte[] pcm = ffmpeg("-ss", secs(cut - 20), "-t", "0.040", "-i", mp4.toString(), "-vn", "-ac", "1", "-ar", "48000", "-f", "s16le", "-");
        ByteBuffer b = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        int maxJump = 0;
        for (int i = 1; i < pcm.length / 2; i++) maxJump = Math.max(maxJump, Math.abs(b.getShort(i * 2) - b.getShort((i - 1) * 2)));
        // um seno de 1400 Hz com volume 0,25 anda no máximo ~1500 por amostra; um estalo passa de 5000
        REPORT.add("Maior salto do som no corte: " + maxJump + " (seno normal até ~1500)");
        assertTrue(maxJump < 2500, "estalo no corte: salto de " + maxJump);
    }

    @Test
    void qualidadeMenorESomenteAudio() throws Exception {
        com.emgn.newzeditor.io.MediaInfo full = com.emgn.newzeditor.io.MediaInfo.probe(mp4);
        int maxH = Math.max(2, (full.height() / 2) & ~1); // metade da altura: tem que diminuir
        Path small = tmp.resolve("menor.mp4");
        new Exporter(project, dir, Exporter.Settings.auto().quality(maxH, false)).export(small, MediaProbe.ffprobe(), p -> { });
        com.emgn.newzeditor.io.MediaInfo s = com.emgn.newzeditor.io.MediaInfo.probe(small);
        REPORT.add("Qualidade menor: " + full.width() + "x" + full.height() + " → " + s.width() + "x" + s.height());
        assertEquals(maxH, s.height());
        assertEquals(full.width() / (double) full.height(), s.width() / (double) s.height(), 0.02, "proporção mudou");

        Path m4a = tmp.resolve("som.m4a");
        new Exporter(project, dir, Exporter.Settings.auto().quality(0, true)).export(m4a, MediaProbe.ffprobe(), p -> { });
        com.emgn.newzeditor.io.MediaInfo a = com.emgn.newzeditor.io.MediaInfo.probe(m4a);
        long got = MediaProbe.ffprobe().durationMs(m4a).orElseThrow();
        REPORT.add("Somente áudio: vídeo=" + a.hasVideo() + ", som=" + a.hasAudio() + ", " + got + " ms");
        assertFalse(a.hasVideo());
        assertTrue(a.hasAudio());
        assertEquals(new Timeline(project).totalMs(), got, 80);
        // o som do .m4a é o mesmo da montagem (tom do trecho certo depois do corte)
        long t = 4500, src = new Timeline(project).locate(t).sourceMs();
        assertEquals(300 + 100 * Math.floor(src / 1000.0), dominantHz(m4a, t), 25);
    }

    @Test
    void originaisIntactos() throws IOException {
        assertEquals(Files.size(ProjectCoreTest.EXAMPLE_DIR.resolve("midia/clipe-teste.mp4")), Files.size(source));
    }

    @org.junit.jupiter.api.AfterAll
    static void writeReport() throws IOException {
        Path out = ProjectCoreTest.ROOT.resolve("testes/exportacao-resultado.txt");
        Files.createDirectories(out.getParent());
        Files.write(out, REPORT);
    }

    // ---------- medições com o ffmpeg ----------

    /** Frequência principal de 300 ms de áudio centrados em t (contando cruzamentos por zero). */
    static double dominantHz(Path f, long tMs) throws Exception {
        byte[] pcm = ffmpeg("-ss", secs(tMs - 150), "-t", "0.300", "-i", f.toString(), "-vn", "-ac", "1", "-ar", "48000", "-f", "s16le", "-");
        ByteBuffer b = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        int n = pcm.length / 2, crossings = 0;
        short prev = b.getShort(0);
        for (int i = 1; i < n; i++) {
            short cur = b.getShort(i * 2);
            if ((prev < 0) != (cur < 0)) crossings++;
            prev = cur;
        }
        return crossings / 2.0 / (n / 48000.0);
    }

    /** Quadro em t, reduzido a 160×90 em tons de cinza. */
    static byte[] frame(Path f, long tMs) throws Exception {
        return ffmpeg("-ss", secs(tMs), "-i", f.toString(), "-frames:v", "1", "-vf", "scale=160:90,format=gray", "-f", "rawvideo", "-");
    }

    static double diff(byte[] a, byte[] b) { return diffRange(a, b, 0, 90); }

    static double diffBottom(byte[] a, byte[] b) { return diffRange(a, b, 72, 90); }

    static double diffRange(byte[] a, byte[] b, int y0, int y1) {
        long sum = 0; int n = 0;
        for (int y = y0; y < y1; y++) for (int x = 0; x < 160; x++) {
            int i = y * 160 + x;
            sum += Math.abs((a[i] & 0xff) - (b[i] & 0xff)); n++;
        }
        return sum / (double) n;
    }

    static byte[] ffmpeg(String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of("ffmpeg", "-hide_banner", "-loglevel", "error", "-nostdin"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        byte[] out;
        try (InputStream in = p.getInputStream()) { out = in.readAllBytes(); }
        assertEquals(0, p.waitFor(), "ffmpeg falhou: " + cmd);
        return out;
    }

    static String secs(long ms) { return String.format(Locale.ROOT, "%.3f", Math.max(0, ms) / 1000.0); }
}
