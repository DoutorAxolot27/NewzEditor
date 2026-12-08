package com.emgn.newzeditor;

import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** M1: formato v3 com faixa de texto animado e blocos; v2 continua abrindo. */
class FormatV3Test {

    /** Projeto v3: principal do exemplo + faixa de texto (+ o que vier) e grupos. */
    static String v3(String textClips, String extraTracks, String groups) {
        return """
            {"format":"newzeditor-project","formatVersion":3,"timeUnit":"ms",
             "media":[{"id":"m1","path":"midia/clipe-teste.mp4"}],
             "tracks":[
               {"id":"v1","kind":"video","main":true,"clips":[
                 {"id":"c1","mediaId":"m1","sourceInMs":0,"sourceOutMs":4000},
                 {"id":"c2","mediaId":"m1","sourceInMs":7000,"sourceOutMs":12000}]},
               {"id":"tx1","kind":"text","label":"Texto","clips":[%s]}%s],
             %s
             "captions":[]}
            """.formatted(textClips, extraTracks, groups);
    }

    static final String TITLE = """
        {"id":"x1","timelineStartMs":500,"durationMs":3000,"groupId":"g1",
         "text":{"content":"Olá!\\nSegunda linha","font":"Segoe UI","sizePct":10,"color":"#ffcc00","bold":true,
                 "x":0.5,"y":0.2,"align":"center","outlineColor":"#000000","background":"#00000099"},
         "animIn":{"type":"slide-up","durationMs":400},"animOut":{"type":"fade","durationMs":300}}""";

    static final String MUSIC = """
        ,{"id":"a1","kind":"audio","clips":[{"id":"s1","mediaId":"m1","timelineStartMs":500,"sourceInMs":0,"sourceOutMs":3000,"groupId":"g1"}]}""";

    static final String GROUPS = "\"groups\":[{\"id\":\"g1\",\"label\":\"Abertura\"}],";

    @Test
    void textoAnimadoEBlocoIdaEVolta() throws Exception {
        String json = v3(TITLE, MUSIC, GROUPS);
        assertTrue(FormatV2Test.schema("newzeditor-projeto.v3.schema.json").validate(new ObjectMapper().readTree(json)).isEmpty(),
                FormatV2Test.schema("newzeditor-projeto.v3.schema.json").validate(new ObjectMapper().readTree(json)).toString());
        List<Problem> pr = FormatV2Test.problems(json);
        assertTrue(pr.stream().noneMatch(Problem::isError), pr.toString());

        Project p = ProjectFile.parse(json, new ArrayList<>());
        Project.Clip x = p.clip("x1");
        assertTrue(x.isText());
        assertEquals("Olá!\nSegunda linha", x.text.content);
        assertEquals(3000, x.durationMs());
        assertEquals(500, new Timeline(p).clipStartMs("x1"));
        assertEquals("slide-up", x.animIn.type);
        assertEquals(300, x.animOut.durationMs);
        assertEquals(List.of("s1", "x1"), p.groupClips("g1").stream().map(c -> c.id).toList());
        assertEquals("Abertura", p.group("g1").label);

        // gravar e ler de novo dá o mesmo arquivo, e ele passa no esquema v4 (faixas livres)
        String out = ProjectFile.toJson(p);
        assertEquals(out, ProjectFile.toJson(ProjectFile.parse(out, new ArrayList<>())));
        assertTrue(FormatV2Test.schema("newzeditor-projeto.v5.schema.json").validate(new ObjectMapper().readTree(out)).isEmpty(),
                FormatV2Test.schema("newzeditor-projeto.v5.schema.json").validate(new ObjectMapper().readTree(out)).toString());
        assertTrue(out.contains("\"kind\": \"any\""), out);
        assertTrue(out.contains("\"durationMs\": 3000") && !out.contains("\"sourceInMs\": 0,\n          \"sourceOutMs\": 3000,\n          \"text\""));
    }

