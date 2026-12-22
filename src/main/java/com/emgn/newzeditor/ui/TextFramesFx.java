package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.model.Project;
import javafx.application.Platform;
import javafx.scene.SnapshotParameters;
import javafx.scene.canvas.Canvas;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Quadros do texto animado para o MP4, desenhados por {@link TextRenderer} (a mesma conta da prévia).
 * Só os quadros das animações são desenhados um a um; o meio, que fica parado, é uma imagem só com a duração dele.
 */
public final class TextFramesFx implements Exporter.TextFrames {

    /** Quadros desenhados de uma vez na thread da tela (o resto do tempo ela fica livre). */
    private static final int BATCH = 6;
    private int lastFrameCount;

    /** Quantos PNG o último texto gerou (para os testes). */
    int lastFrameCount() { return lastFrameCount; }

    /** Liga o JavaFX quando a exportação vem do terminal (sem janela). */
    static void ensureFx() {
        try {
            Platform.startup(() -> { });
            Platform.setImplicitExit(false);
        } catch (IllegalStateException alreadyRunning) {
            // já está ligado (exportando pela janela)
        }
    }

    /** Um quadro: o instante (ms no trecho) e quanto tempo ele fica na tela. */
    record Frame(long atMs, double seconds) {}

    /** Quais quadros desenhar: cada quadro das animações e um só para o meio parado. */
    static List<Frame> plan(Project.Clip c, double fps) {
        long dur = c.durationMs();
        if (c.text != null && c.text.colorCycle != null) {
            // colorido: a cor muda o tempo todo, então todo quadro é desenhado (até 30 por segundo basta para a cor)
            double cf = Math.min(fps, 30);
            int m = Math.max(1, (int) Math.round(dur * cf / 1000.0));
            List<Frame> all = new ArrayList<>();
            for (int j = 0; j < m; j++) all.add(new Frame(Math.min(dur - 1, Math.round(j * 1000 / cf)), 1.0 / cf));
            return all;
        }
        int n = Math.max(1, (int) Math.round(dur * fps / 1000.0));
        double step = 1.0 / fps;
        // animação ou fade (aba Fade), o que for mais longo de cada lado
        long inMs = Math.max(c.animIn == null ? 0 : c.animIn.durationMs, c.fadeIn());
        long outMs = Math.max(c.animOut == null ? 0 : c.animOut.durationMs, c.fadeOut());
        int in = (int) Math.ceil(inMs * fps / 1000.0);
        int out = (int) Math.ceil(outMs * fps / 1000.0);
        if (in + out > n) { in = Math.min(in, n); out = Math.max(0, n - in); }
        List<Frame> frames = new ArrayList<>();
        for (int j = 0; j < in; j++) frames.add(new Frame(Math.round(j * 1000 / fps), step));
        int still = n - in - out;
        if (still > 0) frames.add(new Frame(Math.round(in * 1000 / fps), still * step));
        for (int j = n - out; j < n; j++) frames.add(new Frame(Math.min(dur - 1, Math.round(j * 1000 / fps)), step));
        return frames;
    }

    /**
     * O pedaço do quadro em que o texto aparece, somando todos os quadros da animação: {x, y, largura, altura}, em números
     * pares (o vídeo guarda a cor de 2 em 2 pontos). Desenhar e gravar só isto, em vez do quadro inteiro transparente,
     * deixa um texto colorido (30 desenhos por segundo) muitas vezes mais rápido de exportar.
     */
    static int[] area(Project.Clip clip, int width, int height, List<Frame> frames) {
        double x0 = width, y0 = height, x1 = 0, y1 = 0;
        for (Frame f : frames) {
            double[] b = TextRenderer.bounds(width, height, clip, f.atMs());
            if (b == null) continue;
            double m = 4 + b[3] * 0.25; // folga para o contorno, a perna das letras e a letra inclinada
            x0 = Math.min(x0, b[0] - m); y0 = Math.min(y0, b[1] - m);
            x1 = Math.max(x1, b[0] + b[2] + m); y1 = Math.max(y1, b[1] + b[3] + m);
        }
        int l = Math.max(0, (int) Math.floor(x0 / 2) * 2), t = Math.max(0, (int) Math.floor(y0 / 2) * 2);
        int r = Math.min(width, (int) Math.ceil(x1 / 2) * 2), bt = Math.min(height, (int) Math.ceil(y1 / 2) * 2);
        return r - l < 2 || bt - t < 2 ? new int[] {0, 0, 2, 2} : new int[] {l, t, r - l, bt - t}; // não aparece: um ponto vazio
    }

