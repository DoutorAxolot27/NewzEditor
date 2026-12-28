package com.emgn.newzeditor.io;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/**
 * Leva os projetos (ou os modelos) para outra pasta, quase sempre em outro disco. Uma pasta de cada vez: copia para um
 * nome provisório, confere byte por byte, dá o nome certo e só então apaga a antiga. Se algo falha no meio, a antiga
 * continua inteira no lugar. Os arquivos de trabalho não vão (o editor refaz); o que não foi salvo ({@code recuperar-*}) vai.
 */
public final class MoveFolder {
    private MoveFolder() {}

    /** Andamento: qual pasta e quanto já foi, em bytes (copiar e conferir contam os dois). */
    public interface Progress { void at(String name, long done, long total); }

    /** @param moved pasta antiga → nova  @param problems as que ficaram onde estavam, e por quê  @param leftovers copiadas, mas a antiga não saiu toda */
    public record Result(Map<Path, Path> moved, Map<Path, IOException> problems, List<Path> leftovers, boolean cancelled) {}

    private static final String PART = ".trazendo";

    /** O teste não tem dois discos: copia como se fossem. */
    static volatile boolean copyForTest;

    private static boolean sameDisk(Path a, Path b) { return !copyForTest && DiskSpace.sameDisk(a, b); }

    private static final class Cancelled extends IOException { }

