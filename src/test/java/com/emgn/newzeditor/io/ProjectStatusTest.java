package com.emgn.newzeditor.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Marca "editado, falta exportar" do menu inicial e a pasta em que as janelas de arquivo abrem. */
class ProjectStatusTest {
    @TempDir Path dir;

    @Test
    void marcaEDesmarca() throws Exception {
        Path a = dir.resolve("a.newz.json"), b = dir.resolve("b.newz.json");
        assertEquals(ProjectStatus.TO_EDIT, ProjectStatus.of(a), "sem marca: falta editar");
        ProjectStatus.set(a, ProjectStatus.EDITED);
        ProjectStatus.set(b, ProjectStatus.EXPORTED);
        assertEquals(ProjectStatus.EDITED, ProjectStatus.of(a));
        assertEquals(ProjectStatus.EXPORTED, ProjectStatus.of(b), "dois projetos na mesma pasta não se misturam");
        ProjectStatus.set(a, ProjectStatus.TO_EDIT);
        assertEquals(ProjectStatus.TO_EDIT, ProjectStatus.of(a));
        assertEquals(ProjectStatus.EXPORTED, ProjectStatus.of(b));
        ProjectStatus.set(b, ProjectStatus.TO_EDIT);
        assertFalse(Files.exists(dir.resolve(ProjectStatus.FILE)), "ninguém marcado: o arquivo some");
    }

    @Test
    void arquivoEstragadoNaoAtrapalha() throws Exception {
        Path a = dir.resolve("a.newz.json");
        for (String bad : new String[]{"", "[1]", "{\"a.newz.json\": {}}", "{\"a.newz.json\": \"outra\"}", "{{"}) {
            Files.writeString(dir.resolve(ProjectStatus.FILE), bad);
            assertEquals(ProjectStatus.TO_EDIT, ProjectStatus.of(a), bad);
        }
        ProjectStatus.set(a, ProjectStatus.EDITED);
        assertEquals(ProjectStatus.EDITED, ProjectStatus.of(a));
    }

    @Test
    void ultimaPastaOuVideos() throws Exception {
        Path videos = Files.createDirectories(dir.resolve("Videos")), last = Files.createDirectories(dir.resolve("gravacoes"));
        Path editor = Files.createDirectories(dir.resolve("editor")), inside = Files.createDirectories(editor.resolve("projetos/x/midia"));
        assertEquals(last, StartFolder.pick(last.toString(), editor, videos), "a última usada");
        assertEquals(videos, StartFolder.pick("", editor, videos), "nunca usou: Vídeos");
        assertEquals(videos, StartFolder.pick(null, null, videos));
        assertEquals(videos, StartFolder.pick(dir.resolve("sumiu").toString(), editor, videos), "a última não existe mais");
        assertEquals(videos, StartFolder.pick(inside.toString(), editor, videos), "a pasta do projeto não vale como última");
        assertEquals(inside, StartFolder.pick(inside.toString(), null, videos), "mas vale para abrir projeto");
        assertEquals(videos, StartFolder.pick("<>|?", editor, videos), "preferência estragada");
        assertTrue(Files.isDirectory(StartFolder.videos()));
    }

    @Test
    void lePastaVideosDoRegistro() {
        String home = System.getenv("USERPROFILE");
        if (home != null) assertEquals(Path.of(home, "Videos"), StartFolder.parse("\r\nHKEY_CURRENT_USER\\X\r\n    My Video    REG_EXPAND_SZ    %USERPROFILE%\\Videos\r\n\r\n"));
        assertEquals(Path.of("D:/Meus Vídeos"), StartFolder.parse("    My Video    REG_SZ    D:\\Meus Vídeos\r\n"));
        assertNull(StartFolder.parse("ERRO: o sistema não encontrou a chave"));
    }
}
