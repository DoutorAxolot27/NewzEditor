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

    /** Um arquivo por faixa de áudio extra: [0] = 2ª faixa, [1] = 3ª… Reaproveita o que já foi tirado antes. */
    public static List<Path> extract(Path video, Path outDir, MediaInfo info) throws IOException {
        Files.createDirectories(outDir);
        String base = video.getFileName().toString().replaceFirst("\\.[^.]+$", "");
        List<Path> out = new ArrayList<>();
        for (int n = 1; n < info.audioStreams(); n++) {
            Path target = outDir.resolve(base + " (áudio " + (n + 1) + ").m4a");
            out.add(target);
            if (Files.isRegularFile(target) && Files.size(target) > 0) continue;
            Path tmp = outDir.resolve(base + " (áudio " + (n + 1) + ").tmp.m4a");
            boolean aac = "aac".equalsIgnoreCase(info.audioCodecs().get(n));
            List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpegCommand(), "-y", "-v", "error",
                    "-i", video.toAbsolutePath().toString(), "-map", "0:a:" + n, "-vn"));
            if (aac) cmd.addAll(List.of("-c:a", "copy"));
            else cmd.addAll(List.of("-c:a", "aac", "-b:a", "192k"));
            cmd.add(tmp.toAbsolutePath().toString());
            run(cmd);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
        return out;
    }

    private static void run(List<String> cmd) throws IOException {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String log;
        try (InputStream in = p.getInputStream()) { log = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
        try {
            if (!p.waitFor(30, TimeUnit.MINUTES)) { p.destroyForcibly(); throw new IOException("ffmpeg demorou demais"); }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrompido", e);
        }
        if (p.exitValue() != 0) throw new IOException("ffmpeg não separou o áudio: " + log.trim());
    }
}