    /** As pastas de projeto (ou de modelo) que estão direto dentro de {@code root}. O resto da pasta fica onde está. */
    public static List<Path> inside(Path root) {
        if (!Files.isDirectory(root)) return List.of();
        try (Stream<Path> s = Files.list(root)) {
            return s.filter(d -> Files.isDirectory(d) && !d.getFileName().toString().endsWith(PART) && hasProject(d)).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private static boolean hasProject(Path dir) {
        try (Stream<Path> s = Files.list(dir)) {
            return s.anyMatch(f -> f.getFileName().toString().endsWith(".newz.json") && Files.isRegularFile(f));
        } catch (IOException e) {
            return false;
        }
    }

    /** Quanto precisa ser copiado, sem os arquivos de trabalho. */
    public static long size(Collection<Path> dirs) {
        long sum = 0;
        for (Path d : dirs) try { sum += list(d).bytes; } catch (IOException ignored) { }
        return sum;
    }

    private static final class Content {
        final List<Path> dirs = new ArrayList<>(), files = new ArrayList<>();
        long bytes;
    }

    /** O que há na pasta. Com um atalho de pasta do Windows dentro, desiste: levar seria copiar (e apagar) o que está em outro lugar. */
    private static Content list(Path root) throws IOException {
        Content c = new Content();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) throws IOException {
                if (a.isSymbolicLink() || a.isOther()) throw new IOException("há um atalho dentro da pasta: " + root.relativize(d));
                c.dirs.add(d);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                if (work(root, f)) return FileVisitResult.CONTINUE;
                if (a.isSymbolicLink() || a.isOther()) throw new IOException("há um atalho dentro da pasta: " + root.relativize(f));
                c.files.add(f);
                c.bytes += a.size();
                return FileVisitResult.CONTINUE;
            }
        });
        return c;
    }

    private static boolean work(Path root, Path f) {
        Path rel = root.relativize(f);
        return rel.getNameCount() > 1 && rel.getName(0).toString().equals(ProjectStore.CACHE_DIR) && !rel.getName(1).toString().startsWith("recuperar-");
    }

    /** Leva cada pasta para dentro de {@code to}. {@code stop} para entre um arquivo e outro: a que estava indo fica onde estava. */
    public static Result move(Collection<Path> dirs, Path to, Progress progress, BooleanSupplier stop) throws IOException {
        Path root = to.toAbsolutePath().normalize();
        for (Path d : dirs) if (root.startsWith(d.toAbsolutePath().normalize())) throw new IOException("a pasta nova fica dentro de " + d.getFileName());
        long total = Math.max(1, size(dirs) * 2), done = 0;
        List<Path> other = dirs.stream().filter(d -> !sameDisk(d, root)).toList();
        if (!other.isEmpty()) DiskSpace.need(root, size(other));
        Files.createDirectories(root);
        Map<Path, Path> moved = new LinkedHashMap<>();
        Map<Path, IOException> problems = new LinkedHashMap<>();
        List<Path> leftovers = new ArrayList<>();
        for (Path d : dirs) {
            if (stop.getAsBoolean()) return new Result(moved, problems, leftovers, true);
            Path from = d.toAbsolutePath().normalize(), target = free(root, from.getFileName().toString());
            String name = from.getFileName().toString();
            long base = done, size = 0;
            try {
                Content c = list(from);
                size = c.bytes * 2;
                progress.at(name, done, total);
                if (sameDisk(from, root)) rename(from, target, stop); // no mesmo disco é só trocar de lugar, na hora
                else if (!copy(from, target, c, n -> progress.at(name, base + n, total), stop)) leftovers.add(from);
                moved.put(from, target);
            } catch (Cancelled e) {
                return new Result(moved, problems, leftovers, true);
            } catch (IOException e) {
                problems.put(from, DiskSpace.explain(e, root, size / 2));
            }
            done = base + size;
        }
        progress.at("", total, total);
        return new Result(moved, problems, leftovers, false);
    }

    /** O antivírus ou o Explorer olhando a pasta não deixa trocar de lugar por um instante: tenta por até 3 s. */
    private static void rename(Path from, Path target, BooleanSupplier stop) throws IOException {
        for (int i = 0; ; i++) {
            try {
                Files.move(from, target);
                return;
            } catch (IOException e) {
                if (i >= 15 || !Files.exists(from) || Files.exists(target)) throw e;
                if (stop.getAsBoolean()) throw new Cancelled();
                try { Thread.sleep(200); } catch (InterruptedException x) { Thread.currentThread().interrupt(); throw e; }
            }
        }
    }

    private static Path free(Path root, String name) {
        Path t = root.resolve(name);
        for (int n = 2; Files.exists(t); n++) t = root.resolve(name + "-" + n);
        return t;
    }

    /** @return false se a cópia deu certo, mas sobrou alguma coisa na pasta antiga (um arquivo aberto em outro programa) */
    private static boolean copy(Path from, Path target, Content c, java.util.function.LongConsumer at, BooleanSupplier stop) throws IOException {
        Path part = target.resolveSibling(target.getFileName() + PART);
        for (int n = 2; Files.exists(part); n++) part = target.resolveSibling(target.getFileName() + "-" + n + PART);
        List<Path> made = new ArrayList<>();
        try {
            for (Path d : c.dirs) if (!cacheDir(from, d)) { Path x = part.resolve(from.relativize(d)); Files.createDirectories(x); made.add(x); }
            long[] n = {0};
            for (Path f : c.files) {
                Path x = part.resolve(from.relativize(f));
                Files.createDirectories(x.getParent());
                made.add(x);
                try (InputStream in = Files.newInputStream(f); OutputStream out = Files.newOutputStream(x)) {
                    pass(in, k -> out.write(k.buf, 0, k.len), n, at, stop);
                }
            }
            // confere lendo de novo os dois lados
            for (Path f : c.files) {
                Path x = part.resolve(from.relativize(f));
                try (InputStream in = Files.newInputStream(f); InputStream again = Files.newInputStream(x)) {
                    byte[] b = new byte[BUF];
                    pass(in, k -> {
                        if (again.readNBytes(b, 0, k.len) != k.len || !java.util.Arrays.equals(b, 0, k.len, k.buf, 0, k.len)) throw new IOException("a cópia de " + f.getFileName() + " não ficou igual");
                    }, n, at, stop);
                    if (again.read() >= 0) throw new IOException("a cópia de " + f.getFileName() + " não ficou igual");
                }
                Files.setLastModifiedTime(x, Files.getLastModifiedTime(f)); // a data diz se o que não foi salvo é mais novo que o projeto
            }
            Files.move(part, target);
        } catch (IOException e) {
            made.sort(Comparator.reverseOrder());
            for (Path x : made) try { Files.deleteIfExists(x); } catch (IOException ignored) { } // só o que foi feito aqui
            try { Files.deleteIfExists(part.resolve(ProjectStore.CACHE_DIR)); Files.deleteIfExists(part); } catch (IOException ignored) { }
            throw e;
        }
        // a nova está inteira: agora sai a antiga, e só o que foi copiado (mais os arquivos de trabalho, que o editor refaz)
        WorkFiles.clearAll(from);
        boolean clean = true;
        for (Path f : c.files) {
            try {
                Path x = target.resolve(from.relativize(f));
                if (Files.size(f) == Files.size(x) && Files.getLastModifiedTime(f).toMillis() == Files.getLastModifiedTime(x).toMillis()) Files.delete(f);
                else clean = false; // mudou depois da cópia: não é apagado
            } catch (IOException e) { clean = false; }
        }
        List<Path> dirs = new ArrayList<>(c.dirs);
        dirs.sort(Comparator.reverseOrder());
        for (Path d : dirs) try { Files.deleteIfExists(d); } catch (IOException e) { clean = false; }
        return clean;
    }

    private static boolean cacheDir(Path root, Path d) {
        return !d.equals(root) && root.relativize(d).getName(0).toString().equals(ProjectStore.CACHE_DIR);
    }

    private static final int BUF = 1 << 20;
    private record Piece(byte[] buf, int len) {}
    private interface Sink { void take(Piece p) throws IOException; }

    private static void pass(InputStream in, Sink out, long[] n, java.util.function.LongConsumer at, BooleanSupplier stop) throws IOException {
        byte[] buf = new byte[BUF];
        for (int k; (k = in.readNBytes(buf, 0, buf.length)) > 0; ) {
            if (stop.getAsBoolean()) throw new Cancelled();
            out.take(new Piece(buf, k));
            at.accept(n[0] += k);
        }
    }

    /**
     * Um projeto usava a mídia de outro pelo caminho completo, e o outro mudou de pasta: conserta o caminho no texto do
     * arquivo, sem mexer em mais nada (nem na data dele). Vale também para {@code pastas-vinculadas.json}.
     */
    public static int relink(Collection<Path> jsonFiles, Map<Path, Path> moved) {
        int changed = 0;
        for (Path f : jsonFiles) {
            Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
            try {
                String text = Files.readString(f, StandardCharsets.UTF_8), now = text;
                for (Map.Entry<Path, Path> e : moved.entrySet()) {
                    String a = slashes(e.getKey()), b = slashes(e.getValue());
                    now = now.replace("\"" + a + "/", "\"" + b + "/").replace("\"" + a + "\"", "\"" + b + "\"");
                }
                if (now.equals(text)) continue;
                FileTime when = Files.getLastModifiedTime(f);
                Files.writeString(tmp, now, StandardCharsets.UTF_8);
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
                Files.setLastModifiedTime(f, when);
                changed++;
            } catch (IOException e) {
                try { Files.deleteIfExists(tmp); } catch (IOException ignored) { } // fica o aviso de mídia não encontrada, que oferece procurar
            }
        }
        return changed;
    }

    private static String slashes(Path p) { return p.toString().replace('\\', '/'); }
}
