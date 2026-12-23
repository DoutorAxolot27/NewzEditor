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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
    /** Cópia do jeito antigo (ou o próprio original) que toca enquanto a nova não fica pronta. */
    private final Map<Path, Path> old = new ConcurrentHashMap<>();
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
        old.clear();
        failed.clear();
    }

    public static boolean isAudio(Path original) {
        return AUDIO.contains(ext(original));
    }

    /**
     * O arquivo que a prévia deve abrir: a cópia, se já existe; senão a do jeito antigo (toca lisa enquanto a nova é
     * feita); senão o original. Todo vídeo ganha uma cópia de até 720p e 30 quadros, com um quadro-chave a cada meio
     * segundo (buscar qualquer ponto = ler até 15 quadros pequenos). O MP4 exportado usa sempre o original.
     */
    public Path playable(Path original) {
        if (original == null) return null;
        if (hasCopy(original)) return ready.get(original);
        Path o = old.computeIfAbsent(original, k -> {
            for (Path f : oldCopies(k)) if (Files.isRegularFile(f)) return f;
            return k;
        });
        return o;
    }

    /** Já tem a cópia do jeito de hoje? */
    public boolean hasCopy(Path original) {
        if (original == null) return false;
        if (ready.containsKey(original)) return true;
        Path c = target(original);
        if (c == null) return false;
        for (Path f : VideoTraits.mayHaveAlpha(original) ? List.of(c, withAlpha(c)) : List.of(c)) {
            if (!Files.isRegularFile(f)) continue;
            ready.put(original, f);
            dropOld(original); // a que estava em uso quando a nova ficou pronta não pôde ser apagada na hora
            return true;
        }
        return false;
    }

    /** As cópias dos jeitos antigos deste vídeo que ainda servem para tocar, da melhor para a pior. */
    private List<Path> oldCopies(Path original) {
        Path c = target(original);
        if (c == null || isAudio(original)) return List.of();
        String base = c.getFileName().toString().replace(COPY_TAG + ".mp4", "");
        List<Path> out = new ArrayList<>();
        // WebM e MOV: até a "-p3" a cópia perdia o fundo transparente
        for (String s : VideoTraits.mayHaveAlpha(original) ? List.of("-p4" + VideoTraits.COPY_SUFFIX, "-p4.mp4") : List.of("-p4.mp4", "-p3.mp4")) out.add(c.resolveSibling(base + s));
        return out;
    }

    /** Apaga as cópias dos jeitos antigos (uns 60 MB por minuto de vídeo). Arquivo em uso fica para a próxima vez. */
    private void dropOld(Path original) {
        Path c = target(original);
        if (c == null || isAudio(original)) return;
        String base = c.getFileName().toString().replace(COPY_TAG + ".mp4", "");
        CompletableFuture.delayedExecutor(3, TimeUnit.SECONDS).execute(() -> {
            for (String s : List.of(".mp4", "-p2.mp4", "-p3.mp4", "-p4.mp4", "-p4" + VideoTraits.COPY_SUFFIX))
                try { Files.deleteIfExists(c.resolveSibling(base + s)); } catch (IOException ignored) { }
        });
    }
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
            if (ok) dropOld(original);
        });
    }

    public void close() { worker.shutdownNow(); }

    /** Muda quando o jeito de fazer a cópia de vídeo muda: a cópia antiga é refeita e apagada. */
    static final String COPY_TAG = "-p5";

    private static Path withAlpha(Path copy) {
        String n = copy.getFileName().toString();
        return copy.resolveSibling(n.substring(0, n.length() - 4) + VideoTraits.COPY_SUFFIX);
    }

    private Path target(Path original) {
        Path dir = cacheDir;
        if (dir == null) return null;
        try {
            return dir.resolve(MediaCache.key(original) + (isAudio(original) ? ".m4a" : COPY_TAG + ".mp4"));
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
        return command(original, out, gpu, alpha, false);
    }

    /** @param fast lê o original pela placa de vídeo, qualquer que seja (se ela não souber, o ffmpeg lê pelo processador) */
    static List<String> command(Path original, Path out, boolean gpu, VideoTraits alpha, boolean fast) {
        List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y"));
        boolean light = PerfProfile.current() == PerfProfile.LEVE;
        if (!isAudio(original)) {
            if (fast && !alpha.alpha()) cmd.addAll(List.of("-hwaccel", "auto"));
            if (light) cmd.addAll(List.of("-threads", String.valueOf(PerfProfile.LEVE.backgroundThreads())));
        }
        cmd.addAll(alpha.input());
        cmd.addAll(List.of("-i", original.toString()));
        if (isAudio(original)) {
            cmd.addAll(List.of("-vn", "-map", "0:a:0"));
        } else {
            // até 1280×720 e 30 quadros, mesmo tempo do original. Quadro-chave a cada 15: com todos os quadros-chave (até a
            // "-p4") cada um tinha que caber sozinho em poucos bytes, e grama e folhas viravam borrões que mudavam a cada
            // quadro. Assim a imagem fica como a do original, quase no mesmo tamanho, e buscar continua na hora
            cmd.addAll(List.of("-map", "0:v:0", "-map", "0:a:0?", "-vf",
                    (light ? "scale='min(960,iw)':'min(540,ih)'" : "scale='min(1280,iw)':'min(720,ih)'") + ":force_original_aspect_ratio=decrease:force_divisible_by=2,fps=30," + (alpha.alpha() ? VideoTraits.PACK : "format=yuv420p")));
            cmd.addAll(gpu ? List.of("-c:v", "h264_nvenc", "-preset", "p4", "-rc", "vbr", "-cq", "19", "-b:v", "0")
                    : light ? List.of("-c:v", "libx264", "-preset", "superfast", "-crf", "20", "-threads", String.valueOf(PerfProfile.LEVE.backgroundThreads()))
                    : List.of("-c:v", "libx264", "-preset", "veryfast", "-crf", "20"));
            cmd.addAll(List.of("-maxrate", "30M", "-bufsize", "30M", "-bf", "0", "-g", "15", "-movflags", "+faststart"));
        }
        cmd.addAll(List.of("-c:a", "aac", "-b:a", "160k", "-ar", "48000", "-ac", "2", "-f", "mp4", out.toString()));
        return cmd;
    }

    /** Roda em prioridade baixa: quem está tocando o vídeo vem primeiro. */
    private static boolean run(List<String> cmd, Path part) throws IOException, InterruptedException {
        Process p = Background.start(new ProcessBuilder(cmd).redirectErrorStream(true));
        try (InputStream in = p.getInputStream()) {
            in.transferTo(java.io.OutputStream.nullOutputStream());
            return p.waitFor() == 0 && Files.isRegularFile(part) && Files.size(part) > 0;
        } finally {
            p.destroyForcibly(); // o editor fechou no meio
        }
    }

    private static boolean make(Path original, Path out) {
        Path part = out.resolveSibling(out.getFileName() + ".part");
        try {
            Files.createDirectories(out.getParent());
            // disco quase cheio: a prévia fica com o original (a cópia de 20 min ocupa uns 1,5 GB)
            if (Files.getFileStore(out.getParent()).getUsableSpace() < 4L << 30) return false;
            Background.awaitQuick(60_000); // primeiro o som e as miniaturas: a cópia pode levar minutos
            boolean gpu = !isAudio(original) && Exporter.gpuAvailable();
            VideoTraits traits = isAudio(original) ? VideoTraits.NONE : VideoTraits.of(original);
            if (!run(command(original, part, gpu, traits, true), part) && !run(command(original, part, gpu, traits, false), part)) {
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
