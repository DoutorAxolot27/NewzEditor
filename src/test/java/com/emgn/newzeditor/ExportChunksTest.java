package com.emgn.newzeditor;

import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.emgn.newzeditor.ExportTest.dominantHz;
import static com.emgn.newzeditor.ExportTest.ffmpeg;
import static com.emgn.newzeditor.ExportTest.secs;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Projeto com muitos cortes (mais de 60 trechos na principal): a exportação vai em blocos de 30, junta os blocos e
 * põe as faixas extras e as legendas por cima numa segunda passada. Confere duração, som de cada trecho, a imagem na
 * principal (que antes saía com um quadro só) e a emenda entre blocos sem estalo.
 */
class ExportChunksTest {
    @TempDir static Path tmp;
    static Path dir, mp4;
    static Project project;
    static final int CLIPS = 72, IMAGE_AT = 40;
    static final long CLIP_MS = 300, IMAGE_MS = 1000;
    static final List<String> REPORT = new ArrayList<>();

    @BeforeAll
    static void exportOnce() throws Exception {
        dir = ProjectCoreTest.copyExample(tmp);
        ffmpeg("-f", "lavfi", "-i", "color=c=red:s=320x180", "-frames:v", "1", dir.resolve("midia/vermelho.png").toString());
        ffmpeg("-f", "lavfi", "-i", "sine=frequency=2000:duration=3", "-c:a", "aac", dir.resolve("midia/tom.m4a").toString());
        Path file = dir.resolve("projeto.newz.json");
        Project p = ProjectFile.read(file, MediaProbe.ffprobe()).project();
        p.media.add(ExportLayersTest.media("m2", "midia/vermelho.png", 5000));
        p.media.add(ExportLayersTest.media("m3", "midia/tom.m4a", 3000));
        p.captions.clear();
        p.clips.clear();
        // 72 trechos de 300 ms, cada um de um segundo diferente do original (todo trecho é um corte)
        for (int i = 0; i < CLIPS; i++) {
            Project.Clip c = new Project.Clip();
            c.id = "k" + i;
            if (i == IMAGE_AT) { c.mediaId = "m2"; c.sourceInMs = 0; c.sourceOutMs = IMAGE_MS; }
            else { c.mediaId = "m1"; c.sourceInMs = sourceSecond(i) * 1000L + 300; c.sourceOutMs = c.sourceInMs + CLIP_MS; }
            p.clips.add(c);
        }
        // um som numa faixa extra (segunda passada)
        ClipEdit.placeOnFreeTrack(p, ExportLayersTest.clip("s1", "m3", 18000, 0, 2000), Project.TrackKind.AUDIO);
        Files.writeString(file, ProjectFile.toJson(p), StandardCharsets.UTF_8);
        ProjectFile.Loaded loaded = ProjectFile.read(file, MediaProbe.ffprobe());
        assertTrue(loaded.problems().stream().noneMatch(Problem::isError), loaded.problems().toString());
        project = loaded.project();
        mp4 = tmp.resolve("blocos.mp4");
        long t0 = System.nanoTime();
        new Exporter(project, dir, Exporter.Settings.auto()).export(mp4, MediaProbe.ffprobe(), f -> { });
        REPORT.add(String.format(Locale.ROOT, "Exportado em blocos (%d trechos, placa de vídeo: %s) em %d ms",
                CLIPS, Exporter.gpuAvailable(), (System.nanoTime() - t0) / 1_000_000));
    }

    /** O trecho i vem do segundo 0 a 10 do original (seguidos nunca do mesmo segundo). */
    static int sourceSecond(int i) { return (i * 3) % 11; }

    @Test
    void videoESomVaoAteOFim() throws Exception {
        long total = new Timeline(project).mainTotalMs();
        String out = new String(ffmpegProbe("-show_entries", "stream=codec_type,duration", "-of", "csv=p=0", mp4.toString()), StandardCharsets.UTF_8);
        REPORT.add("Montagem " + total + " ms; streams: " + out.trim().replace("\r", "").replace("\n", " | "));
        for (String line : out.trim().split("\\R")) {
            String[] f = line.split(",");
            long ms = Math.round(Double.parseDouble(f[1]) * 1000);
            assertEquals(total, ms, 120, f[0] + " com duração errada");
        }
    }

