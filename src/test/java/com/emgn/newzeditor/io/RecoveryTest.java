package com.emgn.newzeditor.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.jupiter.api.Assertions.*;

class RecoveryTest {
    @TempDir Path tmp;

    @Test
    void guardaOfereceESomeDepoisDeSalvar() throws Exception {
        Path p = tmp.resolve("projeto.newz.json");
        Files.writeString(p, "salvo");
        Files.setLastModifiedTime(p, FileTime.fromMillis(System.currentTimeMillis() - 60_000));
        assertNull(Recovery.pending(p));
        Recovery.write(p, "não salvo", Recovery.generation());
        assertNotNull(Recovery.pending(p));
        assertEquals("não salvo", Recovery.read(p));
        assertEquals("salvo", Files.readString(p), "o projeto não é tocado");
        long old = Recovery.generation();
        Recovery.clear(p);
        assertNull(Recovery.pending(p));
        Recovery.write(p, "atrasado", old); // estava na fila quando o usuário salvou
        assertNull(Recovery.pending(p), "gravação atrasada não volta depois de salvar");
    }

    @Test
    void projetoMexidoDepoisNaoOfereceOAntigo() throws Exception {
        Path p = tmp.resolve("projeto.newz.json");
        Files.writeString(p, "x");
        Recovery.write(p, "antigo", Recovery.generation());
        Files.setLastModifiedTime(p, FileTime.fromMillis(System.currentTimeMillis() + 5_000)); // o Claude editou depois
        assertNull(Recovery.pending(p));
    }
}
