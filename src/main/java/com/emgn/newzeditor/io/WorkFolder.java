package com.emgn.newzeditor.io;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Onde ficam os arquivos de trabalho de um projeto (cópias leves da prévia, som pronto, miniaturas, ondas): o que o editor
 * refaz sozinho. O normal é {@code .newz-cache/} dentro do projeto; com uma pasta escolhida nas Configurações (outro
 * disco), {@code <pasta>/<projeto>-<código>/.newz-cache/}. A pasta sempre se chama {@code .newz-cache}: só dentro de uma
 * com esse nome a limpeza ({@link WorkFiles}) apaga alguma coisa.
 *
 * <p>O que não foi salvo ({@link Recovery}) não é arquivo de trabalho: fica sempre no projeto.
 */
public final class WorkFolder {
    private WorkFolder() {}

    /** Preferência: a pasta escolhida (vazia = dentro de cada projeto). */
    public static final String PREF = "pastaTrabalho";
    /** Neste arquivo fica de qual projeto é a pasta; a data dele é a última vez que o projeto foi aberto. */
    static final String MARK = "usado.txt";

    private static final Map<Path, Path> KNOWN = new ConcurrentHashMap<>();
    /** Os testes e o autoteste não usam a pasta escolhida pelo usuário. */
    private static volatile boolean ignorePref = Boolean.getBoolean("newz.semPreferencias");
    private static volatile Path chosenForTest;

    public static void useForTest(Path root) { ignorePref = true; chosenForTest = root; KNOWN.clear(); }

    /** Uma pasta guardada nas preferências; vazia, estragada ou num teste (que nunca usa as do usuário) = null. */
    public static Path pref(String key) {
        if (ignorePref) return null;
        String s = AppFolder.prefs().get(key, "").trim();
        try {
            return s.isEmpty() ? null : Path.of(s);
        } catch (java.nio.file.InvalidPathException e) {
            return null;
        }
    }

    /** A pasta escolhida nas Configurações, ou null (dentro de cada projeto). */
    public static Path chosen() {
        return ignorePref ? chosenForTest : pref(PREF);
    }

    public static void choose(Path root) {
        if (ignorePref) chosenForTest = root;
        else if (root == null) AppFolder.prefs().remove(PREF);
        else AppFolder.prefs().put(PREF, root.toAbsolutePath().normalize().toString());
        KNOWN.clear();
    }

    /** A pasta de trabalho do projeto. Com o disco escolhido desligado, volta a ser a de dentro do projeto. */
    public static Path of(Path projectDir) {
        return KNOWN.computeIfAbsent(projectDir, d -> {
            Path root = chosen();
            return root != null && Files.isDirectory(root) ? under(root, d) : inside(d);
        });
    }

    /** O disco escolhido pode ter sido ligado ou desligado: olha de novo (ao abrir um projeto). */
    public static void recheck() { KNOWN.clear(); }

    static Path inside(Path projectDir) { return projectDir.toAbsolutePath().normalize().resolve(ProjectStore.CACHE_DIR); }

    static Path under(Path root, Path projectDir) {
        Path d = projectDir.toAbsolutePath().normalize();
        String name = d.getFileName() == null ? "projeto" : ProjectStore.slug(d.getFileName().toString());
        String code = String.format("%08x", d.toString().toLowerCase(java.util.Locale.ROOT).hashCode());
        return root.toAbsolutePath().normalize().resolve(name + "-" + code).resolve(ProjectStore.CACHE_DIR);
    }

    /** Anota que o projeto foi aberto agora (a limpeza começa pelo que está parado há mais tempo). */
    public static void touch(Path projectDir) {
        try {
            Path cache = of(projectDir), mark = cache.resolve(MARK);
            Files.createDirectories(cache);
            String who = projectDir.toAbsolutePath().normalize().toString();
            if (Files.isRegularFile(mark) && Files.size(mark) > 0) Files.setLastModifiedTime(mark, FileTime.fromMillis(System.currentTimeMillis()));
            else Files.writeString(mark, who, StandardCharsets.UTF_8);
        } catch (IOException ignored) { } // disco cheio: a data de antes serve
    }

    // ---------------------------------------------------------------- com pouco espaço

    /** Sobra que os arquivos de trabalho grandes (cópias e som) deixam no disco: salvar o projeto vem antes deles. */
    static final long KEEP_FREE = 2L << 30;
    /** Sobra que os pequenos (miniaturas, ondas) deixam. */
    static final long KEEP_FREE_SMALL = 200L << 20;
    /** No disco do Windows, de reserva, só com bastante folga. */
    private static final long SPARE_KEEP_FREE = 6L << 30;

    /** Cabe mais este tanto de trabalho nesta pasta, com a sobra? */
    static boolean room(Path cache, long bytes, long keep) {
        long free = DiskSpace.free(cache);
        return free < 0 || free >= bytes + keep;
    }

    /** Pasta de reserva (a temporária do Windows), para quando o disco do projeto encheu. Some na limpeza. */
    static Path spare(Path cache) {
        String code = String.format("%08x", cache.toAbsolutePath().normalize().toString().toLowerCase(java.util.Locale.ROOT).hashCode());
        return spareRoot().resolve(code).resolve(ProjectStore.CACHE_DIR);
    }

    static Path spareRoot() { return Path.of(System.getProperty("java.io.tmpdir")).resolve(ignorePref ? "newz-trabalho-teste" : "newz-trabalho"); }

    /** O arquivo de trabalho que já existe: no lugar dele ou na reserva; se não existe, o lugar dele. */
    static Path find(Path cache, String name) {
        Path main = cache.resolve(name);
        if (Files.exists(main)) return main;
        Path other = spare(cache).resolve(name);
        return Files.exists(other) ? other : main;
    }

    /** Onde gravar um arquivo de trabalho novo: no lugar dele, ou na reserva se não cabe. Sem lugar nenhum, reclama. */
    static Path forWriting(Path cache, String name, long bytes, long keep) throws DiskSpace.FullException {
        if (room(cache, bytes, keep)) return cache.resolve(name);
        Path other = spare(cache);
        if (!DiskSpace.sameDisk(cache, other) && room(other, bytes, SPARE_KEEP_FREE)) return other.resolve(name);
        throw new DiskSpace.FullException(cache, bytes, DiskSpace.free(cache));
    }
}
