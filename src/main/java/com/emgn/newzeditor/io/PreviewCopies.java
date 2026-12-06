package com.emgn.newzeditor.io;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Cópias leves para a <b>prévia</b> das mídias que o player do JavaFX não toca (MKV, WebM, MOV, AVI, OGG, FLAC,
 * vídeo em codec que ele não abre…). Ficam em {@code .newz-cache/previa/}, em H.264 + AAC, com os mesmos tempos do
 * original. O arquivo original nunca é mexido, e o MP4 final continua saindo do original.
 */
public final class PreviewCopies {
    /** O que o JavaFX abre (H.264/AAC em MP4, MP3, WAV, AIFF, FLV). O resto vai para uma cópia. */
    private static final Set<String> PLAYABLE = Set.of("mp4", "m4v", "m4a", "mp3", "wav", "aif", "aiff", "flv", "fxm");
    private static final Set<String> AUDIO = Set.of("mp3", "wav", "m4a", "aac", "ogg", "oga", "opus", "flac", "aif", "aiff", "wma");

    /** Avisos para a tela (chamados na thread da tela, via {@code fx}). */
    public interface Listener {
        void started(Path original);
        void finished(Path original, boolean ok);
    }

    private final Consumer<Runnable> fx;
    private final Listener listener;
    private final Map<Path, Path> ready = new ConcurrentHashMap<>();
    private final Set<Path> pending = ConcurrentHashMap.newKeySet();
    private final Set<Path> failed = ConcurrentHashMap.newKeySet();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "copias-previa");
        t.setDaemon(true);
        return t;
    });
    private volatile Path cacheDir;

    public PreviewCopies(Consumer<Runnable> fx, Listener listener) {
        this.fx = fx;
        this.listener = listener;
    }

    /** Pasta do projeto aberto (o cache fica em {@code .newz-cache/previa/} dentro dela). */
    public void setProjectDir(Path projectDir) {
        Path c = projectDir == null ? null : projectDir.resolve(".newz-cache").resolve("previa");
        if (c != null && c.equals(cacheDir)) return;
        cacheDir = c;
        ready.clear();
        failed.clear();
    }

    /** true se pela extensão o JavaFX não abre o arquivo. */
    public static boolean needsCopy(Path original) {
        return !PLAYABLE.contains(ext(original));
    }

    public static boolean isAudio(Path original) {
        return AUDIO.contains(ext(original));
    }

    /** O arquivo que a prévia deve abrir: a cópia, se já existe; senão o original. */
    public Path playable(Path original) {
        if (original == null) return null;
        Path r = ready.get(original);
        if (r != null) return r;
        Path c = target(original);
        if (c != null && Files.isRegularFile(c)) {
            ready.put(original, c);
            return c;
        }
        return original;
    }

    public boolean hasCopy(Path original) { return original != null && !playable(original).equals(original); }
    public boolean pending(Path original) { return pending.contains(original); }
    public boolean failed(Path original) { return failed.contains(original); }

    /** Pede a cópia (uma vez por arquivo). Ao terminar, avisa a tela. */
    public void request(Path original) {
        if (original == null || hasCopy(original) || failed.contains(original) || !pending.add(original)) return;
        Path out = target(original);
        if (out == null) { pending.remove(original); return; }
        fx.accept(() -> listener.started(original));
        worker.submit(() -> {
            boolean ok = make(original, out);
            pending.remove(original);
            if (ok) ready.put(original, out); else failed.add(original);
            fx.accept(() -> listener.finished(original, ok));
        });
    }

    public void close() { worker.shutdownNow(); }

    private Path target(Path original) {
        Path dir = cacheDir;
        if (dir == null) return null;
        try {
            return dir.resolve(MediaCache.key(original) + (isAudio(original) ? ".m4a" : ".mp4"));
        } catch (IOException e) {
            return null;
        }
    }

    /** Comando do ffmpeg para a cópia (público para o teste). */
    public static List<String> command(Path original, Path out) {
        List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y",
                "-i", original.toString()));
        if (isAudio(original)) {
            cmd.addAll(List.of("-vn", "-map", "0:a:0"));
        } else {
            // até 1280 de largura, quadro-chave a cada ~1 s para buscar rápido; mesmo tempo do original
            cmd.addAll(List.of("-map", "0:v:0", "-map", "0:a:0?",
                    "-vf", "scale='min(1280,iw)':-2,format=yuv420p",
                    "-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-g", "30", "-movflags", "+faststart"));
        }
        cmd.addAll(List.of("-c:a", "aac", "-b:a", "160k", "-ar", "48000", "-ac", "2", "-f", "mp4", out.toString()));
        return cmd;
    }

    private static boolean make(Path original, Path out) {
        Path part = out.resolveSibling(out.getFileName() + ".part");
        try {
            Files.createDirectories(out.getParent());
            Process p = new ProcessBuilder(command(original, part)).redirectErrorStream(true).start();
            try (InputStream in = p.getInputStream()) { in.transferTo(java.io.OutputStream.nullOutputStream()); }
            if (p.waitFor() != 0 || !Files.isRegularFile(part) || Files.size(part) == 0) {
                Files.deleteIfExists(part);
                return false;
            }
            Files.move(part, out, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException e) {
            try { Files.deleteIfExists(part); } catch (IOException ignored) { }
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static String ext(Path p) {
        String n = p == null ? "" : p.getFileName().toString().toLowerCase(Locale.ROOT);
        int i = n.lastIndexOf('.');
        return i < 0 ? "" : n.substring(i + 1);
    }
}
