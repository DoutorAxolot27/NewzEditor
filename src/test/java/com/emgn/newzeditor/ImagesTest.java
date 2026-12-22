package com.emgn.newzeditor;

import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.io.FrameReader;
import com.emgn.newzeditor.io.LinkedFolders;
import com.emgn.newzeditor.io.MediaPaths;
import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import static com.emgn.newzeditor.ExportTest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Imagens que sumiam do vídeo: .jfif (um JPG com outro nome) por cima e na principal, e o GIF, que parava no tempo dele.
 * O GIF de teste tem 0,6 s: 0,2 s vermelho, 0,2 s verde, 0,2 s azul.
 */
class ImagesTest {
    @TempDir static Path tmp;
    static Path dir, mp4;

    @BeforeAll
    static void exportOnce() throws Exception {
        dir = ProjectCoreTest.copyExample(tmp);
        ffmpeg("-f", "lavfi", "-i", "color=c=red:s=320x180", "-frames:v", "1", dir.resolve("midia/v.jpg").toString());
        Files.move(dir.resolve("midia/v.jpg"), dir.resolve("midia/vermelho.jfif"), StandardCopyOption.REPLACE_EXISTING);
        ffmpeg("-f", "lavfi", "-i", "color=c=red:s=320x180:r=10:d=0.2", "-f", "lavfi", "-i", "color=c=green:s=320x180:r=10:d=0.2",
                "-f", "lavfi", "-i", "color=c=blue:s=320x180:r=10:d=0.2", "-filter_complex", "concat=n=3:v=1", dir.resolve("midia/cores.gif").toString());

        Path file = dir.resolve("projeto.newz.json");
        Project p = ProjectFile.read(file, MediaProbe.ffprobe()).project();
        p.media.add(ExportLayersTest.media("m2", "midia/vermelho.jfif", 5000));
        p.media.add(ExportLayersTest.media("m3", "midia/cores.gif", 600));
        // por cima: jfif em 1-2 s; GIF em 3-6 s, começando em 0,1 s dele e a 1x
        ClipEdit.placeOnFreeTrack(p, ExportLayersTest.clip("i1", "m2", 1000, 0, 1000), Project.TrackKind.VIDEO);
        ClipEdit.placeOnFreeTrack(p, ExportLayersTest.clip("i2", "m3", 3000, 100, 3100), Project.TrackKind.VIDEO);
        // na principal, no fim (a montagem do exemplo tem 9 s): jfif 9-10 s, GIF 10-12 s
        Project.Clip a = ExportLayersTest.clip("p1", "m2", 0, 0, 1000), b = ExportLayersTest.clip("p2", "m3", 0, 0, 2000);
        a.timelineStartMs = null;
        b.timelineStartMs = null;
        p.clips.add(a);
        p.clips.add(b);
        Files.writeString(file, ProjectFile.toJson(p));

        ProjectFile.Loaded loaded = ProjectFile.read(file, MediaProbe.ffprobe());
        assertTrue(loaded.problems().stream().noneMatch(Problem::isError), loaded.problems().toString());
        mp4 = Exporter.suggestedOutput(file);
        new Exporter(loaded.project(), dir, Exporter.Settings.auto()).export(mp4, MediaProbe.ffprobe(), f -> { });
    }

    /** Qual das três cores está no meio do quadro: 0 vermelho, 1 verde, 2 azul. */
    private static int color(long ms) throws Exception {
        int[] c = ExportLayersTest.centerRgb(mp4, ms);
        int k = c[0] >= c[1] && c[0] >= c[2] ? 0 : c[1] >= c[2] ? 1 : 2;
        assertTrue(c[k] > 90 && c[(k + 1) % 3] < 60 && c[(k + 2) % 3] < 60, "em " + ms + " ms não é uma das cores do teste: " + java.util.Arrays.toString(c));
        return k;
    }

    @Test
    void jfifApareceEmCimaENaPrincipal() throws Exception {
        assertEquals(0, color(1500), "o .jfif por cima sumiu");
        assertEquals(0, color(9500), "o .jfif na principal virou tela preta");
    }

    @Test
    void gifRepeteAteOFimDoTrecho() throws Exception {
        for (long at = 3050; at < 6000; at += 200) { // por cima: 0,1 s do GIF + o tempo no trecho
            long inGif = (at - 3000 + 100) % 600;
            if (Math.min(inGif % 200, 200 - inGif % 200) < 40) continue; // em cima da troca de cor
            assertEquals(inGif / 200, color(at), "GIF por cima em " + at + " ms");
        }
        for (long at = 10100; at < 12000; at += 200) assertEquals(((at - 10000) % 600) / 200, color(at), "GIF na principal em " + at + " ms");
    }

    @Test
    void aPreviaTemOsMesmosQuadrosDoGif() {
        FrameReader.Loop l = FrameReader.loop(dir.resolve("midia/cores.gif"), 1280, 64L << 20);
        assertNotNull(l);
        assertEquals(18, l.frames().size(), "0,6 s a 30 quadros");
        for (long t = 100; t < 5000; t += 200) {
            byte[] f = l.frames().get(l.indexAt(t));
            int mid = (l.height() / 2 * l.width() + l.width() / 2) * 4, k = (int) ((t % 600) / 200); // BGRA
            assertTrue((f[mid + 2 - k] & 0xff) > 90, "quadro do GIF em " + t + " ms");
            assertEquals(255, f[mid + 3] & 0xff);
        }
    }

    @Test
    void umaRegraSoParaImagem() {
        for (String e : new String[] {"png", "jpg", "jpeg", "jfif", "jpe", "webp", "bmp"}) {
            assertTrue(MediaPaths.isImage("a/B." + e.toUpperCase()), e);
            assertTrue(LinkedFolders.MEDIA_EXT.contains(e), e + " não aparece nas pastas");
        }
        assertFalse(MediaPaths.isImage("a.gif"));
        assertTrue(MediaPaths.anyLength("a.gif") && LinkedFolders.MEDIA_EXT.contains("gif"));
        assertEquals(5000, MediaPaths.startLength("a.gif", 670L));
        assertEquals(8000, MediaPaths.startLength("a.gif", 8000L));
        assertEquals(670, MediaPaths.startLength("a.mp4", 670L));
    }

    @Test
    void gifEsticaAlemDoTempoDele() {
        Project p = new Project();
        p.media.add(ExportLayersTest.media("m1", "a.gif", 600));
        p.media.add(ExportLayersTest.media("m2", "a.mp4", 600));
        ClipEdit.placeOnFreeTrack(p, ExportLayersTest.clip("g", "m1", 0, 0, 600), Project.TrackKind.VIDEO);
        ClipEdit.placeOnFreeTrack(p, ExportLayersTest.clip("v", "m2", 0, 0, 600), Project.TrackKind.VIDEO);
        ClipEdit.apply(p, new ClipEdit.Op(ClipEdit.Kind.TRIM_OUT, "g", 4000, null, -1));
        ClipEdit.apply(p, new ClipEdit.Op(ClipEdit.Kind.TRIM_OUT, "v", 4000, null, -1));
        assertEquals(4600, p.clip("g").sourceOutMs);
        assertEquals(600, p.clip("v").sourceOutMs);
    }
}
