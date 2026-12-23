package com.emgn.newzeditor;

import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Na tela, o item aparece pelo nome do arquivo (ou pelo texto escrito), e não pelo código (c47). */
class ClipNameTest {
    private static Project.Clip clip(Project p, String path, String label) {
        Project.Media m = new Project.Media();
        m.id = "m" + (p.media.size() + 1);
        m.path = path;
        p.media.add(m);
        Project.Clip c = new Project.Clip();
        c.id = "c47";
        c.mediaId = m.id;
        c.label = label;
        return c;
    }

    @Test
    void nomeDoArquivoSemAPasta() {
        Project p = new Project();
        assertEquals("piano.mp3", p.titleOf(clip(p, "G:/Musicas/Calmas/piano.mp3", null)));
        assertEquals("gravacao 1.mp4", p.titleOf(clip(p, "midia/gravacao 1.mp4", "  ")));
        assertEquals("Intro · gravacao 1.mp4", p.titleOf(clip(p, "midia/gravacao 1.mp4", "Intro")));
        assertEquals("piano.mp3", p.titleOf(clip(p, "midia/piano.mp3", "piano.mp3")));
    }

    @Test
    void textoEMidiaQueFalta() {
        Project p = new Project();
        Project.Clip c = new Project.Clip();
        c.id = "c3";
        c.mediaId = "sumiu";
        assertEquals("c3", p.titleOf(c));
        c.mediaId = null;
        c.text = new Project.Text();
        c.text.content = "que\nisso";
        assertEquals("que isso", p.titleOf(c));
        assertEquals("G9", p.groupTitle("g9"));
    }
}
