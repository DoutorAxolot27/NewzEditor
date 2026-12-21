package com.emgn.newzeditor;

import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.LinkedAudio;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Copiar, colar e duplicar (Ctrl+C, Ctrl+V, Ctrl+D). */
class ColarTest {

    @Test
    void duplicarVideoDaPrincipalEntraDepoisDeleComOSom() {
        Project p = ProjectFile.parse(FormatV12Test.v12(""), new ArrayList<>());
        Project before = ProjectFile.copy(p);
        List<String> made = ClipEdit.paste(p, ProjectFile.copy(p), List.of("c1"), 3000, 1);
        LinkedAudio.follow(before, p); // o editor faz isto depois de toda edição
        assertEquals(1, made.size());
        assertEquals(3, p.clips.size());
        Project.Clip copy = p.clips.get(1);
        assertEquals(made.get(0), copy.id);
        assertEquals(0, copy.sourceInMs);
        assertEquals(3000, copy.sourceOutMs);
        Timeline tl = new Timeline(p);
        assertEquals(3000, tl.clipStartMs(copy.id));
        // o som do jogo e a voz da cópia nascem junto, e os do c2 andam 3 s para a frente
        long sons = p.allClips().stream().filter(c -> c.timelineStartMs != null && c.timelineStartMs == 3000
                && c.sourceInMs == 0 && c.mediaId != null && !c.mediaId.equals("m9")).count();
        assertEquals(2, sons, "jogo e voz da cópia");
        assertEquals(6000, p.clip("jg2").timelineStartMs);
        assertEquals(6000, p.clip("vz2").timelineStartMs);
        assertNull(copy.timelineStartMs);
    }

    @Test
    void colarTextoNoCursorNaoSobrepoe() {
        Project p = ProjectFile.parse(FormatV12Test.v12(""), new ArrayList<>());
        Project snap = ProjectFile.copy(p);
        List<String> a = ClipEdit.paste(p, ProjectFile.copy(snap), List.of("x1"), 1000, p.clips.size());
        List<String> b = ClipEdit.paste(p, ProjectFile.copy(snap), List.of("x1"), 1500, p.clips.size());
        assertEquals(1, a.size());
        assertEquals(1, b.size());
        Project.Clip ta = p.clip(a.get(0)), tb = p.clip(b.get(0));
        assertEquals("oi", ta.text.content);
        assertEquals(1000, ta.timelineStartMs);
        assertEquals(1500, tb.timelineStartMs);
        assertNotSame(p.trackOf(ta), p.trackOf(tb), "a 2ª cópia cairia em cima da 1ª: vai para outra faixa");
        assertFalse(p.isBelowMain(p.trackOf(tb)), "texto continua por cima");
        assertNotEquals(ta.id, tb.id);
        assertNotNull(p.clip("x1"), "o original fica");
    }
}
