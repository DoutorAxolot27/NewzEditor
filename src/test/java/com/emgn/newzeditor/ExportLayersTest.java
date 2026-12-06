package com.emgn.newzeditor;

import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.ui.TextFramesFx;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.emgn.newzeditor.ExportTest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * M3: o MP4 com as faixas extras, igual à prévia. Montagem do exemplo (0–9 s) mais:
 * imagem vermelha por cima (1–2 s), vídeo por cima vindo do original 8–9 s (2,5–3,5 s),
 * texto animado com caixa preta (6,6–8,6 s, entra esmaecendo) e um tom de 2000 Hz numa faixa de música (7–9 s).
 */
class ExportLayersTest {
    @TempDir static Path tmp;
    static Path dir, mp4, source;
    static final List<String> REPORT = new ArrayList<>();

    @BeforeAll
    static void exportOnce() throws Exception {
        dir = ProjectCoreTest.copyExample(tmp);
        source = dir.resolve("midia/clipe-teste.mp4");
        // mídias geradas para o teste: uma imagem vermelha e um tom de 2000 Hz
        ffmpeg("-f", "lavfi", "-i", "color=c=red:s=320x180", "-frames:v", "1", dir.resolve("midia/vermelho.png").toString());
        ffmpeg("-f", "lavfi", "-i", "sine=frequency=2000:duration=3", "-c:a", "aac", dir.resolve("midia/tom.m4a").toString());

        Path file = dir.resolve("projeto.newz.json");
        Project p = ProjectFile.read(file, MediaProbe.ffprobe()).project();
        p.media.add(media("m2", "midia/vermelho.png", 5000));
        p.media.add(media("m3", "midia/tom.m4a", 3000));
        ClipEdit.placeOnFreeTrack(p, clip("c3", "m2", 1000, 0, 1000), Project.TrackKind.VIDEO);
        Project.Track over = ClipEdit.newTrack(p, Project.TrackKind.VIDEO, null);
        Project.Clip v = clip("c4", "m1", 2500, 8000, 9000);
        over.clips.add(v);
        ClipEdit.placeOnFreeTrack(p, clip("c5", "m3", 7000, 0, 3000), Project.TrackKind.AUDIO);
        Project.Clip x = com.emgn.newzeditor.ui.TextRenderer.newTextClip("x1", 6600, 2000, "TESTE");
        x.text.sizePct = 20.0;
        x.text.background = "#000000";
        ClipEdit.placeOnFreeTrack(p, x, Project.TrackKind.TEXT);
        Files.writeString(file, ProjectFile.toJson(p));

        ProjectFile.Loaded loaded = ProjectFile.read(file, MediaProbe.ffprobe());
        assertTrue(loaded.problems().stream().noneMatch(Problem::isError), loaded.problems().toString());
        mp4 = Exporter.suggestedOutput(file);
        long t0 = System.nanoTime();
        new Exporter(loaded.project(), dir, Exporter.Settings.auto()).withTextFrames(new TextFramesFx())
                .export(mp4, MediaProbe.ffprobe(), f -> { });
        REPORT.add("Exportado com as faixas extras em " + (System.nanoTime() - t0) / 1_000_000 + " ms (" + Files.size(mp4) + " bytes)");
    }

    static Project.Media media(String id, String path, long dur) {
        Project.Media m = new Project.Media();
        m.id = id; m.path = path; m.durationMs = dur;
        return m;
    }

    static Project.Clip clip(String id, String mediaId, long at, long in, long out) {
        Project.Clip c = new Project.Clip();
        c.id = id; c.mediaId = mediaId; c.timelineStartMs = at; c.sourceInMs = in; c.sourceOutMs = out;
        return c;
    }

    @Test
    void duracaoContinuaADaMontagem() {
        long got = MediaProbe.ffprobe().durationMs(mp4).orElseThrow();
        REPORT.add("Duração do MP4: " + got + " ms (montagem 9000 ms; o tom passaria do fim)");
        assertEquals(9000, got, 50);
    }

    @Test
    void imagemPorCimaSoNoTrechoDela() throws Exception {
        int[] during = centerRgb(mp4, 1500), after = centerRgb(mp4, 2200);
        REPORT.add(String.format(Locale.ROOT, "Imagem por cima: centro em 1,5 s = rgb%s; em 2,2 s = rgb%s",
                java.util.Arrays.toString(during), java.util.Arrays.toString(after)));
        assertTrue(during[0] > 200 && during[1] < 60 && during[2] < 60, "a imagem vermelha não apareceu em 1,5 s");
        assertFalse(after[0] > 200 && after[1] < 60 && after[2] < 60, "a imagem vermelha ficou depois do fim dela");
    }

