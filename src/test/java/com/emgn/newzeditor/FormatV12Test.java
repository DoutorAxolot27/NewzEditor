package com.emgn.newzeditor;

import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.LinkedAudio;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Formato v12: áudio separado desvinculado do vídeo ("unlinked"); e o Apagar tudo neste pedaço. */
class FormatV12Test {
    static final String SCHEMA = "newzeditor-projeto.v12.schema.json";

    /** Vídeo com o som do jogo separado (jg) e a dublagem (vz), e um texto e uma música por cima. */
    static String v12(String unlinked) {
        return """
            {"format":"newzeditor-project","formatVersion":12,"timeUnit":"ms",
             "media":[{"id":"m1","path":"midia/Virei mulher.mp4","durationMs":20000},
                      {"id":"m5","path":"midia/Virei mulher (áudio 2).m4a","durationMs":19990},
                      {"id":"m2","path":"midia/voz.m4a","durationMs":19990},
                      {"id":"m9","path":"midia/musica.mp3","durationMs":60000}],
             "tracks":[
               {"id":"mus","kind":"any","clips":[{"id":"mu1","mediaId":"m9","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":9000}]},
               {"id":"jg","kind":"any","clips":[
                 {"id":"jg1","mediaId":"m5","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":3000%s},
                 {"id":"jg2","mediaId":"m5","timelineStartMs":3000,"sourceInMs":5000,"sourceOutMs":8000}]},
               {"id":"vz","kind":"any","clips":[
                 {"id":"vz1","mediaId":"m2","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":3000},
                 {"id":"vz2","mediaId":"m2","timelineStartMs":3000,"sourceInMs":5000,"sourceOutMs":8000}]},
               {"id":"v1","kind":"video","main":true,"clips":[
                 {"id":"c1","mediaId":"m1","sourceInMs":0,"sourceOutMs":3000},
                 {"id":"c2","mediaId":"m1","sourceInMs":5000,"sourceOutMs":8000}]},
               {"id":"t1","kind":"any","clips":[{"id":"x1","timelineStartMs":4000,"durationMs":1500,"text":{"content":"oi"}}]}],
             "captions":[],
             "markers":[{"id":"k1","atMs":4500,"note":"aqui"}]}
            """.formatted(unlinked);
    }

    @Test
    void idaEVoltaEEsquema() throws Exception {
        String json = v12(",\"unlinked\":true");
        var errors = FormatV2Test.schema(SCHEMA).validate(new ObjectMapper().readTree(json));
        assertTrue(errors.isEmpty(), errors.toString());
        List<Problem> pr = new ArrayList<>();
        Project p = ProjectFile.parse(json, pr);
        assertTrue(pr.stream().noneMatch(Problem::isError), pr.toString());
        assertEquals(Boolean.TRUE, p.clip("jg1").unlinked);
        String out = ProjectFile.toJson(p);
        assertTrue(out.contains("\"unlinked\": true") && out.contains("\"formatVersion\": 13"), out);
        assertEquals(out, ProjectFile.toJson(ProjectFile.parse(out, new ArrayList<>())));
        // só na v12
        String inV11 = FormatV2Test.problems(json.replace("\"formatVersion\":12", "\"formatVersion\":11")).toString();
        assertTrue(inV11.contains("unlinked"), inV11);
    }

    @Test
    void desvinculadoAndaSozinho() {
        Project p = ProjectFile.parse(v12(",\"unlinked\":true"), new ArrayList<>());
        assertEquals(List.of(new LinkedAudio.Link("vz1", "c1"), new LinkedAudio.Link("jg2", "c2"), new LinkedAudio.Link("vz2", "c2")), LinkedAudio.find(p),
                "jg1 desvinculado; a voz (mesmo tamanho, alinhada) já vem vinculada");
        Project before = ProjectFile.copy(p);
        p.track("jg").clips.remove(p.clip("jg1"));
        LinkedAudio.follow(before, p);
        assertNotNull(p.clip("c1"), "apagar o áudio desvinculado não apaga o vídeo");
        // vincular de novo: aparece no linksOf com os desvinculados
        assertFalse(LinkedAudio.linksOf(ProjectFile.parse(v12(",\"unlinked\":true"), new ArrayList<>()), "c1", true).isEmpty());
    }

    @Test
    void apagarTudoNestePedacoPuxaTodasAsFaixas() {
        Project p = ProjectFile.parse(v12(""), new ArrayList<>());
        int n = ClipEdit.deleteRange(p, 0, 3000); // o pedaço do c1
        assertEquals(4, n, "saem c1, jg1, vz1 e o pedaço da música que estava ali");
        assertNull(p.clip("c1"));
        assertNull(p.clip("jg1"));
        assertNull(p.clip("vz1"));
        assertEquals(0L, p.clip("jg2").timelineStartMs, "o som do jogo seguinte encosta");
        assertEquals(0L, p.clip("vz2").timelineStartMs, "a voz seguinte também");
        assertEquals(1000L, p.clip("x1").timelineStartMs, "o texto anda junto (4 s → 1 s)");
        Project.Clip mu = p.track("mus").clips.get(p.track("mus").clips.size() - 1);
        assertEquals(0L, mu.timelineStartMs, "a música que passava pelo pedaço foi cortada nele e o resto encostou");
        assertEquals(6000L, mu.durationMs(), "sobram 6 s da música");
        assertEquals(1500L, p.marker("k1").atMs, "o marcador anda junto");
    }

    @Test
    void dividirUmTextoGuardaOTextoNasDuasMetades() {
        Project p = ProjectFile.parse(v12(""), new ArrayList<>());
        List<String> made = ClipEdit.split(p, 4500, "x1");
        assertEquals(1, made.size());
        Project.Clip b = p.clip(made.get(0));
        assertNotNull(b.text, "a 2ª metade continua sendo texto");
        assertEquals("oi", b.text.content);
        assertEquals(500L, p.clip("x1").durationMs());
        assertEquals(1000L, b.durationMs());
        String out = ProjectFile.toJson(p);
        var errs = FormatV2Test.problems(out).stream().filter(Problem::isError).filter(x -> !x.toString().contains("mídia não encontrada")).toList();
        assertTrue(errs.isEmpty(), errs.toString());
    }
}
