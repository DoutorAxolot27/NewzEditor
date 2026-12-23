package com.emgn.newzeditor;

import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Formato v13: recorte do vídeo ou da imagem ("transform.crop"). */
class FormatV13Test {
    static final String SCHEMA = "newzeditor-projeto.v13.schema.json";

    static String v13(String crop) {
        return """
            {"format":"newzeditor-project","formatVersion":13,"timeUnit":"ms",
             "media":[{"id":"m1","path":"midia/jogo.mp4","durationMs":20000}],
             "tracks":[
               {"id":"v1","kind":"video","main":true,"clips":[{"id":"c1","mediaId":"m1","sourceInMs":0,"sourceOutMs":8000}]},
               {"id":"t2","kind":"any","clips":[{"id":"b1","mediaId":"m1","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":8000,
                 "color":{"blur":60},"transform":{"crop":%s}}]}],
             "captions":[]}
            """.formatted(crop);
    }

    @Test
    void idaEVoltaEEsquema() throws Exception {
        String json = v13("[0.7,0.05,0.05,0.8]");
        var errors = FormatV2Test.schema(SCHEMA).validate(new ObjectMapper().readTree(json));
        assertTrue(errors.isEmpty(), errors.toString());
        List<Problem> pr = new ArrayList<>();
        Project p = ProjectFile.parse(json, pr);
        assertTrue(pr.stream().noneMatch(Problem::isError), pr.toString());
        assertArrayEquals(new double[]{0.7, 0.05, 0.05, 0.8}, p.clip("b1").transform.crop, 1e-9);
        String out = ProjectFile.toJson(p);
        assertTrue(out.contains("\"crop\"") && out.contains("\"formatVersion\": 14"), out);
        assertEquals(out, ProjectFile.toJson(ProjectFile.parse(out, new ArrayList<>())));
        assertTrue(FormatV2Test.schema(FormatV14Test.SCHEMA).validate(new ObjectMapper().readTree(out)).isEmpty(), "o que o editor grava segue o esquema v14");
        // só na v13
        String inV12 = FormatV2Test.problems(json.replace("\"formatVersion\":13", "\"formatVersion\":12")).toString();
        assertTrue(inV12.contains("crop"), inV12);
    }

    @Test
    void recorteImpossivelERecusado() {
        String tooMuch = FormatV2Test.problems(v13("[0.5,0,0.5,0]")).toString();
        assertTrue(tooMuch.contains("crop"), "esquerda + direita = 1 não deixa nada: " + tooMuch);
        String negative = FormatV2Test.problems(v13("[-0.1,0,0,0]")).toString();
        assertTrue(negative.contains("crop"), negative);
        String none = FormatV2Test.problems(v13("[0,0,0,0]")).toString();
        assertFalse(none.contains("crop"), "sem recorte é aceito: " + none);
    }

    @Test
    void recorteNoMp4CortaEPoeBordaTransparente() {
        Project.Transform t = new Project.Transform();
        t.crop = new double[]{0.25, 0, 0.25, 0.5};
        String f = com.emgn.newzeditor.io.Exporter.transformFilters(t);
        assertTrue(f.startsWith(",format=rgba,crop=w=iw*0.50000:h=ih*0.50000:x=iw*0.25000:y=ih*0,"), f);
        assertTrue(f.contains(",pad=w=ceil(iw/0.50000):h=ceil(ih/0.50000):x=ow*0.25000:y=oh*0:color=black@0"), f);
    }
}
