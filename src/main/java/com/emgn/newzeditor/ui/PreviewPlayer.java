package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.io.AudioEngine;
import com.emgn.newzeditor.io.FrameReader;
import com.emgn.newzeditor.io.MediaPaths;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import javafx.animation.AnimationTimer;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.ToDoubleFunction;

/**
 * Prévia da faixa principal, no jeito do Concat: um relógio só (o da placa de som, {@link AudioEngine}) e a imagem
 * lida por conta própria com o ffmpeg ({@link FrameReader}), um pouco à frente da agulha. A cada quadro da tela a
 * agulha vem do relógio do som e a imagem mostrada é a do instante certo; quadro atrasado é pulado, o som nunca
 * espera a imagem e a imagem nunca volta para trás. O próximo trecho começa a ser lido 1,5 s antes do corte.
 * Antes, cada trecho tinha um MediaPlayer do JavaFX com relógio próprio: a imagem travava segundos nos cortes.
 */
public final class PreviewPlayer {

    /** Um quadro da prévia (para o autoteste): relógio, agulha, trecho e o instante do original mostrado. */
    public record Tick(long wallNanos, long timelineMs, int clipIndex, long sourceMs) {}
    /** Uma troca de trecho tocando: se o próximo já tinha imagem pronta e quanto a imagem demorou a trocar. */
    public record CutInfo(int toClip, boolean preloaded, long gapMs) {}

    /** Largura dos quadros lidos: a do vídeo na tela, entre estes limites (a cópia leve tem até 1280). */
    static final int MIN_WIDTH = 480, MAX_WIDTH = 1280, MAX_WIDTH_LIGHT = 960;
    /** Parado por este tempo no mesmo ponto: o visor troca a cópia leve pelo quadro do arquivo original. */
    static final long REST_NANOS = 160_000_000L;
    /** Largura máxima do quadro nítido (4K na tela inteira). */
    static final int MAX_SHARP = 3840;
    /** Parado por este tempo: o ffmpeg da prévia é fechado (abre de novo ao tocar ou mexer na agulha, uns 0,2 a 0,5 s). */
    static long sleepNanos = 120_000_000_000L;
    /** Quanto antes do corte o próximo trecho começa a ser lido. */
    static final long PREFETCH_MS = 1500;
    /** Tocando sem quadro novo por este tempo: o leitor é recomeçado do ponto da agulha. */
    static final long STALL_MS = 700;
    /** Imagem atrás do som mais que isto, por {@link #LATE_HOLD_MS} seguidos: o leitor não dá conta e recomeça lá na frente. */
    static final long LATE_MS = 350, LATE_HOLD_MS = 400;
    /**
     * Leitor que ainda não mandou nenhum quadro: num computador lento, abrir o ffmpeg passa de 1 s. Recomeçar antes disto
     * só fazia ele abrir do zero outra vez, para sempre, e a imagem nunca chegava.
     */
    static final long OPEN_PATIENCE_MS = 8000;
    /** Play com o leitor ainda abrindo: o relógio espera o primeiro quadro, no máximo isto. */
    static final long START_WAIT_MS = 4000;
    /** Arrastando a agulha: no máximo um leitor novo a cada 70 ms. */
    static final long SCRUB_SEEK_NANOS = 70_000_000L;

    private final ImageView view;
    private Project project;
    private Path dir;
    private Timeline timeline;
    private com.emgn.newzeditor.io.PreviewCopies copies;
    private AudioEngine audio;

    private long positionMs;
    private boolean playing;
    private int clipIndex = -1;
    /** Leitor do trecho mostrado e o do próximo trecho (já lendo antes do corte). */
    private FrameReader reader, next;
    private int readerClip = -1, nextClip = -1;
    /** Leitor que deu o quadro mostrado (no corte, o quadro ainda é do trecho anterior, de outro arquivo). */
    private FrameReader shownBy;
    private WritableImage image;
    private FrameReader.Frame shown;
    private long shownSinceNs, shownSincePos;
    private long lastReaderStartNs;
    private long cutAtNs = -1;
    private int cutTo = -1;
    private boolean cutPreloaded;
    private boolean scrubHeld;
    private String lastError;
    private int restarts, stills, catchUps;
    private long lateSinceNs, lateFromMs;
    /** Deu play e o primeiro quadro ainda não chegou: desde quando (0 = já andando). */
    private long startingSinceNs;
    private final List<CutInfo> cuts = new ArrayList<>();
    private final List<Long> lagSamples = new ArrayList<>();
    private long lastLagMs;
    private boolean injectFreeze;

