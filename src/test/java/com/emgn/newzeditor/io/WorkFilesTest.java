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

import static org.junit.jupiter.api.Assertions.*;

/** Limpeza dos arquivos de trabalho: só sai o que o editor refaz, e nunca o que não foi salvo. */
class WorkFilesTest {
    @TempDir Path tmp;
    private static final long DAY = 86_400_000L;
    private final long now = System.currentTimeMillis();

    @BeforeEach void start() { WorkFolder.useForTest(null); }
    @AfterEach void end() { DiskSpace.pretendForTest(null); WorkFolder.useForTest(null); }

    private Path project(String name, int kb, double daysIdle) throws IOException {
        Path d = tmp.resolve("projetos").resolve(name);
        fill(WorkFolder.of(d), kb, daysIdle);
        Files.createDirectories(d.resolve("midia"));
        Files.writeString(d.resolve("projeto.newz.json"), "{}");
        Files.write(d.resolve("midia/video.mp4"), new byte[5000]);
        return d;
    }

    private void fill(Path cache, int kb, double daysIdle) throws IOException {
        for (String f : List.of("previa/a-p5.mp4", "pcm/a.som", "pcm/b.pcm", "pcm/a.lufs", "onda/a.onda", "miniaturas-120/a/00001.jpg", "recuperar-projeto.newz.json")) {
            Path p = cache.resolve(f);
            Files.createDirectories(p.getParent());
            Files.write(p, new byte[f.startsWith("previa") ? kb * 1000 : 100]);
            Files.setLastModifiedTime(p, FileTime.fromMillis(now - (long) (daysIdle * DAY)));
        }
    }

    private static boolean big(Path project) {
        Path c = WorkFolder.of(project);
        return Files.exists(c.resolve("previa/a-p5.mp4")) || Files.exists(c.resolve("pcm/a.som"));
    }

    private static void rest(Path project) {
        Path c = WorkFolder.inside(project);
        for (String f : List.of("recuperar-projeto.newz.json", "onda/a.onda", "miniaturas-120/a/00001.jpg", "pcm/a.lufs"))
            assertTrue(Files.exists(c.resolve(f)), "fica: " + f);
        assertTrue(Files.exists(project.resolve("midia/video.mp4")) && Files.exists(project.resolve("projeto.newz.json")));
    }

    @Test
    void liberarEspacoPoupaOAbertoEONaoSalvo() throws Exception {
        Path a = project("a", 300, 1), b = project("b", 200, 1), open = project("aberto", 100, 0);
        List<Path> all = List.of(a, b, open);
        List<WorkFiles.Use> uses = WorkFiles.list(all);
        assertEquals(3, uses.size());
        assertEquals(300_000 + 200_000 + 400, WorkFiles.freeable(uses, open, null));
        assertEquals(300_000 + 200_000 + 400, WorkFiles.clearOthers(all, () -> open, null));
        assertFalse(big(a) || big(b));
        assertTrue(big(open), "o projeto aberto continua com os dele");
        for (Path p : all) rest(p);
    }

    @Test
    void limpezaSozinha() throws Exception {
        Path exported = project("exportado", 10, 3), justExported = project("exportado-agora", 10, 1), old = project("parado", 10, 15), week = project("semana", 10, 7), open = project("aberto", 10, 30);
        for (Path p : List.of(exported, justExported, open)) ProjectStatus.set(p.resolve("projeto.newz.json"), ProjectStatus.EXPORTED);
        WorkFiles.tidy(List.of(exported, justExported, old, week, open), () -> open, 0, now);
        assertFalse(big(exported), "exportado e parado há 3 dias");
        assertTrue(big(justExported), "exportado ontem");
        assertFalse(big(old), "parado há 15 dias");
        assertTrue(big(week), "parado há 7 dias");
        assertTrue(big(open), "aberto nunca");
        for (Path p : List.of(exported, old)) rest(p);
    }

