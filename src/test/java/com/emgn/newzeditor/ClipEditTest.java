package com.emgn.newzeditor;

import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.ClipEdit.Kind;
import com.emgn.newzeditor.model.ClipEdit.Op;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** Arrastar na timeline: mover, cortar pelas bordas, legendas; nada muda quando não pode. */
class ClipEditTest {

    static Project project() {
        String json = FormatV2Test.v2("""
            ,{"id":"a1","kind":"audio","clips":[
               {"id":"c3","mediaId":"m1","sourceInMs":0,"sourceOutMs":2000,"timelineStartMs":1000},
               {"id":"c4","mediaId":"m1","sourceInMs":0,"sourceOutMs":1000,"timelineStartMs":5000}]},
             {"id":"a2","kind":"audio","clips":[]}""", "");
        Project p = ProjectFile.parse(json, new ArrayList<>());
        p.media("m1").durationMs = 12000L;
        return p;
    }

    @Test
    void dividirCortaTodasAsFaixasNoCursor() {
        Project p = project();
        // 5500: c2 (4000–9000, original 7000–12000) e c4 (5000–6000) estão debaixo do cursor; c3 (1000–3000) não
        assertEquals(java.util.List.of("c5", "c6"), ClipEdit.split(p, 5500, null));
        assertEquals(8500, p.clip("c2").sourceOutMs);
        assertEquals(8500, p.clip("c5").sourceInMs);
        assertEquals(12000, p.clip("c5").sourceOutMs);
        assertNull(p.clip("c5").timelineStartMs); // faixa principal: sem início próprio
        assertEquals(1, p.clips.indexOf(p.clip("c2")));
        assertEquals(2, p.clips.indexOf(p.clip("c5")));
        // na música: a segunda metade começa no cursor e continua do ponto certo do original
        assertEquals(500, p.clip("c4").sourceOutMs);
        assertEquals(5500L, p.clip("c6").timelineStartMs);
        assertEquals(500, p.clip("c6").sourceInMs);
        assertEquals(1000, p.clip("c6").sourceOutMs);
        // a timeline não andou: o total e a legenda continuam onde estavam
        assertEquals(9000, new Timeline(p).mainTotalMs());
        assertEquals(4200, new Timeline(p).captionStartMs(p.captions.get(0)));
        assertTrue(com.emgn.newzeditor.io.ProjectValidator.validate(p, ProjectCoreTest.EXAMPLE_DIR, com.emgn.newzeditor.io.MediaProbe.ffprobe()).stream()
                .noneMatch(x -> x.severity() == com.emgn.newzeditor.model.Problem.Severity.ERROR));
    }

    @Test
    void dividirRespeitaCadeadoESoOEscolhido() {
        Project p = project();
        p.track("a1").locked = true;
        assertEquals(java.util.List.of("c5"), ClipEdit.split(p, 2000, null)); // c1 sim; c3 está na faixa travada
        assertEquals(2000, p.clip("c3").durationMs());

        Project q = project();
        assertEquals(java.util.List.of("c5"), ClipEdit.split(q, 2000, "c3")); // só o escolhido
        assertEquals(4000, q.clip("c1").durationMs());
        assertEquals(1000, q.clip("c3").durationMs());
        assertEquals(2000L, q.clip("c5").timelineStartMs);

        // em cima de um corte (4000) ou fora de tudo: nada muda
        Project r = project();
        String before = ProjectFile.toJson(r);
        assertTrue(ClipEdit.split(r, 4000, null).isEmpty());
        assertEquals(before, ProjectFile.toJson(r));
    }

    @Test
    void reordenaNaFaixaPrincipal() {
        Project p = project();
        assertNull(ClipEdit.apply(p, Op.reorder("c2", 0)));
        assertEquals("c2", p.clips.get(0).id);
        // a legenda continua no mesmo trecho, então anda junto
        assertEquals(200, new Timeline(p).captionStartMs(p.captions.get(0)));
    }

    @Test
    void moveNaFaixaExtraEMudaDeFaixa() {
        Project p = project();
        assertNull(ClipEdit.apply(p, Op.move("c3", 500, null)));
        assertEquals(1500L, p.clip("c3").timelineStartMs);
        assertNull(ClipEdit.apply(p, Op.move("c3", 0, "a2")));
        assertTrue(p.track("a2").clips.contains(p.clip("c3")));
        assertFalse(p.track("a1").clips.contains(p.clip("c3")));
        // faixas livres (v4): o c3 é um arquivo de vídeo, então pode ir para a principal; texto não pode
        assertNull(ClipEdit.apply(p, Op.toMain("c3", "v1", 0)));
        assertEquals("c3", p.clips.get(0).id);
        Project.Clip x = com.emgn.newzeditor.ui.TextRenderer.newTextClip("x1", 0, 1000, "oi");
        p.track("a2").clips.add(x);
        assertNotNull(ClipEdit.apply(p, Op.toMain("x1", "v1", 0)));
    }

