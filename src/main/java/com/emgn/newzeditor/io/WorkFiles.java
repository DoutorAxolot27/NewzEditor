package com.emgn.newzeditor.io;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Limpeza dos arquivos de trabalho grandes: as cópias leves da prévia ({@code previa/}) e o som pronto ({@code pcm/}). O
 * editor refaz os dois sozinho quando o projeto é aberto, e juntos eles enchiam o disco. Só apaga dentro de uma pasta
 * chamada {@code .newz-cache}, e só estes; nunca as mídias, o projeto, os vídeos exportados nem o que não foi salvo
 * ({@code recuperar-*}). As miniaturas e as ondas são pequenas e ficam.
 */
public final class WorkFiles {
    private WorkFiles() {}

    public static final String PREF_LIMIT = "limiteTrabalhoGB";
    public static final int DEFAULT_LIMIT_GB = 10;
    /** Projeto já exportado: os arquivos de trabalho saem depois deste tempo sem abrir. */
    static final long EXPORTED_MS = 2 * 86_400_000L;
    /** Qualquer projeto parado há este tempo. */
    static final long IDLE_MS = 14 * 86_400_000L;
    /** Mexido agora há pouco (pode estar aberto noutra janela do editor): a limpeza sozinha não toca. */
    private static final long RECENT_MS = 6 * 3_600_000L;

    /** Os arquivos de trabalho de um projeto. {@code project} = pasta dele (null = não se sabe). */
    public record Use(Path cache, Path project, long bytes, long lastUsed) {}

    /** Limite de tudo somado, em bytes (0 = sem limite). */
    public static long limit() { return AppFolder.prefs().getInt(PREF_LIMIT, DEFAULT_LIMIT_GB) * 1_000_000_000L; }

    // ---------------------------------------------------------------- achar e medir

    /** As pastas de trabalho dos projetos conhecidos: dentro deles, na pasta escolhida e na de reserva. */
    public static List<Use> list(Collection<Path> projectDirs) {
        Map<Path, Path> found = new LinkedHashMap<>(); // pasta de trabalho → projeto
        Set<Path> roots = new LinkedHashSet<>();
        if (WorkFolder.chosen() != null) roots.add(WorkFolder.chosen().toAbsolutePath().normalize());
        for (Path d : projectDirs) {
            found.put(WorkFolder.inside(d), d);
            for (Path r : roots) found.put(WorkFolder.under(r, d), d);
        }
        roots.add(WorkFolder.spareRoot().toAbsolutePath().normalize());
        for (Path r : roots) {
            if (!Files.isDirectory(r)) continue;
            try (Stream<Path> s = Files.list(r)) {
                for (Path d : s.toList()) {
                    Path cache = d.resolve(ProjectStore.CACHE_DIR);
                    if (Files.isDirectory(cache)) found.computeIfAbsent(cache, WorkFiles::owner);
                }
            } catch (IOException ignored) { }
        }
        List<Use> out = new ArrayList<>();
        for (Map.Entry<Path, Path> e : found.entrySet()) {
            long[] m = measure(e.getKey());
            if (m[0] > 0) out.add(new Use(e.getKey(), e.getValue(), m[0], m[1]));
        }
        return out;
    }

