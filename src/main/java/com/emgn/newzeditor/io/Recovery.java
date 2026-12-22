package com.emgn.newzeditor.io;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * O que ainda não foi salvo, guardado de tempos em tempos em {@code .newz-cache/recuperar-<projeto>}: se o editor (ou o
 * computador) fechar do nada, a próxima abertura oferece de volta. Salvar ou descartar apaga essa cópia. O arquivo do
 * projeto nunca é tocado aqui.
 */
public final class Recovery {
    private Recovery() {}

    /** Sobe a cada salvar/descartar: uma gravação que estava na fila não ressuscita o que já foi resolvido. */
    private static long generation;

    static Path fileOf(Path project) {
        return project.toAbsolutePath().getParent().resolve(ProjectStore.CACHE_DIR).resolve("recuperar-" + project.getFileName());
    }

    public static synchronized long generation() { return generation; }

    /** Guarda (fora da linha da janela). Não faz nada se o projeto foi salvo ou descartado depois de {@code asOf}. */
    public static synchronized void write(Path project, String json, long asOf) throws IOException {
        if (asOf != generation) return;
        Path f = fileOf(project), tmp = f.resolveSibling(f.getFileName() + ".tmp");
        Files.createDirectories(f.getParent());
        Files.writeString(tmp, json, StandardCharsets.UTF_8);
        Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
    }

    /** Salvou ou descartou: não há mais nada a recuperar. */
    public static synchronized void clear(Path project) {
        generation++;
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
