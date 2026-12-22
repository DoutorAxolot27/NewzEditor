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

    public static boolean isAudio(Path original) {
        return AUDIO.contains(ext(original));
    }

    /**
     * O arquivo que a prévia deve abrir: a cópia, se já existe; senão o original.
     * Todo vídeo ganha uma cópia com todo quadro como quadro-chave (buscar qualquer ponto = ler 1 quadro), até 720p e 30
     * quadros. É o que os editores abertos fazem (proxy "intra"). O MP4 exportado usa sempre o original.
     */
    public Path playable(Path original) {
        if (original == null) return null;
        Path r = ready.get(original);
        if (r != null) return r;
        Path c = target(original);
        if (c == null) return original;
        for (Path f : VideoTraits.mayHaveAlpha(original) ? List.of(c, withAlpha(c)) : List.of(c)) {
            if (!Files.isRegularFile(f)) continue;
            ready.put(original, f);
            return f;
        }
        return original;
    }

    public boolean hasCopy(Path original) { return original != null && !playable(original).equals(original); }
    public boolean pending(Path original) { return pending.contains(original); }
    public boolean failed(Path original) { return failed.contains(original); }
    /** Alguma cópia ainda sendo feita? */
    public boolean busy() { return !pending.isEmpty(); }

    /** Pede a cópia (uma vez por arquivo). Ao terminar, avisa a tela. */
    public void request(Path original) {
        if (original == null || failed.contains(original) || pending.contains(original) || hasCopy(original) || !pending.add(original)) return;
        Path plain = target(original);
        if (plain == null) { pending.remove(original); return; }
        fx.accept(() -> listener.started(original));
        worker.submit(() -> {
            Path out = !isAudio(original) && VideoTraits.of(original).alpha() ? withAlpha(plain) : plain;
            boolean ok = make(original, out);
            pending.remove(original);
            if (ok) ready.put(original, out); else failed.add(original);
            fx.accept(() -> listener.finished(original, ok));
        });
    }

    public void close() { worker.shutdownNow(); }

    /** Muda quando o jeito de fazer a cópia de vídeo muda: a cópia antiga é refeita e apagada. */
    static final String COPY_TAG = "-p3";
    /** WebM e MOV: até a "-p3" a cópia perdia o fundo transparente. */
    static final String COPY_TAG_ALPHA = "-p4";

    private static String tag(Path original) {
        String e = ext(original);
        return e.equals("webm") || e.equals("mov") ? COPY_TAG_ALPHA : COPY_TAG;
    }

    private static Path withAlpha(Path copy) {
        String n = copy.getFileName().toString();
        return copy.resolveSibling(n.substring(0, n.length() - 4) + VideoTraits.COPY_SUFFIX);
    }

    private Path target(Path original) {
        Path dir = cacheDir;
        if (dir == null) return null;
        try {
            return dir.resolve(MediaCache.key(original) + (isAudio(original) ? ".m4a" : tag(original) + ".mp4"));
        } catch (IOException e) {
            return null;
        }
    }

    /** Comando do ffmpeg para a cópia (público para o teste). */
    public static List<String> command(Path original, Path out) {
        return command(original, out, false);
    }

    /** Com {@code gpu}, o vídeo sai pela placa NVIDIA (h264_nvenc), bem mais rápido. */
    public static List<String> command(Path original, Path out, boolean gpu) {
        return command(original, out, gpu, VideoTraits.NONE);
    }

    /** Vídeo com fundo transparente ({@code alpha}): a máscara vai embaixo da imagem, no mesmo quadro. */
    static List<String> command(Path original, Path out, boolean gpu, VideoTraits alpha) {
        List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y"));
        cmd.addAll(alpha.input());
        cmd.addAll(List.of("-i", original.toString()));
        if (isAudio(original)) {
            cmd.addAll(List.of("-vn", "-map", "0:a:0"));
        } else {
            // até 1280×720 e 30 quadros, todo quadro é quadro-chave para buscar na hora; mesmo tempo do original
            cmd.addAll(List.of("-map", "0:v:0", "-map", "0:a:0?", "-vf",
                    "scale='min(1280,iw)':'min(720,ih)':force_original_aspect_ratio=decrease:force_divisible_by=2,fps=30," + (alpha.alpha() ? VideoTraits.PACK : "format=yuv420p")));
            cmd.addAll(gpu ? List.of("-c:v", "h264_nvenc", "-preset", "p2", "-rc", "vbr", "-cq", "26", "-bf", "0")
                    : List.of("-c:v", "libx264", "-preset", "veryfast", "-crf", "25"));
            cmd.addAll(List.of("-g", "1", "-movflags", "+faststart"));
        }
        cmd.addAll(List.of("-c:a", "aac", "-b:a", "160k", "-ar", "48000", "-ac", "2", "-f", "mp4", out.toString()));
        return cmd;
    }

    private static boolean make(Path original, Path out) {
        Path part = out.resolveSibling(out.getFileName() + ".part");
        try {
            Files.createDirectories(out.getParent());
            // disco quase cheio: a prévia fica com o original (a cópia de 20 min ocupa uns 1,5 GB)
            if (Files.getFileStore(out.getParent()).getUsableSpace() < 4L << 30) return false;
            Process p = new ProcessBuilder(command(original, part, !isAudio(original) && Exporter.gpuAvailable(), isAudio(original) ? VideoTraits.NONE : VideoTraits.of(original))).redirectErrorStream(true).start();
            try (InputStream in = p.getInputStream()) { in.transferTo(java.io.OutputStream.nullOutputStream()); }
            if (p.waitFor() != 0 || !Files.isRegularFile(part) || Files.size(part) == 0) {
                Files.deleteIfExists(part);
                return false;
            }
            Files.move(part, out, StandardCopyOption.REPLACE_EXISTING);
            // as cópias dos jeitos antigos (sem marca, "-p2") não servem mais: libera o espaço
            String name = out.getFileName().toString();
            if (!isAudio(original)) {
                String base = MediaCache.key(original);
                for (String old : List.of("", "-p2", "-p3")) if (!name.equals(base + old + ".mp4")) Files.deleteIfExists(out.resolveSibling(base + old + ".mp4"));
            }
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