    @Override
    public Exporter.Drawn render(Project.Clip clip, int width, int height, double fps, Path dir) throws IOException {
        ensureFx();
        Files.createDirectories(dir);
        List<Frame> frames = plan(clip, fps);
        int[] area = area(clip, width, height, frames);
        StringBuilder list = new StringBuilder("ffconcat version 1.0\n");
        String lastName = null;
        for (int start = 0; start < frames.size(); start += BATCH) {
            List<Frame> batch = frames.subList(start, Math.min(frames.size(), start + BATCH));
            List<int[]> pixels = drawOnFx(clip, width, height, area, batch);
            for (int k = 0; k < batch.size(); k++) {
                String name = String.format(Locale.ROOT, "q%05d.png", start + k);
                BufferedImage img = new BufferedImage(area[2], area[3], BufferedImage.TYPE_INT_ARGB);
                img.setRGB(0, 0, area[2], area[3], pixels.get(k), 0, area[2]);
                ImageIO.write(img, "png", dir.resolve(name).toFile());
                list.append("file '").append(name).append("'\n")
                    .append(String.format(Locale.ROOT, "duration %.6f%n", batch.get(k).seconds()));
                lastName = name;
            }
        }
        // o ffmpeg ignora a duração do último item da lista: repete o último quadro
        if (lastName != null) list.append("file '").append(lastName).append("'\n");
        lastFrameCount = frames.size();
        Path file = dir.resolve("quadros.ffconcat");
        Files.writeString(file, list.toString(), StandardCharsets.UTF_8);
        return new Exporter.Drawn(file, area[0], area[1]);
    }

    /** Desenha os quadros na thread da tela e devolve os pixels (ARGB) do pedaço pedido. */
    private static List<int[]> drawOnFx(Project.Clip clip, int w, int h, int[] area, List<Frame> batch) throws IOException {
        AtomicReference<List<int[]>> result = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                int aw = area[2], ah = area[3];
                Canvas canvas = new Canvas(aw, ah);
                javafx.scene.canvas.GraphicsContext g = canvas.getGraphicsContext2D();
                SnapshotParameters sp = new SnapshotParameters();
                sp.setFill(Color.TRANSPARENT);
                WritableImage img = new WritableImage(aw, ah);
                List<int[]> out = new ArrayList<>();
                for (Frame f : batch) {
                    g.clearRect(0, 0, aw, ah);
                    g.save();
                    g.translate(-area[0], -area[1]);
                    TextRenderer.draw(g, w, h, clip, f.atMs());
                    g.restore();
                    canvas.snapshot(sp, img);
                    int[] px = new int[aw * ah];
                    img.getPixelReader().getPixels(0, 0, aw, ah, PixelFormat.getIntArgbInstance(), px, 0, aw);
                    out.add(px);
                }
                result.set(out);
            } catch (Throwable t) {
                error.set(t);
            } finally {
                done.countDown();
            }
        });
        try {
            if (!done.await(60, TimeUnit.SECONDS)) throw new IOException("o desenho do texto demorou demais");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("exportação interrompida");
        }
        if (error.get() != null) throw new IOException("não consegui desenhar o texto: " + error.get().getMessage(), error.get());
        return result.get();
    }
}
