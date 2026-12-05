package com.emgn.newzeditor.io;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** Lê a duração real de uma mídia. */
public interface MediaProbe {

    OptionalLong durationMs(Path file);

    /** Usa o ffprobe do PATH, ou o caminho da variável NEWZ_FFPROBE. Guarda o resultado em cache. */
    static MediaProbe ffprobe() { return new Ffprobe(); }

    /** Não lê nada: usa só o durationMs escrito no projeto. */
    static MediaProbe none() { return f -> OptionalLong.empty(); }

    final class Ffprobe implements MediaProbe {
        private final Map<String, OptionalLong> cache = new ConcurrentHashMap<>();

        private static String executable() {
            String env = System.getenv("NEWZ_FFPROBE");
            return env != null && !env.isBlank() ? env : "ffprobe";
        }

        @Override
        public OptionalLong durationMs(Path file) {
            String key;
            try {
                key = file.toAbsolutePath() + "|" + Files.getLastModifiedTime(file).toMillis() + "|" + Files.size(file);
            } catch (IOException e) {
                return OptionalLong.empty();
            }
            return cache.computeIfAbsent(key, k -> run(file));
        }

        private static OptionalLong run(Path file) {
            try {
                Process p = new ProcessBuilder(executable(), "-v", "error",
                        "-show_entries", "format=duration", "-of", "default=nw=1:nk=1",
                        file.toAbsolutePath().toString())
                        .redirectErrorStream(true).start();
                String out;
                try (InputStream in = p.getInputStream()) {
                    out = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
                }
                if (!p.waitFor(20, TimeUnit.SECONDS)) { p.destroyForcibly(); return OptionalLong.empty(); }
                if (p.exitValue() != 0 || out.isEmpty()) return OptionalLong.empty();
                BigDecimal seconds = new BigDecimal(out.lines().findFirst().orElse("").trim());
                return OptionalLong.of(seconds.movePointRight(3).setScale(0, RoundingMode.HALF_UP).longValueExact());
            } catch (IOException | NumberFormatException | ArithmeticException e) {
                return OptionalLong.empty();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return OptionalLong.empty();
            }
        }
    }
}
