package com.emgn.newzeditor;

import com.emgn.newzeditor.io.MediaPaths;
import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.io.ProjectStore;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Menu inicial e mídias de qualquer pasta ou disco. */
class ProjectStoreTest {
    static final Path CLIP = ProjectCoreTest.EXAMPLE_DIR.resolve("midia/clipe-teste.mp4");
    /** Projetos ficam no disco do código (E:); a mídia "de fora" fica na pasta temporária (normalmente C:). */
    Path projects;
    @TempDir Path outside;

    @BeforeEach
    void setUp() throws Exception {
        projects = ProjectCoreTest.ROOT.resolve("build/teste-projetos");
        deleteTree(projects);
        Files.createDirectories(projects);
    }

    @AfterEach
    void tearDown() throws Exception { deleteTree(projects); }

    @Test
    void nomeDaPasta() {
        assertEquals("meu-video-1", ProjectStore.slug("Meu Vídeo #1"));
        assertEquals("acao-reacao", ProjectStore.slug("  Ação & Reação "));
        assertEquals("projeto", ProjectStore.slug("###"));
    }

    @Test
    void novoProjetoVazioAbreESalva() throws Exception {
        Path f = ProjectStore.create(projects, "Meu Vídeo");
        Path f2 = ProjectStore.create(projects, "Meu Vídeo");
        assertEquals(projects.resolve("meu-video/projeto.newz.json"), f);
        assertEquals(projects.resolve("meu-video-2/projeto.newz.json"), f2);
        assertTrue(Files.isDirectory(f.getParent().resolve("midia")));

        ProjectFile.Loaded l = ProjectFile.read(f, MediaProbe.ffprobe());
        assertFalse(l.hasErrors(), l.problems().toString());
        assertTrue(l.problems().stream().anyMatch(p -> !p.isError() && p.message().contains("projeto vazio")));
        assertEquals("Meu Vídeo", l.project().title);
        assertTrue(ProjectFile.save(l.project(), f, MediaProbe.ffprobe()).stream().noneMatch(Problem::isError));
    }

    @Test
    void midiaDeOutroDiscoECopiadaParaOProjeto() throws Exception {
        Path src = outside.resolve("meu clipe.mp4");
        Files.copy(CLIP, src);
        Path f = ProjectStore.create(projects, "Teste");
        Path dir = f.getParent();
        System.out.println("projeto em " + dir.getRoot() + " · mídia em " + src.getRoot());

        String path = ProjectStore.importMedia(dir, src, ProjectStore.ImportMode.COPY);
        assertEquals("midia/meu clipe.mp4", path);
        assertEquals(Files.size(src), Files.size(dir.resolve("midia/meu clipe.mp4")));
        assertTrue(Files.exists(src), "o original continua onde estava");

        // a mesma mídia de novo: reaproveita, não duplica
        assertEquals(path, ProjectStore.importMedia(dir, src, ProjectStore.ImportMode.COPY));
        // outro arquivo com o mesmo nome: ganha -2
        Path other = outside.resolve("x").resolve("meu clipe.mp4");
        Files.createDirectories(other.getParent());
        Files.writeString(other, "outro conteúdo");
        assertEquals("midia/meu clipe-2.mp4", ProjectStore.importMedia(dir, other, ProjectStore.ImportMode.COPY));

        // dentro do projeto: só o caminho relativo
        assertEquals("midia/meu clipe.mp4", ProjectStore.importMedia(dir, dir.resolve("midia/meu clipe.mp4"), ProjectStore.ImportMode.KEEP));
    }

    @Test
    void midiaUsadaDeOndeEstaFuncionaComAviso() throws Exception {
        Path src = outside.resolve("longe.mp4");
        Files.copy(CLIP, src);
        Path f = ProjectStore.create(projects, "Teste");
        Path dir = f.getParent();
        String path = ProjectStore.importMedia(dir, src, ProjectStore.ImportMode.KEEP);
        assertTrue(MediaPaths.isAbsolute(path), path);
        assertFalse(path.contains("\\"), path);
        assertEquals(src.toAbsolutePath().normalize(), MediaPaths.resolve(dir, path));
        assertFalse(Files.exists(dir.resolve("midia/longe.mp4")), "não copia");

        Project p = ProjectFile.read(f, MediaProbe.none()).project();
        Project.Media m = new Project.Media();
        m.id = "m1"; m.path = path;
        p.media.add(m);
        Project.Clip c = new Project.Clip();
        c.id = "c1"; c.mediaId = "m1"; c.sourceInMs = 0; c.sourceOutMs = 5000;
        p.clips.add(c);
        List<Problem> pr = ProjectFile.save(p, f, MediaProbe.ffprobe());
        assertTrue(pr.stream().noneMatch(Problem::isError), pr.toString());
        assertTrue(pr.stream().anyMatch(x -> x.message().contains("só funciona neste computador")), pr.toString());
        // e reabre igual
        assertEquals(path, ProjectFile.read(f, MediaProbe.none()).project().media.get(0).path);
    }

    @Test
    void listaEDescreveProjetos() throws Exception {
        Path a = ProjectStore.create(projects, "Primeiro");
        Path b = ProjectStore.create(projects.resolve("subpasta"), "Segundo");
        Files.copy(ProjectCoreTest.EXAMPLE, a, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.createDirectories(a.getParent().resolve("midia"));
        Files.copy(CLIP, a.getParent().resolve("midia/clipe-teste.mp4"));
        List<Path> found = ProjectStore.scan(projects);
        assertEquals(2, found.size(), found.toString());
        ProjectStore.Entry e = ProjectStore.describe(a);
        assertEquals("Corte simples (exemplo)", e.title());
        assertEquals(9000, e.durationMs());
        assertEquals(2, e.clips());
        assertEquals("Segundo", ProjectStore.describe(b).title());
        Path cover = ProjectStore.cover(a);
        assertNotNull(cover);
        assertTrue(Files.size(cover) > 1000);
        assertNull(ProjectStore.cover(b), "projeto vazio não tem capa");
    }

    static void deleteTree(Path dir) throws Exception {
        if (!Files.exists(dir)) return;
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
        }
    }
}
