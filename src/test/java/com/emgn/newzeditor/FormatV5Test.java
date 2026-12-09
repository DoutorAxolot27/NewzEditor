package com.emgn.newzeditor;

import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.ProjectDiff;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Formato v5: marcadores (pedidos deixados na timeline para a IA). */
class FormatV5Test {

    static String v5(String markers) {
        return FormatV4Test.v4("", "")
                .replace("\"formatVersion\":4", "\"formatVersion\":5")
                .replace("\"captions\":[]}", "\"captions\":[],\"markers\":[" + markers + "]}");
    }

    static final String TWO = """
        {"id":"k1","atMs":1500,"note":"põe um efeito de zoom aqui"},
        {"id":"k2","atMs":5000,"durationMs":2000,"note":"deixa mais baixo para virar meme","done":true,"reply":"volume do c2 em 30 %"}""";

    @Test
    void marcadoresIdaEVolta() throws Exception {
        String json = v5(TWO);
        var errors = FormatV2Test.schema("newzeditor-projeto.v5.schema.json").validate(new ObjectMapper().readTree(json));
        assertTrue(errors.isEmpty(), errors.toString());
        List<Problem> pr = FormatV2Test.problems(json);
        assertTrue(pr.stream().filter(x -> x.kind() != Problem.Kind.MEDIA_MISSING).noneMatch(Problem::isError), pr.toString());

        Project p = ProjectFile.parse(json, new ArrayList<>());
        assertEquals(2, p.markers.size());
        Project.Marker k1 = p.marker("k1"), k2 = p.marker("k2");
        assertEquals(1500, k1.atMs);
        assertNull(k1.durationMs);
        assertFalse(k1.done);
        assertEquals(2000L, k2.durationMs);
        assertTrue(k2.done);
        assertEquals("volume do c2 em 30 %", k2.reply);

        String out = ProjectFile.toJson(p);
        assertEquals(out, ProjectFile.toJson(ProjectFile.parse(out, new ArrayList<>())));
        assertTrue(out.contains("\"formatVersion\": " + Project.FORMAT_VERSION), out);
        assertFalse(out.contains("\"done\": false"), "done só aparece quando é true");
        assertTrue(FormatV2Test.schema("newzeditor-projeto.v8.schema.json").validate(new ObjectMapper().readTree(out)).isEmpty());
        // sem marcadores, a lista nem aparece
        p.markers.clear();
        assertFalse(ProjectFile.toJson(p).contains("markers"));
    }

    @Test
    void errosQueAIAPodeCometer() {
        String inV4 = FormatV2Test.problems(v5(TWO).replace("\"formatVersion\":5", "\"formatVersion\":4")).toString();
        assertTrue(inV4.contains("campo desconhecido \"markers\""), inV4);
        String bad = FormatV2Test.problems(v5("""
            {"id":"k1","atMs":-5,"note":"  "},{"id":"k1","atMs":100,"note":"x","durationMs":0,"feito":true},{"id":"k3","note":"sem instante"}""")).toString();
        assertTrue(bad.contains("o pedido (note) está vazio"), bad);
        assertTrue(bad.contains("atMs não pode ser negativo"), bad);
        assertTrue(bad.contains("durationMs precisa ser maior que 0"), bad);
        assertTrue(bad.contains("campo desconhecido \"feito\""), bad);
        assertTrue(bad.contains("k1"), bad);
        assertTrue(bad.contains("atMs"), bad);
        String late = FormatV2Test.problems(v5("{\"id\":\"k1\",\"atMs\":999000,\"note\":\"x\"}")).toString();
        assertTrue(late.contains("depois do fim do vídeo"), late);
    }

    @Test
    void abaMudancasContaOQueFoiFeito() {
        Project before = ProjectFile.parse(v5(TWO), new ArrayList<>());
        Project after = ProjectFile.copy(before);
        after.marker("k1").done = true;
        after.marker("k1").reply = "zoom de 1,2× no c1";
        after.markers.remove(after.marker("k2"));
        String diff = String.join("\n", ProjectDiff.describe(before, after));
        assertTrue(diff.contains("Marcador k1 feito: zoom de 1,2× no c1"), diff);
        assertTrue(diff.contains("Marcador k2 removido"), diff);
    }

    @Test
    void projetoV4ViraV5AoSalvarGuardandoOOriginal(@TempDir Path tmp) throws Exception {
        Path dir = ProjectCoreTest.copyExample(tmp);
        Path file = dir.resolve("projeto.newz.json");
        String original = Files.readString(file, StandardCharsets.UTF_8);
        int v = ProjectFile.versionOf(original);
        Project p = ProjectFile.read(file, MediaProbe.ffprobe()).project();
        Project.Marker m = new Project.Marker();
        m.id = "k1"; m.atMs = 1000; m.note = "teste";
        p.markers.add(m);
        ProjectFile.save(p, file, MediaProbe.ffprobe());
        assertEquals(Project.FORMAT_VERSION, ProjectFile.versionOf(Files.readString(file, StandardCharsets.UTF_8)));
        if (v < Project.FORMAT_VERSION) assertEquals(original, Files.readString(ProjectFile.backupPath(file, v), StandardCharsets.UTF_8), "original guardado como .v" + v + ".bak");
        assertEquals("teste", ProjectFile.read(file, MediaProbe.ffprobe()).project().marker("k1").note);
    }
}