    @Test
    void v2NaoAceitaTextoNemBlocos() {
        String v2 = v3(TITLE, "", GROUPS).replace("\"formatVersion\":3", "\"formatVersion\":2");
        String pr = FormatV2Test.problems(v2).toString();
        assertTrue(pr.contains("faixa de texto precisa de \"formatVersion\": 3"), pr);
        assertTrue(pr.contains("campo desconhecido \"groups\""), pr);
    }

    @Test
    void errosDeTextoAnimacaoEBloco() {
        String bad = TITLE.replace("#ffcc00", "amarelo").replace("slide-up", "girar").replace("\"x\":0.5", "\"x\":1.5")
                .replace("\"sizePct\":10", "\"sizePct\":80").replace("\"g1\"", "\"g9\"");
        String pr = FormatV2Test.problems(v3(bad, "", GROUPS)).toString();
        assertTrue(pr.contains("color precisa ser uma cor"), pr);
        assertTrue(pr.contains("type \"girar\" não existe"), pr);
        assertTrue(pr.contains("x precisa ficar entre 0 e 1"), pr);
        assertTrue(pr.contains("sizePct"), pr);
        assertTrue(pr.contains("groupId \"g9\" não existe"), pr);
        assertTrue(pr.contains("bloco vazio"), pr);

        // bloco não vale na faixa principal
        String mainGroup = v3(TITLE, "", GROUPS).replace("\"sourceOutMs\":4000}", "\"sourceOutMs\":4000,\"groupId\":\"g1\"}");
        assertTrue(FormatV2Test.problems(mainGroup).toString().contains("faixa principal não entra em bloco"));

        // texto sem "text" e vídeo com "text"
        String noText = v3("{\"id\":\"x2\",\"timelineStartMs\":0,\"durationMs\":1000}", "", "");
        assertTrue(FormatV2Test.problems(noText).toString().contains("falta o objeto \"text\""));
        String textInVideo = v3("", "", "").replace("\"sourceOutMs\":4000}", "\"sourceOutMs\":4000,\"text\":{\"content\":\"x\"}}");
        assertTrue(FormatV2Test.problems(textInVideo).toString().contains("campo desconhecido \"text\""));
    }

    @Test
    void textoPorCimaDeOutroCriaFaixaSozinho() {
        Project p = ProjectFile.parse(v3(TITLE, MUSIC, GROUPS), new ArrayList<>());
        int before = p.tracks.size();
        // 1000..2000 bate no x1 (500..3500): vai para uma faixa de texto nova
        Project.Clip a = com.emgn.newzeditor.ui.TextRenderer.newTextClip("x2", 1000, 1000, "A");
        Project.Track ta = ClipEdit.placeOnFreeTrack(p, a, Project.TrackKind.TEXT);
        assertNotEquals("tx1", ta.id);
        assertEquals(Project.TrackKind.ANY, ta.kind); // faixa livre
        assertEquals(before + 1, p.tracks.size());
        // 4000..5000 está livre na tx1: fica nela, sem faixa nova
        Project.Clip b = com.emgn.newzeditor.ui.TextRenderer.newTextClip("x3", 4000, 1000, "B");
        assertEquals("tx1", ClipEdit.placeOnFreeTrack(p, b, Project.TrackKind.TEXT).id);
        assertEquals(before + 1, p.tracks.size());
        // e o arquivo continua válido
        String out = ProjectFile.toJson(p);
        assertTrue(FormatV2Test.problems(out).stream().noneMatch(Problem::isError), FormatV2Test.problems(out).toString());
    }

    @Test
    void faixaQueFicaVaziaSome() {
        Project p = ProjectFile.parse(v3(TITLE, MUSIC, GROUPS), new ArrayList<>());
        Project.Track empty = ClipEdit.newTrack(p, Project.TrackKind.VIDEO, null); // criada vazia de propósito: fica
        var had = ClipEdit.withClips(p);
        p.track("tx1").clips.clear();
        assertEquals(List.of("tx1"), ClipEdit.removeEmptied(p, had));
        assertNull(p.track("tx1"));
        assertNotNull(p.track(empty.id));
        assertNotNull(p.track("a1"));
    }

