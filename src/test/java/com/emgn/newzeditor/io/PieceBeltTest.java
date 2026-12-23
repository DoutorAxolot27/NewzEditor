package com.emgn.newzeditor.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

/** A esteira que leva os pedaços da exportação pela memória: na ordem, sem passar do limite e sem travar. */
@Timeout(30)
class PieceBeltTest {
    static byte[] data(int k, int size) {
        byte[] b = new byte[size];
        new Random(k).nextBytes(b);
        return b;
    }

    @Test
    void naOrdemESemPassarDaMemoria() throws Exception {
        int n = 7, limit = 3 << 20;
        PieceBelt belt = new PieceBelt(n, limit);
        ByteArrayOutputStream want = new ByteArrayOutputStream(), got = new ByteArrayOutputStream();
        ExecutorService pool = Executors.newFixedThreadPool(3);
        for (int i = 0; i < n; i++) {
            final int k = i;
            byte[] d = data(k, (k % 3 + 1) * 2_300_001); // cada um maior que o que cabe com os outros
            want.write(d);
            pool.submit(() -> {
                if (k == 0) Thread.sleep(300); // o da vez é o mais lento: os adiantados enchem a memória e esperam
                belt.fill(k, new ByteArrayInputStream(d));
                belt.finish(k);
                return null;
            });
        }
        belt.writeTo(got);
        pool.shutdownNow();
        assertArrayEquals(want.toByteArray(), got.toByteArray());
        assertTrue(belt.most() <= limit + 9 * 256 * 1024, "memória usada: " + belt.most());
    }

    @Test
    void recomecarSoAntesDeIrParaOVideo() throws Exception {
        PieceBelt belt = new PieceBelt(2, 1 << 20);
        belt.fill(1, new ByteArrayInputStream(data(1, 1000)));
        assertTrue(belt.restart(1), "ninguém leu ainda");
        belt.fill(1, new ByteArrayInputStream(data(2, 2000)));
        belt.finish(1);
        belt.fill(0, new ByteArrayInputStream(data(0, 500)));
        belt.finish(0);
        ByteArrayOutputStream got = new ByteArrayOutputStream();
        belt.writeTo(got);
        assertEquals(2500, got.size(), "o que foi feito antes de recomeçar não entra");
        assertFalse(belt.restart(0), "já foi para o vídeo");
    }

    @Test
    void falhaSoltaTodoMundo() throws Exception {
        PieceBelt belt = new PieceBelt(3, 1 << 20);
        IOException[] seen = new IOException[2];
        Thread writer = new Thread(() -> { try { belt.fill(2, new ByteArrayInputStream(data(2, 5 << 20))); } catch (IOException e) { seen[0] = e; } });
        Thread reader = new Thread(() -> { try { belt.writeTo(new ByteArrayOutputStream()); } catch (IOException e) { seen[1] = e; } });
        writer.start(); reader.start();
        long end = System.currentTimeMillis() + 5000;
        while (!(belt.waiting(2) && belt.starved()) && System.currentTimeMillis() < end) Thread.sleep(5);
        assertTrue(belt.waiting(2) && belt.starved(), "os dois esperando");
        Exporter.ExportException why = new Exporter.ExportException("defeito no pedaço 1");
        belt.fail(why);
        writer.join(5000); reader.join(5000);
        assertSame(why, seen[0]);
        assertSame(why, seen[1]);
    }
}
