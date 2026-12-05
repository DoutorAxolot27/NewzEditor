package com.emgn.newzeditor.io;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

/** Procura uma mídia que mudou de pasta, pelo nome do arquivo (e pelo tamanho, se o projeto tiver sizeBytes). */
public final class MediaLocator {
    private static final int MAX_DEPTH = 6;
    private static final int MAX_FILES = 50_000;

    private MediaLocator() {}

    /** Procura dentro da pasta do projeto e da pasta acima dela. */
    public static List<Path> find(Path projectDir, String portablePath, Long sizeBytes) {
        String name = portablePath.substring(portablePath.lastIndexOf('/') + 1);
        List<Path> found = new ArrayList<>();
        Path base = projectDir.toAbsolutePath().getParent() != null ? projectDir.toAbsolutePath().getParent() : projectDir;
        int[] seen = {0};
        try {
            Files.walkFileTree(base, java.util.Set.of(), MAX_DEPTH, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    String n = dir.getFileName() == null ? "" : dir.getFileName().toString();
                    if (!dir.equals(base) && (n.equals("build") || n.equals(".gradle") || n.equals(".git") || n.equals("node_modules")))
                        return FileVisitResult.SKIP_SUBTREE;
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (++seen[0] > MAX_FILES) return FileVisitResult.TERMINATE;
                    if (attrs.isRegularFile() && file.getFileName().toString().equalsIgnoreCase(name)
                            && (sizeBytes == null || attrs.size() == sizeBytes)) found.add(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) { return FileVisitResult.CONTINUE; }
            });
        } catch (IOException ignored) {
            // sem acesso: devolve o que achou
        }
        return found;
    }
}
