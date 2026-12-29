package com.emgn.newzeditor.io;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Vídeo com várias faixas de áudio (ex.: gravação com microfone e som do PC separados):
 * tira da 2ª faixa em diante para arquivos .m4a próprios, ao lado em midia/. O vídeo original nunca muda.
 * A 1ª faixa continua tocando junto com o vídeo. AAC é copiado sem mexer; outros formatos viram AAC (no arquivo novo).
 */
public final class AudioSplitter {
    private AudioSplitter() {}

    /**
     * Um arquivo por faixa de áudio extra: [0] = 2ª faixa, [1] = 3ª… Reaproveita o que já foi tirado antes deste vídeo.
     *
     * @param nameShared há outro vídeo com o mesmo nome no projeto (de outra pasta): o áudio dele não pode ser usado neste
     */
    public static List<Path> extract(Path video, Path outDir, MediaInfo info, long durationMs, boolean nameShared) throws IOException {
        Files.createDirectories(outDir);
        String base = video.getFileName().toString().replaceFirst("\\.[^.]+$", "");
        String mark = MARK + Files.size(video) + ":" + durationMs;
        List<Path> out = new ArrayList<>();
        for (int n = 1; n < info.audioStreams(); n++) {
            Path target = null;
            boolean done = false;
            for (int twin = 1; target == null; twin++) {
                Path f = outDir.resolve(base + (twin == 1 ? "" : "-" + twin) + " (áudio " + (n + 1) + ").m4a");
                boolean there = Files.isRegularFile(f) && Files.size(f) > 0;
                if (there && !cameFrom(f, mark, durationMs, nameShared)) continue; // é de outro vídeo com este nome
                target = f;
                done = there;
            }
            out.add(target);
            if (done) continue;
            DiskSpace.need(outDir, Math.max(5_000_000L, Math.max(0, durationMs) * 24)); // uns 192 kbit/s
            Path tmp = outDir.resolve(target.getFileName().toString().replaceFirst("m4a$", "tmp.m4a"));
            boolean aac = "aac".equalsIgnoreCase(info.audioCodecs().get(n));
            List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpegCommand(), "-y", "-v", "error",
                    "-i", video.toAbsolutePath().toString(), "-map", "0:a:" + n, "-vn"));
            if (aac) cmd.addAll(List.of("-c:a", "copy"));
            else cmd.addAll(List.of("-c:a", "aac", "-b:a", "192k"));
            cmd.addAll(List.of("-metadata", "comment=" + mark, tmp.toAbsolutePath().toString()));
            try {
                run(cmd);
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                Files.deleteIfExists(tmp);
                throw DiskSpace.explain(e, outDir, 0);
            }
        }
        return out;
    }

    /** No comentário do áudio: de qual vídeo ele saiu (tamanho e duração). */
    private static final String MARK = "newz:";

    /** Este áudio saiu deste vídeo? Os separados por uma versão antiga não têm a marca: vale o nome e, se ele se repete, a duração. */
    private static boolean cameFrom(Path audio, String mark, long durationMs, boolean nameShared) {
        try {
            com.google.gson.JsonObject format = MediaInfo.read(audio, "format=duration:format_tags=comment:stream=codec_type").getAsJsonObject("format");
            com.google.gson.JsonObject tags = format.getAsJsonObject("tags");
            String made = tags == null || !tags.has("comment") ? "" : tags.get("comment").getAsString();
            if (made.startsWith(MARK)) return made.equals(mark);
            return !nameShared || Math.abs(format.get("duration").getAsDouble() * 1000 - durationMs) <= 500;
        } catch (IOException | RuntimeException e) {
            return !nameShared;
        }
    }

    // ---------------------------------------------------------------- o que ficou pela metade

    private static final String PENDING = "separar.txt";

    /** Vídeos (caminhos do projeto) com a separação pedida e não terminada: o projeto fechou no meio, ou o disco encheu. */
    public static synchronized List<String> pending(Path work) {
        try {
            return Files.readAllLines(work.resolve(PENDING), StandardCharsets.UTF_8).stream().filter(l -> !l.isBlank()).distinct().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /** Anota (ou risca) um vídeo da lista de {@link #pending(Path)}. */
    public static synchronized void pending(Path work, String mediaPath, boolean waiting) {
        List<String> all = new ArrayList<>(pending(work));
        if (waiting == all.contains(mediaPath)) return;
        if (waiting) all.add(mediaPath); else all.remove(mediaPath);
        try {
            if (all.isEmpty()) Files.deleteIfExists(work.resolve(PENDING));
            else { Files.createDirectories(work); Files.write(work.resolve(PENDING), all, StandardCharsets.UTF_8); }
        } catch (IOException ignored) { } // disco cheio: só não continua sozinho
    }

    private static void run(List<String> cmd) throws IOException {
        Process p = Background.open(new ProcessBuilder(cmd).redirectErrorStream(true));
        String log;
        try (InputStream in = p.getInputStream()) { log = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
        try {
            if (!p.waitFor(30, TimeUnit.MINUTES)) { p.destroyForcibly(); throw new IOException("ffmpeg demorou demais"); }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrompido", e);
        }
        if (Background.stopped(p)) throw new java.io.InterruptedIOException("interrompido"); // o projeto fechou no meio
        if (p.exitValue() != 0) throw new IOException("ffmpeg não separou o áudio: " + log.trim());
    }
}