    private LongConsumer onPosition = ms -> {};
    private Runnable onPlayingChanged = () -> {};
    private Consumer<Tick> tickListener;

    private final AnimationTimer timer = new AnimationTimer() {
        @Override public void handle(long now) { tick(now); }
    };

    public PreviewPlayer(ImageView view) {
        this.view = view;
        timer.start(); // pausado também: a imagem do ponto escolhido chega por aqui
    }

    // ---------- ligações ----------

    public void setVolumeFor(ToDoubleFunction<Project.Clip> f) { /* o volume vale no motor de som */ }
    public void setOnPosition(LongConsumer c) { onPosition = c; }
    public void setOnPlayingChanged(Runnable r) { onPlayingChanged = r; }
    public void setTickListener(Consumer<Tick> l) { tickListener = l; }
    void setCopies(com.emgn.newzeditor.io.PreviewCopies c) { copies = c; }
    void setAudio(AudioEngine a) { audio = a; }

    public boolean isPlaying() { return playing; }
    public long positionMs() { return positionMs; }
    public String lastError() { return lastError; }
    public List<CutInfo> cuts() { return cuts; }
    public boolean scrubHeld() { return scrubHeld; }
    /** Vezes que o leitor ficou sem quadro tocando e foi recomeçado. */
    public int recoveries() { return restarts; }
    public int videoRevives() { return restarts; }
    public int ignoredReadings() { return 0; }
    public long lastIgnoredMs() { return -1; }
    public int standbyFixes() { return 0; }
    public String cutMiss() { return null; }
    int videoResyncs() { return restarts; }

    /** Arquivo que a prévia lê para a mídia: a cópia leve, se já existe (senão o original, e a cópia é pedida). */
    private Path fileOf(Project.Media m) {
        Path f = MediaPaths.resolve(dir, m.path);
        if (copies == null || MediaPaths.anyLength(m.path)) return f;
        Path p = copies.playable(f);
        if (!copies.hasCopy(f)) copies.request(f); // todo vídeo da principal ganha a cópia, também o .mp4 (ver PreviewCopies.heavy)
        return p;
    }

    // ---------- projeto ----------

    private String mainSig = "";

    /** Troca o projeto (ao abrir ou após cada edição), mantendo a posição. */
    public void setProject(Project project, Path dir) {
        if (!java.util.Objects.equals(dir, this.dir)) { ratios.clear(); widest.clear(); } // "m1" de outro projeto é outro arquivo
        this.dir = dir;
        String sig = mainSignature(project, dir);
        this.project = project;
        this.timeline = new Timeline(project);
        if (sig.equals(mainSig)) { applyColor(); return; }
        mainSig = sig;
        closeReaders();
        clipIndex = -1;
        positionMs = Math.max(0, Math.min(positionMs, Math.max(0, timeline.mainTotalMs() - 1)));
        moveClock();
        openAt(positionMs);
        onPosition.accept(positionMs);
    }

    /** O que a principal mostra: pasta, e de cada trecho o arquivo, o pedaço e a velocidade. */
    private String mainSignature(Project p, Path dir) {
        StringBuilder sb = new StringBuilder(String.valueOf(dir));
        java.util.Map<String, Path> files = new java.util.HashMap<>(); // uma ida ao disco por mídia, não por trecho
        for (Project.Clip c : p.clips) {
            Project.Media m = p.media(c.mediaId);
            Path f = m == null ? null : files.computeIfAbsent(m.id, id -> fileOf(m));
            sb.append('|').append(c.id).append(',').append(f).append(',').append(c.sourceInMs).append(',').append(c.sourceOutMs).append(',').append(c.speed());
        }
        return sb.toString();
    }

    // ---------- comandos ----------

    /** A agulha foi para outro ponto: o som vai junto (esperando o primeiro quadro, ele só guarda o ponto). */
    private void moveClock() {
        if (audio == null) return;
        if (playing && startingSinceNs == 0) audio.play(positionMs); else audio.seekPaused(positionMs);
    }

    public void togglePlay() { if (playing) pause(); else play(); }

