package com.emgn.newzeditor.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/** O relógio da prévia não para com a placa de som travada, e a prévia de um arquivo solto anda e acaba (tudo em silêncio). */
class SoundClockTest {
    @TempDir Path tmp;

    private static boolean wait(BooleanSupplier ok, int maxMs) throws InterruptedException {
        long end = System.nanoTime() + maxMs * 1_000_000L;
        while (!ok.getAsBoolean()) { if (System.nanoTime() > end) return false; Thread.sleep(20); }
        return true;
    }

    private Path make(String name, String... args) throws Exception {
        Path f = tmp.resolve(name);
        List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y"));
        cmd.addAll(List.of(args));
        cmd.add(f.toString());
        assertEquals(0, new ProcessBuilder(cmd).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start().waitFor());
        return f;
    }

    @Test
    void placaTravadaNaoPrendeOPlay() throws Exception {
        AudioEngine a = new AudioEngine();
        try {
            a.freezeForTest(true);
            a.play(5000);
            assertTrue(wait(() -> a.positionMs() > 5300, 4000), "o play anda pelo relógio do computador: " + a.positionMs());
            long before = a.positionMs();
            assertTrue(before < 9000, "sem pular para a frente: " + before);
            a.pause();
            long paused = a.positionMs();
            Thread.sleep(150);
            assertEquals(paused, a.positionMs(), "pausado fica parado");
            a.freezeForTest(false); // a placa voltou: o próximo play é dela de novo
            a.play(1000);
            assertTrue(wait(() -> a.positionMs() > 1300, 4000));
            assertFalse(a.stuck());
        } finally { a.close(); }
    }

    @Test
    void previaDeUmSomAndaEAcaba() throws Exception {
        Path f = make("silencio.wav", "-f", "lavfi", "-i", "anullsrc=r=44100:cl=mono", "-t", "1.2");
        try (FileSound s = new FileSound(f, 500)) {
            assertEquals(500, s.positionMs(), "começa do ponto pedido");
            assertTrue(wait(s::ended, 6000) || s.noSoundTrack(), "acaba sozinho");
            if (!s.noSoundTrack()) assertEquals(1200, s.positionMs(), 60);
        }
    }

    @Test
    void arquivoSemSomAndaPeloRelogio() throws Exception {
        Path f = make("mudo.mp4", "-f", "lavfi", "-i", "color=c=red:s=64x64:r=10", "-t", "1", "-pix_fmt", "yuv420p");
        try (FileSound s = new FileSound(f, 0)) {
            assertTrue(wait(s::noSoundTrack, 6000));
            long a = s.positionMs();
            Thread.sleep(120);
            assertTrue(s.positionMs() >= a + 100, "o vídeo sem som também anda na prévia");
        }
    }
}
