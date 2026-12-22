package com.emgn.newzeditor;

import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class ProjectCoreTest {
    static final Path ROOT = Path.of(System.getProperty("newz.root", "."));
    static final Path EXAMPLE_DIR = ROOT.resolve("exemplos/corte-simples");
    static final Path EXAMPLE = EXAMPLE_DIR.resolve("projeto.newz.json");
    static final Path SCHEMA = ROOT.resolve("formato/newzeditor-projeto.v2.schema.json");

    @Test
    void exemploPassaNoEsquemaJson() throws Exception {
        JsonSchemaFactory f = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
        JsonSchema schema;
        try (InputStream in = Files.newInputStream(SCHEMA)) { schema = f.getSchema(in); }
        Set<ValidationMessage> errors = schema.validate(new ObjectMapper().readTree(EXAMPLE.toFile()));
        assertTrue(errors.isEmpty(), errors.toString());

        // e o esquema pega erro de digitação de IA
        String typo = Files.readString(EXAMPLE).replace("\"sourceInMs\": 7000", "\"sourceIn\": 7000");
        assertFalse(schema.validate(new ObjectMapper().readTree(typo)).isEmpty());
    }

    @Test
    void exemploAbreSemProblemasComDuracaoReal() throws Exception {
        ProjectFile.Loaded l = ProjectFile.read(EXAMPLE, MediaProbe.ffprobe());
        assertTrue(l.problems().isEmpty(), l.problems().toString());
        assertEquals(2, l.project().clips.size());
    }

    @Test
    void timelinePulaOTrechoDoMeio() throws Exception {
        Project p = ProjectFile.read(EXAMPLE, MediaProbe.none()).project();
        Timeline tl = new Timeline(p);
        assertEquals(9000, tl.totalMs());
        assertEquals(4000, tl.clipStartMs(1));
        // 3999 ms ainda é o 1º trecho; 4000 ms já é o 7000 ms do original
        assertEquals(new Timeline.Position(0, 3999), tl.locate(3999));
        assertEquals(new Timeline.Position(1, 7000), tl.locate(4000));
        // legenda logo após o corte
        Project.Caption t1 = p.captions.get(0);
        assertEquals(4200, tl.captionStartMs(t1));
        assertEquals(new Timeline.Position(1, 7200), tl.locate(4200));
    }

    @Test
    void salvarEReabrirMantemOAjusteNoMesmoInstante(@TempDir Path tmp) throws Exception {
        Path dir = copyExample(tmp);
        Path file = dir.resolve("projeto.newz.json");
        Project p = ProjectFile.read(file, MediaProbe.ffprobe()).project();
        p.captions.get(0).text = "Ajustado no editor";
        p.captions.get(0).startMs = 500;
        p.clips.get(1).sourceInMs = 6500;
        List<Problem> saveProblems = ProjectFile.save(p, file, MediaProbe.ffprobe());
        assertTrue(saveProblems.isEmpty(), saveProblems.toString());

        ProjectFile.Loaded again = ProjectFile.read(file, MediaProbe.ffprobe());
        assertTrue(again.problems().isEmpty(), again.problems().toString());
        Project q = again.project();
        Timeline tl = new Timeline(q);
        assertEquals("Ajustado no editor", q.captions.get(0).text);
        assertEquals(4500, tl.captionStartMs(q.captions.get(0)));
        assertEquals(new Timeline.Position(1, 7000), tl.locate(4500));
        assertEquals(9500, tl.totalMs());
        // mídia intacta
        assertEquals(Files.size(EXAMPLE_DIR.resolve("midia/clipe-teste.mp4")), Files.size(dir.resolve("midia/clipe-teste.mp4")));
    }

    @Test
    void salvarComCorteInvalidoNaoGravaEApontaOTrecho(@TempDir Path tmp) throws Exception {
        Path dir = copyExample(tmp);
        Path file = dir.resolve("projeto.newz.json");
        String before = Files.readString(file);
        Project p = ProjectFile.read(file, MediaProbe.ffprobe()).project();
        p.clips.get(1).sourceOutMs = 13000; // mídia tem 12000
        List<Problem> pr = ProjectFile.save(p, file, MediaProbe.ffprobe());
        assertTrue(pr.stream().anyMatch(x -> x.isError() && x.where().equals("tracks[0] (v1).clips[1] (c2)")), pr.toString());
        assertEquals(before, Files.readString(file));
    }

    @Test
    void errosComunsDeIA() {
        String base = """
            {"format":"newzeditor-project","formatVersion":1,"timeUnit":"ms",
             "media":[{"id":"m1","path":"C:\\\\videos\\\\a.mp4"}],
             "clips":[{"id":"c1","mediaId":"m9","sourceInMs":2.5,"sourceOutMs":1000,"inicio":0}],
             "captions":[{"id":"t1","clipId":"c1","startMs":0,"endMs":5000,"text":"x"}]}
            """;
        List<Problem> pr = new ArrayList<>();
        ProjectFile.parse(base, pr);
        String all = pr.toString();
        assertTrue(all.contains("campo desconhecido \"inicio\""), all);
        assertTrue(all.contains("milissegundos inteiros"), all);

        List<Problem> json = new ArrayList<>();
        assertNull(ProjectFile.parse("{\"format\": 1,}", json));
        assertEquals(Problem.Kind.JSON, json.get(0).kind());
    }

    @Test
    void midiaQueMudouDePastaEhDetectada(@TempDir Path tmp) throws Exception {
        Path dir = copyExample(tmp);
        Files.move(dir.resolve("midia"), dir.resolve("outra-pasta"));
        ProjectFile.Loaded l = ProjectFile.read(dir.resolve("projeto.newz.json"), MediaProbe.ffprobe());
        assertTrue(l.problems().stream().anyMatch(x -> x.kind() == Problem.Kind.MEDIA_MISSING));
    }

    public static Path copyExample(Path tmp) throws Exception {
        Path dir = tmp.resolve("proj");
        Files.createDirectories(dir.resolve("midia"));
        Files.copy(EXAMPLE, dir.resolve("projeto.newz.json"));
        Files.copy(EXAMPLE_DIR.resolve("midia/clipe-teste.mp4"), dir.resolve("midia/clipe-teste.mp4"));
        return dir;
    }
}