    public void play() {
        if (project == null || project.clips.isEmpty()) return;
        if (positionMs >= timeline.mainTotalMs() - 10) seek(0);
        playing = true;
        cuts.clear();
        lagSamples.clear();
        shownSinceNs = 0;
        if (reader != null && reader.asleep()) openAt(positionMs, false);
        lateSinceNs = 0;
        // leitor ainda abrindo (primeiro play, computador lento): som e imagem saem juntos, em vez de o som ir sozinho na frente
        startingSinceNs = reader == null || reader.started() || reader.finished() ? 0 : System.nanoTime();
        if (startingSinceNs != 0) onStarting.accept(true);
        if (startingSinceNs == 0) startClock(); else if (audio != null) audio.seekPaused(positionMs);
        onPlayingChanged.run();
    }

    /** true = deu play e o vídeo ainda está abrindo; false = saiu andando (ou pausou). */
    java.util.function.Consumer<Boolean> onStarting = b -> { };

    private void notStarting() {
        if (startingSinceNs == 0) return;
        startingSinceNs = 0;
        onStarting.accept(false);
    }

    private void startClock() {
        notStarting();
        if (audio != null) audio.play(positionMs);
    }

    /** Deu play e está esperando o primeiro quadro (ou o tempo máximo de espera). */
    private boolean starting(long now) {
        if (startingSinceNs == 0) return false;
        if (reader != null && !reader.started() && !reader.finished() && now - startingSinceNs < START_WAIT_MS * 1_000_000L) return true;
        startClock();
        return false;
    }

    public void pause() {
        pauseInternal();
        onPlayingChanged.run();
    }

    /** Autoteste: onde e quem pausou por último (para saber se foi o fim, uma tecla ou um defeito). */
    String lastPauseForTest = "";

    private void pauseInternal() {
        if (AutoTest.running && playing) {
            lastPauseForTest = positionMs + " de " + timeline.mainTotalMs() + " ms, por " + StackWalker.getInstance().walk(s -> s.skip(1).limit(6)
                    .map(f -> f.getMethodName() + ":" + f.getLineNumber()).collect(java.util.stream.Collectors.joining(" < ")));
        }
        notStarting();
        if (audio != null && playing) {
            long clock = audio.positionMs();
            audio.pause();
            if (positionMs < timeline.mainTotalMs() - 15) positionMs = Math.min(timeline.mainTotalMs(), Math.max(positionMs, clock));
        }
        playing = false;
        if (next != null) { next.close(); next = null; nextClip = -1; }
    }

    public void seek(long timelineMs) {
        if (project == null || timeline == null) return;
        positionMs = Math.max(0, Math.min(timelineMs, timeline.mainTotalMs()));
        moveClock();
        if (!project.clips.isEmpty() && !covers(positionMs)) openAt(positionMs);
        shownSinceNs = 0;
        onPosition.accept(positionMs);
    }

    /** Agulha sendo arrastada: a posição muda na hora; o leitor novo sai no máximo a cada 70 ms. */
    public void scrub(long timelineMs) {
        if (project == null || timeline == null) return;
        positionMs = Math.max(0, Math.min(timelineMs, timeline.mainTotalMs()));
        moveClock();
        long now = System.nanoTime();
        scrubHeld = now - lastReaderStartNs < SCRUB_SEEK_NANOS;
        if (!scrubHeld && !project.clips.isEmpty() && !covers(positionMs)) openAt(positionMs);
        onPosition.accept(positionMs);
        scrubHeld = false;
    }

    // ---------- leitores ----------

    /** O leitor atual já tem (ou vai ter logo) a imagem deste instante, sem precisar recomeçar? */
    private boolean covers(long tlMs) {
        Timeline.Position pos = timeline.locate(tlMs);
        if (pos == null || reader == null || reader.asleep() || readerClip != pos.clipIndex()) return false;
        if (reader.image) return true;
        long src = pos.sourceMs();
        if (src < reader.startMs - 20) return false;
        long shownMs = shown == null || shownBy != reader || reader.startMs > shown.srcMs() ? reader.startMs : shown.srcMs();
        double k = Math.max(1, project.clips.get(readerClip).speed()); // as folgas são em tempo de tela
        return src >= shownMs - Math.max(40, reader.stepMs / 2) && src <= Math.max(shownMs, reader.readyUntilMs()) + 600 * k;
    }

