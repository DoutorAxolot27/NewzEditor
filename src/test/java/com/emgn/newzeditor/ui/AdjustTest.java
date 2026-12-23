package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.Idioma;
import org.junit.jupiter.api.Test;

import java.util.function.DoubleFunction;

import static org.junit.jupiter.api.Assertions.*;

/** O aviso de valores diferentes (≠) nas réguas. */
class AdjustTest {
    private static final DoubleFunction<String> INT = v -> String.valueOf(Math.round(v));

    @Test
    void mostraOsDoisValoresOuDeQuantoAQuanto() {
        assertEquals(Idioma.t("≠ {0} e {1}", "15", "20"), Adjust.different(new double[]{20, 15}, INT));
        assertEquals(Idioma.t("≠ {0} e {1}", "15", "20"), Adjust.different(new double[]{15, 20, 15, 20}, INT), "repetidos contam uma vez");
        assertEquals(Idioma.t("≠ {0} a {1}", "-40", "40"), Adjust.different(new double[]{0, 40, -40}, INT));
    }

    @Test
    void igualNaTelaNaoEhDiferente() {
        assertNull(Adjust.different(new double[]{15}, INT));
        assertNull(Adjust.different(new double[]{15, 15, 15}, INT));
        assertNull(Adjust.different(new double[]{15.1, 15.2}, INT), "a pessoa leria 15 e 15");
        assertNull(Adjust.different(new double[]{}, INT));
    }
}