    @Test
    void videoPorCimaVemDoPontoCertoDoOriginal() throws Exception {
        double right = diff(frame(mp4, 3000), frame(source, 8500));
        double main = diff(frame(mp4, 3000), frame(source, 3000));
        double back = diff(frame(mp4, 3700), frame(source, 3700));
        REPORT.add(String.format(Locale.ROOT, "Vídeo por cima em 3,0 s: diferença para o original 8,5 s = %.2f (o de baixo, 3,0 s = %.2f); em 3,7 s volta o de baixo (%.2f)", right, main, back));
        assertTrue(right < 2.0 && right < main, "o vídeo por cima não é o pedaço 8–9 s do original");
        assertTrue(back < 2.0, "o vídeo por cima ficou depois do fim dele");
    }

    @Test
    void textoAnimadoEntraEsmaecendo() throws Exception {
        double before = diffCenter(frame(mp4, 6500), frame(source, 9500));
        double fading = diffCenter(frame(mp4, 6680), frame(source, 9680));
        double full = diffCenter(frame(mp4, 8000), frame(source, 11000));
        double gone = diffCenter(frame(mp4, 8800), frame(source, 11800));
        REPORT.add(String.format(Locale.ROOT, "Texto no meio da tela: antes %.1f, entrando (6,68 s) %.1f, inteiro (8,0 s) %.1f, depois %.1f", before, fading, full, gone));
        assertTrue(before < 3 && gone < 3, "texto fora do intervalo");
        assertTrue(full > 15, "o texto não apareceu no MP4");
        assertTrue(fading > 1 && fading < full * 0.7, "o texto não entrou esmaecendo");
    }

    @Test
    void musicaDaFaixaExtraMisturadaNoSom() throws Exception {
        double with = goertzel(mp4, 7500, 2000), without = goertzel(mp4, 5000, 2000);
        double mainTone = goertzel(mp4, 3250, 600), overTone = goertzel(mp4, 3250, 1100), overBefore = goertzel(mp4, 2000, 1100);
        REPORT.add(String.format(Locale.ROOT, "Tom de 2000 Hz: força em 7,5 s = %.0f, em 5,0 s = %.0f; em 3,25 s o principal (600 Hz) = %.0f e o vídeo por cima (1100 Hz) = %.0f (antes dele: %.0f)", with, without, mainTone, overTone, overBefore));
        assertTrue(with > 20 * Math.max(1, without), "a música da faixa extra não entrou no som");
        assertTrue(mainTone > 200 && overTone > 200, "em 3 s devem tocar o principal e o som do vídeo por cima juntos");
        assertEquals(1.0, overTone / mainTone, 0.15, "o som do vídeo por cima tem o mesmo volume do principal (os dois vêm do mesmo arquivo)");
        assertTrue(overTone > 10 * Math.max(1, overBefore), "o som do vídeo por cima tocou antes da hora");
    }

    @AfterAll
    static void writeReport() throws Exception {
        Path out = ProjectCoreTest.ROOT.resolve("testes/exportacao-faixas-resultado.txt");
        Files.createDirectories(out.getParent());
        Files.write(out, REPORT);
    }

    // ---------- medições ----------

    static int[] centerRgb(Path f, long t) throws Exception {
        byte[] px = ffmpeg("-ss", secs(t), "-i", f.toString(), "-frames:v", "1", "-vf", "scale=16:9", "-f", "rawvideo", "-pix_fmt", "rgb24", "-");
        int i = (4 * 16 + 8) * 3;
        return new int[]{px[i] & 0xff, px[i + 1] & 0xff, px[i + 2] & 0xff};
    }

    static double diffCenter(byte[] a, byte[] b) { return diffRange(a, b, 30, 60); }

    /** Força de uma frequência em 200 ms de som centrados em t. */
    static double goertzel(Path f, long tMs, double hz) throws Exception {
        byte[] pcm = ffmpeg("-ss", secs(tMs - 100), "-t", "0.200", "-i", f.toString(), "-vn", "-ac", "1", "-ar", "48000", "-f", "s16le", "-");
        ByteBuffer b = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        int n = pcm.length / 2;
        double k = 2 * Math.cos(2 * Math.PI * hz / 48000), s1 = 0, s2 = 0;
        for (int i = 0; i < n; i++) {
            double s0 = b.getShort(i * 2) + k * s1 - s2;
            s2 = s1; s1 = s0;
        }
        return Math.sqrt(s1 * s1 + s2 * s2 - k * s1 * s2) / n;
    }
}
