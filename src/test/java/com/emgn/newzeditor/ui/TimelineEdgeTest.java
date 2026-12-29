package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Contas da timeline: rolar com a agulha na beirada e a claquete batendo no corte. */
class TimelineEdgeTest {
    @Test
    void soRolaPertoDaBeirada() {
        double left = 168, right = 1000, e = TimelineView.EDGE_PX;
        assertEquals(0, TimelineView.edgeSpeed(500, left, right));
        assertEquals(0, TimelineView.edgeSpeed(right - e, left, right));
        assertEquals(0, TimelineView.edgeSpeed(left + e, left, right));
        assertEquals(TimelineView.EDGE_SPEED, TimelineView.edgeSpeed(right, left, right), 0.01);
        assertEquals(-TimelineView.EDGE_SPEED, TimelineView.edgeSpeed(left, left, right), 0.01);
        assertTrue(TimelineView.edgeSpeed(right - e / 2, left, right) < TimelineView.edgeSpeed(right + 20, left, right), "mais para fora, mais rápido");
        assertEquals(4 * TimelineView.EDGE_SPEED, TimelineView.edgeSpeed(right + 5000, left, right), 0.01, "tem teto");
    }

    @Test
    void claqueteBateNoCorte() {
        Project p = new Project();
        for (long[] r : new long[][]{{0, 2000}, {5000, 6000}}) {
            Project.Clip c = new Project.Clip();
            c.id = "c" + (p.clips.size() + 1);
            c.mediaId = "m1";
            c.sourceInMs = r[0];
            c.sourceOutMs = r[1];
            p.clips.add(c);
        }
        Timeline tl = new Timeline(p);
        assertEquals(0, tl.sinceCutMs(0));
        assertEquals(1999, tl.sinceCutMs(1999));
        assertEquals(0, tl.sinceCutMs(2000));
        assertEquals(500, tl.sinceCutMs(2500));
        assertEquals(-1, tl.sinceCutMs(3000), "depois do fim não há corte");
        assertEquals(-1, new Timeline(new Project()).sinceCutMs(0));
        assertEquals(0, TimelineView.clapOpen(0), "no corte: fechada");
        assertEquals(1, TimelineView.clapOpen(1000), "longe do corte: aberta");
        assertEquals(1, TimelineView.clapOpen(-1));
    }

    @Test
    void zoomPassaDeTudoNaTelaEParaNele() {
        double fit = 0.02;
        assertEquals(fit * 0.8, TimelineView.nextZoom(fit, 0.8, fit), 1e-9, "com tudo na tela, dá para afastar mais");
        assertEquals(fit, TimelineView.nextZoom(fit * 1.1, 0.8, fit), "de perto para longe: para em tudo na tela");
        assertEquals(fit, TimelineView.nextZoom(fit * 0.9, 1.25, fit), "de longe para perto: também");
        assertEquals(fit, TimelineView.nextZoom(fit * 1.25, 1 / 1.25, fit), "cai bem em cima dele");
        double px = fit;
        for (int i = 0; i < 60; i++) px = TimelineView.nextZoom(px, 0.8, fit);
        assertEquals(fit * TimelineView.MIN_ZOOM, px, 1e-9, "para em um décimo da largura");
        for (int i = 0; i < 60; i++) px = TimelineView.nextZoom(px, 1.25, fit);
        assertEquals(2.0, px, 1e-9, "e no máximo de perto");
        // o vídeo mudou de tamanho e o zoom ficou fora dos limites: afastar nunca aproxima, aproximar nunca afasta
        assertEquals(fit * 0.05, TimelineView.nextZoom(fit * 0.05, 0.8, fit), 1e-9);
        assertEquals(2.4, TimelineView.nextZoom(2.4, 1.25, 2.4), 1e-9, "vídeo de 1 s numa tela larga");
        assertEquals(2.4, TimelineView.nextZoom(2.4 * 0.8, 1.25, 2.4), 1e-9, "e dá para voltar a tudo na tela");
    }

    @Test
    void textoDoZoom() {
        assertEquals("zoom 3×", TimelineView.zoomText(3.1));
        assertEquals("zoom 1×", TimelineView.zoomText(1));
        assertEquals("zoom 0.5×", TimelineView.zoomText(0.512).replace(',', '.'));
    }
}
