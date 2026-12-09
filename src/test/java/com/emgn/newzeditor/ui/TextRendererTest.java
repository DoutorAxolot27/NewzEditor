package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** M2: a conta das animações do texto (a mesma da prévia e, no M3, do MP4). */
class TextRendererTest {

    static Project.Clip clip(String in, String out) {
        Project.Clip c = TextRenderer.newTextClip("x1", 0, 3000, "Olá");
        c.fadeInMs = null; // só a animação (o texto novo já vem com fade de 0,3 s)
        c.fadeOutMs = null;
        c.animIn = in == null ? null : TextRenderer.anim(in, 400);
        c.animOut = out == null ? null : TextRenderer.anim(out, 400);
        return c;
    }

    @Test
    void textoNovoVemComFadeDaAbaFade() {
        Project.Clip c = TextRenderer.newTextClip("x1", 0, 3000, "Olá");
        assertNull(c.animIn);
        assertEquals(0, TextRenderer.state(c, 0, 3000).alpha(), 1e-9);
        assertEquals(0.5, TextRenderer.state(c, 150, 3000).alpha(), 1e-9);
        assertEquals(1, TextRenderer.state(c, 1500, 3000).alpha(), 1e-9);
        // o MP4 desenha cada quadro do fade (não só um quadro parado)
        var plan = TextFramesFx.plan(c, 30);
        assertTrue(plan.size() >= 18, "quadros: " + plan.size());
        assertEquals(1, TextRenderer.state(c, plan.get(9).atMs(), 3000).alpha(), 1e-9, "o quadro parado do meio é o texto inteiro");
    }

    @Test
    void fadeEntraESai() {
        Project.Clip c = clip("fade", "fade");
        assertEquals(0, TextRenderer.state(c, 0, 3000).alpha(), 1e-9);
        assertEquals(0.5, TextRenderer.state(c, 200, 3000).alpha(), 1e-9);
        assertEquals(1, TextRenderer.state(c, 1500, 3000).alpha(), 1e-9);
        assertEquals(0.5, TextRenderer.state(c, 2800, 3000).alpha(), 1e-9);
    }

    @Test
    void deslizarZoomPopEMaquina() {
        TextRenderer.State up = TextRenderer.state(clip("slide-up", null), 0, 3000);
        assertTrue(up.dy() > 0.1, "começa mais embaixo e sobe");
        assertEquals(0, TextRenderer.state(clip("slide-up", null), 400, 3000).dy(), 1e-9);
        assertTrue(TextRenderer.state(clip("slide-left", null), 100, 3000).dx() > 0, "vem da direita");
        assertTrue(TextRenderer.state(clip("zoom", null), 100, 3000).scale() < 1);
        // o pop passa um pouco do tamanho antes de assentar
        double max = 0;
        for (int t = 0; t <= 400; t += 10) max = Math.max(max, TextRenderer.state(clip("pop", null), t, 3000).scale());
        assertTrue(max > 1.05, "pop passa do tamanho: " + max);
        assertEquals(0.5, TextRenderer.state(clip("typewriter", null), 200, 3000).chars(), 1e-9);
        assertEquals(1, TextRenderer.state(clip(null, null), 0, 3000).alpha(), 1e-9);
    }

    @Test
    void cores() {
        assertEquals(1.0, TextRenderer.color("#ffffff", null).getRed(), 1e-9);
        assertEquals(0x99 / 255.0, TextRenderer.color("#00000099", null).getOpacity(), 1e-3);
        assertNull(TextRenderer.color("amarelo", null));
        assertEquals("#00000099", TextPanel.hex(TextRenderer.color("#00000099", null)));
        assertEquals("#ffcc00", TextPanel.hex(TextRenderer.color("#ffcc00", null)));
    }
}
