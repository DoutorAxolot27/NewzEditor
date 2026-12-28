package com.emgn.newzeditor.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.jupiter.api.Assertions.*;

class RecoveryTest {
    @TempDir Path tmp;

    @Test
    void guardaOfereceESomeDepoisDeSalvar() throws Exception {
        Path p = tmp.resolve("projeto.newz.json");
        Files.writeString(p, "salvo");
        Files.setLastModifiedTime(p, FileTime.fromMillis(System.currentTimeMillis() - 60_000));
        assertNull(Recovery.pending(p));
        Recovery.write(p, "não salvo", Recovery.generation());
        assertNotNull(Recovery.pending(p));
        assertEquals("não salvo", Recovery.read(p));
        assertEquals("salvo", Files.readString(p), "o projeto não é tocado");
        long old = Recovery.generation();
        Recovery.clear(p);
        assertNull(Recovery.pending(p));
        Recovery.write(p, "atrasado", old); // estava na fila quando o usuário salvou
        assertNull(Recovery.pending(p), "gravação atrasada não volta depois de salvar");
    }

    /** 27/12/2026: com o disco cheio a gravação demorou 15 s e a janela, que só queria ler um número, esperou por ela. */
    @Test
    void aJanelaNaoEsperaAGravacao() throws Exception {
        Path p = tmp.resolve("projeto.newz.json");
        Files.writeString(p, "salvo");
        Files.setLastModifiedTime(p, FileTime.fromMillis(System.currentTimeMillis() - 60_000));
        java.util.concurrent.CountDownLatch writing = new java.util.concurrent.CountDownLatch(1), go = new java.util.concurrent.CountDownLatch(1);
        Recovery.slowDiskForTest = () -> { writing.countDown(); try { go.await(); } catch (InterruptedException e) { } };
        try {
            long asOf = Recovery.generation();
            Thread t = new Thread(() -> { try { Recovery.write(p, "não salvo", asOf); } catch (java.io.IOException e) { } });
            t.start();
            writing.await();
            long t0 = System.nanoTime();
            Recovery.generation();
            Recovery.clear(p); // salvou enquanto o disco lento ainda gravava
            long ms = (System.nanoTime() - t0) / 1_000_000;
            assertTrue(ms < 200, "a janela esperou " + ms + " ms");
            go.countDown();
            t.join();
            assertNull(Recovery.pending(p), "a gravação que estava no meio não volta depois de salvar");
            try (var s = Files.list(tmp.resolve(".newz-cache"))) { assertEquals(0, s.count(), "sem .tmp esquecido"); }
        } finally {
            Recovery.slowDiskForTest = null;
            go.countDown();
        }
    }

    @Test
    void projetoMexidoDepoisNaoOfereceOAntigo() throws Exception {
        Path p = tmp.resolve("projeto.newz.json");
        Files.writeString(p, "x");
        Recovery.write(p, "antigo", Recovery.generation());
        Files.setLastModifiedTime(p, FileTime.fromMillis(System.currentTimeMillis() + 5_000)); // o Claude editou depois
        assertNull(Recovery.pending(p));
    }
}