    private static Path owner(Path cache) {
        try {
            String s = Files.readString(cache.resolve(WorkFolder.MARK), StandardCharsets.UTF_8).trim();
            return s.isEmpty() ? null : Path.of(s);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** {bytes, quando foi usada pela última vez} */
    private static long[] measure(Path cache) {
        long[] out = {0, 0};
        for (Path f : big(cache)) {
            try {
                out[0] += Files.size(f);
                out[1] = Math.max(out[1], Files.getLastModifiedTime(f).toMillis());
            } catch (IOException ignored) { }
        }
        try { out[1] = Math.max(out[1], Files.getLastModifiedTime(cache.resolve(WorkFolder.MARK)).toMillis()); } catch (IOException ignored) { }
        return out;
    }

    /** Os arquivos grandes que o editor refaz sozinho. As medidas de volume (.lufs), minúsculas, ficam. */
    private static List<Path> big(Path cache) {
        List<Path> out = new ArrayList<>();
        if (cache.getFileName() == null || !cache.getFileName().toString().equals(ProjectStore.CACHE_DIR)) return out;
        for (String dir : List.of("previa", "pcm")) {
            Path d = cache.resolve(dir);
            if (!Files.isDirectory(d)) continue;
            try (Stream<Path> s = Files.list(d)) {
                s.filter(Files::isRegularFile).filter(f -> f.getFileName().toString().matches(".*\\.(mp4|m4a|som|pcm|part)")).forEach(out::add);
            } catch (IOException | java.io.UncheckedIOException ignored) { }
        }
        return out;
    }

    // ---------------------------------------------------------------- apagar

    /** Apaga os arquivos grandes desta pasta de trabalho. O que estiver em uso fica. Devolve quantos bytes saíram. */
    public static long clear(Path cache) {
        long freed = 0;
        for (Path f : big(cache)) {
            try {
                long size = Files.size(f);
                Files.delete(f);
                freed += size;
            } catch (IOException ignored) { } // aberto agora
        }
        return freed;
    }

    /** Tudo o que é de trabalho neste projeto (também miniaturas e ondas), nos três lugares: o projeto vai ser excluído ou mudou de lugar. */
    public static void clearAll(Path projectDir) {
        Set<Path> all = new LinkedHashSet<>(List.of(WorkFolder.inside(projectDir)));
        if (WorkFolder.chosen() != null) all.add(WorkFolder.under(WorkFolder.chosen(), projectDir));
        for (Path c : List.copyOf(all)) all.add(WorkFolder.spare(c));
        for (Path cache : all) clearWhole(cache);
    }

    static void clearWhole(Path cache) {
        if (!cache.getFileName().toString().equals(ProjectStore.CACHE_DIR) || !Files.isDirectory(cache)) return;
        try (Stream<Path> s = Files.list(cache)) {
            for (Path p : s.toList()) {
                String n = p.getFileName().toString();
                if (Files.isDirectory(p) && (Set.of("previa", "pcm", "onda", "fala").contains(n) || n.startsWith("miniaturas-"))) deleteTree(p);
                else if (n.startsWith("capa.") || n.equals(WorkFolder.MARK)) Files.deleteIfExists(p);
            }
        } catch (IOException ignored) { }
        // as pastas que ficaram vazias (a de dentro do projeto, a do projeto na pasta escolhida)
        try {
            Files.deleteIfExists(cache);
            if (!isProject(cache.getParent())) Files.deleteIfExists(cache.getParent());
        } catch (IOException ignored) { } // ainda tem o que não foi salvo
    }

    private static boolean isProject(Path dir) { return Files.exists(dir.resolve(ProjectStore.PROJECT_FILE)); }

    private static void deleteTree(Path dir) {
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> { try { Files.delete(p); } catch (IOException ignored) { } });
        } catch (IOException | java.io.UncheckedIOException ignored) { }
    }

    /** "Liberar espaço": apaga os de todos os projetos, menos o aberto (só no disco de {@code where}, se for dado). Devolve quantos bytes saíram. */
    public static long clearOthers(Collection<Path> projectDirs, Supplier<Path> open, Path where) {
        long freed = 0;
        for (Use u : list(projectDirs)) if ((where == null || DiskSpace.sameDisk(u.cache(), where)) && !isOf(u, open.get())) freed += clear(u.cache());
        return freed;
    }

    /** Quanto "Liberar espaço" soltaria (só no disco de {@code where}, se for dado). */
    public static long freeable(List<Use> all, Path open, Path where) {
        long sum = 0;
        for (Use u : all) if (!isOf(u, open) && (where == null || DiskSpace.sameDisk(u.cache(), where))) sum += u.bytes();
        return sum;
    }

    static boolean isOf(Use u, Path project) {
        if (project == null) return false;
        Path cache = WorkFolder.of(project);
        return u.cache().equals(cache) || u.cache().equals(WorkFolder.spare(cache))
                || u.project() != null && u.project().toAbsolutePath().normalize().equals(project.toAbsolutePath().normalize());
    }

    // ---------------------------------------------------------------- sozinho

