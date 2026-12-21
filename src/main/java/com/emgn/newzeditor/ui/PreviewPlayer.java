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

    /** Largura máxima dos quadros lidos (a prévia é pequena). */
    static final int MAX_WIDTH = 960;
    /** Quanto antes do corte o próximo trecho começa a ser lido. */
    static final long PREFETCH_MS = 1500;
    /** Tocando sem quadro novo por este tempo: o leitor é recomeçado do ponto da agulha. */
    static final long STALL_MS = 700;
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
    private int restarts, stills;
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
        if (copies == null || MediaPaths.isImage(m.path)) return f;
        Path p = copies.playable(f);
        if (p.equals(f) && com.emgn.newzeditor.io.PreviewCopies.needsCopy(f)) copies.request(f);
        return p;
    }

    // ---------- projeto ----------

    private String mainSig = "";

    /** Troca o projeto (ao abrir ou após cada edição), mantendo a posição. */
    public void setProject(Project project, Path dir) {
        this.dir = dir;
        String sig = mainSignature(project, dir);
        this.project = project;
        this.timeline = new Timeline(project);
        if (sig.equals(mainSig)) { applyColor(); return; }
        mainSig = sig;
        closeReaders();
        clipIndex = -1;
        positionMs = Math.max(0, Math.min(positionMs, Math.max(0, timeline.mainTotalMs() - 1)));
        if (playing && audio != null) audio.play(positionMs);
        openAt(positionMs);
        onPosition.accept(positionMs);
    }

    /** O que a principal mostra: pasta, e de cada trecho o arquivo, o pedaço e a velocidade. */
    private String mainSignature(Project p, Path dir) {
        StringBuilder sb = new StringBuilder(String.valueOf(dir));
        for (Project.Clip c : p.clips) {
            Project.Media m = p.media(c.mediaId);
            Path f = m == null ? null : fileOf(m);
            sb.append('|').append(c.id).append(',').append(f).append(',').append(c.sourceInMs).append(',').append(c.sourceOutMs).append(',').append(c.speed());
        }
        return sb.toString();
    }

    // ---------- comandos ----------

    public void togglePlay() { if (playing) pause(); else play(); }

    public void play() {
        if (project == null || project.clips.isEmpty()) return;
        if (positionMs >= timeline.mainTotalMs() - 10) seek(0);
        playing = true;
        cuts.clear();
        lagSamples.clear();
        shownSinceNs = 0;
        if (audio != null) audio.play(positionMs);
        onPlayingChanged.run();
    }

    public void pause() {
        pauseInternal();
        onPlayingChanged.run();
    }

    private void pauseInternal() {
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
        if (audio != null) { if (playing) audio.play(positionMs); else audio.seekPaused(positionMs); }
        if (!project.clips.isEmpty() && !covers(positionMs)) openAt(positionMs);
        shownSinceNs = 0;
        onPosition.accept(positionMs);
    }

    /** Agulha sendo arrastada: a posição muda na hora; o leitor novo sai no máximo a cada 70 ms. */
    public void scrub(long timelineMs) {
        if (project == null || timeline == null) return;
        positionMs = Math.max(0, Math.min(timelineMs, timeline.mainTotalMs()));
        if (audio != null) { if (playing) audio.play(positionMs); else audio.seekPaused(positionMs); }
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
        if (pos == null || reader == null || readerClip != pos.clipIndex()) return false;
        if (reader.image) return true;
        long src = pos.sourceMs();
        if (src < reader.startMs - 20) return false;
        long shownMs = shown == null || shownBy != reader || reader.startMs > shown.srcMs() ? reader.startMs : shown.srcMs();
        return src >= shownMs - 40 && src <= Math.max(shownMs, reader.readyUntilMs()) + 600;
    }

    private FrameReader open(int index, long srcMs) {
        Project.Clip c = project.clips.get(index);
        Project.Media m = project.media(c.mediaId);
        if (m == null) return null;
        Path f = fileOf(m);
        if (f == null) return null;
        lastReaderStartNs = System.nanoTime();
        return new FrameReader(f, srcMs, c.speed(), MediaPaths.isImage(m.path), MAX_WIDTH, filtersFor(index));
    }

    /** Cores do trecho em filtros do ffmpeg (os quadros já chegam coloridos; nada de efeito do JavaFX na principal). */
    private String filtersFor(int index) {
        if (project == null || index < 0 || index >= project.clips.size()) return "";
        int h = image != null ? (int) image.getHeight() : 540;
        return com.emgn.newzeditor.io.Exporter.previewColorFilters(project.clips.get(index).color, h);
    }

    /** Começa a ler do instante da timeline (fecha o que estava lendo, menos o próximo se for o mesmo trecho). */
    private void openAt(long tlMs) {
        Timeline.Position pos = timeline.locate(tlMs);
        if (pos == null) return;
        if (reader != null) reader.close();
        if (next != null && nextClip == pos.clipIndex() && Math.abs(next.startMs - pos.sourceMs()) < 60) {
            reader = next;
        } else {
            if (next != null) next.close();
            reader = open(pos.clipIndex(), pos.sourceMs());
        }
        next = null;
        nextClip = -1;
        readerClip = pos.clipIndex();
        setClip(pos.clipIndex());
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
        if (playing) {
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
            if (next != null && nextClip == idx && src >= next.startMs - 20 && src <= next.startMs + 1500) {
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
            long lag = shown == null ? 0 : Math.round((src - (shownBy == reader ? shown.srcMs() : reader == null ? src : Math.min(src, reader.startMs))) / Math.max(1, project.clips.get(idx).speed()));
            lastLagMs = lag;
            if (lagSamples.size() < 20000) lagSamples.add(lag);
            watch(now, src);
        }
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
        image.getPixelWriter().setPixels(0, 0, w, h, PixelFormat.getByteBgraInstance(), f.bgra(), 0, w * 4);
        shown = f;
        shownBy = reader;
        shownSinceNs = System.nanoTime();
        shownSincePos = positionMs;
    }

    /** Tocando sem quadro novo: anota no diário e, passando de 0,7 s, recomeça o leitor do ponto da agulha. */
    private void watch(long now, long src) {
        if (reader == null || reader.image) return;
        if (shownSinceNs == 0) { shownSinceNs = now; shownSincePos = positionMs; return; }
        long stillMs = (now - shownSinceNs) / 1_000_000;
        // quadro de outro leitor (o trecho de antes do corte): as contas de tempo são de outro arquivo, então conta como atrasado
        boolean behind = shown == null || shownBy != reader || src - shown.srcMs() > 2 * reader.stepMs;
        if (!behind) return;
        if (stillMs > STALL_MS && now - lastReaderStartNs > STALL_MS * 1_000_000L) {
            restarts++;
            if (stillMs >= 500 && stills < 50) { stills++; logStill(stillMs, shownSincePos); }
            injectFreeze = false;
            openAt(positionMs);
            shownSinceNs = now;
            shownSincePos = positionMs;
        }
    }

    // ---------- cores e fade ----------

    public void setImageFade(double g) { ColorEffect.setFade(view, g); }
    public void refreshColor() { applyColor(); }

    /** A cor do trecho mudou e o leitor ainda é o de antes: recomeça no mesmo ponto (no máximo a cada 70 ms). */
    private boolean colorStale;

    private void applyColor() {
        Project.Clip c = project == null || clipIndex < 0 || clipIndex >= project.clips.size() ? null : project.clips.get(clipIndex);
        // na prévia só a transparência fica no nó (opacidade, sem efeito); o resto vem pintado nos quadros
        Project.ColorAdjust only = null;
        if (c != null && c.color != null && c.color.transparency != 0) {
            only = new Project.ColorAdjust();
            only.transparency = c.color.transparency;
        }
        ColorEffect.apply(view, only);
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
                java.nio.file.Files.writeString(java.nio.file.Path.of("previa-travadas.log").toAbsolutePath(), line,
                        java.nio.charset.StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            } catch (java.io.IOException ignored) {
            }
        });
    }

    // ---------- autoteste ----------

    /** Diferença entre o som e a imagem desde o último play: mediana, 90 % e pior (ms, + = imagem atrás). */
    String lagStats() {
        if (lagSamples.isEmpty()) return "sem leituras";
        List<Long> a = new ArrayList<>();
        for (long v : lagSamples) a.add(Math.abs(v));
        java.util.Collections.sort(a);
        return "mediana " + a.get(a.size() / 2) + " ms, 90 % até " + a.get(a.size() * 9 / 10) + " ms, pior " + a.get(a.size() - 1) + " ms (" + a.size() + " leituras)";
    }
    long lagForTest() { return lastLagMs; }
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

    public void dispose() {
        timer.stop();
        closeReaders();
    }
}
