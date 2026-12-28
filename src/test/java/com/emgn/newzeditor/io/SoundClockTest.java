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

    /** O som pronto ficava mapeado na memória e o Windows não deixava excluir o projeto: "Não consegui mandar para a Lixeira". */
    @Test
    void voltarAoInicioSoltaOSomDoProjeto() throws Exception {
        make("voz.wav", "-f", "lavfi", "-i", "sine=f=300:d=8:r=48000,volume=0.6,aformat=channel_layouts=stereo");
        java.nio.file.Files.writeString(tmp.resolve("projeto.newz.json"), "{\"format\":\"newzeditor-projeto\",\"formatVersion\":15,\"timeUnit\":\"ms\",\"title\":\"x\",\"createdBy\":\"editor\","
                + "\"media\":[{\"id\":\"m1\",\"path\":\"voz.wav\",\"durationMs\":8000}],\"tracks\":[{\"id\":\"v1\",\"kind\":\"video\",\"main\":true,\"clips\":[]},"
                + "{\"id\":\"a1\",\"kind\":\"any\",\"clips\":[{\"id\":\"s1\",\"mediaId\":\"m1\",\"timelineStartMs\":0,\"sourceInMs\":0,\"sourceOutMs\":8000}]}],\"captions\":[]}");
        List<com.emgn.newzeditor.model.Problem> bad = new ArrayList<>();
        com.emgn.newzeditor.model.Project p = ProjectFile.parse(java.nio.file.Files.readString(tmp.resolve("projeto.newz.json")), bad);
        assertNotNull(p, bad.toString());
        try (AudioEngine e = new AudioEngine()) {
            e.setProject(p, tmp, java.util.Set.of());
            assertTrue(wait(() -> e.pendingCount() == 0, 20_000));
            short[] one = e.render(1000, 1500);
            int max = 0;
            for (short s : one) max = Math.max(max, Math.abs(s));
            assertTrue(max > 1000, "tem som: " + max);
            Path pcm = tmp.resolve(".newz-cache/pcm");
            List<Path> files;
            try (var s = java.nio.file.Files.list(pcm)) { files = s.toList(); }
            assertEquals(1, files.size());
            assertTrue(java.nio.file.Files.size(files.get(0)) < 8 * 48000 * 4 * 0.6, "guardado menor: " + java.nio.file.Files.size(files.get(0)));
            e.release();
            java.nio.file.Files.delete(files.get(0));
            java.nio.file.Files.delete(pcm); // a pasta só sai se o arquivo saiu de verdade
            e.setProject(p, tmp, java.util.Set.of()); // abrir de novo refaz igual
            assertTrue(wait(() -> e.pendingCount() == 0, 20_000));
            assertArrayEquals(one, e.render(1000, 1500));
        }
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
