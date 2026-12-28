package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** Projetos no disco: criar, listar, descrever, capa e importar mídias. Os arquivos de mídia originais só são lidos. */
public final class ProjectStore {
    public static final String PROJECT_FILE = "projeto.newz.json";
    public static final String MEDIA_DIR = "midia";
    /**
     * Apaga os vídeos que a prévia antiga (até 22/12/2026) deixava prontos em {@code .newz-cache/previa/montagem}: a
     * tela cheia de hoje não usa nenhum, e um projeto comprido chegava a guardar meio GB. Só os arquivos que ela fazia.
     */
    public static void dropOldMontage(Path projectDir) {
        Path dir = WorkFolder.inside(projectDir).resolve("previa").resolve("montagem");
        if (!Files.isDirectory(dir)) return;
        Thread th = new Thread(() -> {
            try (Stream<Path> s = Files.list(dir)) {
                for (Path f : s.toList()) {
                    if (!f.getFileName().toString().matches("[0-9a-f]{20}\\..*")) continue;
                    if (Files.isDirectory(f)) Exporter.deleteTree(f); else Files.deleteIfExists(f);
                }
            } catch (IOException ignored) { } // em uso: fica para a próxima vez
            try { Files.deleteIfExists(dir); } catch (IOException ignored) { } // só se ficou vazia
        }, "newz-limpa-previa-antiga");
        th.setDaemon(true);
        th.start();
    }

    public static final String CACHE_DIR = ".newz-cache";

    private ProjectStore() {}

    /** Resumo de um projeto para o menu inicial. */
    public record Entry(Path file, String title, long durationMs, int clips, int media, Instant modified, boolean readable) {}

    /** Como trazer um arquivo que está fora da pasta do projeto. */
    public enum ImportMode {
        /** Copia para midia/ (o projeto fica completo e portátil). */
        COPY,
        /** Usa de onde está, com caminho fixo (só funciona neste computador). */
        KEEP
    }

    // ---------- criar e listar ----------

    /** Cria pasta/nome/projeto.newz.json (vazio) e pasta/nome/midia/. Devolve o arquivo do projeto. */
    public static Path create(Path parentFolder, String name) throws IOException {
        String base = slug(name);
        Path dir = parentFolder.resolve(base);
        for (int n = 2; Files.exists(dir); n++) dir = parentFolder.resolve(base + "-" + n);
        Project p = new Project();
        p.title = name.isBlank() ? base : name.trim();
        p.createdBy = "editor";
        Path file = dir.resolve(PROJECT_FILE);
        try {
            Files.createDirectories(dir.resolve(MEDIA_DIR));
            Files.writeString(file, ProjectFile.toJson(p), StandardCharsets.UTF_8);
        } catch (IOException e) { // disco cheio: não deixa um projeto pela metade na lista
            for (Path x : List.of(file, dir.resolve(MEDIA_DIR), dir)) try { Files.deleteIfExists(x); } catch (IOException ignored) { }
            throw DiskSpace.explain(e, parentFolder, 0);
        }
        return file;
    }

    /** "Meu Vídeo #1" → "meu-video-1" */
    public static String slug(String name) {
        String s = Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        s = s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (s.length() > 48) s = s.substring(0, 48).replaceAll("-+$", "");
        return s.isEmpty() ? "projeto" : s;
    }

