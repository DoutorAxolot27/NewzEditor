package com.emgn.newzeditor.io;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Miniaturas e forma de onda das mídias, para a timeline. Geradas pelo ffmpeg em segundo plano
 * e guardadas em {@code .newz-cache/} na pasta do projeto (dá para apagar: são refeitas sozinhas).
 * As mídias nunca são alteradas.
 */
public final class MediaCache {
    /** Forma de onda: um valor 0–255 (pico) a cada {@link #WAVE_STEP_MS} ms do arquivo. */
    public static final int WAVE_STEP_MS = 10;
    private static final int WAVE_RATE = 4000;
    /** Altura das miniaturas em px: nítidas mesmo com a faixa 3× mais alta (a timeline carrega no tamanho que precisa). */
    public static final int THUMB_H = 180;

    /** Miniaturas: o quadro i mostra o instante i × intervalMs do arquivo. */
    public record Thumbs(long intervalMs, List<Path> frames) {}

    private static final byte[] NONE = new byte[0];
    private final Map<Path, byte[]> waves = new ConcurrentHashMap<>();
    private final Map<Path, Thumbs> thumbs = new ConcurrentHashMap<>();
    private final Set<String> queued = ConcurrentHashMap.newKeySet();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "newz-miniaturas");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    /** As ondas têm a fila delas: são rápidas (1 a 2 s num vídeo de 30 min) e não esperam as miniaturas. */
    private final ExecutorService waveWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "newz-ondas");
        t.setDaemon(true);
        return t;
    });
    private final Runnable onReady;

    /** onReady é chamado (fora da thread da tela) quando algo novo fica pronto. */
    public MediaCache(Runnable onReady) { this.onReady = onReady; }

    private volatile boolean hold;

    /** Enquanto a prévia toca, não começa trabalho novo (para não disputar o computador com ela). */
    public void setHold(boolean h) { hold = h; }

    private void waitHold() {
        long until = System.currentTimeMillis() + 120_000;
        while (hold && System.currentTimeMillis() < until) {
            try { Thread.sleep(150); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }

    /** Forma de onda, ou null enquanto não está pronta (já pede para gerar). Arquivo sem som: vetor vazio. */
    public byte[] wave(Path cacheDir, Path media) {
        byte[] w = waves.get(media);
        if (w != null) return w;
        if (queued.add("onda:" + media)) waveWorker.submit(() -> { loadWave(cacheDir, media); onReady.run(); });
        return null;
    }

    /** Miniaturas, ou null enquanto não estão prontas (já pede para gerar). */
    public Thumbs thumbs(Path cacheDir, Path media, long durationMs) {
        Thumbs t = thumbs.get(media);
        if (t != null) return t;
        if (queued.add("mini:" + media)) worker.submit(() -> { waitHold(); loadThumbs(cacheDir, media, durationMs); onReady.run(); });
        return null;
    }

    /** Espera o que está na fila (usado nos testes). */
    public boolean awaitIdle(long ms) {
        try {
            long until = System.currentTimeMillis() + ms;
            waveWorker.submit(() -> {}).get(ms, TimeUnit.MILLISECONDS);
            return worker.submit(() -> {}).get(Math.max(1, until - System.currentTimeMillis()), TimeUnit.MILLISECONDS) == null;
        } catch (Exception e) {
            return false;
        }
    }

    public void close() { worker.shutdownNow(); waveWorker.shutdownNow(); exactWorker.shutdownNow(); }

    // ---------------------------------------------------------------- miniaturas exatas (timeline com zoom)

    /** As miniaturas exatas ficam de 250 em 250 ms do arquivo. */
    public static final long EXACT_STEP_MS = 250;
    private final Map<String, Path> exact = new ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentLinkedDeque<ExactReq> exactQueue = new java.util.concurrent.ConcurrentLinkedDeque<>();
    private record ExactReq(String key, Runnable job) {}
    private final ExecutorService exactWorker = Executors.newFixedThreadPool(PerfProfile.current().thumbWorkers(), r -> { // 1 a 3 de cada vez (pelo computador): cada uma leva uns 0,5 s num vídeo longo
        Thread t = new Thread(r, "newz-miniaturas-exatas");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    /**
     * Miniatura do quadro exato em {@code ms} (arredondado para 250 ms), para a timeline com muito zoom, quando as
     * miniaturas comuns (uma a cada vários segundos em vídeos longos) ficariam longe do instante. Null enquanto
     * não está pronta (já pede para gerar; os pedidos mais novos vêm primeiro).
     */
    public Path exactThumb(Path cacheDir, Path media, long ms) {
        long at = Math.max(0, Math.round((double) ms / EXACT_STEP_MS) * EXACT_STEP_MS);
        String id = media + "|" + at;
        Path p = exact.get(id);
        if (p != null) return p;
        if (!queued.add("exata:" + id)) return null;
        exactQueue.addLast(new ExactReq("exata:" + id, () -> {
            waitHold();
            try {
                Path f = cacheDir.resolve("miniaturas-" + THUMB_H).resolve(key(media)).resolve("exatas").resolve(at + ".jpg");
                if (!Files.isRegularFile(f)) {
                    Files.createDirectories(f.getParent());
                    String sec = String.format(java.util.Locale.ROOT, "%.3f", at / 1000.0);
                    run(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-ss", sec, "-i", media.toString(),
                            "-frames:v", "1", "-vf", "scale=-2:" + THUMB_H, "-q:v", "4", f.toString()));
                }
                if (Files.isRegularFile(f)) { exact.put(id, f); onReady.run(); }
            } catch (IOException | RuntimeException e) {
                // sem a exata: a timeline continua com a miniatura comum
            }
        }));
        // fila longa (rolou a timeline): esquece os pedidos mais velhos, que já saíram da tela
        while (exactQueue.size() > 40) {
            ExactReq old = exactQueue.pollFirst();
            if (old != null) queued.remove(old.key()); // pode pedir de novo se voltar para a tela
        }
        exactWorker.submit(() -> { ExactReq r = exactQueue.pollLast(); if (r != null) r.job().run(); });
        return null;
    }

    // ---------------------------------------------------------------- geração

    private void loadWave(Path cacheDir, Path media) {
        try {
            Path f = cacheDir.resolve("onda").resolve(key(media) + ".bin");
            if (Files.isRegularFile(f)) { waves.put(media, Files.readAllBytes(f)); return; }
            byte[] pcm = longRun(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-i", media.toString(),
                    "-map", "0:a:0", "-ac", "1", "-ar", String.valueOf(WAVE_RATE), "-f", "s16le", "-"));
            byte[] w = pcm == null ? NONE : peaks(pcm);
            waves.put(media, w);
            Files.createDirectories(f.getParent());
            Files.write(f, w);
        } catch (IOException | RuntimeException e) {
            waves.put(media, NONE);
        }
    }

    /** PCM 16 bits mono → um pico (0–255) a cada 10 ms. */
    static byte[] peaks(byte[] pcm) {
        int per = WAVE_RATE * WAVE_STEP_MS / 1000;
        int samples = pcm.length / 2;
        byte[] out = new byte[(samples + per - 1) / per];
        for (int b = 0; b < out.length; b++) {
            int max = 0;
            for (int s = b * per; s < Math.min(samples, (b + 1) * per); s++) {
                int v = Math.abs((short) ((pcm[2 * s] & 0xff) | (pcm[2 * s + 1] << 8)));
                if (v > max) max = v;
            }
            out[b] = (byte) Math.min(255, max / 128);
        }
        return out;
    }

    private void loadThumbs(Path cacheDir, Path media, long durationMs) {
        try {
            Path dir = cacheDir.resolve("miniaturas-" + THUMB_H).resolve(key(media));
            Path done = dir.resolve("pronto.txt");
            if (!Files.isRegularFile(done)) {
                long interval = intervalFor(durationMs);
                Files.createDirectories(dir);
                String fps = String.format(java.util.Locale.ROOT, "%.6f", 1000.0 / interval);
                // vídeo longo: só os quadros-chave (um a cada 1 a 4 s) e a placa de vídeo, se tiver. Decodificar tudo levava
                // 83 s num vídeo de 30 min em 1080p60; assim, 4,6 s. Vídeo curto: todos os quadros (é rápido e fica exato).
                List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-hwaccel", "auto"));
                if (durationMs <= 0 || durationMs > 120_000) cmd.addAll(List.of("-skip_frame", "nokey"));
                cmd.addAll(List.of("-i", media.toString(), "-vf", "fps=" + fps + ":round=down,scale=-2:" + THUMB_H, "-q:v", "4", dir.resolve("%05d.jpg").toString()));
                byte[] r = longRun(cmd);
                if (r == null) // algum formato não aceita o jeito rápido: do jeito de antes
                    r = longRun(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-i", media.toString(),
                            "-vf", "fps=" + fps + ":round=down,scale=-2:" + THUMB_H, "-q:v", "4", dir.resolve("%05d.jpg").toString()));
                if (r == null) { thumbs.put(media, new Thumbs(interval, List.of())); return; }
                Files.writeString(done, String.valueOf(interval), StandardCharsets.UTF_8);
            }
            long interval = Long.parseLong(Files.readString(done, StandardCharsets.UTF_8).trim());
            List<Path> frames = new ArrayList<>();
            for (int i = 1; ; i++) {
                Path p = dir.resolve(String.format("%05d.jpg", i));
                if (!Files.isRegularFile(p)) break;
                frames.add(p);
            }
            thumbs.put(media, new Thumbs(interval, frames));
        } catch (IOException | RuntimeException e) {
            thumbs.put(media, new Thumbs(1000, List.of()));
        }
    }

    /** Uma miniatura a cada 0,5–10 s, no máximo ~200 por arquivo. */
    public static long intervalFor(long durationMs) {
        return Math.max(500, Math.min(10_000, durationMs / 200));
    }

    /** Nome do cache: muda se o arquivo mudar (caminho, tamanho ou data). */
    static String key(Path media) throws IOException {
        String id = media.toAbsolutePath().normalize() + "|" + Files.size(media) + "|" + Files.getLastModifiedTime(media).toMillis();
        try {
            byte[] h = MessageDigest.getInstance("SHA-1").digest(id.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", h[i]));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            return Integer.toHexString(id.hashCode());
        }
    }

    /** Trabalho que lê o arquivo inteiro: em prioridade baixa, e a cópia leve espera por ele. */
    private static byte[] longRun(List<String> cmd) {
        Background.quickStarted();
        try { return run(cmd, true); } finally { Background.quickDone(); }
    }

    private static byte[] run(List<String> cmd) { return run(cmd, false); }

    /** Roda o ffmpeg e devolve a saída, ou null se falhou. */
    private static byte[] run(List<String> cmd, boolean calm) {
        try {
            Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (calm) Background.calm(p);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = p.getInputStream()) { in.transferTo(out); }
            return p.waitFor() == 0 ? out.toByteArray() : null;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
