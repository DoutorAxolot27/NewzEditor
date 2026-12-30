package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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
 *   <li>cada arquivo com som é lido uma vez pelo ffmpeg (48 kHz, estéreo, 16 bits) e guardado sem perda, menor, em
 *       {@code .newz-cache/pcm/} ({@link PackedSound}; um projeto reaberto não paga nada). Trecho com velocidade ganha o seu pedaço já com o {@code atempo} do MP4 (o tom não muda);</li>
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

    /**
     * Um trecho que soa: onde fica na timeline e de onde vem o som. {@code plain} é o mesmo trecho sem o efeito de voz
     * (toca enquanto o som com efeito não fica pronto, em vez de silêncio).
     */
    private record Voice(Project.Track track, Project.Clip clip, long startFrame, long frames, String pcm, long srcFrame, String plain, long plainFrame) {}

    /** O som de um arquivo (ou de um pedaço com velocidade), pronto para ler. */
    private final Map<String, PackedSound> ready = new ConcurrentHashMap<>();
    private final Set<String> queued = ConcurrentHashMap.newKeySet();
    private final Set<String> failed = ConcurrentHashMap.newKeySet();
    /** Sons que não couberam no disco, e quando: tentados de novo depois de um tempo, ou assim que houver espaço. */
    private final Map<String, Long> noRoom = new ConcurrentHashMap<>();
    private static final long TRY_AGAIN_NANOS = 30_000_000_000L;
    /** Sobe a cada {@link #release}: um som que ficou pronto depois disso é de um projeto que já fechou. */
    private volatile int session;
    private volatile java.util.function.Consumer<DiskSpace.FullException> onFull = e -> { };
    private final ExecutorService decoder = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, DECODER);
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
    /** Último instante em que a placa andou: parada tempo demais (fone tirado, saída desligada), quem conta é o relógio do computador. */
    private long lastPlayed = -1, lastPlayedNanos;
    private volatile boolean stuck;
    private long stuckMs, stuckNanos;
    static final long STUCK_NANOS = 900_000_000L;
    private volatile boolean freezeForTest;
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

    /** Chamado (fora da janela) quando um som não coube no disco. */
    public void setOnFull(java.util.function.Consumer<DiskSpace.FullException> c) { onFull = c; }

    /** Abriu espaço no disco: o que não coube é pedido de novo no próximo {@link #setProject}. */
    public void retryFull() { noRoom.clear(); }

    // ---------------------------------------------------------------- projeto

    /** O projeto fechou: larga todos os arquivos dele (o Windows não exclui uma pasta com arquivo aberto). */
    public void release() {
        pause();
        session++;
        voices = List.of();
        ducks = Map.of();
        plan = new SpeechDuck.Plan(List.of(), List.of());
        pending.clear();
        failed.clear();
        noRoom.clear();
        cleaned = null;
        for (String k : List.copyOf(ready.keySet())) drop(k);
    }

    private void drop(String key) {
        PackedSound s = ready.remove(key);
        if (s != null) s.close();
    }

    /** Monta a lista de trechos que soam. Chame a cada mudança do projeto (e do solo). */
    public void setProject(Project p, Path dir, Set<String> soloTracks) {
        solo = soloTracks == null ? Set.of() : Set.copyOf(soloTracks);
        if (p == null || dir == null) { voices = List.of(); ducks = Map.of(); return; }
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
        cache = WorkFolder.of(dir);
        for (Voice v : out) request(v);
        Set<String> used = new java.util.HashSet<>();
        for (Voice v : out) { used.add(v.pcm); used.add(v.plain); }
        for (String k : List.copyOf(ready.keySet())) if (!used.contains(k)) drop(k); // arquivo aberto à toa
        dropUnused();
        duckPlan(SpeechDuck.plan(p, dir), cache);
    }

    // ---------------------------------------------------------------- abaixar quando alguém fala (v15)

    private volatile Map<String, SpeechDuck.Envelope> ducks = Map.of();
    private volatile SpeechDuck.Plan plan = new SpeechDuck.Plan(List.of(), List.of());
    private final Map<Path, List<long[]>> speech = new ConcurrentHashMap<>();
    private final Set<Path> listening = ConcurrentHashMap.newKeySet();

    /** As curvas com o que já se sabe; o que falta é procurado por trás, e a música passa a abaixar quando fica pronto. */
    private void duckPlan(SpeechDuck.Plan now, Path cache) {
        plan = now;
        if (!now.duckers().isEmpty()) for (SpeechDuck.Talker k : now.talkers()) {
            Path f = k.file();
            if (speech.containsKey(f) || !Files.isRegularFile(f)) continue;
            List<long[]> done = SpeechDuck.cached(f, cache);
            if (done != null) { speech.put(f, done); continue; }
            if (!listening.add(f)) continue;
            int now0 = session;
            Background.quickStarted();
            decoder.execute(() -> {
                try {
                    if (closed || now0 != session) return;
                    speech.put(f, SpeechDuck.spans(f, cache, true));
                    ducks = SpeechDuck.envelopes(plan, speech::get);
                    Runnable r = onReady;
                    if (r != null) r.run();
                } catch (IOException | RuntimeException e) {
                    if (now0 == session) speech.put(f, List.of()); // não deu para ler: conta como sem fala
                } finally {
                    listening.remove(f);
                    Background.quickDone();
                }
            });
        }
        ducks = SpeechDuck.envelopes(now, speech::get);
    }

    /** Ainda procurando fala em algum arquivo? */
    public boolean listening() { return !listening.isEmpty(); }

    private void add(List<Voice> out, Project p, Path dir, Project.Track t, Project.Clip c, long tlStartMs) {
        if (c.isText() || c.tooFastForSound()) return;
        Project.Media m = p.media(c.mediaId);
        if (m == null || MediaPaths.anyLength(m.path)) return;
        Path f = MediaPaths.resolve(dir, m.path);
        String base = keys.computeIfAbsent(f, AudioEngine::keyOf); // o mesmo arquivo aparece em muitos trechos
        if (base.isEmpty()) return;
        boolean speed = c.speed != null && c.speed != 1;
        String part = base + "-" + c.sourceInMs + "-" + c.sourceOutMs + (speed ? "-x" + c.speed() : "");
        String plain = speed ? part : base;
        long src = speed ? 0 : c.sourceInMs * RATE / 1000;
        long start = tlStartMs * RATE / 1000, frames = Math.max(0, c.durationMs()) * RATE / 1000;
        if (c.voice == null) out.add(new Voice(t, c, start, frames, plain, src, plain, src));
        else { // o trecho com efeito tem o seu som já pronto, como o que tem velocidade
            String pcm = part + FX + VoiceFilters.RECIPE + "-" + c.voice.effect + "-" + Math.round(c.voice.amount());
            out.add(new Voice(t, c, start, frames, pcm, 0, plain, src));
            pending.put(pcm, new Source(f, partOf(c)));
            return;
        }
        pending.put(plain, new Source(f, speed ? partOf(c) : null));
    }

    /** Marca, no nome do arquivo de som, o que já vem com efeito de voz. */
    private static final String FX = "-fx";

    /** O que do trecho entra no som pronto, copiado: o trecho pode mudar enquanto o som é feito. */
    private static Project.Clip partOf(Project.Clip c) {
        Project.Clip k = new Project.Clip();
        k.sourceInMs = c.sourceInMs;
        k.sourceOutMs = c.sourceOutMs;
        k.speed = c.speed;
        k.voice = c.voice == null ? null : c.voice.copy();
        return k;
    }

    private Path cleaned;

    /** Uma vez por projeto aberto: apaga os sons que nenhum trecho usa mais (cada velocidade ou efeito testado deixou um). */
    private void dropUnused() {
        Path dir = cache;
        if (dir == null || dir.equals(cleaned)) return;
        cleaned = dir;
        Set<String> used = new java.util.HashSet<>();
        for (Voice v : voices) { used.add(v.pcm + EXT); used.add(v.plain + EXT); }
        decoder.execute(() -> {
            WorkFiles.dropUnused(dir, "pcm", used);
            WorkFiles.dropUnused(WorkFolder.spare(dir), "pcm", used);
        });
    }

    private static final String EXT = ".som";
    static final String DECODER = "som-da-previa-pcm";

    private final Map<Path, String> keys = new java.util.HashMap<>();

    private static String keyOf(Path f) {
        try {
            return Files.isRegularFile(f) ? MediaCache.key(f) : "";
        } catch (IOException e) {
            return "";
        }
    }

    private record Source(Path file, Project.Clip part) {}

    private final Map<String, Source> pending = new ConcurrentHashMap<>();

    private volatile Path cache;

    private void request(Voice v) {
        String key = v.pcm;
        Long full = noRoom.get(key);
        if (full != null && System.nanoTime() - full < TRY_AGAIN_NANOS) return;
        if (ready.containsKey(key) || failed.contains(key) || !queued.add(key)) return;
        Source s = pending.get(key);
        Path dir = cache;
        int now = session;
        Background.quickStarted();
        decoder.execute(() -> {
            try {
                if (closed || now != session || !wanted(key)) return; // mexeu de novo antes de chegar a vez deste
                PackedSound sound = openOld(WorkFolder.find(dir, "pcm/" + key + EXT));
                if (sound == null) {
                    Path out = WorkFolder.forWriting(dir, "pcm/" + key + EXT, 64L << 20, WorkFolder.KEEP_FREE);
                    if (decode(s, out, dir, () -> closed || now != session)) sound = PackedSound.open(out);
                }
                if (now != session) { if (sound != null) sound.close(); return; }
                if (sound != null) {
                    ready.put(key, sound);
                    noRoom.remove(key);
                    if (now != session) { drop(key); return; }
                    Runnable r = onReady;
                    if (r != null) r.run();
                } else {
                    failed.add(key); // sem som (ex.: vídeo mudo)
                }
            } catch (Exception e) {
                if (now != session) return;
                if (DiskSpace.isFull(e)) {
                    noRoom.put(key, System.nanoTime());
                    onFull.accept(DiskSpace.full(e, dir));
                } else failed.add(key);
            } finally {
                queued.remove(key);
                Background.quickDone();
            }
        });
    }

    private boolean wanted(String key) {
        for (Voice v : voices) if (v.pcm.equals(key)) return true;
        return false;
    }

    /** O som já pronto de outra vez; estragado (ou sem arquivo) = null, e é feito de novo. */
    private static PackedSound openOld(Path f) {
        try {
            return Files.isRegularFile(f) ? PackedSound.open(f) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** ffmpeg → som pronto. Devolve false se o arquivo não tem som (fica mudo). */
    private static boolean decode(Source s, Path out, Path cache, java.util.function.BooleanSupplier stop) throws IOException, InterruptedException {
        Files.createDirectories(out.getParent());
        Path part = out.resolveSibling(out.getFileName() + ".part");
        List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y"));
        Project.Clip c = s.part();
        if (c != null) cmd.addAll(List.of("-ss", sec(c.sourceInMs), "-t", sec(c.sourceSpanMs())));
        cmd.addAll(List.of("-i", s.file().toString(), "-map", "0:a:0", "-vn"));
        // os mesmos filtros do MP4, na mesma ordem
        if (c != null) cmd.addAll(List.of("-af", "aresample=" + RATE + ",aformat=sample_fmts=fltp:channel_layouts=stereo"
                + Exporter.speedAudio(c) + VoiceFilters.of(c, s.file(), cache)));
        cmd.addAll(List.of("-ac", "2", "-ar", String.valueOf(RATE), "-f", "s16le", "-"));
        Process pr = Background.start(new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD), stop);
        boolean ok = false;
        try (InputStream in = new Watched(pr.getInputStream(), out)) {
            long frames = PackedSound.write(in, part);
            ok = pr.waitFor() == 0 && frames > 0;
            if (ok) Files.move(part, out, StandardCopyOption.REPLACE_EXISTING);
            return ok;
        } finally {
            pr.destroyForcibly();
            if (!ok) Files.deleteIfExists(part);
        }
    }

    /** O som cru chegando, de olho no disco: para antes de enchê-lo. */
    private static final class Watched extends java.io.FilterInputStream {
        private final Path out;
        private long read, next = 32L << 20;

        Watched(InputStream in, Path out) { super(in); this.out = out; }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0 && (read += n) > next) {
                next = read + (32L << 20);
                long free = DiskSpace.free(out);
                if (free >= 0 && free < WorkFolder.KEEP_FREE / 2) throw new DiskSpace.FullException(out, 0, free);
            }
            return n;
        }
    }

    private static String sec(long ms) { return String.format(java.util.Locale.ROOT, "%.3f", ms / 1000.0); }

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
            stuck = false;
            lastPlayed = -1;
            lastPlayedNanos = baseNanos;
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
        if (line == null) return startMs + (System.nanoTime() - baseNanos) / 1_000_000L;
        // a mistura ainda não começou este trecho: 0 quadros tocados
        long played = freezeForTest || mixedEpoch != epoch ? 0 : Math.max(0, line.getLongFramePosition() - baseLineFrame);
        return clock(played);
    }

    /**
     * O instante pelo que a placa já tocou. Se ela não anda por {@link #STUCK_NANOS} (caixa de som desligada no meio, fone
     * tirado, driver travado), a prévia segue pelo relógio do computador: antes o play ficava preso no mesmo ponto.
     */
    private synchronized long clock(long played) {
        long now = System.nanoTime();
        if (stuck) return stuckMs + (now - stuckNanos) / 1_000_000L;
        long ms = startMs + played * 1000 / RATE;
        if (played != lastPlayed) { lastPlayed = played; lastPlayedNanos = now; }
        else if (now - lastPlayedNanos > STUCK_NANOS) { stuck = true; stuckMs = ms; stuckNanos = now; }
        return ms;
    }

    /** A placa de som parou de responder neste play (o relógio é o do computador). */
    public boolean stuck() { return stuck; }
    /** Imita uma saída de som travada. */
    public void freezeForTest(boolean on) { freezeForTest = on; }

    // ---------------------------------------------------------------- mistura

    private void loop() {
        float[] acc = new float[BLOCK * 2];
        byte[] out = new byte[BLOCK * FRAME_BYTES];
        long mixFrame = 0;
        int mine = -1;
        // o som é somado Limiter.DELAY à frente e o limitador devolve na hora certa: a soma alta não estoura nem atrasa
        final int ahead = Limiter.DELAY;
        Limiter master = new Limiter(32700);
        float[] first = new float[ahead * 2];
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
                    boosts.clear();
                    master.reset();
                    mix(first, mixFrame);
                    for (int i = 0; i < ahead; i++) master.push(first[i * 2], first[i * 2 + 1]);
                    mix(acc, mixFrame + ahead);
                    write(acc, out, master);
                    line.start();
                    if (SILENT) java.util.Arrays.fill(out, (byte) 0);
                    line.write(out, 0, out.length);
                    writtenFrames += BLOCK;
                    mixFrame += BLOCK;
                    continue;
                }
                mix(acc, mixFrame + ahead);
                write(acc, out, master);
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

    /** Limitador de um trecho com volume acima do original (só a thread da mistura mexe). */
    private static final class Boost {
        final Limiter limiter = new Limiter((float) (VoiceFilters.CEILING * 32768));
        /** O próximo quadro que ele espera; outro = pulou, recomeça. */
        long next = Long.MIN_VALUE;
    }

    private final Map<String, Boost> boosts = new java.util.HashMap<>();

    /** Soma os trechos em {@code acc} (que diz quantos quadros são) a partir do quadro {@code from} da timeline. */
    private void mix(float[] acc, long from) {
        java.util.Arrays.fill(acc, 0);
        long to = from + acc.length / 2;
        Set<String> sol = solo;
        short[] s = null;
        for (Voice v : voices) {
            long vs = v.startFrame, ve = vs + v.frames;
            if (ve <= from || vs >= to) continue;
            Project.Track t = v.track;
            if (t.muted || (!sol.isEmpty() && !sol.contains(t.id))) continue;
            PackedSound pcm = ready.get(v.pcm);
            long srcFrame = v.srcFrame;
            if (pcm == null) { pcm = ready.get(v.plain); srcFrame = v.plainFrame; }
            if (pcm == null) continue;
            double vol = (t.volume == null ? 1 : t.volume) * (v.clip.volume == null ? 1 : v.clip.volume);
            if (vol <= 0) continue;
            long a = Math.max(from, vs), b = Math.min(to, ve);
            // fade (v7) contado na timeline: ganho no começo e no fim do pedaço, em linha reta entre os dois
            double g0 = v.clip.fadeGain((a - vs) * 1000 / RATE), g1 = v.clip.fadeGain((b - vs) * 1000 / RATE);
            SpeechDuck.Envelope duck = ducks.get(v.clip.id);
            if (duck != null) { g0 *= duck.gain((a - vs) * 1000.0 / RATE); g1 *= duck.gain((b - vs) * 1000.0 / RATE); }
            long n = b - a;
            if (vol > 1) { boosted(acc, from, v, pcm, srcFrame, vol, a, b, g0, g1); continue; }
            g0 *= vol;
            g1 *= vol;
            if (s == null) s = new short[acc.length];
            pcm.read(srcFrame + (a - vs), (int) n, s);
            for (long f = a; f < b; f++) {
                double g = n <= 1 ? g0 : g0 + (g1 - g0) * (f - a) / (double) n;
                int i = (int) (f - from) * 2;
                int j = (int) (f - a) * 2;
                acc[i] += (float) (s[j] * g);
                acc[i + 1] += (float) (s[j + 1] * g);
            }
        }
    }

    /** Trecho acima do volume original: passa pelo limitador dele (os picos param em −1 dB, como no MP4) e depois pelo fade. */
    private void boosted(float[] acc, long from, Voice v, PackedSound pcm, long srcFrame, double vol, long a, long b, double g0, double g1) {
        Boost k = boosts.computeIfAbsent(v.clip.id, x -> new Boost());
        long ahead = Limiter.DELAY, f = a;
        if (k.next != a) { k.limiter.reset(); f = a - ahead; }
        long first = f;
        short[] s = new short[(int) (b - f) * 2];
        pcm.read(srcFrame + f + ahead - v.startFrame, (int) (b - f), s); // fora do som vem silêncio
        for (; f < b; f++) {
            long at = f + ahead - v.startFrame;
            boolean in = at >= 0 && at < v.frames;
            int j = (int) (f - first) * 2;
            k.limiter.push(in ? (float) (s[j] * vol) : 0, in ? (float) (s[j + 1] * vol) : 0);
            if (f < a) continue;
            double g = b - a <= 1 ? g0 : g0 + (g1 - g0) * (f - a) / (double) (b - a);
            int i = (int) (f - from) * 2;
            acc[i] += (float) (k.limiter.left * g);
            acc[i + 1] += (float) (k.limiter.right * g);
        }
        k.next = b;
    }

    private static void write(float[] acc, byte[] out, Limiter master) {
        for (int i = 0; i < acc.length; i += 2) {
            master.push(acc[i], acc[i + 1]);
            put(out, i * 2, master.left);
            put(out, i * 2 + 2, master.right);
        }
    }

    private static void put(byte[] out, int at, float x) {
        int v = Math.max(-32768, Math.min(32767, Math.round(x)));
        out[at] = (byte) v;
        out[at + 1] = (byte) (v >> 8);
    }

    // ---------------------------------------------------------------- testes

    /** O som que sairia na placa entre dois instantes (estéreo, 16 bits), sem tocar: para comparar com o MP4 nos testes. */
    public short[] render(long fromMs, long toMs) {
        long from = fromMs * RATE / 1000;
        int frames = (int) ((toMs - fromMs) * RATE / 1000);
        Limiter master = new Limiter(32700);
        boosts.clear();
        float[] acc = new float[BLOCK * 2];
        byte[] out = new byte[BLOCK * FRAME_BYTES];
        short[] all = new short[frames * 2];
        float[] first = new float[Limiter.DELAY * 2];
        mix(first, from);
        for (int i = 0; i < Limiter.DELAY; i++) master.push(first[i * 2], first[i * 2 + 1]);
        for (int f = 0; f < frames; f += BLOCK) {
            mix(acc, from + f + Limiter.DELAY);
            write(acc, out, master);
            for (int i = 0; i < BLOCK * 2 && f * 2 + i < all.length; i++)
                all[f * 2 + i] = (short) ((out[i * 2] & 0xff) | out[i * 2 + 1] << 8);
        }
        return all;
    }

    /** Ganho do trecho no instante ms da timeline (volume × fade; 0 se mudo, fora ou ainda sem som pronto). */
    public double gainAt(String clipId, long ms) {
        long f = ms * RATE / 1000;
        Set<String> sol = solo;
        for (Voice v : voices) {
            if (!v.clip.id.equals(clipId) || f < v.startFrame || f >= v.startFrame + v.frames) continue;
            Project.Track t = v.track;
            if (t.muted || (!sol.isEmpty() && !sol.contains(t.id))) return 0;
            double vol = (t.volume == null ? 1 : t.volume) * (v.clip.volume == null ? 1 : v.clip.volume);
            SpeechDuck.Envelope duck = ducks.get(v.clip.id);
            return vol * v.clip.fadeGain((f - v.startFrame) * 1000 / RATE) * (duck == null ? 1 : duck.gain((f - v.startFrame) * 1000.0 / RATE));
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
        session++;
        decoder.shutdownNow();
        for (String k : List.copyOf(ready.keySet())) drop(k);
        if (line != null) { line.stop(); line.flush(); line.close(); }
    }
}
