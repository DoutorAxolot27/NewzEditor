package com.emgn.newzeditor.io;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Quanto cabe no disco. Quem vai gravar pergunta antes ({@link #need}); quem levou um erro no meio descobre se foi falta
 * de espaço ({@link #isFull}), para o usuário ver um aviso claro em vez do texto do ffmpeg ou do Windows.
 */
public final class DiskSpace {
    private DiskSpace() {}

    /** Não coube. {@code need} = quanto ia ser gravado (0 = não se sabe). */
    public static final class FullException extends IOException {
        public final Path where;
        public final long need, free;

        public FullException(Path where, long need, long free) {
            super("Disco cheio: " + diskName(where) + ", " + size(free) + " livres" + (need > 0 ? ", precisa de " + size(need) : ""));
            this.where = where;
            this.need = need;
            this.free = free;
        }

        /** Quanto falta liberar para caber, com uma folga. */
        public long missing() { return Math.max(100L << 20, need + SAFE - free); }
    }

    /** Sobra que fica sempre: abaixo dela o Windows e os outros programas começam a falhar, e o projeto não salva. */
    public static final long SAFE = 300L << 20;

    /** Imita um disco com este tanto livre (null = o de verdade): não dá para encher o disco de ninguém num teste. */
    static volatile java.util.function.ToLongFunction<Path> pretend;

    public static void pretendForTest(java.util.function.ToLongFunction<Path> free) { pretend = free; }

    /** Bytes livres no disco desta pasta (ou da mais próxima que existe). Disco que não responde: -1. */
    public static long free(Path p) {
        java.util.function.ToLongFunction<Path> fake = pretend;
        if (fake != null) return fake.applyAsLong(p);
        try {
            Path d = nearest(p);
            return d == null ? -1 : Files.getFileStore(d).getUsableSpace();
        } catch (IOException | RuntimeException e) {
            return -1;
        }
    }

    private static Path nearest(Path p) {
        Path d = p.toAbsolutePath().normalize();
        while (d != null && !Files.exists(d)) d = d.getParent();
        return d;
    }

    /** O disco desta pasta está ligado? (Z: de um HD externo desligado não está) */
    public static boolean diskThere(Path p) { return nearest(p) != null; }

    public static boolean sameDisk(Path a, Path b) {
        try {
            Path x = nearest(a), y = nearest(b);
            return x != null && y != null && Files.getFileStore(x).equals(Files.getFileStore(y));
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** Reclama antes de começar se {@code bytes} não cabem com a folga. Disco que não diz quanto tem livre passa. */
    public static void need(Path where, long bytes) throws FullException {
        long free = free(where);
        if (free >= 0 && free < bytes + SAFE) throw new FullException(where, bytes, free);
    }

    /** Este erro foi falta de espaço? Vale para o Windows (em português e inglês), o Java e o ffmpeg. */
    public static boolean isFull(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof FullException) return true;
            if (t.getMessage() != null && saysFull(t.getMessage())) return true;
            if (t == t.getCause()) break;
        }
        return false;
    }

    static boolean saysFull(String text) {
        String s = text.toLowerCase(Locale.ROOT);
        return s.contains("no space left") || s.contains("espaço insuficiente") || s.contains("espa?o insuficiente")
                || s.contains("not enough space") || s.contains("disco cheio") || s.contains("pouco espaço no disco") || s.contains("disk full") || s.contains("disk is full");
    }

    /** O erro com o disco dentro, se foi falta de espaço; senão o mesmo erro. */
    public static IOException explain(IOException e, Path where, long need) {
        return e instanceof FullException || !isFull(e) ? e : new FullException(where, need, Math.max(0, free(where)));
    }

    /** O que dizer de um erro que foi falta de espaço ({@link #isFull}). */
    static FullException full(Throwable e, Path where) {
        for (Throwable t = e; t != null; t = t.getCause()) if (t instanceof FullException f) return f;
        return new FullException(where, 0, Math.max(0, free(where)));
    }

    /** "E:" (ou a pasta, onde não há letra de disco). */
    public static String diskName(Path p) {
        Path root = p.toAbsolutePath().getRoot();
        return root == null ? p.toString() : root.toString().replaceAll("[\\\\/]+$", "").isEmpty() ? root.toString() : root.toString().replaceAll("[\\\\/]+$", "");
    }

    public static String size(long bytes) {
        return bytes >= 1e9 ? String.format(Locale.ROOT, "%.1f GB", bytes / 1e9) : bytes <= 0 ? "0 MB" : Math.max(1, bytes / 1_000_000) + " MB";
    }
}
