package com.emgn.newzeditor.io;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;

/** Lê a duração real de uma mídia. */
public interface MediaProbe {

    OptionalLong durationMs(Path file);

    /** O que se sabe de uma mídia: a duração e, se ela não pode ser lida, o motivo (null = dá para ler, ou ainda não se sabe). */
    record Read(OptionalLong duration, String problem) {}

    default Read read(Path file) { return new Read(durationMs(file), null); }

    /** Usa o ffprobe do PATH, ou o caminho da variável NEWZ_FFPROBE. Guarda o resultado em cache. */
    static MediaProbe ffprobe() { return new Ffprobe(); }

    /** Não lê nada: usa só o durationMs escrito no projeto. */
    static MediaProbe none() { return f -> OptionalLong.empty(); }

    final class Ffprobe implements MediaProbe {
        private static final Read UNKNOWN = new Read(OptionalLong.empty(), null);
        private final Map<String, Read> cache = new ConcurrentHashMap<>();

        @Override
        public OptionalLong durationMs(Path file) { return read(file).duration(); }

        @Override
        public Read read(Path file) {
            String key;
            try {
                key = file.toAbsolutePath() + "|" + Files.getLastModifiedTime(file).toMillis() + "|" + Files.size(file);
            } catch (IOException e) {
                return UNKNOWN;
            }
            return cache.computeIfAbsent(key, k -> run(file));
        }

        /** Já leu este arquivo? (aí {@link #durationMs} responde na hora) */
        public boolean knows(Path file) {
            try {
                return cache.containsKey(file.toAbsolutePath() + "|" + Files.getLastModifiedTime(file).toMillis() + "|" + Files.size(file));
            } catch (IOException e) {
                return true; // sumiu: não há o que esperar
            }
        }

        private final java.util.Set<String> pending = ConcurrentHashMap.newKeySet();
        private final java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "newz-ffprobe");
            t.setDaemon(true);
            return t;
        });

        /**
         * Para a thread da tela: devolve na hora o que já está no cache; se ainda não leu, devolve vazio,
         * roda o ffprobe em segundo plano e chama {@code onReady} (em outra thread) quando terminar.
         */
        public MediaProbe later(Runnable onReady) {
            return new MediaProbe() {
                @Override
                public OptionalLong durationMs(Path file) { return read(file).duration(); }

                @Override
                public Read read(Path file) {
                    String key;
                    try {
                        key = file.toAbsolutePath() + "|" + Files.getLastModifiedTime(file).toMillis() + "|" + Files.size(file);
                    } catch (IOException e) {
                        return UNKNOWN;
                    }
                    Read hit = cache.get(key);
                    if (hit != null) return hit;
                    if (pending.add(key)) worker.execute(() -> {
                        cache.put(key, run(file));
                        pending.remove(key);
                        onReady.run();
                    });
                    return UNKNOWN;
                }
            };
        }

        private static Read run(Path file) {
            try {
                JsonObject format = MediaInfo.read(file, "format=duration:stream=codec_type,width:stream_disposition=attached_pic").getAsJsonObject("format");
                if (format == null || !format.has("duration")) return UNKNOWN; // imagem: não tem duração
                return new Read(OptionalLong.of(new BigDecimal(format.get("duration").getAsString().trim()).movePointRight(3)
                        .setScale(0, RoundingMode.HALF_UP).longValueExact()), null);
            } catch (MediaInfo.Unreadable e) {
                return new Read(OptionalLong.empty(), e.reason);
            } catch (IOException | RuntimeException e) { // sem ffprobe, demorou demais ou duração "N/A": não se sabe
                return UNKNOWN;
            }
        }
    }
}
