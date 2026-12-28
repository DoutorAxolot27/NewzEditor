package com.emgn.newzeditor.io;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicLong;

/**
 * O que ainda não foi salvo, guardado de tempos em tempos em {@code .newz-cache/recuperar-<projeto>}: se o editor (ou o
 * computador) fechar do nada, a próxima abertura oferece de volta. Salvar ou descartar apaga essa cópia. O arquivo do
 * projeto nunca é tocado aqui.
 */
public final class Recovery {
    private Recovery() {}

    /**
     * Sobe a cada salvar/descartar: uma gravação que estava na fila não ressuscita o que já foi resolvido. É só um número,
     * sem trava: a janela lê e soma nele, e com uma trava ela esperava a gravação acabar (15 s com o disco cheio).
     */
    private static final AtomicLong GENERATION = new AtomicLong();

    static Path fileOf(Path project) {
        return project.toAbsolutePath().getParent().resolve(ProjectStore.CACHE_DIR).resolve("recuperar-" + project.getFileName());
    }

    public static long generation() { return GENERATION.get(); }

    /** Pausa dentro da gravação, para o teste imitar um disco lento. */
    static volatile Runnable slowDiskForTest;

    /**
     * Guarda (fora da linha da janela, uma gravação de cada vez). Não faz nada se o projeto foi salvo ou descartado depois
     * de {@code asOf}; se foi durante a gravação, apaga o que acabou de gravar.
     */
    public static void write(Path project, String json, long asOf) throws IOException {
        if (asOf != GENERATION.get()) return;
        Path f = fileOf(project), tmp = f.resolveSibling(f.getFileName() + ".tmp");
        try {
            Files.createDirectories(f.getParent());
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            Runnable slow = slowDiskForTest;
            if (slow != null) slow.run();
            if (asOf != GENERATION.get()) return;
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
            if (asOf != GENERATION.get()) Files.deleteIfExists(f);
        } finally {
            Files.deleteIfExists(tmp); // pela metade (disco cheio) ou atrasada
        }
    }

    /** Salvou ou descartou: não há mais nada a recuperar. */
    public static void clear(Path project) {
        GENERATION.incrementAndGet();
        try {
            Files.deleteIfExists(fileOf(project));
        } catch (IOException ignored) { } // presa por um antivírus, por exemplo: fica velha e não é oferecida
    }

    /** Há mudanças não salvas de antes, mais novas que o projeto no disco? Quando foram guardadas (null = não há). */
    public static LocalDateTime pending(Path project) {
        try {
            Path f = fileOf(project);
            if (!Files.isRegularFile(f)) return null;
            var when = Files.getLastModifiedTime(f);
            if (when.compareTo(Files.getLastModifiedTime(project)) <= 0) return null; // o projeto mudou depois (salvo, ou editado pelo Claude)
            return LocalDateTime.ofInstant(when.toInstant(), ZoneId.systemDefault());
        } catch (IOException e) {
            return null;
        }
    }

    public static String read(Path project) throws IOException { return Files.readString(fileOf(project), StandardCharsets.UTF_8); }
}
