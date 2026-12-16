package com.emgn.newzeditor;

import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.Project;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Formato v11: texto colorido (troca de cor sozinho). */
class FormatV11Test {
    static final String SCHEMA = "newzeditor-projeto.v11.schema.json";

    static String v11(String cycle) {
        return """
            {"format":"newzeditor-project","formatVersion":11,"timeUnit":"ms",
             "media":[{"id":"m1","path":"midia/a.mp4","durationMs":10000}],
             "tracks":[
               {"id":"v1","kind":"video","main":true,"clips":[{"id":"c1","mediaId":"m1","sourceInMs":0,"sourceOutMs":5000}]},
               {"id":"t1","kind":"any","clips":[{"id":"x1","timelineStartMs":0,"durationMs":3000,
                 "text":{"content":"Sneaky Snitch - Kevin MacLeod","outlineColor":"#000000","colorCycle":%s}}]}],
             "captions":[]}
            """.formatted(cycle);
    }

    @Test
    void idaEVoltaEEsquema() throws Exception {
        String json = v11("{\"mode\":\"colors\",\"colors\":[\"#ff0000\",\"#00ff00\",\"#0000ff\"],\"speed\":1.5,\"perLetter\":true}");
        var errors = FormatV2Test.schema(SCHEMA).validate(new ObjectMapper().readTree(json));
        assertTrue(errors.isEmpty(), errors.toString());
        List<com.emgn.newzeditor.model.Problem> pr = new ArrayList<>();
        Project p = ProjectFile.parse(json, pr);
        assertTrue(pr.stream().noneMatch(com.emgn.newzeditor.model.Problem::isError), pr.toString());
        Project.ColorCycle cc = p.clip("x1").text.colorCycle;
        assertEquals("colors", cc.mode);
        assertEquals(List.of("#ff0000", "#00ff00", "#0000ff"), cc.colors);
        assertEquals(1.5, cc.speed);
        assertTrue(cc.perLetter);
        String out = ProjectFile.toJson(p);
        assertTrue(out.contains("\"colorCycle\"") && out.contains("\"formatVersion\": 12"), out);
        assertEquals(out, ProjectFile.toJson(ProjectFile.parse(out, new ArrayList<>())));
        assertTrue(FormatV2Test.schema(FormatV12Test.SCHEMA).validate(new ObjectMapper().readTree(out)).isEmpty());
        // arco-íris com tudo padrão
        assertFalse(FormatV2Test.problems(v11("{}")).toString().contains("colorCycle"));
    }

    @Test
    void soNaV11EComLimites() {
        String inV10 = FormatV2Test.problems(v11("{}").replace("\"formatVersion\":11", "\"formatVersion\":10")).toString();
        assertTrue(inV10.contains("colorCycle"), inV10);
        assertTrue(FormatV2Test.problems(v11("{\"speed\":9}")).toString().contains("speed"));
        assertTrue(FormatV2Test.problems(v11("{\"mode\":\"colors\",\"colors\":[\"#ff0000\"]}")).toString().contains("2 ou 3 cores"));
        assertTrue(FormatV2Test.problems(v11("{\"colors\":[\"#ff0000\",\"#00ff00\"]}")).toString().contains("só vale"));
        assertTrue(FormatV2Test.problems(v11("{\"mode\":\"colors\",\"colors\":[\"#ff0000\",\"azul\"]}")).toString().contains("#RRGGBB"));
        assertTrue(FormatV2Test.problems(v11("{\"mode\":\"piscar\"}")).toString().contains("rainbow ou colors"));
    }
}
