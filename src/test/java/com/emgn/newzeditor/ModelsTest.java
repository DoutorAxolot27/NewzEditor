package com.emgn.newzeditor;

import com.emgn.newzeditor.io.Models;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** M5: salvar itens como modelo e pôr o modelo em outro projeto. */
class ModelsTest {

    @TempDir Path tmp;

    private Path projectDir(String name) throws IOException {
        Path d = tmp.resolve(name);
        Files.createDirectories(d.resolve("midia"));
        Files.write(d.resolve("midia/clipe-teste.mp4"), new byte[]{1, 2, 3, 4});
        return d;
    }

    private static void valid(Project p) throws Exception {
        String json = ProjectFile.toJson(p);
        assertTrue(FormatV2Test.schema("newzeditor-projeto.v4.schema.json").validate(new ObjectMapper().readTree(json)).isEmpty(), json);
        List<Problem> pr = new ArrayList<>();
        ProjectFile.parse(json, pr);
        assertTrue(pr.stream().noneMatch(Problem::isError), pr.toString());
    }

    @Test
    void salvaEPoeEmOutroProjeto() throws Exception {
        Path src = projectDir("origem");
        Project p = ProjectFile.parse(FormatV3Test.v3(FormatV3Test.TITLE, FormatV3Test.MUSIC, FormatV3Test.GROUPS), new ArrayList<>());
        Models models = new Models(tmp.resolve("modelos"));

        // a principal fica de fora; texto (500..3500) e música (500..3500) viram um modelo de 3 s que começa no 0
        Models.Model m = models.save("Abertura Legal", p, src, List.of("x1", "s1", "c1"));
        assertEquals("Abertura Legal", m.name());
        assertEquals(2, m.items());
        assertEquals(3000, m.durationMs());
        assertEquals(tmp.resolve("modelos/abertura-legal/modelo.newz.json"), m.file());
        assertTrue(Files.isRegularFile(tmp.resolve("modelos/abertura-legal/midia/clipe-teste.mp4")), "a mídia é copiada");
        assertEquals(0, m.project().clip("x1").timelineStartMs);
        assertEquals("Abertura Legal", m.project().groups.get(0).label);
        assertTrue(m.project().clips.isEmpty());
        valid(m.project());
        assertEquals(List.of("Abertura Legal"), models.list().stream().map(Models.Model::name).toList());
        assertThrows(IOException.class, () -> models.save("Só a principal", p, src, List.of("c1")));

        // pôr no cursor (2 s) de outro projeto: mídia copiada, IDs novos, texto na faixa de texto livre, bloco com o nome
        Path dst = projectDir("destino");
        Project q = ProjectFile.parse(FormatV3Test.v3("", "", ""), new ArrayList<>());
        Map<String, String> paths = Models.copyMedia(m, dst);
        assertEquals("midia/clipe-teste.mp4", paths.get("m1"), "mídia igual já estava lá: reaproveita");
        List<String> ids = Models.insert(q, m, paths, 2000);
        assertEquals(List.of("c3", "x1"), ids); // na ordem das faixas: a música (atrás da principal) vem antes
        assertEquals(2000, q.clip("x1").timelineStartMs);
        assertEquals("tx1", q.trackOf(q.clip("x1")).id);
        assertEquals("m1", q.clip("c3").mediaId);
        String g = q.clip("x1").groupId;
        assertNotNull(g);
        assertEquals("Abertura Legal", q.group(g).label);
        valid(q);

        // de novo no mesmo lugar: não sobrepõe, vai para faixas novas e outro bloco
        int tracks = q.tracks.size();
        List<String> again = Models.insert(q, m, paths, 2000);
        assertEquals(2, again.size());
        assertEquals(tracks + 2, q.tracks.size());
        assertNotEquals(g, q.clip(again.get(0)).groupId);
        valid(q);

        // trocar e apagar
        assertTrue(models.exists("abertura legal"));
        models.save("Abertura Legal", p, src, List.of("x1"));
        assertEquals(1, models.list().get(0).items());
        models.delete(models.list().get(0));
        assertTrue(models.list().isEmpty());
        assertFalse(Files.exists(tmp.resolve("modelos/abertura-legal")));
    }
}
