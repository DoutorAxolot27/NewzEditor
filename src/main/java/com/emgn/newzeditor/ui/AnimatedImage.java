package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.io.FrameReader;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;

import java.nio.file.Path;

/**
 * Imagem que o JavaFX não mostra do jeito certo nas faixas extras: o GIF (que anda e repete no relógio da prévia, como
 * no MP4) e o WebP (que ele não abre). O ffmpeg lê os quadros uma vez, em segundo plano, e eles ficam na memória.
 */
final class AnimatedImage {
    /** Memória máxima dos quadros de um GIF (passando disso, ele é lido menor). */
    private static final long MAX_BYTES = 64L << 20;
    private static final int MAX_WIDTH = 1280;

    private volatile FrameReader.Loop loop;
    private volatile boolean failed;
    private WritableImage image;
    private int shown = -1;

    /** @param onReady chamado na thread da tela quando os quadros chegam */
    AnimatedImage(Path file, Runnable onReady) {
        Thread t = new Thread(() -> {
            FrameReader.Loop l = FrameReader.loop(file, MAX_WIDTH, MAX_BYTES);
            if (l == null) failed = true;
            loop = l;
            javafx.application.Platform.runLater(onReady);
        }, "newz-gif");
        t.setDaemon(true);
        t.start();
    }

    boolean failed() { return failed; }

    /** A imagem no instante {@code srcMs} do arquivo (repetindo do começo), ou null enquanto os quadros não chegam. */
    Image at(long srcMs) {
        FrameReader.Loop l = loop;
        if (l == null) return null;
        int k = l.indexAt(srcMs);
        if (image == null) image = new WritableImage(l.width(), l.height());
        if (k != shown) {
            image.getPixelWriter().setPixels(0, 0, l.width(), l.height(), PixelFormat.getByteBgraInstance(), l.frames().get(k), 0, l.width() * 4);
            shown = k;
        }
        return image;
    }

    int shownForTest() { return shown; }
}
