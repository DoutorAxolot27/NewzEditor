package com.emgn.newzeditor;

import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.io.ProjectValidator;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.ProjectDiff;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Formato v15: cor do vídeo todo, cores mais completas, zoom no trecho e música que abaixa na fala. */
class FormatV15Test {
    static final String SCHEMA = "newzeditor-projeto.v15.schema.json";

    /** root: campos na raiz; clip: campos no trecho c1; music: campos na música s1. */
    static String v15(String root, String clip, String music) {
        return """
            {"format":"newzeditor-project","formatVersion":15,"timeUnit":"ms"%s,
             "media":[{"id":"m1","path":"midia/a.mp4","durationMs":60000},{"id":"m2","path":"midia/meme.mp4","durationMs":9000},{"id":"m3","path":"midia/som.mp3","durationMs":60000}],
             "tracks":[{"id":"a1","kind":"any","clips":[{"id":"s1","mediaId":"m3","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":9000%s}]},
               {"id":"v1","kind":"video","main":true,"clips":[
               {"id":"c1","mediaId":"m1","sourceInMs":2000,"sourceOutMs":12000%s},{"id":"c2","mediaId":"m1","sourceInMs":20000,"sourceOutMs":30000}]},
               {"id":"x1","kind":"any","clips":[{"id":"z1","mediaId":"m1","timelineStartMs":0,"sourceInMs":2000,"sourceOutMs":4000},{"id":"g1","mediaId":"m2","timelineStartMs":5000,"sourceInMs":0,"sourceOutMs":3000}]}],
             "captions":[]}
            """.formatted(root, music, clip);
    }

    private static Project read(String json) {
        List<Problem> pr = new ArrayList<>();
        Project p = ProjectFile.parse(json, pr);
        assertTrue(pr.isEmpty(), pr.toString());
        return p;
    }

    private static List<String> errors(Project p) { return ProjectValidator.validate(p, java.nio.file.Path.of("nao-existe"), f -> null).stream().filter(x -> x.isError() && !x.toString().contains("mídia não encontrada")).map(Problem::toString).toList(); }

    private static final String ZOOM = "{\"fromMs\":3000,\"toMs\":7000,\"scale\":2,\"x\":0.7,\"y\":0.3,\"inMs\":500,\"outMs\":0}";

    @Test
    void esquemaEEditorConcordam() throws Exception {
        var schema = FormatV2Test.schema(SCHEMA);
        var json = new ObjectMapper();
        String good = v15(",\"color\":{\"saturation\":15,\"vibrance\":30,\"shadows\":20,\"highlights\":-10,\"tint\":5,\"sharpness\":40,\"vignette\":25}",
                ",\"skipVideoColor\":true,\"zooms\":[" + ZOOM + ",{\"fromMs\":8000,\"toMs\":9000,\"scale\":1.2}]", ",\"duck\":12");
        assertTrue(schema.validate(json.readTree(good)).isEmpty(), schema.validate(json.readTree(good)).toString());
        Project p = read(good);
        assertEquals(List.of(), errors(p));
        String out = ProjectFile.toJson(p);
        assertTrue(FormatV2Test.schema(FormatV16Test.SCHEMA).validate(json.readTree(out)).isEmpty(), out);
        assertEquals(out, ProjectFile.toJson(read(out)), "ler e gravar de novo não muda nada");
        assertEquals(12.0, p.clip("s1").duck);
        assertEquals(2, p.clip("c1").zooms.size());
        assertEquals(400, p.clip("c1").zooms.get(1).in(), "sem inMs: 400");
        assertEquals(25, p.color.vignette);
        for (String[] bad : new String[][]{{",\"color\":{\"blur\":5}", "", ""}, {",\"color\":{\"vibrance\":101}", "", ""}, {"", ",\"zooms\":[{\"fromMs\":0,\"toMs\":5000,\"scale\":1}]", ""},
                {"", ",\"zooms\":[{\"fromMs\":0,\"toMs\":5000,\"scale\":9}]", ""}, {"", "", ",\"duck\":0"}, {"", "", ",\"duck\":41"}}) {
            String j = v15(bad[0], bad[1], bad[2]);
            assertFalse(schema.validate(json.readTree(j)).isEmpty(), "o esquema recusa " + String.join("", bad));
            List<Problem> pr = new ArrayList<>();
            Project q = ProjectFile.parse(j, pr);
            assertTrue(!pr.isEmpty() || !errors(q).isEmpty(), "o editor recusa " + String.join("", bad));
        }
        for (String z : new String[]{"{\"fromMs\":5000,\"toMs\":5000,\"scale\":2}", ZOOM + ",{\"fromMs\":6000,\"toMs\":9000,\"scale\":2}"})
            assertFalse(errors(read(v15("", ",\"zooms\":[" + z + "]", ""))).isEmpty(), "zoom errado: " + z);
        List<Problem> old = new ArrayList<>();
        ProjectFile.parse(good.replace("\"formatVersion\":15", "\"formatVersion\":14"), old);
        assertFalse(old.isEmpty(), "campo da v15 num arquivo da v14 é recusado");
    }

