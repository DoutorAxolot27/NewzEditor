package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** ffmpeg que gira sem gravar nada (visto num bloco da exportação): o vigia encerra e tenta de novo, sem travar para sempre. */
class ExportStallTest {
    @TempDir Path tmp;

    @Test
    void ffmpegParadoEEncerradoETentaDeNovo() {
        long old = Exporter.stallMs;
        Exporter.stallMs = 1500;
        try {
            Exporter ex = new Exporter(new Project(), tmp, Exporter.Settings.auto());
            // select=0 joga fora todos os quadros de uma entrada sem fim: o tempo do vídeo nunca anda
            List<String> cmd = List.of(Exporter.ffmpeg(), "-hide_banner", "-nostdin", "-loglevel", "error", "-progress", "pipe:1", "-nostats",
                    "-f", "lavfi", "-i", "nullsrc=s=64x64", "-vf", "select=0", "-f", "null", "-");
            long t0 = System.nanoTime();
            Exporter.ExportException e = assertThrows(Exporter.ExportException.class,
                    () -> ex.runRetrying(ex, () -> cmd, tmp, 10_000, p -> { }));
            long ms = (System.nanoTime() - t0) / 1_000_000;
            assertTrue(e.getMessage().contains("sem avançar"), e.getMessage());
            assertTrue(ex.retries >= 1, "tentou de novo");
            assertTrue(ms < 60_000, "demorou " + ms + " ms");
        } finally {
            Exporter.stallMs = old;
        }
    }
}
