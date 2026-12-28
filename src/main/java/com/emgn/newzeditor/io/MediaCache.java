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
 * e guardadas na pasta de trabalho do projeto ({@link WorkFolder}; dá para apagar: são refeitas sozinhas).
 * As mídias nunca são alteradas. O que não deu certo (disco cheio, por exemplo) é tentado de novo sozinho; o que ficou
 * pronto aparece mesmo que não dê para guardar.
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
    /** A onda de um arquivo comprido enquanto é lida: só o que já saiu. */
    private final Map<Path, byte[]> partial = new ConcurrentHashMap<>();
    private final Set<String> queued = ConcurrentHashMap.newKeySet();
    private record Fail(int tries, long atNanos) {}
    /** O que falhou, quantas vezes e quando: é pedido de novo cada vez mais espaçado. */
    private final Map<String, Fail> fails = new ConcurrentHashMap<>();
    private static final long[] WAIT_MS = {4_000, 10_000, 30_000, 60_000, 120_000, 300_000};
    /** Sem ser por falta de espaço, desiste depois destas vezes: o arquivo tem defeito. */
    private static final int GIVE_UP = 3;
    /** Sobe quando o projeto fecha: o que estava sendo feito para ele não conta mais. */
    private volatile int session;
    private volatile java.util.function.Consumer<DiskSpace.FullException> onFull = e -> { };
    private final java.util.concurrent.ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "newz-miniaturas-relogio");
        t.setDaemon(true);
        return t;
    });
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

    /** Chamado (fora da janela) quando algo não coube no disco. */
    public void setOnFull(java.util.function.Consumer<DiskSpace.FullException> c) { onFull = c; }

    /** Abriu espaço no disco: tenta já o que tinha falhado. */
    public void retryFull() { fails.clear(); onReady.run(); }

    /** O projeto fechou: esquece tudo dele (quem para o ffmpeg é {@link Background#stopAll}). */
    public void release() {
        session++;
        exactQueue.clear();
        queued.clear();
        fails.clear();
        partial.clear();
        waves.clear();
        thumbs.clear();
        exact.clear();
    }

    /** Pode pedir agora? (não está na fila, e não falhou há pouco) */
    private boolean ask(String id) {
        Fail f = fails.get(id);
        if (f != null && System.nanoTime() - f.atNanos < WAIT_MS[Math.min(f.tries, WAIT_MS.length) - 1] * 1_000_000L) return false;
        return queued.add(id);
    }

    /** Pedidos na fila ou sendo feitos (sem contar as miniaturas exatas). */
    private final java.util.concurrent.atomic.AtomicInteger waiting = new java.util.concurrent.atomic.AtomicInteger();

    private void submit(ExecutorService on, Runnable r) {
        waiting.incrementAndGet();
        try {
            on.submit(() -> { try { r.run(); } finally { waiting.decrementAndGet(); } });
        } catch (java.util.concurrent.RejectedExecutionException e) { // o editor está fechando
            waiting.decrementAndGet();
        }
    }

    private interface Job { void run() throws IOException; }

    /** Faz o trabalho; se falhar, marca para tentar de novo e chama a tela na hora (é ela quem pede). {@code giveUp}: depois da última vez. */
    private void work(String id, int now, Path where, Job job, Runnable giveUp) {
        if (now != session) return;
        try {
            job.run();
            if (now != session) return;
            fails.remove(id);
            queued.remove(id);
        } catch (IOException | RuntimeException e) {
            if (now != session) return;
            boolean full = DiskSpace.isFull(e);
            Fail old = fails.get(id);
            int tries = old == null ? 1 : old.tries + 1;
            if (!full && tries >= GIVE_UP) { fails.remove(id); queued.remove(id); giveUp.run(); }
            else {
                fails.put(id, new Fail(tries, System.nanoTime()));
                queued.remove(id);
                clock.schedule(() -> { if (now == session) onReady.run(); }, WAIT_MS[Math.min(tries, WAIT_MS.length) - 1] + 50, TimeUnit.MILLISECONDS);
                if (full) onFull.accept(DiskSpace.full(e, where));
            }
        }
        onReady.run();
    }

    /** Forma de onda, ou null enquanto não está pronta (já pede para gerar). Arquivo sem som: vetor vazio. */
    public byte[] wave(Path cacheDir, Path media) {
        byte[] w = waves.get(media);
        if (w != null) return w;
        String id = "onda:" + media;
        int now = session;
        if (ask(id)) submit(waveWorker, () -> work(id, now, cacheDir, () -> loadWave(cacheDir, media, now), () -> waves.put(media, NONE)));
        return null;
    }

    /** Como {@link #wave}, mas com o começo da onda enquanto o resto é lido (um valor a cada {@link #WAVE_STEP_MS} ms). */
    public byte[] waveSoFar(Path cacheDir, Path media) {
        byte[] w = wave(cacheDir, media);
        return w != null ? w : partial.get(media);
    }

    /** Miniaturas, ou null enquanto não estão prontas (já pede para gerar). */
    public Thumbs thumbs(Path cacheDir, Path media, long durationMs) {
        Thumbs t = thumbs.get(media);
        if (t != null) return t;
        String id = "mini:" + media;
        int now = session;
        if (ask(id)) submit(worker, () -> { waitHold(); work(id, now, cacheDir, () -> loadThumbs(cacheDir, media, durationMs, now), () -> thumbs.put(media, new Thumbs(1000, List.of()))); });
        return null;
    }

    /** As miniaturas já prontas, sem pedir nada. */
    public Thumbs readyThumbs(Path media) { return thumbs.get(media); }

    /** Ainda fazendo (ou esperando para tentar de novo) as miniaturas ou a onda deste arquivo? */
    public boolean preparing(Path media, boolean picture) {
        return picture ? !thumbs.containsKey(media) : !waves.containsKey(media);
    }

    /** Espera o que está na fila (usado nos testes). */
    public boolean awaitIdle(long ms) {
        try {
            long until = System.currentTimeMillis() + ms;
            while (waiting.get() > 0 && System.currentTimeMillis() < until) Thread.sleep(10);
            return waiting.get() == 0;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public void close() { session++; clock.shutdownNow(); worker.shutdownNow(); waveWorker.shutdownNow(); exactWorker.shutdownNow(); }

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
        String job = "exata:" + id;
        int now = session;
        if (!ask(job)) return null;
        exactQueue.addLast(new ExactReq(job, () -> {
            waitHold();
            work(job, now, cacheDir, () -> {
                String name = "miniaturas-" + THUMB_H + "/" + key(media) + "/exatas/" + at + ".jpg";
                Path f = WorkFolder.find(cacheDir, name);
                if (!Files.isRegularFile(f) || Files.size(f) == 0) {
                    f = WorkFolder.forWriting(cacheDir, name, 1L << 20, WorkFolder.KEEP_FREE_SMALL);
                    Files.createDirectories(f.getParent());
                    Path part = f.resolveSibling(at + ".parte.jpg"); // pela metade (disco cheio) nunca fica com o nome certo
                    String sec = String.format(java.util.Locale.ROOT, "%.3f", at / 1000.0);
                    boolean ok = make(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-ss", sec, "-i", media.toString(),
                            "-frames:v", "1", "-vf", "scale=-2:" + THUMB_H, "-q:v", "4", part.toString()), part.getParent(), now);
                    if (!ok || !Files.isRegularFile(part) || Files.size(part) == 0) { Files.deleteIfExists(part); throw new IOException("sem quadro em " + at); }
                    Files.move(part, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                if (now == session) exact.put(id, f);
            }, () -> queued.add(job)); // sem a exata: a timeline continua com a miniatura comum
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

    private static final byte[] WAVE_END = {'o', 'n', 'd', 'a'};

    private void loadWave(Path cacheDir, Path media, int now) throws IOException {
        String name = "onda/" + key(media) + ".onda";
        Path f = WorkFolder.find(cacheDir, name);
        if (Files.isRegularFile(f)) {
            byte[] all = Files.readAllBytes(f);
            int n = all.length - WAVE_END.length;
            // sem a marca do fim, foi gravada pela metade (disco cheio): faz de novo
            if (n >= 0 && java.util.Arrays.equals(all, n, all.length, WAVE_END, 0, WAVE_END.length)) { waves.put(media, java.util.Arrays.copyOf(all, n)); return; }
        }
        byte[] w = readWave(media, now);
        if (now != session) return;
        waves.put(media, w);
        partial.remove(media);
        // pronta: já aparece. Guardar é só para não refazer da próxima vez
        try {
            Path to = WorkFolder.forWriting(cacheDir, name, w.length, WorkFolder.KEEP_FREE_SMALL), part = to.resolveSibling(to.getFileName() + ".part");
            Files.createDirectories(to.getParent());
            byte[] all = java.util.Arrays.copyOf(w, w.length + WAVE_END.length);
            System.arraycopy(WAVE_END, 0, all, w.length, WAVE_END.length);
            Files.write(part, all);
            Files.move(part, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.deleteIfExists(cacheDir.resolve("onda").resolve(key(media) + ".bin")); // a do jeito antigo
        } catch (IOException ignored) { }
    }

    /** Lê o som inteiro e devolve os picos. Vai juntando aos poucos: um vídeo de 80 min não cabe todo na memória de uma vez. */
    private byte[] readWave(Path media, int now) throws IOException {
        Background.quickStarted();
        Process p = null;
        java.util.concurrent.ScheduledFuture<?> watch = null;
        try {
            Process pr = p = Background.start(new ProcessBuilder(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-i", media.toString(),
                    "-map", "0:a:0", "-ac", "1", "-ar", String.valueOf(WAVE_RATE), "-f", "s16le", "-")), () -> now != session);
            StringBuilder said = new StringBuilder();
            Thread err = new Thread(() -> {
                try (java.io.BufferedReader r = pr.errorReader(StandardCharsets.UTF_8)) {
                    for (String l; (l = r.readLine()) != null; ) if (said.length() < 4000) said.append(l).append('\n');
                } catch (IOException ignored) { }
            }, "newz-onda-avisos");
            err.setDaemon(true);
            err.start();
            java.util.concurrent.atomic.AtomicLong last = new java.util.concurrent.atomic.AtomicLong(System.nanoTime());
            watch = clock.scheduleAtFixedRate(() -> { if (System.nanoTime() - last.get() > Background.STALL_MS * 1_000_000L) pr.destroyForcibly(); }, 5, 5, TimeUnit.SECONDS);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[WAVE_RATE * 2 * 10]; // 10 s de som: um número inteiro de picos
            long shown = System.nanoTime();
            try (InputStream in = pr.getInputStream()) {
                for (int n; (n = in.readNBytes(buf, 0, buf.length)) > 0; ) {
                    out.writeBytes(peaks(n == buf.length ? buf : java.util.Arrays.copyOf(buf, n)));
                    last.set(System.nanoTime());
                    if (now == session && System.nanoTime() - shown > 700_000_000L) {
                        shown = System.nanoTime();
                        partial.put(media, out.toByteArray());
                        onReady.run();
                    }
                }
            }
            int exit = pr.waitFor();
            if (Background.stopped(pr)) throw new IOException("interrompido");
            if (out.size() > 0) return out.toByteArray(); // um defeito no fim do arquivo não joga fora o resto
            err.join(1000);
            if (exit == 0 || said.toString().contains("matches no streams")) return NONE; // não tem som
            throw new IOException(said.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrompido", e);
        } finally {
            if (watch != null) watch.cancel(false);
            if (p != null) p.destroyForcibly();
            Background.quickDone();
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

    private void loadThumbs(Path cacheDir, Path media, long durationMs, int now) throws IOException {
        String name = "miniaturas-" + THUMB_H + "/" + key(media);
        Path done = WorkFolder.find(cacheDir, name + "/pronto.txt"), dir = done.getParent();
        long interval = intervalFor(durationMs);
        if (!Files.isRegularFile(done) || Files.size(done) == 0) {
            dir = WorkFolder.forWriting(cacheDir, name, 30L << 20, WorkFolder.KEEP_FREE_SMALL);
            Files.createDirectories(dir);
            String fps = String.format(java.util.Locale.ROOT, "%.6f", 1000.0 / interval);
            // vídeo longo: só os quadros-chave (um a cada 1 a 4 s) e a placa de vídeo, se tiver. Decodificar tudo levava
            // 83 s num vídeo de 30 min em 1080p60; assim, 4,6 s. Vídeo curto: todos os quadros (é rápido e fica exato).
            List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-hwaccel", "auto"));
            if (durationMs <= 0 || durationMs > 120_000) cmd.addAll(List.of("-skip_frame", "nokey"));
            cmd.addAll(List.of("-i", media.toString(), "-vf", "fps=" + fps + ":round=down,scale=-2:" + THUMB_H, "-q:v", "4", dir.resolve("%05d.jpg").toString()));
            boolean ok = make(cmd, dir, now);
            if (!ok && now == session) // algum formato não aceita o jeito rápido: do jeito de antes
                ok = make(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-i", media.toString(),
                        "-vf", "fps=" + fps + ":round=down,scale=-2:" + THUMB_H, "-q:v", "4", dir.resolve("%05d.jpg").toString()), dir, now);
            if (now != session) return;
            if (ok) try { Files.writeString(dir.resolve("pronto.txt"), String.valueOf(interval), StandardCharsets.UTF_8); } catch (IOException ignored) { } // valem agora; da próxima vez são refeitas
            else if (!Files.isRegularFile(dir.resolve("00001.jpg"))) throw new IOException("o ffmpeg não fez as miniaturas"); // senão, um defeito no meio do vídeo: fica com as que saíram
        } else interval = Long.parseLong(Files.readString(done, StandardCharsets.UTF_8).trim());
        List<Path> frames = new ArrayList<>();
        for (int i = 1; ; i++) {
            Path p = dir.resolve(String.format("%05d.jpg", i));
            if (!Files.isRegularFile(p)) break;
            frames.add(p);
        }
        thumbs.put(media, new Thumbs(interval, frames));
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

    /** Faz imagens com o ffmpeg em prioridade baixa, e a cópia leve espera. Para antes de encher o disco ou se ele travar. */
    private boolean make(List<String> cmd, Path dir, int now) throws IOException {
        Background.quickStarted();
        try {
            return Background.run(cmd, dir, WorkFolder.KEEP_FREE_SMALL / 2, Background.STALL_MS, () -> now != session);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrompido", e);
        } finally {
            Background.quickDone();
        }
    }
}