    /**
     * A limpeza que ninguém precisa pedir: sai o de projeto exportado e parado há 2 dias, o de qualquer um parado há 14, o de
     * projeto que não existe mais ou que ficou no lugar antigo (a pasta de trabalho mudou) e, se tudo somado passa do limite, os parados há mais tempo. O projeto aberto fica de fora.
     * {@code open} é perguntado antes de cada um: você pode abrir outro projeto no meio.
     */
    public static long tidy(Collection<Path> projectDirs, Supplier<Path> open, long limit, long now) {
        long freed = 0;
        List<Use> left = new ArrayList<>();
        for (Use u : list(projectDirs)) {
            if (inUse(u, open.get())) { left.add(u); continue; }
            long idle = now - u.lastUsed();
            if (idle > IDLE_MS || idle > EXPORTED_MS && exported(u.project()) || gone(u.project()) || misplaced(u)) freed += clear(u.cache());
            else left.add(u);
        }
        if (limit <= 0) return freed;
        long total = left.stream().mapToLong(Use::bytes).sum();
        left.sort(Comparator.comparingLong(Use::lastUsed));
        for (Use u : left) {
            if (total <= limit) break;
            if (inUse(u, open.get()) || now - u.lastUsed() < RECENT_MS) continue;
            long out = clear(u.cache());
            freed += out;
            total -= out;
        }
        return freed;
    }

    /**
     * Falta espaço para salvar o projeto em {@code where}: apaga arquivos de trabalho que estão no mesmo disco, do projeto
     * mais parado para o mais usado (o aberto é o último), só até ter {@code bytes} livres.
     * @return true se agora tem
     */
    public static boolean makeRoom(Collection<Path> projectDirs, Path where, long bytes) {
        if (DiskSpace.free(where) >= bytes) return true;
        List<Use> all = list(projectDirs);
        all.sort(Comparator.comparingLong(Use::lastUsed));
        for (Use u : all) {
            if (!DiskSpace.sameDisk(u.cache(), where)) continue;
            clear(u.cache());
            if (DiskSpace.free(where) >= bytes) return true;
        }
        return false;
    }

    /** O projeto aberto usa esta pasta (a do lugar antigo dele já não é usada). */
    private static boolean inUse(Use u, Path open) { return isOf(u, open) && !misplaced(u); }

    /** Não é mais nesta pasta que o projeto guarda os arquivos de trabalho: ninguém vai ler estes. */
    private static boolean misplaced(Use u) {
        if (u.project() == null || !Files.isDirectory(u.project())) return false;
        Path cache = WorkFolder.of(u.project());
        return !u.cache().equals(cache) && !u.cache().equals(WorkFolder.spare(cache));
    }

    private static boolean exported(Path project) {
        if (project == null) return false;
        Path f = project.resolve(ProjectStore.PROJECT_FILE);
        return Files.exists(f) && ProjectStatus.of(f) == ProjectStatus.EXPORTED;
    }

    /** O projeto foi excluído (e não só o disco dele que está desligado). */
    private static boolean gone(Path project) {
        return project != null && !Files.exists(project) && project.getRoot() != null && Files.exists(project.getRoot())
                && project.getParent() != null && Files.isDirectory(project.getParent());
    }

    /** O que nenhum trecho usa mais fica mais um pouco: tirar uma mídia e pôr de volta não refaz nada. */
    private static final long UNUSED_MS = 3 * 86_400_000L;

    /**
     * Som e cópias que o projeto aberto não usa mais. {@code used} = começo do nome dos que ele usa. O som de um pedaço só
     * (trecho acelerado ou com efeito na voz: cada ajuste deixou um) sai na hora, como o som cru do jeito antigo (.pcm).
     */
    static void dropUnused(Path cache, String dir, Collection<String> used) {
        Path d = cache.resolve(dir);
        long now = System.currentTimeMillis();
        for (Path f : big(cache)) {
            String n = f.getFileName().toString();
            if (!f.getParent().equals(d) || used.stream().anyMatch(n::startsWith) && !n.endsWith(".pcm")) continue;
            boolean piece = dir.equals("pcm") && (n.endsWith(".pcm") || n.endsWith(".som") && n.contains("-"));
            try {
                if (piece || now - Files.getLastModifiedTime(f).toMillis() >= UNUSED_MS) Files.deleteIfExists(f);
            } catch (IOException ignored) { }
        }
    }
}
