package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.io.FrameReader;
import com.emgn.newzeditor.io.MediaPaths;
import com.emgn.newzeditor.io.PerfProfile;
import com.emgn.newzeditor.io.PreviewCopies;
import com.emgn.newzeditor.model.Project;
import javafx.animation.AnimationTimer;
import javafx.animation.PauseTransition;
import javafx.scene.Node;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * As faixas por cima da principal na prévia: vídeo, foto e GIF (o som de todas sai do motor de som).
 * <p>
 * Os vídeos usam o mesmo leitor da principal ({@link FrameReader}) e o mesmo relógio, o do som: a cada quadro da
 * prévia, {@link #update} mostra em cada faixa o quadro daquele instante; quadro atrasado é pulado. O trecho que vem
 * começa a ser lido 1,5 s antes; no corte seguido do mesmo vídeo (dividir), o trecho novo continua com o leitor do
 * anterior, sem abrir outro. Trecho fora da tela não deixa nada aberto. Parado, a imagem é a do arquivo original.
 * Antes cada trecho tinha um MediaPlayer do JavaFX, com relógio próprio, 2 a 3 quadros fora do som.
 */
final class LayerPlayer {
    /** Largura dos quadros lidos: a do vídeo na tela, entre estes limites. */
    private static final int MIN_WIDTH = 320, MAX_WIDTH = PreviewPlayer.MAX_WIDTH;
    /** Um corte seguido na mesma faixa segura o último quadro do trecho anterior no máximo por este tempo. */
    private static final long HOLD_MS = 700;
    /** Parado esperando um quadro que não vem (arquivo com defeito): desiste. */
    private static final long GIVE_UP_NANOS = 10_000_000_000L;

    /** Camada de uma faixa, por cima da prévia principal. */
    private final class Layer {
        final ImageView image = new ImageView();
        final StackPane box = new StackPane(image);
        /** Trecho à mostra nesta camada agora. */
        String activeId;
        Layer() {
            image.setPreserveRatio(true);
            box.setMouseTransparent(true);
            box.setPickOnBounds(false);
            // cabe inteiro no quadro do vídeo (como no MP4); sem quadro, na prévia inteira
            image.fitWidthProperty().bind(frame != null ? frame.widthProperty() : host.widthProperty());
            image.fitHeightProperty().bind(frame != null ? frame.heightProperty() : host.heightProperty());
            if (frame != null) box.setClip(frame.newClip()); // o que sai do quadro não aparece
            box.setVisible(false);
        }
        void hide() { box.setVisible(false); activeId = null; }
    }

    /** Um trecho de vídeo por cima: quem lê os quadros dele e o que está na tela. */
    private static final class ClipFrames {
        FrameReader reader, shownBy;
        FrameReader.Frame shown;
        WritableImage image;
        /** Com que arquivo do projeto, velocidade e largura o leitor foi aberto, e para qual instante. */
        Path original;
        double speed;
        int width;
        long openedFor = -1, openedNs, shownNs, lateSinceNs;
        double lateFromMs;
        /** Precisa recomeçar, mas o leitor acabou de abrir (arrastando a agulha: no máximo um a cada 70 ms). */
        boolean pending;
        /** Leitores seguidos que acabaram sem dar nenhum quadro. */
        int empty;
        // parado: o quadro do arquivo original
        volatile String restKey = "";
        String askedKey = "", sharpKey = "", failedKey = "";
        WritableImage sharp;
        long restSinceNs;

        void close() {
            restKey = "";
            if (reader != null) reader.close();
            reader = null;
        }
    }

    private final StackPane host;
    /** Logo acima da prévia principal: as camadas entram aqui, abaixo da legenda. */
    private final int insertIndex;
    private final Map<String, Layer> layers = new HashMap<>();
    private final Map<String, ClipFrames> frames = new HashMap<>();
    private final Map<Path, Image> images = new HashMap<>();
    /** GIF e WebP (o JavaFX não mostra direito): um por trecho, porque cada um está num ponto da animação. */
    private final Map<String, AnimatedImage> animated = new HashMap<>();
    /** Altura dividida pela largura, e a largura de verdade quando é menor que a pedida: aprendidas no 1º quadro. */
    private final Map<Path, Double> ratios = new HashMap<>();
    private final Map<String, Integer> widest = new HashMap<>();
    private Project project;
    private Path dir;
    private PreviewCopies copies;
    private Set<String> solo = Set.of();
    private PreviewFrame frame;
    /** Quanto a imagem costuma demorar para chegar depois de pedida (média, em ms). */
    private double openDelayMs = 200;
    private long lastMs = -1;
    private boolean lastPlaying;
    private int restarts;

    LayerPlayer(StackPane host, int insertIndex) {
        this.host = host;
        this.insertIndex = insertIndex;
    }

    void setCopies(PreviewCopies c) { copies = c; }

    /** Avisado quando um item por cima aparece, some ou troca: parado, a imagem chega depois do pedido e as alças têm de ir junto. */
    void setOnShown(Runnable r) { onShown = r; }
    private Runnable onShown = () -> {};
    private String shownKey = "";

    /** O quadro do vídeo (antes de abrir um projeto): as camadas cabem nele e a posição conta nele. */
    void setFrame(PreviewFrame f) { frame = f; }

    /** O vídeo ou a imagem na tela agora para o trecho (null se ele não está à mostra). */
    Node nodeFor(String clipId) {
        for (Layer l : layers.values()) if (l.box.isVisible() && clipId.equals(l.activeId)) return l.image;
        return null;
    }

    /** Vezes que um vídeo por cima ficou para trás do som, ou sem quadro novo, e o leitor recomeçou na frente. */
    int restarts() { return restarts; }

    // ---------- projeto ----------

    void setProject(Project p, Path dir, Set<String> solo) {
        if (!Objects.equals(dir, this.dir)) { closeAll(); images.clear(); painted.clear(); }
        this.project = p;
        this.dir = dir;
        this.solo = solo;
        // os leitores ficam: o próximo update aproveita os que ainda servem (o trecho dividido, por exemplo) e fecha o resto
        Set<String> clips = new HashSet<>();
        for (Project.Track t : p.extraTracks()) for (Project.Clip c : t.clips) clips.add(c.id);
        animated.keySet().removeIf(k -> !clips.contains(k.substring(0, k.indexOf('|'))));
        // uma camada por faixa extra de vídeo, na ordem das faixas (a de depois fica por cima)
        List<Node> boxes = new ArrayList<>();
        Set<String> videoTracks = new HashSet<>();
        for (Project.Track t : p.extraTracks()) {
            if (p.isBelowMain(t)) continue; // abaixo da principal fica atrás dela: não aparece
            videoTracks.add(t.id);
            boxes.add(layers.computeIfAbsent(t.id, id -> new Layer()).box);
        }
        layers.keySet().removeIf(id -> !videoTracks.contains(id));
        for (Node b : boxes) b.getProperties().put("camada", true);
        List<Node> now = host.getChildren().stream().filter(n -> n.getProperties().containsKey("camada")).toList();
        if (now.equals(boxes)) return; // tirar e pôr de volta a cada edição piscava a prévia
        host.getChildren().removeAll(now);
        host.getChildren().addAll(Math.min(insertIndex, host.getChildren().size()), boxes);
    }

    /** Volume do trecho: faixa muda ou fora do solo = 0; senão volume da faixa × do trecho . */
    double volumeOf(Project.Track t, Project.Clip c) {
        if (t.muted || (!solo.isEmpty() && !solo.contains(t.id))) return 0;
        double v = (t.volume == null ? 1 : t.volume) * (c.volume == null ? 1 : c.volume);
        return Math.max(0, v);
    }

    // ---------- a cada quadro da prévia ----------

    private long waitSinceNs, waitMs = -1;
    /** Parado: a prévia não chama mais o update, e os quadros pedidos ainda estão chegando. */
    private final AnimationTimer waiter = new AnimationTimer() {
        @Override public void handle(long now) {
            if (lastPlaying || project == null || System.nanoTime() - waitSinceNs > GIVE_UP_NANOS) { stop(); return; }
            step(lastMs, false);
        }
    };
    /** Parado há um tempo: fecha os ffmpeg (a imagem na tela continua). */
    private PauseTransition sleeper;

    /** Chamado a cada quadro da prévia (e ao pausar, mover o cursor ou editar). */
    void update(long ms, boolean playing) {
        if (project == null) return;
        waitSinceNs = System.nanoTime();
        step(ms, playing);
    }

    private void step(long ms, boolean playing) {
        long now = System.nanoTime();
        boolean started = playing && !lastPlaying;
        boolean jumped = !playing || started || ms < lastMs - 5 || ms - lastMs > 400;
        lastMs = ms;
        lastPlaying = playing;
        boolean waiting = false;
        Set<String> used = new HashSet<>();
        List<Project.Clip> soon = new ArrayList<>();
        for (Project.Track t : project.extraTracks()) {
            Layer layer = layers.get(t.id);
            if (layer == null) continue; // atrás da principal: só o som, que é do motor de som
            Project.Clip active = null, before = null, after = null;
            if (!t.hidden) for (Project.Clip c : t.clips) {
                if (c.timelineStartMs == null || c.isText() || project.kindOf(c) != Project.TrackKind.VIDEO) continue;
                long s = c.timelineStartMs, e = s + c.durationMs();
                if (ms >= s && ms < e) active = c;
                else if (e <= ms) { if (before == null || s > before.timelineStartMs) before = c; }
                else if (s - ms <= PreviewPlayer.PREFETCH_MS && (after == null || s < after.timelineStartMs)) after = c;
            }
            if (active == null) layer.hide();
            else if (isImage(active)) showStill(layer, active, ms);
            else {
                used.add(active.id);
                waiting |= drive(layer, active, before, ms, playing, started, jumped, now);
            }
            if (after != null && playing) {
                Project.Clip from = active != null ? active : before;
                if (isImage(after)) {
                    Path f = original(after);
                    if (f != null && !MediaPaths.fxShows(f.toString())) animatedFor(after, f); // já lê os quadros do GIF
                } else {
                    used.add(after.id);
                    if (from == null || !continues(from, after)) soon.add(after);
                }
            }
        }
        frames.entrySet().removeIf(e -> {
            if (used.contains(e.getKey())) return false;
            e.getValue().close();
            return true;
        });
        // o que vem depois: já começa a ler, enquanto couber (cada leitor é um ffmpeg)
        for (Project.Clip c : soon) {
            ClipFrames f = frames.get(c.id);
            if (f != null && f.reader != null || original(c) == null || openReaders() >= maxReaders()) continue;
            if (f == null) frames.put(c.id, f = new ClipFrames());
            open(f, c, c.sourceInMs, now);
        }
        StringBuilder key = new StringBuilder();
        for (Project.Track t : project.extraTracks()) {
            Layer l = layers.get(t.id);
            if (l != null && l.box.isVisible()) key.append(l.activeId).append('|');
        }
        if (!key.toString().equals(shownKey)) { shownKey = key.toString(); onShown.run(); }
        if (waiting && !playing) waiter.start(); else waiter.stop();
        if (sleeper != null) { sleeper.stop(); sleeper = null; }
        if (!waiting && !playing && !frames.isEmpty()) {
            sleeper = new PauseTransition(Duration.millis(PreviewPlayer.sleepNanos / 1e6));
            sleeper.setOnFinished(e -> frames.values().forEach(f -> { if (f.reader != null) f.reader.sleep(); }));
            sleeper.play();
        }
    }

    private int openReaders() {
        int n = 0;
        for (ClipFrames f : frames.values()) if (f.reader != null && !f.reader.finished()) n++;
        return n;
    }

    /** Leitores abertos ao mesmo tempo para preparar o que vem (os que estão na tela abrem sempre). */
    private static int maxReaders() {
        return switch (PerfProfile.current()) { case LEVE -> 3; case NORMAL -> 5; case MAXIMO -> 8; };
    }

    /** O trecho {@code b} é a continuação de {@code a} no mesmo vídeo (um trecho dividido)? */
    private boolean continues(Project.Clip a, Project.Clip b) {
        return a.mediaId.equals(b.mediaId) && a.speed() == b.speed() && Math.abs(a.sourceOutMs - b.sourceInMs) <= 2
                && Math.abs(a.timelineStartMs + a.durationMs() - b.timelineStartMs) <= 2
                && Exporter.previewColorFilters(project.shownColor(a), 720).equals(Exporter.previewColorFilters(project.shownColor(b), 720));
    }

    /** Mostra o quadro do instante na camada. Devolve true se, parado, ainda falta chegar alguma coisa. */
    private boolean drive(Layer layer, Project.Clip c, Project.Clip before, long ms, boolean playing, boolean started, boolean jumped, long now) {
        Path original = original(c);
        if (original == null) { layer.hide(); return false; }
        long in = ms - c.timelineStartMs, src = c.sourceInMs + c.toSource(in);
        ClipFrames f = frames.get(c.id);
        if (f == null) frames.put(c.id, f = new ClipFrames());
        if (f.reader == null) takeOver(f, c, original, src, ms);
        if (src != f.openedFor) { f.openedFor = -1; if (jumped) f.empty = 0; }

        boolean must = f.pending || f.reader == null || f.reader.asleep() || f.speed != c.speed() || !original.equals(f.original)
                || jumped && f.openedFor < 0 && !covers(f, src);
        boolean want = must || !f.reader.filters.equals(filtersFor(c, original, f.width))
                || !playing && !f.reader.file.equals(playable(original)) // a cópia leve ficou pronta
                || started && readWidth(c, original) > f.width * 1.3;
        if (want && (f.reader == null || now - f.openedNs >= PreviewPlayer.SCRUB_SEEK_NANOS)) {
            open(f, c, src + (playing ? headStart(c, src) : 0), now);
            f.openedFor = src;
            want = false;
        } else if (f.reader.finished() && f.shownBy != f.reader && f.empty < 3 && now - f.openedNs >= PreviewPlayer.SCRUB_SEEK_NANOS) {
            // depois do último quadro do arquivo (o som costuma ser uns ms mais comprido): lê desde um pouco antes
            open(f, c, Math.max(0, src - 400L * (f.empty + 1)), now);
            f.openedFor = src;
        }
        f.pending = want;
        FrameReader.Frame q = f.reader.frameAt(src);
        if (q != null && q != f.shown) paint(f, original, q);
        if (playing) watch(f, c, src, now);

        boolean sharpening = !playing && rest(f, c, original, src, now);
        if (f.shown == null) {
            // corte seguido e o trecho novo ainda sem imagem: segura o último quadro do anterior em vez de piscar
            // (o desfoque de uma parte segura até a imagem chegar: ele está escondendo alguma coisa)
            boolean hides = c.color != null && c.color.blur > 0 && c.tf().hasCrop();
            boolean hold = playing && (in < HOLD_MS || hides) && before != null && before.id.equals(layer.activeId)
                    && c.timelineStartMs - (before.timelineStartMs + before.durationMs()) <= 40;
            if (!hold) layer.hide();
            return f.empty < 3;
        }
        boolean sharp = !playing && f.sharp != null && f.sharpKey.equals(f.restKey);
        show(layer, c, sharp ? f.sharp : f.image, onlyTransparency(c.color), in);
        boolean arrived = f.shownBy == f.reader && (f.reader.finished() || f.reader.readyUntilMs() >= src - f.reader.stepMs / 2);
        return want || !arrived && f.empty < 3 || sharpening;
    }

    private void show(Layer layer, Project.Clip c, Image img, Project.ColorAdjust effect, long in) {
        if (layer.image.getImage() != img) layer.image.setImage(img);
        ColorEffect.apply(layer.image, effect);
        layer.box.setOpacity(c.fadeGain(in)); // some e deixa ver o que está embaixo
        layer.activeId = c.id;
        if (frame != null) frame.apply(layer.image, c.transform, c.zoomAt(in));
        layer.box.setVisible(true);
    }

    private void showStill(Layer layer, Project.Clip c, long ms) {
        Path f = original(c);
        long in = ms - c.timelineStartMs;
        Image img = f == null ? null : MediaPaths.fxShows(f.toString()) ? images.computeIfAbsent(f, this::openStill)
                : animatedFor(c, f).at(c.sourceInMs + c.toSource(in));
        if (img == null) { layer.hide(); return; } // sem arquivo, ou os quadros do GIF ainda estão chegando
        Project.ColorAdjust color = project.shownColor(c);
        if (ColorPixels.needed(color)) { show(layer, c, painted(c, img, color), new Project.ColorAdjust().withBlurAndOpacity(color), in); return; }
        show(layer, c, img, color, in);
    }

    /** Quadros de imagem e GIF já pintados (cores da v15, que o JavaFX não faz sozinho). */
    private record Painted(Image from, Project.ColorAdjust color, Image to) {}
    private final Map<String, java.util.List<Painted>> painted = new HashMap<>();
    private static final int PAINTED_FRAMES = 40;

    private Image painted(Project.Clip c, Image img, Project.ColorAdjust color) {
        if (img.getProgress() < 1 || img.isError()) return img; // ainda abrindo
        java.util.List<Painted> all = painted.computeIfAbsent(c.id, k -> new java.util.ArrayList<>());
        if (!all.isEmpty() && !all.get(0).color.equals(color)) all.clear();
        for (Painted p : all) if (p.from == img) return p.to;
        Image to = ColorPixels.render(img, color);
        if (all.size() >= PAINTED_FRAMES) all.remove(0);
        all.add(new Painted(img, color.copy(), to));
        return to;
    }

    private Image openStill(Path f) {
        Image img = new Image(f.toUri().toString(), true);
        img.errorProperty().addListener((o, a, bad) -> {
            if (!bad) return;
            MediaPaths.fxFailed(f); // o nome diz PNG ou JPG, mas o JavaFX não abre: o ffmpeg lê
            images.remove(f);
            if (!lastPlaying) update(lastMs, false);
        });
        return img;
    }

    /** As cores já vêm nos quadros (as contas do MP4, no ffmpeg); no nó fica só a opacidade. */
    static Project.ColorAdjust onlyTransparency(Project.ColorAdjust c) {
        if (c == null || c.transparency == 0) return null;
        Project.ColorAdjust only = new Project.ColorAdjust();
        only.transparency = c.transparency;
        return only;
    }

    // ---------- leitores ----------

    private void open(ClipFrames f, Project.Clip c, long srcMs, long now) {
        if (f.reader != null) {
            f.empty = f.reader.finished() && f.shownBy != f.reader ? f.empty + 1 : 0;
            f.reader.close();
        }
        f.original = original(c);
        f.speed = c.speed();
        f.width = readWidth(c, f.original);
        f.reader = new FrameReader(playable(f.original), srcMs, f.speed, false, f.width, filtersFor(c, f.original, f.width));
        f.openedNs = f.shownNs = now;
        f.lateSinceNs = 0;
    }

    /** Dividir, juntar ou um corte seguido: continua com o leitor do trecho que acabou de sair da tela, se ele serve. */
    private void takeOver(ClipFrames f, Project.Clip c, Path original, long src, long ms) {
        for (Map.Entry<String, ClipFrames> e : frames.entrySet()) {
            ClipFrames o = e.getValue();
            if (o == f || o.reader == null || o.reader.asleep() || !original.equals(o.original) || o.speed != c.speed() || o.shown == null) continue;
            Project.Clip oc = project.clip(e.getKey());
            if (oc != null && oc.timelineStartMs != null && ms >= oc.timelineStartMs && ms < oc.timelineStartMs + oc.durationMs()) continue; // ainda na tela
            if (!o.reader.filters.equals(filtersFor(c, original, o.width)) || !covers(o, src)) continue;
            f.reader = o.reader;
            f.original = original;
            f.speed = o.speed;
            f.width = o.width;
            f.openedNs = o.openedNs;
            f.shownNs = System.nanoTime();
            o.reader = null;
            return;
        }
    }

    /** O leitor já tem (ou vai ter logo) a imagem deste instante, sem precisar recomeçar? */
    private static boolean covers(ClipFrames f, long src) {
        FrameReader r = f.reader;
        if (src < r.startMs - 20) return false;
        long shown = f.shown == null || f.shownBy != r ? r.startMs : f.shown.srcMs();
        return src >= shown - Math.max(40, r.stepMs / 2) && src <= Math.max(shown, r.readyUntilMs()) + 600 * Math.max(1, f.speed); // folgas em tempo de tela
    }

    /** Tocando, o leitor novo começa um pouco à frente, o tanto que ele demora a abrir: a imagem já chega na hora certa. */
    private long headStart(Project.Clip c, long src) {
        return Math.max(0, Math.min(Math.round(Math.min(PreviewPlayer.MAX_HEAD_START_MS, openDelayMs) * c.speed()), c.sourceOutMs - 100 - src));
    }

    private void paint(ClipFrames f, Path original, FrameReader.Frame q) {
        int w = f.reader.width(), h = f.reader.height();
        if (w <= 0 || h <= 0 || q.bgra().length != w * h * 4) return;
        if (f.image == null || (int) f.image.getWidth() != w || (int) f.image.getHeight() != h) f.image = new WritableImage(w, h);
        f.image.getPixelWriter().setPixels(0, 0, w, h, PixelFormat.getByteBgraInstance(), q.bgra(), 0, w * 4);
        ratios.put(original, h / (double) w);
        if (w < f.width - 1) widest.put("lido|" + original, w);
        if (f.shownBy != f.reader && f.reader.firstFrameDelayMs() >= 0) openDelayMs = PreviewPlayer.learnDelay(openDelayMs, f.reader.firstFrameDelayMs());
        f.shown = q;
        f.shownBy = f.reader;
        f.shownNs = System.nanoTime();
        f.empty = 0;
        f.askedKey = f.sharpKey = "";
    }

    /** Tocando: atrasado por um tempo, ou sem quadro novo, o leitor recomeça no ponto do som (as regras da principal). */
    private void watch(ClipFrames f, Project.Clip c, long src, long now) {
        FrameReader r = f.reader;
        boolean mine = f.shown != null && f.shownBy == r;
        if (r.finished()) return; // o arquivo acabou: o último quadro fica
        double late = (src - (mine ? f.shown.srcMs() : Math.min(src, r.startMs))) / Math.max(1, c.speed());
        long open = now - f.openedNs;
        if (!mine && !r.started() && open < PreviewPlayer.OPEN_PATIENCE_MS * 1_000_000L) return; // ainda abrindo: recomeçar só atrasaria mais
        if (late <= PreviewPlayer.LATE_MS) f.lateSinceNs = 0;
        else if (f.lateSinceNs == 0 || late < f.lateFromMs - 40) { f.lateSinceNs = now; f.lateFromMs = late; } // alcançando sozinho: espera
        boolean behind = f.lateSinceNs != 0 && now - f.lateSinceNs > PreviewPlayer.LATE_HOLD_MS * 1_000_000L && open > Math.max(1200, 2 * openDelayMs) * 1_000_000L;
        boolean stalled = (!mine || src - f.shown.srcMs() > 2 * r.stepMs) && now - f.shownNs > PreviewPlayer.STALL_MS * 1_000_000L
                && open > PreviewPlayer.STALL_MS * 1_000_000L;
        if (!behind && !stalled) return;
        restarts++;
        open(f, c, src + headStart(c, src), now);
    }

    // ---------- parado: o quadro do arquivo original ----------

    private static final ExecutorService SHARP = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "newz-nitido-camadas");
        t.setDaemon(true);
        return t;
    });

    /** Parado no mesmo ponto: pede o quadro nítido do original. Devolve true enquanto ele não chega. */
    private boolean rest(ClipFrames f, Project.Clip c, Path original, long src, long now) {
        if (f.shown == null || f.shownBy != f.reader) { f.restKey = ""; return false; }
        int w = (int) Math.min(widest.getOrDefault("original|" + original, PreviewPlayer.MAX_SHARP),
                Math.max(MIN_WIDTH, Math.ceil(screenWidth(c, original) / 8) * 8));
        String color = colorsFor(c, original, w);
        // acelerado, os quadros lidos pulam pedaços do original: o parado vai no instante exato da agulha
        long at = c.speed() > 1 ? src : f.shown.srcMs();
        String key = original + "|" + at + "|" + w + "|" + color;
        if (!key.equals(f.restKey)) { f.restKey = key; f.restSinceNs = now; return true; }
        if (key.equals(f.sharpKey) || key.equals(f.failedKey)) return false;
        if (key.equals(f.askedKey) || now - f.restSinceNs < PreviewPlayer.REST_NANOS) return true;
        f.askedKey = key;
        SHARP.execute(() -> {
            if (!key.equals(f.restKey)) return;
            FrameReader.Still s = FrameReader.still(original, at, w, color, () -> !key.equals(f.restKey));
            javafx.application.Platform.runLater(() -> {
                if (!key.equals(f.restKey)) return;
                if (s == null || s.bgra().length != s.width() * s.height() * 4) { f.failedKey = key; return; }
                // original menor que o visor, com cor: pede de novo com o tamanho certo (o desfoque é medido nele)
                if (s.width() < w - 1 && widest.put("original|" + original, s.width()) == null && !color.isEmpty()) { f.askedKey = ""; return; }
                WritableImage img = new WritableImage(s.width(), s.height());
                img.getPixelWriter().setPixels(0, 0, s.width(), s.height(), PixelFormat.getByteBgraInstance(), s.bgra(), 0, s.width() * 4);
                f.sharp = img;
                f.sharpKey = key;
            });
        });
        return true;
    }

    // ---------- tamanho e cores ----------

    private double frameWidth() { return Math.max(2, frame != null ? frame.width() : host.getWidth()); }
    private double frameHeight() { return Math.max(2, frame != null ? frame.height() : host.getHeight()); }

    /** Largura do vídeo inteiro cabendo no quadro da prévia, antes do tamanho do trecho. */
    private double fitWidth(Path original) { return Math.min(frameWidth(), frameHeight() / ratios.getOrDefault(original, 9 / 16.0)); }

    /** Largura do vídeo do trecho na tela agora, em pontos do monitor. */
    private double screenWidth(Project.Clip c, Path original) {
        javafx.stage.Window win = host.getScene() == null ? null : host.getScene().getWindow();
        return fitWidth(original) * (c.transform == null ? 1 : Math.abs(c.transform.scale)) * mostZoom(c) * (win == null ? 1 : win.getOutputScaleX());
    }

    /** O maior zoom do trecho: os quadros já vêm com detalhe para ele. */
    static double mostZoom(Project.Clip c) { return c.hasZooms() ? c.zooms.stream().mapToDouble(z -> z.scale).max().orElse(1) : 1; }

    /** Largura dos quadros a ler: a do trecho na tela, de 160 em 160 (vídeo pequeno no canto custa pouco). */
    private int readWidth(Project.Clip c, Path original) {
        int max = PerfProfile.current() == PerfProfile.LEVE ? PreviewPlayer.MAX_WIDTH_LIGHT : MAX_WIDTH;
        return (int) Math.max(MIN_WIDTH, Math.min(max, Math.ceil(screenWidth(c, original) / 160) * 160));
    }

    /** Os filtros de cor de um leitor aberto com esta largura (vídeo menor que ela vem do tamanho dele). */
    private String filtersFor(Project.Clip c, Path original, int width) {
        return colorsFor(c, original, Math.min(width, widest.getOrDefault("lido|" + original, width)));
    }

    /** Cores do trecho em filtros do ffmpeg. O desfoque é medido na altura do quadro do vídeo final, como no MP4. */
    private String colorsFor(Project.Clip c, Path original, int width) {
        Project.ColorAdjust color = project.shownColor(c);
        if (color == null) return "";
        return Exporter.previewColorFilters(color, (int) Math.round(frameHeight() * width / fitWidth(original) / 4) * 4);
    }

    // ---------- arquivos ----------

    private AnimatedImage animatedFor(Project.Clip c, Path f) {
        return animated.computeIfAbsent(c.id + "|" + f, k -> new AnimatedImage(f, () -> { if (!lastPlaying) update(lastMs, false); }));
    }

    private boolean isImage(Project.Clip c) {
        Project.Media m = project.media(c.mediaId);
        return m != null && MediaPaths.anyLength(m.path);
    }

    /** O arquivo que a prévia lê: a cópia leve, se já existe (senão o original, e a cópia é pedida). */
    private Path playable(Path original) {
        if (copies == null) return original;
        Path p = copies.playable(original);
        if (!copies.hasCopy(original)) copies.request(original);
        return p;
    }

    private Path original(Project.Clip c) {
        Project.Media m = project.media(c.mediaId);
        if (m == null || dir == null || MediaPaths.portabilityIssue(m.path) != null) return null;
        Path f = MediaPaths.resolve(dir, m.path);
        return com.emgn.newzeditor.io.FileExists.isFile(f) ? f : null;
    }

    private void closeAll() {
        waiter.stop();
        if (sleeper != null) sleeper.stop();
        frames.values().forEach(ClipFrames::close);
        frames.clear();
    }

    /** O projeto foi fechado (menu inicial): nada fica aberto. */
    void clear() {
        closeAll();
        layers.values().forEach(Layer::hide);
        project = null;
    }

    void dispose() { closeAll(); }

    // ---------- autoteste ----------

    /** A imagem que está na faixa, na prévia (null = nada). */
    Image layerImageForTest(String trackId) {
        Layer l = layers.get(trackId);
        return l == null || !l.box.isVisible() ? null : l.image.getImage();
    }

    boolean layerVisible(String trackId) {
        Layer l = layers.get(trackId);
        return l != null && l.box.isVisible();
    }

    /** Instante do arquivo mostrado no trecho (-1 = o trecho não está na tela). */
    long shownMsForTest(String clipId) {
        ClipFrames f = frames.get(clipId);
        return f == null || f.shown == null || nodeFor(clipId) == null ? -1 : f.shown.srcMs();
    }

    int openReadersForTest() { return openReaders(); }

    /** O trecho parado mostra o quadro do arquivo original? (largura dele, ou 0) */
    int sharpForTest(String clipId) {
        ClipFrames f = frames.get(clipId);
        return f != null && !lastPlaying && f.sharp != null && f.sharpKey.equals(f.restKey) ? (int) f.sharp.getWidth() : 0;
    }

    /** Quadro do GIF à mostra (-1 = nenhum). */
    int gifFrameForTest(String clipId) {
        for (Map.Entry<String, AnimatedImage> e : animated.entrySet()) if (e.getKey().startsWith(clipId + "|")) return e.getValue().shownForTest();
        return -1;
    }
}
