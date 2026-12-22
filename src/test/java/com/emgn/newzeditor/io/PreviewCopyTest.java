package com.emgn.newzeditor.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** A cópia leve da prévia: nítida, rápida de procurar, e a do jeito antigo toca até a nova ficar pronta. */
class PreviewCopyTest {
    @TempDir Path tmp;

    @Test void copiaAntigaTocaAteANovaFicarProntaEDepoisSome() throws Exception {
        Path video = tmp.resolve("clipe.mp4");
        Files.copy(Path.of(System.getProperty("newz.root"), "exemplos/corte-simples/midia/clipe-teste.mp4"), video);
        Path cache = Files.createDirectories(tmp.resolve(".newz-cache/previa"));
        Path old = Files.copy(video, cache.resolve(MediaCache.key(video) + "-p3.mp4"));
        CountDownLatch done = new CountDownLatch(1);
        PreviewCopies copies = new PreviewCopies(Runnable::run, new PreviewCopies.Listener() {
            @Override public void started(Path original) { }
            @Override public void finished(Path original, boolean ok) { if (ok) done.countDown(); }
        });
        copies.setProjectDir(tmp);
        assertEquals(old, copies.playable(video), "enquanto isso, a antiga");
        assertFalse(copies.hasCopy(video), "mas a nova ainda precisa ser feita");
        copies.request(video);
        assertTrue(done.await(40, TimeUnit.SECONDS), "a cópia nova ficou pronta");
        Path now = copies.playable(video);
        assertTrue(now.getFileName().toString().endsWith(PreviewCopies.COPY_TAG + ".mp4") && copies.hasCopy(video));
        for (int i = 0; i < 80 && Files.exists(old); i++) Thread.sleep(100);
        assertFalse(Files.exists(old), "a antiga foi apagada (libera o espaço)");
        assertTrue(Files.exists(video), "o original não é tocado");
        copies.close();
    }

    @Test void quadroChaveAMeioSegundoEComBitsDeSobra() {
        for (boolean gpu : new boolean[]{true, false}) {
            String cmd = String.join(" ", PreviewCopies.command(Path.of("a.mp4"), Path.of("b.mp4"), gpu));
            assertTrue(cmd.contains("-g 15") && cmd.contains("fps=30"), cmd);
        }
    }
}
