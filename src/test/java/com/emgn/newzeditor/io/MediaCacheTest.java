package com.emgn.newzeditor.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Miniaturas e forma de onda da timeline (geradas pelo ffmpeg, guardadas em .newz-cache). */
class MediaCacheTest {
    static final Path CLIP = Path.of("exemplos/corte-simples/midia/clipe-teste.mp4");

    @Test
    void picosACada10ms() {
        // 4000 amostras/s → 40 por bloco de 10 ms; bloco 0 silêncio, bloco 1 pico 16384 (metade)
        byte[] pcm = new byte[80 * 2];
        short v = 16384;
        pcm[2 * 50] = (byte) (v & 0xff);
        pcm[2 * 50 + 1] = (byte) (v >> 8);
        byte[] w = MediaCache.peaks(pcm);
        assertEquals(2, w.length);
        assertEquals(0, w[0] & 0xff);
        assertEquals(128, w[1] & 0xff);
    }

    @Test
    void geraOndaEMiniaturasDoClipeEGuarda(@TempDir Path tmp) throws Exception {
        assertTrue(Files.isRegularFile(CLIP), "clipe de teste");
        long sizeBefore = Files.size(CLIP);
        AtomicInteger ready = new AtomicInteger();
        MediaCache cache = new MediaCache(ready::incrementAndGet);
        assertNull(cache.wave(tmp, CLIP), "a 1ª vez só pede para gerar");
        assertNull(cache.thumbs(tmp, CLIP, 12000));
        assertTrue(cache.awaitIdle(60_000));
        byte[] wave = cache.wave(tmp, CLIP);
        assertNotNull(wave);
        assertTrue(Math.abs(wave.length - 1200) <= 3, "12 s = ~1200 blocos de 10 ms: " + wave.length);
        int max = 0;
        for (byte b : wave) max = Math.max(max, b & 0xff);
        assertTrue(max > 20, "o clipe tem som: pico " + max);
        MediaCache.Thumbs th = cache.thumbs(tmp, CLIP, 12000);
        assertNotNull(th);
        assertEquals(500, th.intervalMs());
        assertTrue(th.frames().size() >= 22 && th.frames().size() <= 25, "uma a cada 0,5 s: " + th.frames().size());
        assertTrue(ready.get() >= 2);
        cache.close();

        // outra vez: lê do disco sem rodar o ffmpeg (fica pronto na hora)
        MediaCache again = new MediaCache(() -> {});
        again.wave(tmp, CLIP);
        assertTrue(again.awaitIdle(5_000));
        assertArrayEquals(wave, again.wave(tmp, CLIP));
        again.close();
        assertEquals(sizeBefore, Files.size(CLIP), "a mídia não muda");
    }

    /** Vídeo de 80 min: o ffmpeg emenda o clipe de 12 s sem recodificar, na hora. */
    private static Path long80(Path tmp) throws Exception {
        Path v = tmp.resolve("oitenta.mp4");
        Process p = new ProcessBuilder(AppFolder.ffmpeg(), "-v", "error", "-nostdin", "-y", "-stream_loop", "399", "-i", CLIP.toString(), "-c", "copy", v.toString())
                .redirectErrorStream(true).start();
        String said = new String(p.getInputStream().readAllBytes());
        assertEquals(0, p.waitFor(), said);
        return v;
    }

    @Test
    void videoDe80MinTemOndaEMiniaturas(@TempDir Path tmp) throws Exception {
        Path v = long80(tmp);
        MediaCache cache = new MediaCache(() -> { });
        long dur = 400 * 12_000;
        cache.wave(tmp, v);
        cache.thumbs(tmp, v, dur);
        assertTrue(cache.awaitIdle(120_000));
        byte[] w = cache.wave(tmp, v);
        assertNotNull(w);
        assertTrue(Math.abs(w.length - 480_000) < 3000, "80 min de onda: " + w.length);
        int end = 0;
        for (int i = w.length - 1200; i < w.length; i++) end = Math.max(end, w[i] & 0xff);
        assertTrue(end > 20, "até o fim: " + end);
        assertTrue(cache.thumbs(tmp, v, dur).frames().size() >= 470, "uma a cada 10 s: " + cache.thumbs(tmp, v, dur).frames().size());
        cache.close();
    }

    /** Antes, a primeira falha valia para sempre: a onda e as miniaturas só voltavam fechando o editor. */
    @Test
    void discoCheioMostraAOndaETentaDeNovo(@TempDir Path tmp) throws Exception {
        java.util.concurrent.atomic.AtomicLong free = new java.util.concurrent.atomic.AtomicLong(10_000_000);
        AtomicInteger full = new AtomicInteger();
        DiskSpace.pretendForTest(p -> free.get());
        Path v = long80(tmp);
        try {
            MediaCache cache = new MediaCache(() -> { });
            cache.setOnFull(e -> full.incrementAndGet());
            cache.wave(tmp, v);
            cache.thumbs(tmp, v, 4_800_000);
            assertTrue(cache.awaitIdle(120_000));
            byte[] w = cache.wave(tmp, v);
            assertTrue(w != null && w.length > 470_000, "a onda aparece mesmo sem poder guardar");
            assertFalse(Files.exists(tmp.resolve("onda")), "e não ocupa o disco cheio");
            assertNull(cache.thumbs(tmp, v, 4_800_000), "miniaturas esperando");
            assertTrue(cache.preparing(v, true));
            assertEquals(1, full.get(), "avisou uma vez");
            free.set(100L << 30); // liberou espaço
            cache.retryFull();
            assertNull(cache.thumbs(tmp, v, 4_800_000));
            assertTrue(cache.awaitIdle(120_000));
            assertTrue(cache.thumbs(tmp, v, 4_800_000).frames().size() >= 470);
            assertFalse(cache.preparing(v, true));
            cache.close();
        } finally { DiskSpace.pretendForTest(null); }
    }

    @Test
    void fecharOProjetoSoltaAMidia(@TempDir Path tmp) throws Exception {
        Path v = long80(tmp);
        MediaCache cache = new MediaCache(() -> { });
        cache.wave(tmp, v);
        cache.thumbs(tmp, v, 4_800_000);
        Thread.sleep(250); // no meio da leitura
        cache.release();
        Background.stopAll(5000);
        // o Windows não deixa apagar com o ffmpeg lendo; o antivírus ainda pode olhar um instante o arquivo que acabou de nascer
        long t0 = System.nanoTime(), ms;
        while (true) {
            try { Files.delete(v); break; } catch (java.nio.file.FileSystemException e) {
                ms = (System.nanoTime() - t0) / 1_000_000;
                assertTrue(ms < 2500, "preso por " + ms + " ms; ffmpeg abertos: " + Background.openForTest());
                Thread.sleep(20);
            }
        }
        assertTrue(cache.awaitIdle(10_000));
        cache.close();
    }

    @Test
    void intervaloDasMiniaturas() {
        assertEquals(500, MediaCache.intervalFor(12_000));
        assertEquals(3000, MediaCache.intervalFor(600_000));
        assertEquals(10_000, MediaCache.intervalFor(4 * 3_600_000L));
    }
}
