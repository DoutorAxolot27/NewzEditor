package com.emgn.newzeditor.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Forma de onda em decibéis: o som baixo continua visível perto de um pico alto. */
class WaveLevelTest {

    @Test
    void picoCheioESilencio() {
        assertEquals(1.0, TimelineView.waveLevel(255, 255), 1e-9);
        assertEquals(0.0, TimelineView.waveLevel(0, 255), 1e-9);
        assertEquals(0.0, TimelineView.waveLevel(1, 255), 1e-9); // −48 dB: chiado não aparece
    }

    @Test
    void somBaixoApareceBemMaisQueNaEscalaLinear() {
        // fala a −20 dB do pico (um décimo do volume): antes ocupava 10% da faixa, agora mais da metade
        double level = TimelineView.waveLevel(25, 255);
        assertTrue(level > 0.5, "nível " + level);
        assertTrue(TimelineView.waveLevel(100, 255) > level, "mais alto continua maior");
    }
}
