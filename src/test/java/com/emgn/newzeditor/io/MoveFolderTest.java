package com.emgn.newzeditor.io;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Levar os projetos para outro disco: a pasta antiga só sai depois de a nova estar inteira. */
class MoveFolderTest {
    @TempDir Path tmp;
    private Path from, to;
    private final byte[] video = new byte[3_000_000];

    @BeforeEach void start() throws IOException {
        WorkFolder.useForTest(null);
        MoveFolder.copyForTest = true; // imita outro disco
        new Random(1).nextBytes(video);
        from = tmp.resolve("projetos");
        to = tmp.resolve("disco z/projetos");
        project("a");
        project("b");
        Files.writeString(from.resolve("LEIA-ME.txt"), "fica");
        Files.createDirectories(from.resolve("sem projeto"));
    }
    @AfterEach void end() { MoveFolder.copyForTest = false; DiskSpace.pretendForTest(null); }

    private Path project(String name) throws IOException {
        Path d = from.resolve(name);
        for (String x : List.of("midia", "exportado", ".newz-cache/previa", "vazia")) Files.createDirectories(d.resolve(x));
        Files.write(d.resolve("midia/v.mp4"), video);
        Files.writeString(d.resolve("projeto.newz.json"), "{\"path\": \"" + from.resolve("a").toString().replace('\\', '/') + "/midia/v.mp4\"}");
        Files.setLastModifiedTime(d.resolve("projeto.newz.json"), FileTime.fromMillis(1_700_000_000_000L));
        Files.writeString(d.resolve(".newz-cache/recuperar-projeto.newz.json"), "não salvo");
        Files.write(d.resolve(".newz-cache/previa/x-p5.mp4"), new byte[1000]);
        return d;
    }

    private MoveFolder.Result move() throws IOException { return MoveFolder.move(MoveFolder.inside(from), to, (n, a, b) -> { }, () -> false); }

    private void whole(Path d) throws IOException {
        assertArrayEquals(video, Files.readAllBytes(d.resolve("midia/v.mp4")));
        assertEquals(1_700_000_000_000L, Files.getLastModifiedTime(d.resolve("projeto.newz.json")).toMillis(), "a data não muda");
        assertEquals("não salvo", Files.readString(d.resolve(".newz-cache/recuperar-projeto.newz.json")));
        assertTrue(Files.isDirectory(d.resolve("vazia")));
    }

    @Test
    void levaConfereETiraDoLugarAntigo() throws Exception {
        assertEquals(List.of(from.resolve("a"), from.resolve("b")), MoveFolder.inside(from));
        MoveFolder.Result r = move();
        assertEquals(Map.of(from.resolve("a"), to.resolve("a"), from.resolve("b"), to.resolve("b")), r.moved());
        assertTrue(r.problems().isEmpty() && r.leftovers().isEmpty() && !r.cancelled(), r.toString());
        for (String n : List.of("a", "b")) {
            whole(to.resolve(n));
            assertFalse(Files.exists(to.resolve(n).resolve(".newz-cache/previa/x-p5.mp4")), "os de trabalho não vão");
            assertFalse(Files.exists(from.resolve(n)));
        }
        assertTrue(Files.exists(from.resolve("LEIA-ME.txt")) && Files.exists(from.resolve("sem projeto")));
        // b usava a mídia de a pelo caminho completo
        assertEquals(2, MoveFolder.relink(List.of(to.resolve("a/projeto.newz.json"), to.resolve("b/projeto.newz.json")), r.moved()));
        assertTrue(Files.readString(to.resolve("b/projeto.newz.json")).contains(to.resolve("a").toString().replace('\\', '/') + "/midia/v.mp4"));
        whole(to.resolve("b"));
    }

    @Test
    void mesmoDiscoSoTrocaDeLugar() throws Exception {
        MoveFolder.copyForTest = false;
        MoveFolder.Result r = move();
        assertEquals(2, r.moved().size());
        whole(to.resolve("a"));
        assertFalse(Files.exists(from.resolve("a")));
    }

    /** O menu inicial fazia a capa de um projeto na hora de levar, e ele ficava para trás. */
    @Test
    void arquivoAbertoPorUmInstanteNaoDeixaOProjetoParaTras() throws Exception {
        MoveFolder.copyForTest = false;
        java.io.FileInputStream open = new java.io.FileInputStream(from.resolve("b/midia/v.mp4").toFile());
        Thread t = new Thread(() -> { try { Thread.sleep(700); open.close(); } catch (Exception e) { } });
        t.start();
        MoveFolder.Result r = move();
        t.join();
        assertEquals(2, r.moved().size(), r.problems().toString());
        whole(to.resolve("b"));
    }

    @Test
    void nomeRepetidoNaoGravaPorCima() throws Exception {
        Files.createDirectories(to.resolve("a"));
        Files.writeString(to.resolve("a/outra coisa.txt"), "x");
        MoveFolder.Result r = move();
        assertEquals(to.resolve("a-2"), r.moved().get(from.resolve("a")));
        whole(to.resolve("a-2"));
        assertEquals("x", Files.readString(to.resolve("a/outra coisa.txt")));
    }

    @Test
    void cancelarNoMeioDeixaAAntigaInteiraESemPedacos() throws Exception {
        int[] n = {0};
        MoveFolder.Result r = MoveFolder.move(MoveFolder.inside(from), to, (x, a, b) -> n[0]++, () -> n[0] > 4);
        assertTrue(r.cancelled());
        assertTrue(r.moved().isEmpty(), r.moved().toString());
        whole(from.resolve("a"));
        whole(from.resolve("b"));
        try (var s = Files.list(to)) { assertEquals(0, s.count(), "nada pela metade no lugar novo"); }
    }

    @Test
    void semEspacoNemComeca() throws Exception {
        DiskSpace.pretendForTest(p -> 1_000_000);
        assertThrows(DiskSpace.FullException.class, this::move);
        whole(from.resolve("a"));
        assertFalse(Files.exists(to));
        DiskSpace.pretendForTest(null);
        assertThrows(IOException.class, () -> MoveFolder.move(MoveFolder.inside(from), from.resolve("a/dentro"), (n, a, b) -> { }, () -> false));
    }
}