    private FrameReader open(int index, long srcMs) {
        Project.Clip c = project.clips.get(index);
        Project.Media m = project.media(c.mediaId);
        if (m == null) return null;
        Path f = fileOf(m);
        if (f == null) return null;
        lastReaderStartNs = System.nanoTime();
        return new FrameReader(f, srcMs, c.speed(), MediaPaths.isImage(m.path), readWidth(index), filtersFor(index));
    }

    /** Cores do trecho em filtros do ffmpeg (os quadros já chegam coloridos; nada de efeito do JavaFX na principal). */
    private String filtersFor(int index) {
        if (project == null || index < 0 || index >= project.clips.size()) return "";
        return com.emgn.newzeditor.io.Exporter.previewColorFilters(project.shownColor(project.clips.get(index)),
                (int) Math.round(Math.min(readWidth(index), widest.getOrDefault("copia|" + project.clips.get(index).mediaId, MAX_SHARP)) * ratioOf(index)));
    }

    /** Altura dividida pela largura do vídeo de cada mídia (aprendida no primeiro quadro; antes disso, 16:9). */
    private final java.util.Map<String, Double> ratios = new java.util.HashMap<>();

    /** Largura de verdade de arquivos menores que o visor (o desfoque é medido na altura dos quadros). */
    private final java.util.Map<String, Integer> widest = new java.util.HashMap<>();

    private double ratioOf(int index) { return ratios.getOrDefault(project.clips.get(index).mediaId, 9 / 16.0); }

    /** Largura do vídeo na tela agora, em pontos do monitor. */
    private double screenWidth() {
        double w = view.getLayoutBounds().getWidth() * Math.abs(view.getScaleX());
        javafx.stage.Window win = view.getScene() == null ? null : view.getScene().getWindow();
        return w * (win == null ? 1 : win.getOutputScaleX());
    }

    private int readWidth = MAX_WIDTH_LIGHT;

    /** Largura dos quadros a ler: acompanha o tamanho do visor de 160 em 160 (senão cada pixel de janela recomeçaria a leitura). */
    private int readWidth() {
        double w = screenWidth();
        if (w < 2) return readWidth; // ainda sem imagem na tela
        int max = com.emgn.newzeditor.io.PerfProfile.current() == com.emgn.newzeditor.io.PerfProfile.LEVE ? MAX_WIDTH_LIGHT : MAX_WIDTH;
        return readWidth = (int) Math.max(MIN_WIDTH, Math.min(max, Math.ceil(w / 160) * 160));
    }

    /** Num trecho com zoom, os quadros vêm maiores que o visor: a parte aproximada tem detalhe. */
    private int readWidth(int index) {
        int w = readWidth();
        Project.Clip c = project.clips.get(index);
        if (!c.hasZooms()) return w;
        int max = com.emgn.newzeditor.io.PerfProfile.current() == com.emgn.newzeditor.io.PerfProfile.LEVE ? MAX_WIDTH_LIGHT : MAX_WIDTH;
        return (int) Math.max(w, Math.min(max, Math.ceil(w * LayerPlayer.mostZoom(c) / 160) * 160));
    }

    /** Quantas vezes a imagem está aproximada no instante da agulha. */
    private double zoomNow(int index) {
        double[] z = project.clips.get(index).zoomAt(positionMs - timeline.clipStartMs(index));
        return z == null ? 1 : z[0];
    }

    /** O visor mudou de tamanho de uma vez (tela cheia): os quadros passam a vir na largura nova. */
    void resized() {
        int before = readWidth;
        if (project != null && !project.clips.isEmpty() && readWidth() != before) openAt(positionMs);
    }
    int readWidthForTest() { return readWidth; }

    // ---------- parado: o quadro do arquivo original ----------

