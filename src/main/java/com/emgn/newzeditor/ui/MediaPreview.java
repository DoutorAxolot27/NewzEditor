package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.Main;
import com.emgn.newzeditor.io.FileSound;
import com.emgn.newzeditor.io.FrameReader;
import com.emgn.newzeditor.io.MediaCache;
import com.emgn.newzeditor.io.MediaPaths;
import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Popup;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Ver ou ouvir um arquivo da biblioteca (Mídias e Pastas) antes de pôr na timeline: um cartão ao lado da lista toca o som
 * com a onda, o vídeo com som, o GIF andando, ou mostra a imagem. A régua pula para qualquer ponto e um botão já põe na
 * timeline. Um cartão só para a janela toda: abrir outro arquivo troca o que está nele.
 */
final class MediaPreview {
    private static final double W = 356, H = 200;
    private static MediaPreview current;
    /** Botões ▶/■ à mostra: trocam de desenho no lugar (refazer a lista no meio de um clique perderia o clique). */
    private static final java.util.Map<Button, Path> buttons = new java.util.WeakHashMap<>();
    /** Fechado agora mesmo por um clique fora: se o clique foi no ■ dele, é para fechar, não para abrir de novo. */
    private static Path closedByClick;
    private static long closedNs;

    private final EditorApp app;
    private final Path file;
    private final boolean still, gif, audio;
    private final Popup popup = new Popup();
    private final ImageView view = new ImageView();
    private final Canvas wave = new Canvas(W, H);
    private final Label waiting = new Label(t("Abrindo…"));
    private final Slider seek = new Slider(0, 1, 0);
    private final Label time = new Label("0:00");
    private final Button play = new Button(null, Icons.icon(Icons.PAUSE));
    private final AnimationTimer timer = new AnimationTimer() { @Override public void handle(long now) { tick(); } };

    private FileSound sound;
    private FrameReader reader;
    private FrameReader.Frame shown;
    private WritableImage image;
    private AnimatedImage animated;
    private long gifSinceNs, pausedAt, durationMs = -1;
    private boolean playing, moving, waveDrawn;

    /** Arquivo aberto no cartão agora (null = nenhum). */
    static Path playing() { return current == null ? null : current.file; }

    static MediaPreview currentForTest() { return current; }
    long positionForTest() { return position(); }
    boolean pictureForTest() { return view.getImage() != null; }
    boolean waveForTest() { return waveDrawn; }
    boolean playingForTest() { return playing; }
    Node cardForTest() { return popup.getContent().get(0); }

    private static void changed() { buttons.forEach(MediaPreview::look); }

    private static void look(Button b, Path f) {
        boolean on = f != null && f.equals(playing());
        b.setGraphic(Icons.icon(on ? Icons.STOP : Icons.PLAY));
        b.setTooltip(new Tooltip(on ? t("Parar") : EditorApp.isAudioOnly(f.toString()) ? t("Ouvir antes de pôr") : t("Ver antes de pôr")));
    }

    /** Tocar / pausar pelo teclado: com um arquivo aberto, a tecla vale para ele. */
    static boolean toggleOpen() {
        if (current == null) return false;
        current.togglePlay();
        return true;
    }

    static void stop() {
        MediaPreview p = current;
        if (p == null) return;
        current = null;
        p.dispose();
        changed();
    }

    /** Abre o cartão deste arquivo ao lado de {@code anchor} (ou fecha, se já era ele). */
    static void toggle(EditorApp app, Path f, Node anchor) {
        boolean same = f != null && (f.equals(playing()) || f.equals(closedByClick) && System.nanoTime() - closedNs < 700_000_000L);
        closedByClick = null;
        stop();
        if (same || f == null || !Files.isRegularFile(f)) return;
        if (app.player.isPlaying()) app.player.pause(); // um som de cada vez
        current = new MediaPreview(app, f);
        current.show(anchor);
        changed();
    }

    /** Botão ▶/■ de um arquivo da lista. */
    static Button button(EditorApp app, Path f) {
        Button b = new Button();
        look(b, f);
        buttons.put(b, f);
        b.getStyleClass().addAll("icone", "ouvir");
        b.setMinWidth(Region.USE_PREF_SIZE);
        b.setFocusTraversable(false);
        b.setOnAction(e -> { toggle(app, f, b); e.consume(); });
        return b;
    }