    @Test
    void limiteTiraOsMaisParadosPrimeiro() throws Exception {
        Path a = project("a", 400, 5), b = project("b", 400, 3), c = project("c", 400, 1), hot = project("agora", 400, 0.01);
        WorkFiles.tidy(List.of(a, b, c, hot), () -> null, 900_000, now);
        assertFalse(big(a) || big(b), "os dois mais parados saem");
        assertTrue(big(c) && big(hot));
        WorkFiles.tidy(List.of(a, b, c, hot), () -> null, 1, now);
        assertFalse(big(c));
        assertTrue(big(hot), "usado há pouco: pode estar aberto em outra janela");
    }

    @Test
    void pastaDeTrabalhoEmOutroLugar() throws Exception {
        Path p = project("Meu Vídeo", 10, 1), root = Files.createDirectories(tmp.resolve("outro disco"));
        WorkFolder.useForTest(root);
        Path cache = WorkFolder.of(p);
        assertTrue(cache.startsWith(root) && cache.getFileName().toString().equals(".newz-cache"), cache.toString());
        assertTrue(cache.getParent().getFileName().toString().startsWith("meu-video-"), cache.toString());
        assertNotEquals(cache, WorkFolder.of(tmp.resolve("x/Meu Vídeo")), "mesmo nome, outra pasta");
        WorkFolder.touch(p);
        fill(cache, 20, 1);
        // os do lugar antigo não servem mais, mesmo com o projeto aberto; os novos ficam
        WorkFiles.tidy(List.of(p), () -> p, 0, now);
        assertFalse(Files.exists(WorkFolder.inside(p).resolve("previa/a-p5.mp4")));
        assertTrue(big(p));
        rest(p);
        // projeto excluído por fora: a pasta de trabalho dele é achada pelo usado.txt e sai
        Exporter.deleteTree(p);
        WorkFiles.tidy(List.of(), () -> null, 0, now);
        assertFalse(big(p));
        // disco desligado: volta para dentro do projeto
        WorkFolder.useForTest(tmp.resolve("nao existe"));
        assertEquals(WorkFolder.inside(p), WorkFolder.of(p));
    }

    @Test
    void salvarVemAntes() throws Exception {
        Path old = project("velho", 500, 9), mid = project("meio", 500, 5), open = project("aberto", 500, 0);
        List<Path> all = List.of(open, mid, old);
        DiskSpace.pretendForTest(p -> 100_000 + (big(old) ? 0 : 500_000) + (big(mid) ? 0 : 500_000) + (big(open) ? 0 : 500_000)); // disco cheio que esvazia de verdade
        assertTrue(WorkFiles.makeRoom(all, open, 550_000));
        assertFalse(big(old));
        assertTrue(big(mid) && big(open), "só até caber");
        assertTrue(WorkFiles.makeRoom(all, open, 1_550_000), "se precisar, até os do aberto");
        assertFalse(WorkFiles.makeRoom(all, open, 9_000_000));
        for (Path p : all) rest(p);
    }

    @Test
    void excluirProjetoLevaTudoQueERefeitoMenosONaoSalvo() throws Exception {
        Path p = project("a", 10, 1);
        WorkFiles.clearAll(p);
        Path c = WorkFolder.inside(p);
        assertFalse(Files.exists(c.resolve("previa")) || Files.exists(c.resolve("onda")) || Files.exists(c.resolve("miniaturas-120")));
        assertTrue(Files.exists(c.resolve("recuperar-projeto.newz.json")));
        assertTrue(Files.exists(p.resolve("midia/video.mp4")));
        assertEquals(0, WorkFiles.clear(p.resolve("midia")), "só dentro de uma .newz-cache");
    }

    @Test
    void erroDeDiscoCheioEReconhecido() {
        for (String s : List.of("av_interleaved_write_frame(): No space left on device", "Espaço insuficiente no disco", "There is not enough space on the disk"))
            assertTrue(DiskSpace.isFull(new RuntimeException(new IOException(s))), s);
        assertFalse(DiskSpace.isFull(new IOException("O sistema não pode encontrar o arquivo")));
        DiskSpace.pretendForTest(p -> 50L << 20);
        DiskSpace.FullException e = assertThrows(DiskSpace.FullException.class, () -> DiskSpace.need(tmp, 1L << 30));
        assertEquals((1L << 30) + DiskSpace.SAFE - (50L << 20), e.missing());
        assertInstanceOf(DiskSpace.FullException.class, DiskSpace.explain(new IOException("No space left on device"), tmp, 0));
    }
}