    @Test
    void blocoAndaJuntoEDesagrupa() {
        // sem bloco no JSON: agrupa o texto e a música pelo editor (M4)
        Project p = ProjectFile.parse(v3(TITLE.replace(",\"groupId\":\"g1\"", ""), MUSIC.replace(",\"groupId\":\"g1\"", ""), ""), new ArrayList<>());
        assertNull(ClipEdit.group(p, List.of("x1")), "1 item só não vira bloco");
        assertNull(ClipEdit.group(p, List.of("x1", "c1")), "a principal não entra em bloco");
        String g = ClipEdit.group(p, List.of("x1", "s1", "c1"));
        assertEquals("g1", g);
        assertEquals(List.of("s1", "x1"), p.groupClips(g).stream().map(c -> c.id).toList());
        assertNull(p.clip("c1").groupId);

        // andam juntos, cada um na sua faixa; não passam do 0
        assertNull(ClipEdit.apply(p, ClipEdit.Op.moveMany(List.of("x1", "s1"), 1000)));
        assertEquals(1500, p.clip("x1").timelineStartMs);
        assertEquals(1500, p.clip("s1").timelineStartMs);
        assertNull(ClipEdit.apply(p, ClipEdit.Op.moveMany(List.of("x1", "s1"), -5000)));
        assertEquals(0, p.clip("x1").timelineStartMs);
        // esbarrar noutro trecho: nada muda
        Project.Clip other = new Project.Clip();
        other.id = "s2"; other.mediaId = "m1"; other.timelineStartMs = 5000L; other.sourceInMs = 0; other.sourceOutMs = 1000;
        p.track("a1").clips.add(other);
        String before = ProjectFile.toJson(p);
        assertNotNull(ClipEdit.apply(p, ClipEdit.Op.moveMany(List.of("x1", "s1"), 3000)));
        assertEquals(before, ProjectFile.toJson(p));
        assertNotNull(ClipEdit.apply(p, ClipEdit.Op.moveMany(List.of("x1", "c1"), 100)), "a principal não anda em bloco");

        // dividir: as duas metades continuam no bloco; o JSON ida e volta guarda o bloco
        List<String> made = ClipEdit.split(p, 1000, "s1");
        assertEquals(g, p.clip(made.get(0)).groupId);
        Project q = ProjectFile.parse(ProjectFile.toJson(p), new ArrayList<>());
        assertEquals(3, q.groupClips(g).size());

        // desagrupar: ficam no lugar, sem bloco
        assertTrue(ClipEdit.ungroup(p, g));
        assertTrue(p.groups.isEmpty());
        assertTrue(p.allClips().stream().allMatch(c -> c.groupId == null));
        assertEquals(0, p.clip("x1").timelineStartMs);

        // bloco que fica com 1 item se desfaz
        String g2 = ClipEdit.group(p, List.of("x1", "s1"));
        p.track("a1").clips.remove(p.clip("s1"));
        ClipEdit.pruneGroups(p);
        assertNull(p.group(g2));
        assertNull(p.clip("x1").groupId);
    }

    @Test
    void textoCresceParaOsDoisLados() {
        Project p = ProjectFile.parse(v3(TITLE, MUSIC, GROUPS), new ArrayList<>());
        // puxar a borda da esquerda 300 ms para trás: o texto fica maior e começa antes (não há arquivo limitando)
        assertNull(ClipEdit.apply(p, new ClipEdit.Op(ClipEdit.Kind.TRIM_IN, "x1", -300, null, -1)));
        Project.Clip x = p.clip("x1");
        assertEquals(200, x.timelineStartMs);
        assertEquals(3300, x.durationMs());
        Project q = ProjectFile.parse(ProjectFile.toJson(p), new ArrayList<>());
        assertEquals(0, q.clip("x1").sourceInMs);
        assertEquals(3300, q.clip("x1").durationMs());
    }
}