    private MediaPreview(EditorApp app, Path file) {
        this.app = app;
        this.file = file;
        String name = file.toString();
        gif = MediaPaths.isGif(name);
        still = MediaPaths.isImage(name) && !gif;
        audio = EditorApp.isAudioOnly(name);

        view.setPreserveRatio(true);
        view.setFitWidth(W);
        view.setFitHeight(H);
        waiting.getStyleClass().add("dica");
        waiting.setMouseTransparent(true);
        StackPane screen = new StackPane(audio ? wave : view, waiting);
        screen.getStyleClass().add("miniatura-midia");
        screen.setMinSize(W, H);
        screen.setMaxSize(W, H);
        if (audio) screen.setOnMousePressed(e -> { if (durationMs > 0) seekTo(Math.round(durationMs * Math.max(0, Math.min(1, e.getX() / W)))); });
        else screen.setOnMouseClicked(e -> { if (!still) togglePlay(); });

        Label title = new Label(file.getFileName().toString());
        title.getStyleClass().add("nome-midia");
        title.setTooltip(new Tooltip(name));
        title.setMaxWidth(W);

        play.getStyleClass().add("icone");
        play.setOnAction(e -> togglePlay());
        seek.setFocusTraversable(false);
        HBox.setHgrow(seek, Priority.ALWAYS);
        time.getStyleClass().add("dica");
        time.setMinWidth(Region.USE_PREF_SIZE);
        seek.valueProperty().addListener((o, a, b) -> { if (!moving && !seek.isValueChanging() && durationMs > 0) seekTo(Math.round(b.doubleValue() * durationMs)); });
        seek.valueChangingProperty().addListener((o, a, on) -> { if (!on && !moving && durationMs > 0) seekTo(Math.round(seek.getValue() * durationMs)); });
        HBox bar = new HBox(8, play, seek, time);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setVisible(!still && !gif);
        bar.setManaged(!still && !gif);

        Button put = new Button(t("Pôr na timeline"), Icons.icon(Icons.ADD));
        put.setId("previa-por");
        put.getStyleClass().add("primario");
        put.setTooltip(new Tooltip(t("Entra onde está a agulha")));
        put.setOnAction(e -> { stop(); app.useFromFolder(file, null); });
        Button close = new Button(t("Fechar"));
        close.getStyleClass().add("secundario");
        close.setOnAction(e -> stop());
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        HBox buttons = new HBox(8, space, close, put);

        VBox card = new VBox(10, screen, title, bar, buttons);
        card.setPadding(new Insets(12));
        card.getStyleClass().add("cartao-previa");
        card.getStylesheets().setAll(app.stage.getScene().getStylesheets());
        app.theme.apply(card);
        popup.getContent().add(card);
        popup.setAutoHide(true); // clicar fora fecha
        popup.setConsumeAutoHidingEvents(false); // e o clique ainda vale (o ▶ de outro arquivo, por exemplo)
        popup.setHideOnEscape(true);
        popup.setOnAutoHide(e -> { closedByClick = file; closedNs = System.nanoTime(); });
        popup.setOnHidden(e -> { if (current == this) stop(); });
    }

    private void show(Node anchor) {
        Bounds at = anchor.localToScreen(anchor.getLayoutBounds()), list = app.libraryBounds();
        double x = (list != null ? list.getMaxX() : at.getMaxX()) + 10, y = at.getMinY() - 60;
        popup.show(app.stage, x, y);
        if (System.getenv("NEWZ_AUTOTESTE_QUIETO") == null) {
            Rectangle2D a = Fit.area(at.getMinX(), at.getMinY());
            popup.setX(Math.max(a.getMinX(), Math.min(x, a.getMaxX() - popup.getWidth())));
            popup.setY(Math.max(a.getMinY(), Math.min(y, a.getMaxY() - popup.getHeight())));
        }
        if (still || gif) {
            if (still && MediaPaths.fxShows(file.toString())) {
                Image img = new Image(file.toUri().toString(), W * 2, H * 2, true, true, true);
                img.progressProperty().addListener((o, a, b) -> { if (b.doubleValue() >= 1) waiting.setVisible(false); });
                img.errorProperty().addListener((o, a, bad) -> { if (bad) readWithFfmpeg(); });
                view.setImage(img);
            } else readWithFfmpeg();
            return;
        }
        // a duração vem do cache quando já foi lida; senão, o ffprobe roda fora da janela
        Thread probe = new Thread(() -> {
            long d = app.probe.durationMs(file).orElse(-1);
            Platform.runLater(() -> durationMs = d);
        }, "newz-previa-duracao");
        probe.setDaemon(true);
        probe.start();
        start(0);
    }

