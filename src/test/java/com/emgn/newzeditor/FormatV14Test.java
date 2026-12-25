package com.emgn.newzeditor;

import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.ProjectDiff;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** Formato v14: efeito na voz ("voice") e volume do trecho até +40 dB. */
class FormatV14Test {
    static final String SCHEMA = "newzeditor-projeto.v14.schema.json";

    static String v14(String extra) {
        return """
            {"format":"newzeditor-project","formatVersion":14,"timeUnit":"ms",
             "media":[{"id":"m1","path":"midia/a.mp4","durationMs":60000}],
             "tracks":[{"id":"v1","kind":"video","main":true,"clips":[
               {"id":"c1","mediaId":"m1","sourceInMs":0,"sourceOutMs":10000%s}]}],
             "captions":[]}
            """.formatted(extra);
    }

    @Test
    void esquemaEEditorConcordam() throws Exception {
        var schema = FormatV2Test.schema(SCHEMA);
        for (String e : Project.VoiceFx.EFFECTS) {
            String json = v14(",\"volume\":100,\"voice\":{\"effect\":\"" + e + "\",\"amount\":70}");
            assertTrue(schema.validate(new ObjectMapper().readTree(json)).isEmpty(), e);
            var pr = new ArrayList<com.emgn.newzeditor.model.Problem>();
            String out = ProjectFile.toJson(ProjectFile.parse(json, pr));
            assertTrue(pr.isEmpty(), pr.toString());
            assertTrue(FormatV2Test.schema(FormatV15Test.SCHEMA).validate(new ObjectMapper().readTree(out)).isEmpty(), "o que o editor grava segue o esquema: " + out);
        }
        for (String bad : new String[]{",\"volume\":101", ",\"voice\":{\"effect\":\"x\"}", ",\"voice\":{\"amount\":5}", ",\"voice\":{\"effect\":\"echo\",\"amount\":101}"})
            assertFalse(schema.validate(new ObjectMapper().readTree(v14(bad))).isEmpty(), "o esquema recusa " + bad);
        assertFalse(schema.validate(new ObjectMapper().readTree(v14("").replace("\"main\":true", "\"main\":true,\"volume\":3"))).isEmpty(), "a faixa continua até 2");
    }

    @Test
    void dividirLevaOEfeitoEOVolumeParaAsDuasPartes() {
        Project p = ProjectFile.parse(v14(",\"volume\":10,\"voice\":{\"effect\":\"deep\"}"), new ArrayList<>());
        Project before = ProjectFile.copy(p);
        String second = ClipEdit.split(p, 4000, null).get(0);
        assertEquals(new Project.VoiceFx("deep", null), p.clip(second).voice);
        assertEquals(10.0, p.clip(second).volume);
        assertNotSame(p.clip("c1").voice, p.clip(second).voice);
        p.clip("c1").volume = 0.1;
        p.clip("c1").voice = null;
        String diff = String.join("\n", ProjectDiff.describe(before, p));
        assertTrue(diff.contains("+20 dB") && diff.contains("−20 dB") && diff.contains("efeito na voz"), diff);
    }
}