    /** Todos os .newz.json dentro de uma pasta (até 3 níveis), sem olhar dentro de exportado/, midia/ e cache. */
    public static List<Path> scan(Path folder) {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(folder)) return out;
        Set<String> skip = Set.of(MEDIA_DIR, "exportado", CACHE_DIR, "build", ".gradle", ".git");
        try {
            Files.walkFileTree(folder, Set.of(), 3, new SimpleFileVisitor<>() {
                @Override public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) {
                    return !d.equals(folder) && skip.contains(d.getFileName().toString()) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) {
                    if (f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".newz.json")) out.add(f.toAbsolutePath().normalize());
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFileFailed(Path f, IOException e) { return FileVisitResult.CONTINUE; }
            });
        } catch (IOException ignored) { }
        return out;
    }

    public static Entry describe(Path file) {
        Instant modified;
        try { modified = Files.getLastModifiedTime(file).toInstant(); } catch (IOException e) { modified = Instant.EPOCH; }
        String fallback = file.getParent() == null ? file.getFileName().toString() : file.getParent().getFileName().toString();
        try {
            Project p = ProjectFile.parse(Files.readString(file, StandardCharsets.UTF_8).replace("﻿", ""), new ArrayList<Problem>());
            if (p == null) return new Entry(file, fallback, 0, 0, 0, modified, false);
            String title = p.title == null || p.title.isBlank() ? fallback : p.title;
            return new Entry(file, title, new Timeline(p).totalMs(), p.clips.size(), p.media.size(), modified, true);
        } catch (IOException e) {
            return new Entry(file, fallback, 0, 0, 0, modified, false);
        }
    }

    // ---------- renomear e excluir ----------

    /**
     * Troca o nome do projeto (o "title" no JSON, gravado como o editor grava) e, se a pasta é só dele, direto dentro
     * da pasta de projetos, renomeia a pasta também (para o nome que o Claude e o Explorer mostram). Se a pasta não
     * puder mudar (nome já usado, arquivo aberto em outro programa), fica só o nome novo. Devolve o arquivo do projeto.
     * As mídias não mudam: as de midia/ vão junto com a pasta; as de fora continuam onde estão.
     */
    public static Path rename(Path file, String newTitle, Path projectsFolder, MediaProbe probe) throws IOException {
        String name = newTitle == null ? "" : newTitle.trim();
        if (name.isEmpty()) throw new IOException("nome vazio");
        Project p = ProjectFile.parse(Files.readString(file, StandardCharsets.UTF_8).replace("﻿", ""), new ArrayList<Problem>());
        if (p == null) throw new IOException("JSON com erro");
        p.title = name;
        List<Problem> r = ProjectFile.save(p, file, probe);
        Problem bad = r.stream().filter(Problem::blocksSave).findFirst().orElse(null);
        if (bad != null) throw new IOException(bad.message());
        Path dir = file.toAbsolutePath().normalize().getParent();
        if (!ownFolder(file, projectsFolder) || !dir.getParent().equals(projectsFolder.toAbsolutePath().normalize())) return file;
        Path target = dir.resolveSibling(slug(name));
        if (target.equals(dir) || Files.exists(target)) return file;
        try {
            Files.move(dir, target);
            return target.resolve(file.getFileName());
        } catch (IOException e) {
            return file; // pasta em uso: fica só o nome novo
        }
    }

    /** A pasta do projeto é só dele (projeto.newz.json dentro da pasta de projetos)? Aí excluir leva a pasta inteira. */
    public static boolean ownFolder(Path file, Path projectsFolder) {
        Path f = file.toAbsolutePath().normalize(), root = projectsFolder.toAbsolutePath().normalize();
        Path dir = f.getParent();
        return f.getFileName().toString().equals(PROJECT_FILE) && dir != null && !dir.equals(root) && dir.startsWith(root);
    }

    /** O que vai para a Lixeira ao excluir: a pasta inteira (se é só do projeto) ou só o arquivo .newz.json. */
    public static Path deleteTarget(Path file, Path projectsFolder) {
        return ownFolder(file, projectsFolder) ? file.toAbsolutePath().normalize().getParent() : file.toAbsolutePath().normalize();
    }

    /** Quantos arquivos há em midia/ do projeto e quanto ocupam (bytes): {arquivos, bytes}. */
    public static long[] mediaFolderSize(Path file) {
        long[] out = {0, 0};
        Path media = file.toAbsolutePath().normalize().getParent().resolve(MEDIA_DIR);
        if (!Files.isDirectory(media)) return out;
        try (var s = Files.walk(media)) {
            s.filter(Files::isRegularFile).forEach(f -> {
                out[0]++;
                try { out[1] += Files.size(f); } catch (IOException ignored) { }
            });
        } catch (IOException ignored) { }
        return out;
    }

    // ---------- capa ----------

    /**
     * Capa do projeto (um quadro do 1º trecho), guardada na pasta de trabalho (capa.jpg) e refeita quando o projeto muda.
     * Devolve null se não houver vídeo. Chame fora da thread da tela.
     */
    public static Path cover(Path projectFile) { return cover(projectFile, () -> false); }

    /** @param stop alguém vai mexer nas pastas (excluir, levar): não abre o vídeo */
    public static Path cover(Path projectFile, java.util.function.BooleanSupplier stop) {
        try {
            Path dir = projectFile.toAbsolutePath().getParent();
            Path cache = WorkFolder.of(dir), out = WorkFolder.find(cache, "capa.jpg");
            if (Files.isRegularFile(out) && Files.size(out) > 0 && Files.getLastModifiedTime(out).compareTo(Files.getLastModifiedTime(projectFile)) >= 0) return out;
            Project p = ProjectFile.parse(Files.readString(projectFile, StandardCharsets.UTF_8).replace("﻿", ""), new ArrayList<>());
            if (p == null || p.clips.isEmpty()) return null;
            Project.Clip c = p.clips.get(0);
            Project.Media m = p.media(c.mediaId);
            if (m == null || MediaPaths.portabilityIssue(m.path) != null) return null;
            Path media = MediaPaths.resolve(dir, m.path);
            if (!Files.isRegularFile(media)) return null;
            out = WorkFolder.forWriting(cache, "capa.jpg", 1L << 20, WorkFolder.KEEP_FREE_SMALL);
            Files.createDirectories(out.getParent());
            Path part = out.resolveSibling("capa.parte.jpg");
            long at = c.sourceInMs + Math.min(500, c.durationMs() / 2);
            Process proc = Background.open(new ProcessBuilder(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y",
                    "-ss", String.format(Locale.ROOT, "%.3f", at / 1000.0), "-i", media.toString(),
                    "-frames:v", "1", "-vf", "scale=480:-2", "-q:v", "4", part.toString())
                    .redirectErrorStream(true), stop);
            try (InputStream in = proc.getInputStream()) { in.readAllBytes(); }
            if (!proc.waitFor(20, TimeUnit.SECONDS)) { proc.destroyForcibly(); return null; }
            if (proc.exitValue() != 0 || !Files.isRegularFile(part) || Files.size(part) == 0) { Files.deleteIfExists(part); return null; }
            Files.move(part, out, StandardCopyOption.REPLACE_EXISTING);
            return out;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    // ---------- importar mídia ----------

    public static boolean isInside(Path dir, Path file) {
        Path d = dir.toAbsolutePath().normalize(), f = file.toAbsolutePath().normalize();
        return f.getRoot() != null && f.getRoot().equals(d.getRoot()) && f.startsWith(d);
    }

    /**
     * Traz um arquivo para o projeto e devolve o caminho que vai no JSON.
     * Dentro da pasta do projeto: caminho relativo. Fora: COPY copia para midia/ (reaproveita se já existe igual);
     * KEEP usa o caminho completo, com '/'.
     */
    public static String importMedia(Path projectDir, Path file, ImportMode mode) throws IOException {
        if (isInside(projectDir, file)) {
            String rel = MediaPaths.toPortable(projectDir, file);
            if (rel != null) return rel;
        }
        if (mode == ImportMode.KEEP) return file.toAbsolutePath().normalize().toString().replace('\\', '/');

        Path mediaDir = projectDir.resolve(MEDIA_DIR);
        Files.createDirectories(mediaDir);
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
        long size = Files.size(file);
        Path target = mediaDir.resolve(name);
        for (int n = 2; Files.exists(target); n++) {
            if (Files.size(target) == size) return MEDIA_DIR + "/" + target.getFileName(); // já foi copiado antes
            target = mediaDir.resolve(stem + "-" + n + ext);
        }
        DiskSpace.need(mediaDir, size);
        Path tmp = mediaDir.resolve(target.getFileName() + ".copiando");
        try {
            Files.copy(file, tmp, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Files.deleteIfExists(tmp); // a metade que coube só ocuparia o disco
            throw DiskSpace.explain(e, mediaDir, size);
        }
        return MEDIA_DIR + "/" + target.getFileName();
    }
}