    @Test
    void somDeCadaTrechoNoLugarCerto() throws Exception {
        Timeline tl = new Timeline(project);
        for (int i : new int[] {3, 29, 30, 31, 55, 70}) {
            long mid = tl.clipStartMs(i) + CLIP_MS / 2;
            double hz = dominantHz(mp4, mid);
            double expected = 300 + 100 * sourceSecond(i);
            REPORT.add(String.format(Locale.ROOT, "Trecho %d em %d ms: %.0f Hz (esperado %.0f)", i, mid, hz, expected));
            assertEquals(expected, hz, 40, "som errado no trecho " + i);
        }
    }

    @Test
    void imagemNaPrincipalFicaOTempoTodo() throws Exception {
        long at = new Timeline(project).clipStartMs(IMAGE_AT);
        for (long t : new long[] {at + 100, at + IMAGE_MS / 2, at + IMAGE_MS - 120}) {
            byte[] px = ffmpeg("-ss", secs(t), "-i", mp4.toString(), "-frames:v", "1", "-vf", "scale=4:4", "-f", "rawvideo", "-pix_fmt", "rgb24", "-");
            int r = 0, g = 0;
            for (int i = 0; i < px.length; i += 3) { r += px[i] & 0xff; g += px[i + 1] & 0xff; }
            r /= px.length / 3; g /= px.length / 3;
            REPORT.add("Imagem em " + t + " ms: vermelho " + r + ", verde " + g);
            assertTrue(r > 180 && g < 80, "a imagem vermelha não está em " + t + " ms");
        }
    }

    @Test
    void emendaEntreBlocosSemEstalo() throws Exception {
        // o 31º trecho começa o 2º bloco: 30 × 300 ms
        long seam = new Timeline(project).clipStartMs(30);
        byte[] pcm = ffmpeg("-ss", secs(seam - 20), "-t", "0.040", "-i", mp4.toString(), "-vn", "-ac", "1", "-ar", "48000", "-f", "s16le", "-");
        ByteBuffer b = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        int maxJump = 0;
        for (int i = 1; i < pcm.length / 2; i++) maxJump = Math.max(maxJump, Math.abs(b.getShort(i * 2) - b.getShort((i - 1) * 2)));
        REPORT.add("Maior salto do som na emenda dos blocos (" + seam + " ms): " + maxJump);
        assertTrue(maxJump < 2500, "estalo na emenda dos blocos: salto de " + maxJump);
    }

    @Test
    void somDaFaixaExtraPorCima() throws Exception {
        // só o que passa de 1700 Hz (o vídeo vai até 1300 Hz): com o tom da faixa extra (18 a 20 s) e sem ele
        double with = highRms(19000), without = highRms(16000);
        REPORT.add(String.format(Locale.ROOT, "Faixa extra: som acima de 1700 Hz em 19 s = %.0f, em 16 s (sem ela) = %.0f", with, without));
        assertTrue(with > 2 * without + 100, "o som da faixa extra não entrou na segunda passada");
    }

    static double highRms(long tMs) throws Exception {
        byte[] pcm = ffmpeg("-ss", secs(tMs - 150), "-t", "0.300", "-i", mp4.toString(), "-vn", "-ac", "1", "-ar", "48000",
                "-af", "highpass=f=1700,highpass=f=1700,highpass=f=1700", "-f", "s16le", "-");
        ByteBuffer b = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        double sum = 0;
        int n = pcm.length / 2;
        for (int i = 0; i < n; i++) { double v = b.getShort(i * 2); sum += v * v; }
        return Math.sqrt(sum / Math.max(1, n));
    }

    static byte[] ffmpegProbe(String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of("ffprobe", "-v", "error"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        byte[] out = p.getInputStream().readAllBytes();
        assertEquals(0, p.waitFor());
        return out;
    }

    @AfterAll
    static void writeReport() throws Exception {
        Path out = ProjectCoreTest.ROOT.resolve("testes/exportacao-blocos-resultado.txt");
        Files.createDirectories(out.getParent());
        Files.write(out, REPORT);
    }
}
