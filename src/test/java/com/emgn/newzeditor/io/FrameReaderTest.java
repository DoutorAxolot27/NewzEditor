package com.emgn.newzeditor.io;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Os quadros da prévia: iguais pela conexão interna e pelo cano (a reserva), e com folga para os 30 por segundo. */
class FrameReaderTest {
    @TempDir static Path tmp;

    @AfterEach void back() { FrameReader.pipeOnlyForTest(false); }

    private static Path video() throws Exception {
        Path f = tmp.resolve("v.mp4");
        if (java.nio.file.Files.exists(f)) return f;
        Process p = new ProcessBuilder(Exporter.ffmpeg(), "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=s=1280x720:r=30:d=4",
                "-c:v", "libx264", "-preset", "ultrafast", "-g", "1", "-pix_fmt", "yuv420p", f.toString()).inheritIO().start();
        assertEquals(0, p.waitFor());
        return f;
    }

    /** {impressão de cada quadro, ms por quadro depois do primeiro} */
    private static double read(Path f, List<Integer> prints) throws Exception {
        try (FrameReader r = new FrameReader(f, 500, 1, false, 1280)) {
            long first = 0, t0 = System.nanoTime();
            int n = 0;
            for (long want = 500; !r.finished() && System.nanoTime() - t0 < 30_000_000_000L; ) {
                FrameReader.Frame q = r.frameAt(want);
                if (q == null || q.srcMs() < want - 20) { Thread.sleep(1); continue; }
                assertEquals(1280 * 720 * 4, q.bgra().length);
                prints.add(Arrays.hashCode(q.bgra()));
                if (first == 0) first = System.nanoTime();
                n++;
                want = 500 + Math.round(n * 1000 / 30.0);
            }
            return (System.nanoTime() - first) / 1e6 / Math.max(1, n - 1);
        }
    }

    @Test
    void conexaoInternaDaOsMesmosQuadrosDoCanoComFolga() throws Exception {
        Path f = video();
        List<Integer> socket = new ArrayList<>(), pipe = new ArrayList<>();
        double fast = read(f, socket);
        FrameReader.pipeOnlyForTest(true);
        double slow = read(f, pipe);
        System.out.printf("ms por quadro: conexão interna %.1f, cano %.1f%n", fast, slow);
        assertEquals(105, socket.size());
        assertEquals(pipe, socket);
        assertTrue(fast < 20, "cada quadro precisa chegar bem antes dos 33 ms: " + fast);
    }

    @Test
    void arquivoQueNaoExisteAcabaSemTravar() throws Exception {
        try (FrameReader r = new FrameReader(tmp.resolve("nao-existe.mp4"), 0, 1, false, 640)) {
            long t0 = System.nanoTime();
            while (!r.finished() && System.nanoTime() - t0 < 6_000_000_000L) Thread.sleep(20);
            assertTrue(r.finished());
        }
    }

    @Test
    void fecharNoMeioNaoDeixaFfmpegAberto() throws Exception {
        Path f = video();
        for (int i = 0; i < 6; i++) {
            FrameReader r = new FrameReader(f, 0, 1, false, 640);
            Thread.sleep(i * 40L);
            r.close();
        }
        Thread.sleep(800);
        long mine = ProcessHandle.current().children().filter(h -> h.info().command().orElse("").contains("ffmpeg")).count();
        assertEquals(0, mine);
    }
}