    private static final java.util.concurrent.ExecutorService SHARP = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "newz-nitido");
        t.setDaemon(true);
        return t;
    });
    /** O que o visor parado devia mostrar (mídia, instante, tamanho e cores), o que já foi pedido e o que está na tela. */
    private volatile String restKey = "";
    private String askedKey = "", sharpKey = "";
    private long restSinceNs;
    private int sharpWidth;
    /** Largura pedida por último: 1 ou 2 px de diferença (o arredondamento do próprio quadro nítido) não contam como outro tamanho. */
    private int restWidth;

    /** Parado no mesmo ponto: pede o quadro nítido do original. Mexeu em qualquer coisa: o pedido velho não vale mais. */
    private void rest(long now, int idx, long src) {
        Project.Clip c = project.clips.get(idx);
        Project.Media m = project.media(c.mediaId);
        if (playing || m == null || shown == null || shownBy != reader || reader.image || colorStale) { restKey = ""; return; }
        int want = (int) Math.min(widest.getOrDefault("original|" + m.id, MAX_SHARP), Math.max(MIN_WIDTH, Math.ceil(screenWidth() * zoomNow(idx) / 2) * 2));
        if (Math.abs(want - restWidth) > 6) restWidth = want;
        int w = restWidth;
        String color = com.emgn.newzeditor.io.Exporter.previewColorFilters(project.shownColor(c), (int) Math.round(w * ratioOf(idx)));
        // acelerado, os quadros lidos pulam pedaços do original: o parado vai no instante exato da agulha
        long at = c.speed() > 1 ? src : shown.srcMs();
        String key = m.path + "|" + at + "|" + w + "|" + color;
        if (!key.equals(restKey)) { restKey = key; restSinceNs = now; return; }
        if (now - restSinceNs > sleepNanos) reader.sleep();
        if (key.equals(askedKey) || now - restSinceNs < REST_NANOS) return;
        askedKey = key;
        sharpAsks++;
        Path original = MediaPaths.resolve(dir, m.path);
        SHARP.execute(() -> {
            if (!key.equals(restKey)) return;
            FrameReader.Still s = FrameReader.still(original, at, w, color, () -> !key.equals(restKey));
            if (s != null) javafx.application.Platform.runLater(() -> {
                // original menor que o visor, com cor: pede de novo com o tamanho certo
                if (!key.equals(restKey)) return;
                if (s.width() < w - 1 && widest.put("original|" + m.id, s.width()) == null && !color.isEmpty()) { askedKey = ""; return; }
                showSharp(key, s);
            });
        });
    }

    private void showSharp(String key, FrameReader.Still s) {
        if (playing || !key.equals(restKey) || s.bgra().length != s.width() * s.height() * 4) return;
        WritableImage img = new WritableImage(s.width(), s.height());
        img.getPixelWriter().setPixels(0, 0, s.width(), s.height(), PixelFormat.getByteBgraInstance(), s.bgra(), 0, s.width() * 4);
        view.setImage(img);
        sharpKey = key;
        sharpWidth = s.width();
    }

    /** O visor parado já mostra o quadro do original? (largura dele, ou 0) */
    int sharpForTest() { return !playing && !sharpKey.isEmpty() && sharpKey.equals(restKey) && view.getImage() != image ? sharpWidth : 0; }

    private int sharpAsks;
    int sharpAsksForTest() { return sharpAsks; }
    boolean asleepForTest() { return reader != null && reader.asleep(); }

    /** Começa a ler do instante da timeline (fecha o que estava lendo, menos o próximo se for o mesmo trecho). */
    private void openAt(long tlMs) { openAt(tlMs, true); }

    /** @param ahead tocando, pede o quadro um pouco à frente (o relógio não espera); no play, o relógio espera por ele */
    private void openAt(long tlMs, boolean ahead) {
        Timeline.Position pos = timeline.locate(tlMs);
        if (pos == null) return;
        if (reader != null) reader.close();
        if (next != null && nextClip == pos.clipIndex() && Math.abs(next.startMs - pos.sourceMs()) < 60 * Math.max(1, project.clips.get(nextClip).speed())) {
            reader = next;
        } else {
            if (next != null) next.close();
            reader = open(pos.clipIndex(), pos.sourceMs() + (ahead && startingSinceNs == 0 ? headStart(pos) : 0));
        }
        next = null;
        nextClip = -1;
        readerClip = pos.clipIndex();
        setClip(pos.clipIndex());
    }

    static final long MAX_HEAD_START_MS = 2500;
    /** A demora nova na conta: mais lento vale na hora (o próximo já abre com folga), mais rápido vale aos poucos. */
    static double learnDelay(double was, long now) { return now > was ? now : was * 0.6 + 0.4 * now; }

    /** Quanto a imagem costuma demorar para chegar depois de pedida (em ms). */
    private double openDelayMs = 200;
    /** Quanto o último leitor demorou para dar o primeiro quadro (média, ms). */
    long openDelay() { return Math.round(openDelayMs); }

    /** Tocando, o leitor novo começa um pouco à frente, o tanto que ele demora a abrir: a imagem já chega na hora certa. */
    private long headStart(Timeline.Position pos) {
        if (!playing) return 0;
        Project.Clip c = project.clips.get(pos.clipIndex());
        long want = Math.round(Math.min(MAX_HEAD_START_MS, openDelayMs) * c.speed());
        return Math.max(0, Math.min(want, c.sourceOutMs - 100 - pos.sourceMs()));
    }

    private void setClip(int index) {
        if (index == clipIndex) return;
        clipIndex = index;
        applyColor();
    }

    private void closeReaders() {
        if (reader != null) reader.close();
        if (next != null) next.close();
        reader = next = null;
        readerClip = nextClip = -1;
    }

    // ---------- a cada quadro da tela ----------

    private void tick(long now) {
        if (project == null || timeline == null || project.clips.isEmpty()) return;
        if (playing && !starting(now)) {
            long clock = audio != null ? audio.positionMs() : positionMs;
            clock = Math.min(timeline.mainTotalMs(), clock);
            if (clock >= timeline.mainTotalMs() - 5) {
                positionMs = timeline.mainTotalMs();
                pause();
                onPosition.accept(positionMs);
                return;
            }
            positionMs = Math.max(0, clock);
        }
        Timeline.Position pos = timeline.locate(Math.min(positionMs, Math.max(0, timeline.mainTotalMs() - 1)));
        if (pos == null) return;
        int idx = pos.clipIndex();
        long src = pos.sourceMs();

        if (idx != readerClip) {
            // corte: usa o leitor do próximo trecho, que já está lendo desde antes
            if (playing) { cutAtNs = now; cutTo = idx; cutPreloaded = next != null && nextClip == idx && next.started(); }
            if (next != null && nextClip == idx && src >= next.startMs - 20 && src <= next.startMs + 1500 * Math.max(1, project.clips.get(idx).speed())) {
                if (reader != null) reader.close();
                reader = next;
                readerClip = idx;
                next = null;
                nextClip = -1;
                setClip(idx);
            } else {
                openAt(positionMs);
            }
        }
        reopenIfColorChanged(now);
        // lê o próximo trecho antes do corte
        if (playing && idx + 1 < project.clips.size() && nextClip != idx + 1
                && timeline.clipEndMs(idx) - positionMs < PREFETCH_MS) {
            if (next != null) next.close();
            next = open(idx + 1, project.clips.get(idx + 1).sourceInMs);
            nextClip = idx + 1;
        }

        FrameReader.Frame f = reader == null || injectFreeze ? null : reader.frameAt(src);
        if (f != null && f != shown) {
            show(f);
            if (cutAtNs >= 0 && cutTo == idx) {
                cuts.add(new CutInfo(idx, cutPreloaded, (now - cutAtNs) / 1_000_000));
                cutAtNs = -1;
            }
        }
        if (playing) {
            // imagem parada (tela final): é sempre o mesmo quadro, não existe atraso
            long lag = shown == null || reader != null && reader.image && shownBy == reader ? 0 : Math.round((src - (shownBy == reader ? shown.srcMs() : reader == null ? src : Math.min(src, reader.startMs))) / Math.max(1, project.clips.get(idx).speed()));
            lastLagMs = lag;
            if (lagSamples.size() < 20000) lagSamples.add(lag);
            if (startingSinceNs == 0) watch(now, src);
        }
        rest(now, idx, src);
        if (tickListener != null) tickListener.accept(new Tick(now, positionMs, idx, shown == null ? -1 : shown.srcMs()));
        if (playing) onPosition.accept(positionMs);
    }

    private void show(FrameReader.Frame f) {
        int w = reader.width(), h = reader.height();
        if (w <= 0 || h <= 0 || f.bgra().length != w * h * 4) return;
        if (image == null || (int) image.getWidth() != w || (int) image.getHeight() != h) {
            image = new WritableImage(w, h);
            view.setImage(image);
        } else if (view.getImage() != image) {
            view.setImage(image);
        }
        Project.Clip c = readerClip >= 0 && readerClip < project.clips.size() ? project.clips.get(readerClip) : null;
        if (c != null) {
            ratios.put(c.mediaId, h / (double) w);
            if (w < readWidth(readerClip) - 1) widest.put("copia|" + c.mediaId, w);
        }
        askedKey = sharpKey = ""; // a imagem na tela voltou a ser a da cópia leve
        image.getPixelWriter().setPixels(0, 0, w, h, PixelFormat.getByteBgraInstance(), f.bgra(), 0, w * 4);
        if (shownBy != reader && reader.firstFrameDelayMs() >= 0) openDelayMs = learnDelay(openDelayMs, reader.firstFrameDelayMs());
        shown = f;
        shownBy = reader;
        shownSinceNs = System.nanoTime();
        shownSincePos = positionMs;
    }

    /** Tocando sem quadro novo: anota no diário e, passando de 0,7 s, recomeça o leitor do ponto da agulha. */
    private void watch(long now, long src) {
        if (reader == null || reader.image) return;
        // chegam quadros, mas cada vez mais atrasados (vídeo pesado, trecho acelerado, computador ocupado): sem isto o atraso só crescia
        if (!reader.started() && shownBy != reader) { // ainda abrindo: recomeçar só atrasaria mais
            lateSinceNs = 0;
            if (reader.finished() ? now - lastReaderStartNs > STALL_MS * 1_000_000L : now - lastReaderStartNs > OPEN_PATIENCE_MS * 1_000_000L) reopenStalled(now);
            return;
        }
        if (lastLagMs <= LATE_MS) lateSinceNs = 0;
        else if (lateSinceNs == 0 || lastLagMs < lateFromMs - 40) { lateSinceNs = now; lateFromMs = lastLagMs; } // alcançando sozinho: espera
        else if (now - lateSinceNs > LATE_HOLD_MS * 1_000_000L && now - lastReaderStartNs > Math.max(1200, 2 * openDelayMs) * 1_000_000L) {
            catchUps++;
            lateSinceNs = 0;
            openAt(positionMs);
            shownSinceNs = now;
            shownSincePos = positionMs;
            return;
        }
        if (shownSinceNs == 0) { shownSinceNs = now; shownSincePos = positionMs; return; }
        long stillMs = (now - shownSinceNs) / 1_000_000;
        // quadro de outro leitor (o trecho de antes do corte): as contas de tempo são de outro arquivo, então conta como atrasado
        boolean behind = shown == null || shownBy != reader || src - shown.srcMs() > 2 * reader.stepMs;
        if (!behind) return;
        if (stillMs > STALL_MS && now - lastReaderStartNs > STALL_MS * 1_000_000L) reopenStalled(now);
    }

    private void reopenStalled(long now) {
        long stillMs = shownSinceNs == 0 ? 0 : (now - shownSinceNs) / 1_000_000;
        restarts++;
        if (stillMs >= 500 && stills < 50) { stills++; logStill(stillMs, shownSincePos); }
        injectFreeze = false;
        openAt(positionMs);
        shownSinceNs = now;
        shownSincePos = positionMs;
    }

    // ---------- cores e fade ----------

    public void setImageFade(double g) { ColorEffect.setFade(view, g); }
    public void refreshColor() { applyColor(); }

    /** A cor do trecho mudou e o leitor ainda é o de antes: recomeça no mesmo ponto (no máximo a cada 70 ms). */
    private boolean colorStale;

    private void applyColor() {
        Project.Clip c = project == null || clipIndex < 0 || clipIndex >= project.clips.size() ? null : project.clips.get(clipIndex);
        // na prévia só a transparência fica no nó (opacidade, sem efeito); o resto vem pintado nos quadros
        ColorEffect.apply(view, c == null ? null : LayerPlayer.onlyTransparency(project.shownColor(c)));
        if (next != null && !next.filters.equals(filtersFor(nextClip))) { next.close(); next = null; nextClip = -1; }
        colorStale = reader != null && readerClip == clipIndex && !reader.filters.equals(filtersFor(clipIndex));
    }

    private void reopenIfColorChanged(long now) {
        if (!colorStale || now - lastReaderStartNs < SCRUB_SEEK_NANOS) return;
        colorStale = false;
        if (reader != null && readerClip == clipIndex && !reader.filters.equals(filtersFor(clipIndex))) openAt(positionMs);
    }

    // ---------- diário ----------

    private static final java.util.concurrent.ExecutorService LOG = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "newz-diario-previa");
        t.setDaemon(true);
        return t;
    });

    /** Anota em previa-travadas.log cada vez que a imagem ficou parada tocando (para achar a trava sem gravar a tela). */
    private void logStill(long stillMs, long atMs) {
        if (AutoTest.running || project == null) return;
        Project.Clip c = clipIndex >= 0 && clipIndex < project.clips.size() ? project.clips.get(clipIndex) : null;
        Project.Media m = c == null ? null : project.media(c.mediaId);
        String line = String.format(java.util.Locale.ROOT, "%s · imagem parada %d ms tocando, a partir de %s na timeline · trecho %s · %s%n",
                java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")),
                stillMs, com.emgn.newzeditor.Main.fmt(atMs), c == null ? "?" : c.id, m == null ? "?" : m.path);
        LOG.execute(() -> {
            try {
                java.nio.file.Files.writeString(com.emgn.newzeditor.io.AppFolder.resolve("previa-travadas.log"), line,
                        java.nio.charset.StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            } catch (java.io.IOException ignored) {
            }
        });
    }

    // ---------- autoteste ----------

    /** Vezes que a imagem ficou para trás do som e o leitor recomeçou lá na frente. */
    int catchUps() { return catchUps; }
    /** Atraso (ms) que 90 % das leituras não passam, desde o último play (-1 sem leituras). */
    long lagP90() {
        if (lagSamples.isEmpty()) return -1;
        List<Long> a = new ArrayList<>();
        for (long v : lagSamples) a.add(Math.abs(v));
        java.util.Collections.sort(a);
        return a.get(a.size() * 9 / 10);
    }

    /** Diferença entre o som e a imagem desde o último play: mediana, 90 % e pior (ms, + = imagem atrás). */
    String lagStats() {
        if (lagSamples.isEmpty()) return "sem leituras";
        List<Long> a = new ArrayList<>();
        for (long v : lagSamples) a.add(Math.abs(v));
        java.util.Collections.sort(a);
        return "mediana " + a.get(a.size() / 2) + " ms, 90 % até " + a.get(a.size() * 9 / 10) + " ms, pior " + a.get(a.size() - 1) + " ms (" + a.size() + " leituras)";
    }
    long lagForTest() { return lastLagMs; }
    /** Como está o leitor da principal (para o autoteste explicar uma imagem atrasada). */
    String readerForTest() {
        return reader == null ? "sem leitor" : "leitor desde " + reader.startMs + ", pronto até " + reader.readyUntilMs() + (reader.finished() ? ", acabou" : "")
                + (shownBy == reader ? "" : ", ainda sem imagem dele") + ", recomeços " + restarts + "+" + catchUps;
    }
    /** Filtros de cor do leitor atual ("" = sem cor). */
    String filtersForTest() { return reader == null ? "" : reader.filters; }
    double rateForTest() { return 1; }
    ImageView viewForTest() { return view; }
    /** O instante do original mostrado na prévia agora (-1 sem imagem). */
    long mediaMsForTest() { return shown == null ? -1 : shown.srcMs(); }
    String currentForTest() {
        return (reader == null ? "sem leitor" : "leitor " + reader.file.getFileName() + " desde " + reader.startMs + " ms")
                + " · mostrando " + mediaMsForTest() + " ms · trecho " + (clipIndex >= 0 && project != null ? project.clips.get(clipIndex).id : "-");
    }
    double volumeForTest() {
        if (audio != null && project != null && clipIndex >= 0 && clipIndex < project.clips.size()) return audio.gainAt(project.clips.get(clipIndex).id, positionMs);
        return -1;
    }
    double imageOpacityForTest() { return view.getOpacity(); }
    /** Imita um leitor que parou de mandar quadros: a prévia tem de se recuperar sozinha. */
    void injectFrozenViewForTest() { injectFreeze = true; }
    /** Imita um leitor que pulou para longe: a prévia tem de voltar ao ponto certo. */
    void injectJumpToEndForTest() { injectFreeze = true; }

    /** O projeto fechou: larga os arquivos dele (o Windows não exclui uma pasta em uso). O próximo {@link #setProject} abre tudo de novo. */
    void release() {
        if (playing) pause();
        closeReaders();
        mainSig = "";
        restKey = ""; // para também o quadro nítido que estava sendo lido
        project = null;
        clipIndex = -1;
    }

    public void dispose() {
        timer.stop();
        closeReaders();
    }
}
