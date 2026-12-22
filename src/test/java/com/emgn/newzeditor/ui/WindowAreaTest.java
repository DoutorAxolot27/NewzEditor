package com.emgn.newzeditor.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import javafx.geometry.Rectangle2D;
import org.junit.jupiter.api.Test;

/** Janela maximizada: nunca do tamanho exato da tela (o Windows trataria como tela cheia). */
class WindowAreaTest {
    private static final Rectangle2D SCREEN = new Rectangle2D(0, 0, 2560, 1080);

    @Test void barraQueSeEscondeDeixaDoisPixelsEmbaixo() {
        assertEquals(new Rectangle2D(0, 0, 2560, 1078), WindowChrome.workArea(SCREEN, SCREEN, 1));
        assertEquals(1079, WindowChrome.workArea(SCREEN, SCREEN, 2).getHeight(), "com a tela em 200%, 2 pixels = 1 unidade");
    }

    @Test void segundaTela() {
        Rectangle2D second = new Rectangle2D(2560, 0, 1680, 1050);
        assertEquals(new Rectangle2D(2560, 0, 1680, 1048), WindowChrome.workArea(second, second, 1));
    }

    @Test void barraSempreAVistaUsaAAreaLivreInteira() {
        Rectangle2D free = new Rectangle2D(0, 0, 2560, 1032);
        assertEquals(free, WindowChrome.workArea(SCREEN, free, 1));
    }
}