    @Test
    void corDoVideoTodoValeParaQuemNaoTemCorPropria() {
        Project p = read(v15(",\"color\":{\"saturation\":15,\"contrast\":15}", "", ""));
        assertEquals(p.color, p.colorOf(p.clip("c1")));
        assertEquals(p.color, p.colorOf(p.clip("z1")), "zoom feito com cópia, por cima: a mesma cor");
        assertNull(p.colorOf(p.clip("g1")), "meme de outra mídia: sem a cor do vídeo");
        Project.Clip c = p.clip("c2");
        c.color = new Project.ColorAdjust();
        c.color.blur = 40;
        assertEquals(15, p.colorOf(c).saturation, "desfoque não é cor própria");
        assertEquals(40, p.colorOf(c).blur);
        c.color.saturation = -100;
        assertEquals(-100, p.colorOf(c).saturation, "a cor do trecho vence (preto e branco)");
        assertEquals(0, p.colorOf(c).contrast, "e não soma com a do vídeo");
        c.color = null;
        c.skipVideoColor = true;
        assertNull(p.colorOf(c));
    }

    @Test
    void zoomFicaNoMesmoPedacoDoVideoDepoisDeCortarEAcelerar() {
        Project p = read(v15("", ",\"zooms\":[" + ZOOM + "]", ""));
        Project.Clip c = p.clip("c1");
        assertNull(c.zoomAt(900));
        double[] full = c.zoomAt(3000); // original 5000: já chegou
        assertEquals(2, full[0], 1e-9);
        assertEquals(0.45, full[1], 1e-9, "o meio do que aparece é x = 0,7");
        assertEquals(0.05, full[2], 1e-9);
        assertEquals(1.5, c.zoomAt(1250)[0], 1e-9, "no meio da entrada, metade do caminho");
        assertNull(c.zoomAt(5000), "saída de uma vez");
        String second = ClipEdit.split(p, 2500, null).get(0);
        assertArrayEquals(full, p.clip(second).zoomAt(500), 1e-9, "a segunda metade continua aproximada no mesmo quadro");
        assertArrayEquals(full, c.zoomAt(2400), 1e-9);
        p.clip(second).speed = 2.0;
        assertArrayEquals(full, p.clip(second).zoomAt(250), 1e-9);
        Project.Zoom edge = new Project.Zoom();
        edge.scale = 2; edge.x = 0;
        assertEquals(0, edge.pivotX(), 1e-9, "perto da borda, a imagem para nela (sem faixa preta)");
    }

    @Test
    void resumoDizOQueMudou() {
        Project p = read(v15("", "", ""));
        Project before = ProjectFile.copy(p);
        p.color = new Project.ColorAdjust();
        p.color.vibrance = 30;
        p.clip("c1").zooms = new ArrayList<>(List.of(new Project.Zoom()));
        p.clip("c1").zooms.get(0).toMs = 5000;
        p.clip("s1").duck = 12.0;
        String diff = String.join("\n", ProjectDiff.describe(before, p));
        assertTrue(diff.contains("vibrance 30") && diff.contains("1.5x") && diff.contains("12"), diff);
    }
}
