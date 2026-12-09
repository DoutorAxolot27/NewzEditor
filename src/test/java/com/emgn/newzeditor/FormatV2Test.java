package com.emgn.newzeditor;

import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.ProjectDiff;
import com.emgn.newzeditor.model.Timeline;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** F1: formato v2 com faixas, saída e volume; projetos v1 continuam abrindo. */
class FormatV2Test {
    static final Path V1 = ProjectCoreTest.ROOT.resolve("src/test/resources/exemplo-v1.newz.json");

    static JsonSchema schema(String name) throws Exception {
        try (InputStream in = Files.newInputStream(ProjectCoreTest.ROOT.resolve("formato/" + name))) {
            return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(in);
        }
    }

    /** Projeto v2 com a faixa principal do exemplo e o que vier em extra (JSON das faixas extras). */
    static String v2(String extraTracks, String extraRoot) {
        return """
            {"format":"newzeditor-project","formatVersion":2,"timeUnit":"ms",%s
             "media":[{"id":"m1","path":"midia/clipe-teste.mp4"}],
             "tracks":[
               {"id":"v1","kind":"video","main":true,"clips":[
                 {"id":"c1","mediaId":"m1","sourceInMs":0,"sourceOutMs":4000},
                 {"id":"c2","mediaId":"m1","sourceInMs":7000,"sourceOutMs":12000}]}%s],
             "captions":[{"id":"t1","clipId":"c2","startMs":200,"endMs":2500,"text":"Oi"}]}
            """.formatted(extraRoot, extraTracks);
    }

    static List<Problem> problems(String json) {
        List<Problem> pr = new ArrayList<>();
        Project p = ProjectFile.parse(json, pr);
        if (p != null) pr.addAll(com.emgn.newzeditor.io.ProjectValidator.validate(p, ProjectCoreTest.EXAMPLE_DIR, MediaProbe.ffprobe()));
        return pr;
    }

