package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.model.Project;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.StackPane;
import javafx.scene.media.MediaView;

/**
 * Faixas de texto na prévia: um Canvas do tamanho da imagem do vídeo principal, por cima das camadas de vídeo
 * e abaixo da legenda. A cada quadro da prévia, {@link #update} desenha os textos ativos naquele instante.
 */
final class TextLayer {
    final Canvas canvas = new Canvas();
    private final StackPane host;
    private final MediaView main;
    private Project project;
    private long lastMs = -1;
    /** Quantos textos estavam na tela no último desenho (para o autoteste). */
    private int lastDrawn;
    /** Quantas vezes desenhou (para o autoteste). */
    private long draws;

    TextLayer(StackPane host, MediaView main) {
        this.host = host;
        this.main = main;
        canvas.setMouseTransparent(true);
        canvas.getProperties().put("textos", true);
        Runnable resize = this::resize;
        main.layoutBoundsProperty().addListener((o, a, b) -> resize.run());
        host.widthProperty().addListener((o, a, b) -> resize.run());
        host.heightProperty().addListener((o, a, b) -> resize.run());
    }

    void setProject(Project p) {
        project = p;
        redraw();
    }

    /** O tamanho do quadro: o da imagem do vídeo principal na tela (ou 16:9 dentro da prévia, sem vídeo). */
    private void resize() {
        double w = main.isVisible() ? main.getLayoutBounds().getWidth() : 0;
        double h = main.isVisible() ? main.getLayoutBounds().getHeight() : 0;
        if (w < 2 || h < 2) {
            double hw = host.getWidth(), hh = host.getHeight();
            w = Math.min(hw, hh * 16 / 9.0);
            h = w * 9 / 16.0;
        }
        if (Math.abs(canvas.getWidth() - w) > 0.5 || Math.abs(canvas.getHeight() - h) > 0.5) {
            canvas.setWidth(Math.max(1, w));
            canvas.setHeight(Math.max(1, h));
            redraw();
        }
    }

    void redraw() {
        long ms = lastMs;
        lastMs = -2;
        update(Math.max(0, ms));
    }

    /** Desenha os textos do instante ms da timeline. */
    void update(long ms) {
        if (ms == lastMs) return;
        lastMs = ms;
        GraphicsContext g = canvas.getGraphicsContext2D();
        double w = canvas.getWidth(), h = canvas.getHeight();
        g.clearRect(0, 0, w, h);
        int n = 0;
        if (project != null) {
            for (Project.Track t : project.extraTracks()) {
                if (t.hidden || project.isBelowMain(t)) continue; // faixas livres: só os trechos de texto
                for (Project.Clip c : t.clips) {
                    if (c.timelineStartMs == null || !c.isText()) continue;
                    long s = c.timelineStartMs;
                    if (ms < s || ms >= s + c.durationMs()) continue;
                    TextRenderer.draw(g, w, h, c, ms - s);
                    n++;
                }
            }
        }
        lastDrawn = n;
        draws++;
    }

    int lastDrawn() { return lastDrawn; }
    long draws() { return draws; }
}
