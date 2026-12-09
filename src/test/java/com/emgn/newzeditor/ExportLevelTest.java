package com.emgn.newzeditor;

import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** "Nivelar o som": o MP4 sai perto de -16 LUFS e sem passar de -1,5 dBTP; o vídeo não muda de tamanho. */
class ExportLevelTest {
    @TempDir Path tmp;

    @Test
    void somNiveladoNoAlvo() throws Exception {
        Path dir = ProjectCoreTest.copyExample(tmp);
        Project p = ProjectFile.read(dir.resolve("projeto.newz.json"), MediaProbe.ffprobe()).project();
        Path plain = tmp.resolve("normal.mp4"), level = tmp.resolve("nivelado.mp4");
        new Exporter(p, dir, Exporter.Settings.auto().withEncoder("cpu")).export(plain, MediaProbe.ffprobe(), x -> { });
        new Exporter(p, dir, Exporter.Settings.auto().withEncoder("cpu")).withLevelSound(true).export(level, MediaProbe.ffprobe(), x -> { });
        Exporter.Loudness before = Exporter.loudnessOf(plain), after = Exporter.loudnessOf(level);
        System.out.printf("antes: %.1f LUFS, pico %.1f; depois: %.1f LUFS, pico %.1f%n", before.inputI(), before.inputTp(), after.inputI(), after.inputTp());
        assertEquals(Exporter.LEVEL_LUFS, after.inputI(), 1.5, "volume integrado perto do alvo");
        assertTrue(after.inputTp() <= Exporter.LEVEL_TP + 0.6, "pico controlado: " + after.inputTp());
        long a = MediaProbe.ffprobe().durationMs(plain).orElseThrow(), b = MediaProbe.ffprobe().durationMs(level).orElseThrow();
        assertEquals(a, b, 60, "a duração não muda");
    }
}
