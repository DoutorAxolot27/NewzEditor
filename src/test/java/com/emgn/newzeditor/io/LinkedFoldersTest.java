package com.emgn.newzeditor.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Pastas vinculadas: gravar, ler de novo, listar subpastas e mídias, e a lista para a IA. */
class LinkedFoldersTest {

    @Test
    void vinculaLeDeNovoEDesvincula(@TempDir Path tmp) throws Exception {
        Path musicas = Files.createDirectories(tmp.resolve("Músicas"));
        Path file = tmp.resolve(LinkedFolders.FILE);
        LinkedFolders lf = new LinkedFolders(file);
        assertTrue(lf.folders().isEmpty());
        assertTrue(lf.add(musicas));
        assertFalse(lf.add(musicas), "a mesma pasta não entra duas vezes");

        LinkedFolders again = new LinkedFolders(file);
        assertEquals(1, again.folders().size());
        assertEquals("Músicas", again.folders().get(0).name());
        assertFalse(again.folders().get(0).path().contains("\\"), "caminho com /");
        assertEquals(musicas.toAbsolutePath().normalize(), again.folders().get(0).dir().toAbsolutePath().normalize());

        again.remove(again.folders().get(0));
        assertTrue(new LinkedFolders(file).folders().isEmpty());
    }

    @Test
    void listaPastasPrimeiroESoMidias(@TempDir Path tmp) throws Exception {
        Path dir = Files.createDirectories(tmp.resolve("m"));
        Files.createDirectories(dir.resolve("Calmas"));
        Files.createDirectories(dir.resolve(".escondida"));
        Files.writeString(dir.resolve("b.mp3"), "x");
        Files.writeString(dir.resolve("A.wav"), "x");
        Files.writeString(dir.resolve("notas.txt"), "x");
        Files.writeString(dir.resolve("Calmas").resolve("piano.m4a"), "x");
        List<String> names = LinkedFolders.children(dir).stream().map(p -> p.getFileName().toString()).toList();
        assertEquals(List.of("Calmas", "A.wav", "b.mp3"), names);

        LinkedFolders lf = new LinkedFolders(tmp.resolve(LinkedFolders.FILE));
        lf.add(dir);
        String cat = lf.catalog(100);
        assertTrue(cat.contains("Calmas/") && cat.contains("piano.m4a") && cat.contains("b.mp3"), cat);
        assertFalse(cat.contains("notas.txt"), cat);
    }

    @Test
    void arquivoComDefeitoNaoQuebra(@TempDir Path tmp) throws Exception {
        Path file = tmp.resolve(LinkedFolders.FILE);
        Files.writeString(file, "{ isto não é json");
        assertTrue(new LinkedFolders(file).folders().isEmpty());
    }
}