    @Test
    void projetoV1AbreIgualEViraV2AoSalvarGuardandoOOriginal(@TempDir Path tmp) throws Exception {
        assertTrue(schema("newzeditor-projeto.v1.schema.json").validate(new ObjectMapper().readTree(V1.toFile())).isEmpty());
        Path dir = ProjectCoreTest.copyExample(tmp);
        Path file = dir.resolve("projeto.newz.json");
        Files.copy(V1, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        String original = Files.readString(file);

        ProjectFile.Loaded l = ProjectFile.read(file, MediaProbe.ffprobe());
        assertTrue(l.problems().isEmpty(), l.problems().toString());
        Project p = l.project();
        assertEquals(1, p.tracks.size());
        assertSame(p.main, p.tracks.get(0));
        assertEquals(2, p.clips.size());
        assertEquals(4200, new Timeline(p).captionStartMs(p.captions.get(0)));

        assertTrue(ProjectFile.save(p, file, MediaProbe.ffprobe()).isEmpty());
        Path bak = ProjectFile.backupPath(file, 1);
        assertEquals(original, Files.readString(bak), "o v1 original fica guardado");
        assertEquals(Project.FORMAT_VERSION, ProjectFile.versionOf(Files.readString(file)));
        assertTrue(schema("newzeditor-projeto.v9.schema.json").validate(new ObjectMapper().readTree(file.toFile())).isEmpty());

        // salvar de novo não troca o .bak
        p.title = "outro";
        ProjectFile.save(p, file, MediaProbe.ffprobe());
        assertEquals(original, Files.readString(bak));
        Project q = ProjectFile.read(file, MediaProbe.none()).project();
        assertEquals(4200, new Timeline(q).captionStartMs(q.captions.get(0)));
    }

    @Test
    void faixasExtrasSaidaEVolumeIdaEVolta() throws Exception {
        String json = v2("""
               ,               {"id":"a1","kind":"audio","label":"Música","volume":0.5,"muted":true,"clips":[
                 {"id":"s1","mediaId":"m1","timelineStartMs":1000,"sourceInMs":0,"sourceOutMs":9500,"volume":0.8}]},
               {"id":"v2","kind":"video","hidden":true,"locked":true,"clips":[
                 {"id":"o1","mediaId":"m1","timelineStartMs":2000,"sourceInMs":0,"sourceOutMs":1000}]}""",
                "\"output\":{\"width\":1080,\"height\":1920,\"fps\":29.97},");
        assertTrue(schema("newzeditor-projeto.v2.schema.json").validate(new ObjectMapper().readTree(json)).isEmpty());
        List<Problem> pr = problems(json);
        assertTrue(pr.stream().noneMatch(Problem::isError), pr.toString());
        assertTrue(pr.stream().noneMatch(x -> x.message().contains("ainda não")), "M3: as faixas extras entram no MP4, sem aviso: " + pr);

        Project p = ProjectFile.parse(json, new ArrayList<>());
        assertEquals(3, p.tracks.size());
        assertEquals("a1", p.trackOf(p.clip("s1")).id);
        Timeline tl = new Timeline(p);
        assertEquals(9000, tl.mainTotalMs());
        assertEquals(10500, tl.totalMs(), "a música passa do fim do vídeo");
        assertEquals(2000, tl.clipStartMs("o1"));

        // ida e volta sem perder nada
        String again = ProjectFile.toJson(ProjectFile.parse(ProjectFile.toJson(p), new ArrayList<>()));
        assertEquals(ProjectFile.toJson(p), again);
        Project q = ProjectFile.parse(again, new ArrayList<>());
        assertEquals(1080, q.output.width);
        assertEquals(29.97, q.output.fps, 1e-9);
        assertEquals(0.5, q.track("a1").volume, 1e-9);
        assertTrue(q.track("a1").muted);
        assertTrue(q.track("v2").hidden && q.track("v2").locked);
        assertEquals(0.8, q.clip("s1").volume, 1e-9);
        // faixas livres (v4): o áudio fica abaixo da principal (antes dela na lista), o vídeo por cima depois
        assertEquals(java.util.List.of("a1", "v1", "v2"), q.tracks.stream().map(t -> t.id).toList());
        assertSame(q.main, q.tracks.get(1));
        assertNull(q.track("a1").label, "o nome automático \"Música\" sai");

        // a aba Mudanças conta o que mudou nas faixas
        q.clip("s1").timelineStartMs = 1500L;
        q.track("a1").muted = false;
        String diff = String.join("\n", ProjectDiff.describe(p, q));
        assertTrue(diff.contains("Trecho s1: posição 1000 → 1500"), diff);
        assertTrue(diff.contains("Faixa a1: mudo true → false"), diff);
    }

    @Test
    void errosDeFaixaQueAIAPodeCometer() {
        String all = problems(v2("""
               ,               {"id":"a1","kind":"audio","clips":[
                 {"id":"s1","mediaId":"m1","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":3000},
                 {"id":"s2","mediaId":"m1","timelineStartMs":2000,"sourceInMs":0,"sourceOutMs":3000},
                 {"id":"s3","mediaId":"m1","sourceInMs":0,"sourceOutMs":1000,"volume":3}]},
               {"id":"x1","kind":"musica","main":true,"clips":[]},
               {"id":"c1","kind":"video","clips":[]}""",
                "\"output\":{\"width\":1081,\"height\":1920,\"fps\":0},")).toString();
        assertTrue(all.contains("não podem se sobrepor"), all);
        assertTrue(all.contains("precisa de \"timelineStartMs\""), all);
        assertTrue(all.contains("volume precisa ficar entre 0"), all);
        assertTrue(all.contains("só uma faixa pode ter \"main\": true"), all);
        assertTrue(all.contains("kind \"musica\" não existe"), all);
        assertTrue(all.contains("width precisa ser par"), all);
        assertTrue(all.contains("fps precisa ficar entre"), all);

        String main = problems(v2("", "").replace("\"sourceInMs\":0,\"sourceOutMs\":4000",
                "\"timelineStartMs\":0,\"sourceInMs\":0,\"sourceOutMs\":4000")).toString();
        assertTrue(main.contains("na faixa principal a posição é calculada"), main);

        String noMain = problems(v2("", "").replace("\"main\":true,", "")).toString();
        assertTrue(noMain.contains("falta a faixa principal"), noMain);

        String clipsNoV2 = problems(v2("", "").replace("\"tracks\"", "\"clips\"")).toString();
        assertTrue(clipsNoV2.contains("campo desconhecido \"clips\""), clipsNoV2);
        assertTrue(clipsNoV2.contains("falta a lista \"tracks\""), clipsNoV2);

        String future = problems(v2("", "").replace("\"formatVersion\":2", "\"formatVersion\":10")).toString();
        assertTrue(future.contains("entende as versões 1 a 9"), future);
    }

    @Test
    void legendaPresaAUmTrechoDeOutraFaixa() {
        String json = v2("""
               ,               {"id":"v2","kind":"video","clips":[
                 {"id":"o1","mediaId":"m1","timelineStartMs":6000,"sourceInMs":0,"sourceOutMs":2000}]}""", "")
                .replace("\"clipId\":\"c2\",\"startMs\":200", "\"clipId\":\"o1\",\"startMs\":500")
                .replace("\"endMs\":2500", "\"endMs\":1500");
        Project p = ProjectFile.parse(json, new ArrayList<>());
        assertEquals(6500, new Timeline(p).captionStartMs(p.captions.get(0)));
        assertTrue(problems(json).stream().noneMatch(Problem::isError), problems(json).toString());
    }
}