    @Test
    void emCimaDeOutroEncaixaAoLadoOuNaoVai() {
        Project p = project();
        String before = ProjectFile.toJson(p);
        int tracks = p.tracks.size();
        // 4000–6000 bate no c4 (5000–6000): não cabe ali, nada muda e nenhuma faixa nasce no caminho
        assertNotNull(ClipEdit.apply(p, Op.move("c3", 3000, null)));
        assertEquals(before, ProjectFile.toJson(p));
        // podendo andar 1 s, encosta no lado mais perto (3000–5000)
        assertNull(ClipEdit.apply(p, Op.move("c3", 3000, null, 1000)));
        assertEquals(3000L, p.clip("c3").timelineStartMs);
        assertEquals("a1", p.trackOf(p.clip("c3")).id);
        // do outro lado do c4 também
        assertNull(ClipEdit.apply(p, Op.move("c3", 2700, "a1", 1000)));
        assertEquals(6000L, p.clip("c3").timelineStartMs);
        assertEquals(tracks, p.tracks.size());
    }

    @Test
    void esticarParaNoVizinho() {
        Project p = project();
        assertNull(ClipEdit.apply(p, Op.of(Kind.TRIM_OUT, "c3", 5000)));   // c3 1000–3000, c4 começa em 5000
        assertEquals(4000, p.clip("c3").durationMs());
        assertNull(ClipEdit.apply(p, Op.of(Kind.TRIM_IN, "c4", -5000)));   // c4 só volta até encostar no c3
        assertEquals(5000L, p.clip("c4").timelineStartMs); // sourceIn já era 0: não tem o que devolver
    }

    @Test
    void entraESaiDaPrincipalEFaixaNova() {
        Project p = project();
        // c1 sai da principal para cima de tudo, em 500 ms
        assertNull(ClipEdit.apply(p, Op.move("c1", 500, ClipEdit.NEW_TRACK)));
        Project.Track t = p.trackOf(p.clip("c1"));
        assertFalse(t.main);
        assertEquals(Project.TrackKind.ANY, t.kind);
        assertEquals(p.tracks.get(p.tracks.size() - 1), t, "faixa nova fica em cima de todas");
        assertEquals(500L, p.clip("c1").timelineStartMs);
        assertEquals(java.util.List.of("c2"), p.clips.stream().map(c -> c.id).toList());
        // a última da principal não sai
        assertNotNull(ClipEdit.apply(p, Op.move("c2", 0, ClipEdit.NEW_TRACK)));
        // volta para a principal, no começo; a legenda continua no c2
        assertNull(ClipEdit.apply(p, Op.toMain("c1", "v1", 0)));
        assertEquals(java.util.List.of("c1", "c2"), p.clips.stream().map(c -> c.id).toList());
        assertNull(p.clip("c1").timelineStartMs);
        assertEquals(4200, new Timeline(p).captionStartMs(p.captions.get(0)));
        // "faixa nova embaixo": fica embaixo de todas (na lista, a primeira)
        assertNull(ClipEdit.apply(p, Op.move("c3", 0, ClipEdit.NEW_TRACK_BELOW)));
        assertEquals(p.tracks.get(0), p.trackOf(p.clip("c3")));
        assertTrue(p.isBelowMain(p.trackOf(p.clip("c3"))));
    }

    @Test
    void cortaPelasBordas() {
        Project p = project();
        // principal: começo do c2 +500 → original 7500; a legenda fica no mesmo pedaço do vídeo
        assertNull(ClipEdit.apply(p, Op.of(Kind.TRIM_IN, "c2", 500)));
        assertEquals(7500, p.clip("c2").sourceInMs);
        assertEquals(0, p.captions.get(0).startMs);
        assertEquals(2000, p.captions.get(0).endMs);
        // fim não passa da duração da mídia nem deixa o trecho menor que o mínimo
        assertNull(ClipEdit.apply(p, Op.of(Kind.TRIM_OUT, "c2", 99999)));
        assertEquals(12000, p.clip("c2").sourceOutMs);
        assertNull(ClipEdit.apply(p, Op.of(Kind.TRIM_OUT, "c1", -99999)));
        assertEquals(ClipEdit.MIN_MS, p.clip("c1").durationMs());
        // extra: puxar o começo mexe no início na timeline junto (o som fica no lugar)
        assertNull(ClipEdit.apply(p, Op.of(Kind.TRIM_IN, "c3", 300)));
        assertEquals(300, p.clip("c3").sourceInMs);
        assertEquals(1300L, p.clip("c3").timelineStartMs);
        // não volta antes do começo do arquivo
        assertNull(ClipEdit.apply(p, Op.of(Kind.TRIM_IN, "c3", -5000)));
        assertEquals(0, p.clip("c3").sourceInMs);
        assertEquals(1000L, p.clip("c3").timelineStartMs);
    }

    @Test
    void faixaTravadaNaoMuda() {
        Project p = project();
        p.track("a1").locked = true;
        assertNotNull(ClipEdit.apply(p, Op.move("c3", 100, null)));
        assertEquals(1000L, p.clip("c3").timelineStartMs);
    }

    @Test
    void legendas() {
        Project p = project();
        // t1: c2 começa em 4000 na timeline; legenda 4200–6500
        assertNull(ClipEdit.apply(p, Op.of(Kind.CAP_OUT, "t1", 500)));
        assertEquals(3000, p.captions.get(0).endMs);
        assertNull(ClipEdit.apply(p, Op.of(Kind.CAP_IN, "t1", -1000))); // não passa do começo do trecho
        assertEquals(0, p.captions.get(0).startMs);
        // arrastar para dentro do c1 troca o trecho dela
        assertNull(ClipEdit.apply(p, Op.of(Kind.CAP_MOVE, "t1", -3000)));
        Project.Caption t = p.captions.get(0);
        assertEquals("c1", t.clipId);
        assertEquals(1000, t.startMs);
        assertEquals(4000, t.endMs);
    }
}
