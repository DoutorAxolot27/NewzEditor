package com.emgn.newzeditor.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** A conta da régua de velocidade: de 0,25× a 100×, fácil de acertar perto de 1×. */
class SpeedScaleTest {
    @Test
    void reguaVaiEVolta() {
        for (double p : SpeedPanel.PRESETS) assertEquals(p, SpeedPanel.fromSlider(SpeedPanel.toSlider(p)), 1e-9, "botão " + p);
        assertEquals(-2, SpeedPanel.toSlider(0.25), 1e-9);
        assertEquals(0, SpeedPanel.toSlider(1), 1e-9);
        assertEquals(1, SpeedPanel.toSlider(2), 1e-9, "até 4× a régua continua a de antes");
        assertEquals(2, SpeedPanel.toSlider(4), 1e-9);
        assertEquals(4, SpeedPanel.toSlider(100), 1e-9);
        double last = 0;
        for (double v = -2; v <= 4.0001; v += 0.002) {
            double s = SpeedPanel.fromSlider(v);
            assertTrue(s >= last, "a régua nunca anda para trás: " + v + " deu " + s + " depois de " + last);
            assertTrue(s >= 0.25 && s <= 100, "" + s);
            last = s;
        }
        assertEquals(100, last);
        for (double s : new double[]{0.7, 1.05, 1.1, 1.95, 3.85, 5.5, 8, 17, 28, 35, 65, 95}) assertEquals(s, SpeedPanel.fromSlider(SpeedPanel.toSlider(s)), 1e-9, "dá para parar em " + s);
    }
}
