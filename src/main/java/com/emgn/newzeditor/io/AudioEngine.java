package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * O som da prévia num lugar só, com um relógio só (a ideia dos editores abertos, como o Concat; nenhum código deles).
 *
 * <p>Antes, cada som e cada vídeo tinha o seu player do JavaFX, cada um com o seu relógio, e os das faixas extras
 * corriam atrás do vídeo principal buscando de novo quando passavam de 0,25 s: o som e a imagem "voltavam para trás".
 * Agora:
 * <ul>
 *   <li>cada arquivo com som é lido uma vez pelo ffmpeg para som cru (PCM, 48 kHz, estéreo, 16 bits) em
 *       {@code .newz-cache/pcm/}, e o arquivo é mapeado na memória (um projeto reaberto não paga nada). Trecho com
 *       velocidade ganha o seu pedaço já com o {@code atempo} do MP4 (o tom não muda);</li>
 *   <li>uma única saída de som soma todos os trechos amostra por amostra, com o volume da faixa e do trecho, o fade e o
 *       mudo/solo na hora da soma (mexer no volume não lê nada de novo);</li>
 *   <li>o relógio da prévia é o contador de amostras da placa de som: a imagem segue o som, e o som nunca volta.</li>
 * </ul>
 * Um som que ainda está sendo lido fica em silêncio até ficar pronto (aparece em segundos). Sem placa de som, o relógio
 * anda pelo relógio do computador.
 */
public final class AudioEngine implements AutoCloseable {

    public static final int RATE = 48_000;
    private static final int FRAME_BYTES = 4; // 2 canais × 16 bits
    private static final int BLOCK = 1024; // ~21 ms por bloco
    private static final AudioFormat FORMAT = new AudioFormat(RATE, 16, 2, true, false);

    /** Um trecho que soa: onde fica na timeline e de onde vem o som. */
    private record Voice(Project.Track track, Project.Clip clip, long startFrame, long frames, String pcm, long srcFrame) {}

    /** Som cru de um arquivo (ou de um pedaço com velocidade), pronto para ler. */
    private record Pcm(ShortBuffer samples, long frames) {}

