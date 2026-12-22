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
}
