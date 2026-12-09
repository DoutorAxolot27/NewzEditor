package com.emgn.newzeditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.emgn.newzeditor.io.PerfProfile;
import org.junit.jupiter.api.Test;

/** O perfil de desempenho escolhido pelo computador e o que cada um muda. */
class PerfProfileTest {

    @Test
    void escolhePeloComputador() throws Exception {
        var detect = PerfProfile.class.getDeclaredMethod("detect", int.class, double.class);
        detect.setAccessible(true);
        assertEquals(PerfProfile.LEVE, detect.invoke(null, 4, 16.0));   // 4 núcleos
        assertEquals(PerfProfile.LEVE, detect.invoke(null, 8, 4.0));    // pouca memória
        assertEquals(PerfProfile.NORMAL, detect.invoke(null, 6, 8.0));
        assertEquals(PerfProfile.MAXIMO, detect.invoke(null, 12, 16.0));
    }

    @Test
    void leveFazMenosQueMaximo() {
        PerfProfile l = PerfProfile.LEVE, m = PerfProfile.MAXIMO;
        assertTrue(l.previewHeight() < m.previewHeight());
        assertTrue(l.previewWorkers() <= m.previewWorkers());
        assertTrue(l.thumbWorkers() < m.thumbWorkers());
        assertTrue(l.timelineFps() < m.timelineFps());
        for (PerfProfile p : PerfProfile.values()) assertTrue(p.backgroundThreads() >= 1);
    }
}