    private final Map<String, Pcm> ready = new ConcurrentHashMap<>();
    private final Set<String> queued = ConcurrentHashMap.newKeySet();
    private final Set<String> failed = ConcurrentHashMap.newKeySet();
    private final ExecutorService decoder = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "som-da-previa-pcm");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    });

    private volatile List<Voice> voices = List.of();
    private volatile Set<String> solo = Set.of();
    private volatile Runnable onReady;

    // estado do relógio (mudado pela janela; lido pela thread da mistura)
    private final Object lock = new Object();
    private volatile boolean playing;
    private volatile long startMs;
    private volatile int epoch;
    private volatile int mixedEpoch = -1;
    private volatile long baseLineFrame;
    private volatile long baseNanos;
    /** Quadros de som entregues à placa desde o começo do trecho tocando (para medir a folga). */
    private volatile long writtenFrames;
    private long pausedMs;

    /** Autoteste quieto (NEWZ_AUTOTESTE_QUIETO=1): a placa toca silêncio; o relógio e as medidas não mudam. */
    private static final boolean SILENT = System.getenv("NEWZ_AUTOTESTE_QUIETO") != null;
    private final SourceDataLine line;
    private final Thread mixer;
    private volatile boolean closed;

    public AudioEngine() {
        SourceDataLine l = null;
        try {
            l = AudioSystem.getSourceDataLine(FORMAT);
            l.open(FORMAT, RATE / 10 * FRAME_BYTES); // ~100 ms de folga na placa
        } catch (Exception | LinkageError e) {
            l = null; // sem placa de som: o relógio anda pelo do computador
        }
        line = l;
        mixer = new Thread(this::loop, "som-da-previa");
        mixer.setDaemon(true);
        mixer.setPriority(Thread.MAX_PRIORITY);
        mixer.start();
    }

    /** true se há placa de som (sem ela a prévia fica muda e o relógio é o do computador). */
    public boolean hasOutput() { return line != null; }

    /** Chamado (na thread da janela) quando um som fica pronto: a prévia pode mostrar o aviso. */
    public void setOnReady(Runnable r) { onReady = r; }

    // ---------------------------------------------------------------- projeto

    /** Monta a lista de trechos que soam. Chame a cada mudança do projeto (e do solo). */
    public void setProject(Project p, Path dir, Set<String> soloTracks) {
        solo = soloTracks == null ? Set.of() : Set.copyOf(soloTracks);
        if (p == null || dir == null) { voices = List.of(); return; }
        keys.clear();
        List<Voice> out = new ArrayList<>();
        Timeline tl = new Timeline(p);
        for (int i = 0; i < p.clips.size(); i++) add(out, p, dir, p.main, p.clips.get(i), tl.clipStartMs(i));
        for (Project.Track t : p.extraTracks())
            for (Project.Clip c : t.clips)
                if (c.timelineStartMs != null) add(out, p, dir, t, c, c.timelineStartMs);
        voices = List.copyOf(out);
        // lê primeiro o que está perto da agulha
        long here = positionMs() * RATE / 1000;
        out.sort(Comparator.comparingLong(v -> Math.abs(v.startFrame - here)));
        for (Voice v : out) request(v, p, dir);
    }

    private void add(List<Voice> out, Project p, Path dir, Project.Track t, Project.Clip c, long tlStartMs) {
        if (c.isText()) return;
        Project.Media m = p.media(c.mediaId);
        if (m == null || MediaPaths.anyLength(m.path)) return;
        Path f = MediaPaths.resolve(dir, m.path);
        String base = keys.computeIfAbsent(f, AudioEngine::keyOf); // o mesmo arquivo aparece em muitos trechos
        if (base.isEmpty()) return;
        boolean speed = c.speed != null && c.speed != 1;
        String pcm = speed ? base + "-" + c.sourceInMs + "-" + c.sourceOutMs + "-x" + c.speed() : base;
        long src = speed ? 0 : c.sourceInMs * RATE / 1000;
        out.add(new Voice(t, c, tlStartMs * RATE / 1000, Math.max(0, c.durationMs()) * RATE / 1000, pcm, src));
        pending.put(pcm, new Source(f, speed ? c : null));
    }

    private final Map<Path, String> keys = new java.util.HashMap<>();

    private static String keyOf(Path f) {
        try {
            return Files.isRegularFile(f) ? MediaCache.key(f) : "";
        } catch (IOException e) {
            return "";
        }
    }

    private record Source(Path file, Project.Clip speedClip) {}

    private final Map<String, Source> pending = new ConcurrentHashMap<>();

    private Path cacheDir;

    private void request(Voice v, Project p, Path dir) {
        cacheDir = dir.resolve(ProjectStore.CACHE_DIR).resolve("pcm");
        String key = v.pcm;
        if (ready.containsKey(key) || failed.contains(key) || !queued.add(key)) return;
        Source s = pending.get(key);
        Path out = cacheDir.resolve(key + ".pcm");
        decoder.execute(() -> {
            try {
                if (closed) return;
                if (!Files.isRegularFile(out) || Files.size(out) == 0) decode(s, out);
                if (Files.isRegularFile(out) && Files.size(out) > 0) {
                    ready.put(key, map(out));
                    Runnable r = onReady;
                    if (r != null) r.run();
                } else {
                    failed.add(key); // sem som (ex.: vídeo mudo)
                }
            } catch (Exception e) {
                failed.add(key);
            } finally {
                queued.remove(key);
            }
        });
    }

    /** ffmpeg → som cru. Arquivo sem som falha e fica mudo. */
    private static void decode(Source s, Path out) throws IOException, InterruptedException {
        Files.createDirectories(out.getParent());
        Path part = out.resolveSibling(out.getFileName() + ".part");
        List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y"));
        Project.Clip c = s.speedClip();
        if (c != null) cmd.addAll(List.of("-ss", sec(c.sourceInMs), "-t", sec(c.sourceSpanMs())));
        cmd.addAll(List.of("-i", s.file().toString(), "-map", "0:a:0", "-vn"));
        if (c != null) cmd.addAll(List.of("-af", Exporter.speedAudio(c).substring(1)));
        cmd.addAll(List.of("-ac", "2", "-ar", String.valueOf(RATE), "-f", "s16le", part.toString()));
        Process pr = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        try (InputStream in = pr.getInputStream()) { in.transferTo(java.io.OutputStream.nullOutputStream()); }
        if (pr.waitFor() == 0 && Files.isRegularFile(part) && Files.size(part) > 0)
            Files.move(part, out, StandardCopyOption.REPLACE_EXISTING);
        else
            Files.deleteIfExists(part);
    }

    private static String sec(long ms) { return String.format(java.util.Locale.ROOT, "%.3f", ms / 1000.0); }

    private static Pcm map(Path f) throws IOException {
        try (FileChannel ch = FileChannel.open(f, StandardOpenOption.READ)) {
            long size = Math.min(ch.size(), (long) Integer.MAX_VALUE / FRAME_BYTES * FRAME_BYTES); // até ~3 h
            ShortBuffer sb = ch.map(FileChannel.MapMode.READ_ONLY, 0, size).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
            return new Pcm(sb, size / FRAME_BYTES);
        }
    }

    /** Quantos sons do projeto ainda estão sendo lidos (para o aviso e o autoteste). */
    public int pendingCount() {
        int n = 0;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Voice v : voices) if (seen.add(v.pcm) && !ready.containsKey(v.pcm) && !failed.contains(v.pcm)) n++;
        return n;
    }

    // ---------------------------------------------------------------- relógio

    /** Começa a tocar do instante ms da timeline (também serve para pular tocando). */
    public void play(long ms) {
        synchronized (lock) {
            startMs = Math.max(0, ms);
            baseNanos = System.nanoTime();
            epoch++;
            playing = true;
            lock.notifyAll();
        }
    }

    public void pause() {
        synchronized (lock) {
            if (!playing) return;
            pausedMs = positionMs();
            playing = false;
            epoch++;
            lock.notifyAll();
        }
    }

    /** Parado: só guarda o instante (o próximo play começa dele). */
    public void seekPaused(long ms) {
        synchronized (lock) { if (!playing) pausedMs = Math.max(0, ms); }
    }

    public boolean isPlaying() { return playing; }

    /** Instante da timeline que está saindo no alto-falante agora (o relógio da prévia). */
    public long positionMs() {
        if (!playing) return pausedMs;
        if (line == null || mixedEpoch != epoch) {
            // sem placa de som, ou a mistura ainda não começou este trecho: o relógio do computador
            if (line != null) return startMs;
            return startMs + (System.nanoTime() - baseNanos) / 1_000_000L;
        }
        long played = line.getLongFramePosition() - baseLineFrame;
        return startMs + Math.max(0, played) * 1000 / RATE;
    }

    // ---------------------------------------------------------------- mistura

    private void loop() {
        float[] acc = new float[BLOCK * 2];
        byte[] out = new byte[BLOCK * FRAME_BYTES];
        long mixFrame = 0;
        int mine = -1;
        while (!closed) {
            try {
                if (!playing) {
                    if (line != null && line.isRunning()) { line.stop(); line.flush(); }
                    synchronized (lock) { if (!playing && !closed) lock.wait(100); }
                    continue;
                }
                if (line == null) { synchronized (lock) { lock.wait(100); } continue; }
                int e = epoch;
                if (e != mine) {
                    mine = e;
                    line.stop();
                    line.flush();
                    mixFrame = startMs * RATE / 1000;
                    baseLineFrame = line.getLongFramePosition();
                    writtenFrames = 0;
                    mixedEpoch = e;
                    mix(acc, mixFrame);
                    write(acc, out);
                    line.start();
                    if (SILENT) java.util.Arrays.fill(out, (byte) 0);
                line.write(out, 0, out.length);
                    writtenFrames += BLOCK;
                    mixFrame += BLOCK;
                    continue;
                }
                mix(acc, mixFrame);
                write(acc, out);
                if (SILENT) java.util.Arrays.fill(out, (byte) 0);
                line.write(out, 0, out.length); // espera a placa ter espaço
                writtenFrames += BLOCK;
                mixFrame += BLOCK;
            } catch (InterruptedException ie) {
                return;
            } catch (RuntimeException ignored) {
                // um projeto mudando no meio da soma: o próximo bloco já pega a lista nova
            }
        }
    }

    private void mix(float[] acc, long from) {
        java.util.Arrays.fill(acc, 0);
        long to = from + BLOCK;
        Set<String> sol = solo;
        for (Voice v : voices) {
            long vs = v.startFrame, ve = vs + v.frames;
            if (ve <= from || vs >= to) continue;
            Project.Track t = v.track;
            if (t.muted || (!sol.isEmpty() && !sol.contains(t.id))) continue;
            Pcm pcm = ready.get(v.pcm);
            if (pcm == null) continue;
            double vol = (t.volume == null ? 1 : t.volume) * (v.clip.volume == null ? 1 : v.clip.volume);
            if (vol <= 0) continue;
            long a = Math.max(from, vs), b = Math.min(to, ve);
            // fade (v7) contado na timeline: ganho no começo e no fim do pedaço, em linha reta entre os dois
            double g0 = vol * v.clip.fadeGain((a - vs) * 1000 / RATE);
            double g1 = vol * v.clip.fadeGain((b - vs) * 1000 / RATE);
            long n = b - a;
            ShortBuffer s = pcm.samples;
            for (long f = a; f < b; f++) {
                long src = v.srcFrame + (f - vs);
                if (src < 0 || src >= pcm.frames) continue;
                double g = n <= 1 ? g0 : g0 + (g1 - g0) * (f - a) / (double) n;
                int i = (int) (f - from) * 2;
                int j = (int) (src * 2);
                acc[i] += (float) (s.get(j) * g);
                acc[i + 1] += (float) (s.get(j + 1) * g);
            }
        }
    }

    private static void write(float[] acc, byte[] out) {
        for (int i = 0; i < acc.length; i++) {
            int v = Math.round(acc[i]);
            if (v > 32767) v = 32767; else if (v < -32768) v = -32768;
            out[i * 2] = (byte) v;
            out[i * 2 + 1] = (byte) (v >> 8);
        }
    }

    // ---------------------------------------------------------------- testes

    /** Ganho do trecho no instante ms da timeline (volume × fade; 0 se mudo, fora ou ainda sem som pronto). */
    public double gainAt(String clipId, long ms) {
        long f = ms * RATE / 1000;
        Set<String> sol = solo;
        for (Voice v : voices) {
            if (!v.clip.id.equals(clipId) || f < v.startFrame || f >= v.startFrame + v.frames) continue;
            Project.Track t = v.track;
            if (t.muted || (!sol.isEmpty() && !sol.contains(t.id))) return 0;
            double vol = (t.volume == null ? 1 : t.volume) * (v.clip.volume == null ? 1 : v.clip.volume);
            return vol * v.clip.fadeGain((f - v.startFrame) * 1000 / RATE);
        }
        return 0;
    }

    /** Som entregue à placa e ainda não contado como tocado, em ms (a folga entre a mistura e o relógio). */
    public long bufferedMs() {
        if (line == null || !playing) return 0;
        return (writtenFrames - (line.getLongFramePosition() - baseLineFrame)) * 1000 / RATE;
    }

    /** Quantos trechos soam no projeto. */
    public int voiceCount() { return voices.size(); }

    @Override
    public void close() {
        closed = true;
        synchronized (lock) { playing = false; lock.notifyAll(); }
        decoder.shutdownNow();
        if (line != null) { line.stop(); line.flush(); line.close(); }
    }
}