    /** GIF (anda e repete) e imagem que o JavaFX não abre. */
    private void readWithFfmpeg() {
        animated = new AnimatedImage(file, () -> {
            waiting.setText(animated.failed() ? t("Não consegui abrir este arquivo") : "");
            gifSinceNs = System.nanoTime();
            if (!animated.failed() && current == this) timer.start();
        });
        playing = true;
    }

    private void start(long ms) {
        release();
        playing = true;
        play.setGraphic(Icons.icon(Icons.PAUSE));
        sound = new FileSound(file, ms);
        if (!audio) reader = new FrameReader(app.lightCopy(file), ms, 1, false, 640);
        timer.start();
    }

    private void release() {
        timer.stop();
        if (sound != null) sound.close();
        if (reader != null) reader.close();
        sound = null;
        reader = null;
        shown = null;
    }

    private long position() {
        long p = playing && sound != null ? sound.positionMs() : pausedAt;
        return durationMs > 0 ? Math.min(p, durationMs) : p;
    }

    void togglePlay() {
        if (still || gif) return;
        if (playing) {
            pausedAt = position();
            release();
            playing = false;
            play.setGraphic(Icons.icon(Icons.PLAY));
        } else start(durationMs > 0 && pausedAt >= durationMs - 50 ? 0 : pausedAt);
    }

    void seekTo(long ms) {
        pausedAt = Math.max(0, ms);
        start(pausedAt);
    }

    private void tick() {
        if (animated != null) {
            Image img = animated.at(still ? 0 : (System.nanoTime() - gifSinceNs) / 1_000_000);
            if (img != null) { view.setImage(img); waiting.setVisible(false); }
            return;
        }
        long ms = position();
        if (reader != null) {
            FrameReader.Frame q = reader.frameAt(ms);
            if (q != null && q != shown && q.bgra().length == reader.width() * reader.height() * 4) {
                int w = reader.width(), h = reader.height();
                if (image == null || (int) image.getWidth() != w || (int) image.getHeight() != h) image = new WritableImage(w, h);
                image.getPixelWriter().setPixels(0, 0, w, h, PixelFormat.getByteBgraInstance(), q.bgra(), 0, w * 4);
                view.setImage(image);
                shown = q;
                waiting.setVisible(false);
            } else if (view.getImage() == null && reader.finished()) waiting.setText(t("Não consegui abrir este arquivo"));
        }
        if (audio) drawWave(ms);
        boolean over = sound.ended() || (sound.noSoundTrack() && (durationMs > 0 ? ms >= durationMs : reader == null || reader.finished()));
        moving = true; // quem mexe na régua agora é o relógio
        if (durationMs > 0 && !seek.isValueChanging()) seek.setValue(ms / (double) durationMs);
        moving = false;
        time.setText(shortTime(ms) + (durationMs > 0 ? " / " + shortTime(durationMs) : ""));
        if (over && playing) {
            pausedAt = durationMs > 0 ? durationMs : 0;
            release();
            playing = false;
            play.setGraphic(Icons.icon(Icons.REPLAY));
        }
    }

    private static String shortTime(long ms) { return Main.fmt(ms).replaceFirst("[.][0-9]+$", ""); }

    /** A onda do arquivo inteiro, com o que já tocou na cor de destaque. */
    private void drawWave(long ms) {
        Path dir = app.file == null ? null : app.file.getParent().resolve(".newz-cache");
        byte[] w = dir == null ? null : app.mediaCache.wave(dir, file);
        if (w == null) return;
        waiting.setVisible(false);
        waveDrawn = true;
        GraphicsContext g = wave.getGraphicsContext2D();
        g.clearRect(0, 0, W, H);
        int top = 0;
        for (byte b : w) top = Math.max(top, b & 0xff);
        long total = durationMs > 0 ? durationMs : (long) w.length * MediaCache.WAVE_STEP_MS;
        double at = total <= 0 ? 0 : W * ms / total;
        for (double x = 4; x < W - 4; x += 3) {
            int b0 = (int) (x / W * w.length), b1 = Math.max(b0 + 1, (int) ((x + 3) / W * w.length)), peak = 0;
            for (int b = b0; b < b1 && b < w.length; b++) peak = Math.max(peak, w[b] & 0xff);
            double h = Math.max(2, TimelineView.waveLevel(peak, top) * (H - 40));
            g.setFill(x <= at ? app.theme.accentColor() : Color.color(1, 1, 1, 0.45));
            g.fillRect(x, (H - h) / 2, 2, h);
        }
    }

    private void dispose() {
        release();
        playing = false;
        popup.hide();
    }
}
