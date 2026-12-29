package com.emgn.newzeditor.ui;

import javafx.scene.control.SplitPane;

/**
 * Painéis com divisória que ficam do tamanho que você deixou. Quando a janela muda de tamanho, o SplitPane do JavaFX reparte a
 * diferença do jeito dele e joga fora a posição pedida naquela hora; aqui ela é posta de novo logo depois, antes de desenhar.
 */
final class SteadySplit extends SplitPane {
    /** Põe as divisórias no lugar certo para o tamanho de agora. */
    private Runnable place = () -> {};
    private double lastW = -1, lastH = -1;

    void setPlace(Runnable r) { place = r; }

    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        if (getWidth() == lastW && getHeight() == lastH) return;
        lastW = getWidth();
        lastH = getHeight();
        place.run();
        super.layoutChildren(); // só os painéis; o que está dentro deles é arrumado depois, uma vez só
    }
}
