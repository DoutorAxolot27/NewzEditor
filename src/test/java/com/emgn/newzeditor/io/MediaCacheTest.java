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

    @Test
    void intervaloDasMiniaturas() {
        assertEquals(500, MediaCache.intervalFor(12_000));
        assertEquals(3000, MediaCache.intervalFor(600_000));
        assertEquals(10_000, MediaCache.intervalFor(4 * 3_600_000L));
    }
}
