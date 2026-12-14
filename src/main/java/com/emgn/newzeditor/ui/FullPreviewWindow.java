package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.Main;
import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.io.FullPreview;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.Project;
import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * "Prévia": o vídeo inteiro como sai no MP4, num player (tocar e pausar, barra com arrasto, tela cheia, setas de 5 s).
 * Os pedaços são feitos em segundo plano ({@link FullPreview}) a partir de onde a agulha está; a barra mostra em
 * cinza o que já está pronto (como o YouTube) e, se o vídeo chega num pedaço que ainda não ficou pronto, espera.
 * Se o projeto muda com a janela aberta, só os pedaços que mudaram são refeitos.
 */
final class FullPreviewWindow {
    private final EditorApp app;
    private final Path dir;
    private final MediaView view = new MediaView();
    private final Label waiting = new Label();
    private final Label time = new Label();
    private final Label status = new Label();
    private final Button play = new Button();
    private final Canvas bar = new Canvas(400, 22);
    private final boolean level = EditorApp.PREFS.getBoolean(ExportDialog.PREF_LEVEL, true);

    /** O plano atual (trocado inteiro quando o projeto muda). */
    private volatile List<FullPreview.Chunk> chunks = List.of();
    private volatile String planJson = "";
    /** Pedaço que a agulha precisa (o trabalho começa por ele). */
    private volatile int wanted;
    private volatile boolean closed;
    /** Exportações rodando agora (uma por ajudante), para cancelar ao fechar. */
    private final Set<Exporter> running = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Pedaços sendo feitos agora (cada ajudante pega um diferente). */
    private final Set<String> busy = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Erros do player por pedaço: tenta de novo e, na 2ª vez, refaz o pedaço. */
    private final java.util.Map<String, Integer> playErrors = new java.util.HashMap<>();
    /** Ganho em uso (décimos de dB): só muda com 2 dB de diferença ou com tudo medido, para não refazer o som a cada pedaço novo. */
    private volatile int gainUsed = Integer.MIN_VALUE;
    private final Object lock = new Object();
    private final Set<String> failed = java.util.Collections.synchronizedSet(new HashSet<>());
    private volatile String lastError;

    private long posMs;
    private boolean playing;
    private boolean draggingBar;
    private int curIdx = -1;
    private MediaPlayer cur;
    /** O próximo pedaço já aberto (troca sem pausa no fim do atual). */
    private MediaPlayer next;
    private int nextIdx = -1;
    private volatile Path curFile;
    /** Relógio de parede do pedaço tocando (0 = parado): o player do JavaFX às vezes pula sozinho para o fim do arquivo. */
    private long wallStartNs, wallOffsetMs, lastFixNs;
    /** Quando o player atual foi aberto (o JavaFX às vezes nunca fica pronto: recria). */
    private long loadNs;
    /** Reaberturas seguidas sem o player começar (cada uma espera o dobro: com o computador ocupado ele demora a abrir). */
    private int stuckTries;
    int fixesForTest;
    /** Vezes que a imagem ficou parada (ou preta) com o som e o relógio andando e o player foi trocado. */
    int frozenForTest;
    /** Para provar o defeito no autoteste: $env:NEWZ_SEM_VIGIA_IMAGEM="1" desliga o vigia da imagem. */
    private static final boolean NO_FRAME_WATCH = System.getenv("NEWZ_SEM_VIGIA_IMAGEM") != null;

    /** Vigia da imagem (o mesmo defeito do player da prévia normal): o JavaFX às vezes para de mandar quadros depois de pular ou trocar de pedaço. */
    private long frameHash, frameSinceNs, frameSincePos, lastFrameProbe;
    /** Trocas por imagem parada em cada pedaço (no máximo 2: uma cena parada de verdade não fica trocando sempre). */
    private final java.util.Map<String, Integer> frozenFixes = new java.util.HashMap<>();
    private final javafx.scene.SnapshotParameters frameParams = new javafx.scene.SnapshotParameters();

    /** Conta rápida da imagem que está na tela (o vídeo em 24 px de largura). */
    long viewHash() {
        double k = 24 / Math.max(24, view.getBoundsInLocal().getWidth());
        frameParams.setTransform(javafx.scene.transform.Transform.scale(k, k));
        javafx.scene.image.WritableImage img = view.snapshot(frameParams, null);
        javafx.scene.image.PixelReader pr = img.getPixelReader();
        long h = 1125899906842597L;
        if (pr != null) for (int y = 0; y < (int) img.getHeight(); y++) for (int x = 0; x < (int) img.getWidth(); x++) h = 31 * h + pr.getArgb(x, y);
        return h;
    }

    /** Olha a imagem 3 vezes por segundo (bem pequena). Igual por mais de 1,2 s com o vídeo andando mais de 1 s: abre um player novo no ponto. */
    private void watchFrames(long now) {
        if (NO_FRAME_WATCH) return;
        if (now - seekNs < 1_500_000_000L) { frameSinceNs = 0; return; } // logo depois de um pulo a imagem ainda está chegando
        List<FullPreview.Chunk> l = chunks;
        if (!playing || cur == null || cur.getStatus() != MediaPlayer.Status.PLAYING || curIdx < 0 || curIdx >= l.size()) { frameSinceNs = 0; return; }
        if (now - lastFrameProbe < 300_000_000L) return;
        lastFrameProbe = now;
        if (view.getScene() == null || view.getBoundsInLocal().getWidth() < 2) return;
        long h = viewHash();
        if (h != frameHash || frameSinceNs == 0) { frameHash = h; frameSinceNs = now; frameSincePos = posMs; return; }
        if (now - frameSinceNs < 1_200_000_000L || posMs - frameSincePos < 1000) return;
        String key = l.get(curIdx).key();
        if (frozenFixes.merge(key, 1, Integer::sum) > 2) return;
        frozenForTest++;
        frameSinceNs = 0;
        long at = Math.min(posMs, l.get(curIdx).endMs() - 300);
        if (next != null) { next.dispose(); next = null; nextIdx = -1; nextFile = null; }
        curIdx = -1;
        disposeCurrent();
        load(at);
    }

    /** Quando foi o último pulo (o player leva um instante para dizer o tempo novo). */
    private long seekNs;

    private void markClock(long offsetInChunk) { wallStartNs = System.nanoTime(); wallOffsetMs = offsetInChunk; }

    /** Onde o pedaço devia estar pelo relógio (ms do começo dele), ou -1 se parado. */
    private long expectedInChunk() { return wallStartNs == 0 ? -1 : wallOffsetMs + (System.nanoTime() - wallStartNs) / 1_000_000; }

    private FullPreviewWindow(EditorApp app) {
        this.app = app;
        this.dir = app.file.getParent();
    }

    /** Abre a prévia do projeto aberto no lugar do vídeo do editor, a partir da agulha (se já está aberta, nada muda). */
    static void open(EditorApp app) { open(app, app.player.positionMs()); }

    static void open(EditorApp app, long startMs) {
        if (app.project == null || app.file == null) return;
        if (app.fullPreview != null && app.fullPreview.isOpen()) return;
        if (app.project.clips.isEmpty()) {
            app.setStatus(t("O projeto está vazio: adicione uma mídia antes."));
            return;
        }
        FullPreviewWindow w = new FullPreviewWindow(app);
        app.fullPreview = w;
        w.show(startMs);
    }

    /** A prévia toda (vídeo, barra e botões): fica por cima do vídeo do editor, ou numa janela própria em tela cheia. */
    final BorderPane root = new BorderPane();
    /** Janela só da tela cheia (null fora dela). */
    private Stage fullStage;
    private boolean opened;

    boolean isOpen() { return opened && !closed; }

    private void show(long startMs) {
        app.player.pause();
        FullPreview.cleanOld(dir);
        replan(ProjectFile.toJson(app.project));
        // com a agulha no fim (ou quase), começa do começo, como um player
        posMs = startMs >= totalMs() - 1000 ? 0 : Math.max(0, startMs);
        wanted = chunkAt(posMs);

        view.setPreserveRatio(true);
        StackPane screen = new StackPane(view, waiting);
        screen.setStyle("-fx-background-color: black;");
        screen.setMinSize(160, 90);
        view.fitWidthProperty().bind(screen.widthProperty());
        view.fitHeightProperty().bind(screen.heightProperty());
        waiting.setStyle("-fx-text-fill: white; -fx-font-size: 15px; -fx-background-color: rgba(0,0,0,0.55); -fx-padding: 8 14; -fx-background-radius: 8;");
        waiting.setMouseTransparent(true);
        screen.setOnMouseClicked(e -> { if (e.getClickCount() == 2) toggleFullScreen(); else toggle(); });

        play.setGraphic(Icons.icon(Icons.PLAY));
        play.getStyleClass().add("secundario");
        play.setFocusTraversable(false);
        play.setTooltip(new javafx.scene.control.Tooltip(t("Tocar / pausar (Espaço)")));
        play.setOnAction(e -> toggle());
        Button back = small(Icons.REPLAY, t("Voltar 5 s (←)"), () -> seek(posMs - 5000));
        Button fwd = small(Icons.NEXT_CUT, t("Avançar 5 s (→)"), () -> seek(posMs + 5000));
        Button full = small(Icons.FULLSCREEN, t("Tela cheia (F)"), this::toggleFullScreen);
        Button done = new Button(t("Voltar a editar"), Icons.icon(Icons.CUT));
        done.getStyleClass().add("secundario");
        done.setFocusTraversable(false);
        done.setTooltip(new javafx.scene.control.Tooltip(t("Fecha a prévia e deixa a agulha onde você parou (Esc)")));
        done.setOnAction(e -> close());
        time.setStyle("-fx-font-family: 'Consolas', monospace;");
        time.setMinWidth(Region.USE_PREF_SIZE);
        status.getStyleClass().add("dica");
        Label title = new Label(t("Prévia do vídeo inteiro"));
        title.getStyleClass().add("dica");
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox controls = new HBox(8, play, back, fwd, time, gap, status, title, full, done);
        controls.setAlignment(Pos.CENTER_LEFT);

        Pane barBox = new Pane(bar);
        barBox.setMinHeight(22);
        barBox.setPrefHeight(22);
        bar.widthProperty().bind(barBox.widthProperty());
        bar.setCursor(javafx.scene.Cursor.HAND);
        bar.addEventHandler(MouseEvent.MOUSE_PRESSED, e -> { draggingBar = true; posMs = barTime(e.getX()); draw(); });
        bar.addEventHandler(MouseEvent.MOUSE_DRAGGED, e -> { posMs = barTime(e.getX()); draw(); });
        bar.addEventHandler(MouseEvent.MOUSE_RELEASED, e -> { draggingBar = false; seek(barTime(e.getX())); });

        VBox bottom = new VBox(6, barBox, controls);
        bottom.setPadding(new Insets(8, 12, 10, 12));
        root.setCenter(screen);
        root.setBottom(bottom);
        root.getStyleClass().add("janela-previa");
        root.setStyle("-fx-background-color: #101014; -fx-background-radius: 6;"); // cobre o vídeo do editor por inteiro
        root.setPickOnBounds(true);
        app.handles.pane.setVisible(false); // as alças de posição são do editor
        app.theme.apply(root);
        // no lugar do vídeo do editor (sem janela nova): a timeline continua embaixo e a agulha acompanha
        app.previewArea.getChildren().add(root);
        opened = true;

        clock.start();
        // um ajudante (PC fraco ou normal) ou dois (PC forte) fazendo pedaços ao mesmo tempo
        for (int n = 0; n < com.emgn.newzeditor.io.PerfProfile.current().previewWorkers(); n++) {
            int helper = n;
            Thread worker = new Thread(() -> work(helper), "newz-previa-inteira-" + n);
            worker.setDaemon(true);
            worker.setPriority(Thread.NORM_PRIORITY - 1);
            worker.start();
        }
        Thread watch = new Thread(this::watchProject, "newz-previa-projeto");
        watch.setDaemon(true);
        watch.start();
        playing = true;
        load(posMs);
    }

    /** Teclas da prévia (o editor pergunta aqui antes dos atalhos dele). true = era da prévia. */
    boolean handleKey(javafx.scene.input.KeyEvent e) {
        if (!isOpen()) return false;
        KeyCode k = e.getCode();
        if (e.isControlDown() || e.isAltDown() || e.isMetaDown()) return false;
        if (k == KeyCode.SPACE || k == KeyCode.K) toggle();
        else if (k == KeyCode.LEFT || k == KeyCode.J) seek(posMs - 5000);
        else if (k == KeyCode.RIGHT || k == KeyCode.L) seek(posMs + 5000);
        else if (k == KeyCode.HOME) seek(0);
        else if (k == KeyCode.F) toggleFullScreen();
        else if (k == KeyCode.ESCAPE) { if (fullStage != null) toggleFullScreen(); else close(); }
        else return false;
        e.consume();
        return true;
    }

    private Button small(String icon, String tip, Runnable r) {
        Button b = new Button(null, Icons.icon(icon));
        b.getStyleClass().add("secundario");
        b.setFocusTraversable(false);
        b.setTooltip(new javafx.scene.control.Tooltip(tip));
        b.setOnAction(e -> r.run());
        return b;
    }

    /** Tela cheia: a prévia vai para uma janela sem bordas que cobre a tela; ao sair, volta para dentro do editor. */
    private void toggleFullScreen() {
        if (fullStage == null) {
            app.previewArea.getChildren().remove(root);
            fullStage = new Stage();
            fullStage.initOwner(app.stage);
            fullStage.setTitle(t("Prévia do vídeo inteiro"));
            Scene sc = new Scene(new StackPane(root), 960, 620);
            sc.getStylesheets().add(EditorApp.class.getResource("/newzeditor.css").toExternalForm());
            sc.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, this::handleKey);
            fullStage.setScene(sc);
            fullStage.setFullScreenExitHint(t("Esc ou F para sair da tela cheia"));
            fullStage.setFullScreenExitKeyCombination(javafx.scene.input.KeyCombination.NO_MATCH);
            fullStage.setFullScreen(true);
            fullStage.setOnCloseRequest(e -> { e.consume(); toggleFullScreen(); });
            fullStage.show();
        } else {
            Stage s = fullStage;
            fullStage = null;
            ((StackPane) root.getParent()).getChildren().remove(root);
            s.close();
            if (!closed) app.previewArea.getChildren().add(root);
        }
    }

    String stateForTest() { return "player " + (cur == null ? "nenhum" : cur.getStatus()) + ", pedaço " + curIdx + "/" + wanted + ", aviso \"" + (waiting.isVisible() ? waiting.getText() : "") + "\", reaberto " + fixesForTest + "x, erro " + lastError; }

    boolean fullScreenForTest() { return fullStage != null; }
    void toggleFullForTest() { toggleFullScreen(); }

    private long totalMs() {
        List<FullPreview.Chunk> c = chunks;
        return c.isEmpty() ? 0 : c.get(c.size() - 1).endMs();
    }

    private int chunkAt(long ms) {
        List<FullPreview.Chunk> c = chunks;
        for (int i = 0; i < c.size(); i++) if (ms < c.get(i).endMs()) return i;
        return Math.max(0, c.size() - 1);
    }

    private long barTime(double x) {
        double w = Math.max(1, bar.getWidth());
        return Math.max(0, Math.min(totalMs() - 1, Math.round(x / w * totalMs())));
    }

    // ---------------- tocar

    private void toggle() {
        if (!playing && posMs >= totalMs() - 200) { playing = true; seek(0); updateButton(); return; } // no fim: toca de novo do começo
        playing = !playing;
        if (cur != null && curIdx >= 0 && curIdx < chunks.size()) {
            if (playing) { cur.play(); markClock(posMs - chunks.get(curIdx).startMs()); loadNs = System.nanoTime(); } else { cur.pause(); wallStartNs = 0; }
        }
        else if (playing) load(posMs);
        updateButton();
    }

    /** Chegou ao fim do vídeo: para, com a agulha no fim e o botão de tocar (tocar de novo volta do começo). */
    private void atEnd() {
        playing = false;
        wallStartNs = 0;
        // parar (e não só pausar): o player volta ao começo por dentro e tocar de novo não precisa abrir outro
        if (cur != null) cur.stop();
        posMs = totalMs();
        updateButton();
        draw();
    }

    private void updateButton() { play.setGraphic(Icons.icon(playing ? Icons.PAUSE : Icons.PLAY)); }

    private void seek(long ms) {
        seekNs = System.nanoTime();
        frozenFixes.clear(); // pulou: o vigia pode agir de novo
        frameSinceNs = 0; // e recomeça a olhar a imagem daqui (o relógio pulou, a imagem ainda não)
        ms = Math.max(0, Math.min(totalMs() - 1, ms));
        if (ms >= totalMs() - 150) { atEnd(); return; }
        posMs = ms;
        int i = chunkAt(ms);
        // depois do fim do arquivo o player do JavaFX nem sempre volta: aí abre um novo
        boolean ended = cur != null && cur.getCurrentTime().toMillis() >= cur.getTotalDuration().toMillis() - 100;
        if (i == curIdx && cur != null && !ended) {
            cur.seek(Duration.millis(ms - chunks.get(i).startMs()));
            if (playing) cur.play();
            if (playing) { markClock(ms - chunks.get(i).startMs()); loadNs = System.nanoTime(); } else wallStartNs = 0;
        } else load(ms);
        draw();
    }

    /** Abre o pedaço do instante ms (ou espera ele ficar pronto). */
    private void load(long ms) {
        List<FullPreview.Chunk> list = chunks;
        if (list.isEmpty()) return;
        int i = chunkAt(ms);
        wanted = i;
        synchronized (lock) { lock.notifyAll(); }
        FullPreview.Chunk c = list.get(i);
        Path f = playable(c);
        if (f == null) {
            dispose();
            curIdx = i;
            waiting.setText(failed.contains(c.key()) ? t("Não deu para fazer este pedaço da prévia.") : t("Preparando a prévia…"));
            waiting.setVisible(true);
            updateButton();
            return;
        }
        MediaPlayer p;
        if (i == nextIdx && next != null && f.equals(nextFile)) { p = next; next = null; nextIdx = -1; disposeCurrent(); }
        else {
            // fecha o antigo antes: dois players no mesmo arquivo às vezes deixam o novo sem abrir
            disposeCurrent();
            p = new MediaPlayer(new Media(f.toUri().toString()));
        }
        cur = p;
        loadNs = System.nanoTime();
        frameSinceNs = 0;
        curIdx = i;
        curFile = f;
        FullPreview.touch(f);
        view.setMediaPlayer(p);
        waiting.setVisible(false);
        long offset = ms - c.startMs();
        wallStartNs = 0;
        p.setOnReady(() -> {
            if (offset > 30) p.seek(Duration.millis(offset));
            if (playing && p == cur) { p.play(); markClock(offset); }
        });
        if (p.getStatus() == MediaPlayer.Status.READY || p.getStatus() == MediaPlayer.Status.PAUSED) {
            p.seek(Duration.millis(offset));
            if (playing) { p.play(); markClock(offset); }
        }
        p.setOnEndOfMedia(() -> {
            if (p != cur) return;
            List<FullPreview.Chunk> l = chunks;
            long exp = expectedInChunk();
            if (exp >= 0 && curIdx < l.size() && l.get(curIdx).durationMs() - exp > 1000) { fix(exp); return; } // fim falso: defeito do player
            wallStartNs = 0;
            if (curIdx + 1 >= l.size()) { atEnd(); return; }
            load(l.get(curIdx + 1).startMs());
        });
        p.setOnError(() -> playError(p, c, f, ms));
        updateButton();
    }

    private volatile Path nextFile;

    /**
     * O player não abriu o pedaço (ex.: ERROR_MEDIA_INVALID). 1ª vez: abre de novo (às vezes é só o arquivo novo demais);
     * 2ª: joga o arquivo fora e faz o pedaço de novo; só na 4ª mostra o erro.
     */
    private void playError(MediaPlayer p, FullPreview.Chunk c, Path f, long ms) {
        if (p != cur && p != next) { p.dispose(); return; }
        if (p == next) { next.dispose(); next = null; nextIdx = -1; nextFile = null; return; } // abre de novo na hora de usar
        int n = playErrors.merge(c.key(), 1, Integer::sum);
        lastError = String.valueOf(p.getError());
        disposeCurrent();
        curIdx = -1;
        if (n >= 4) {
            failed.add(c.key());
            waiting.setText(t("Erro ao tocar a prévia: {0}", lastError));
            waiting.setVisible(true);
            draw();
            return;
        }
        if (n >= 2) {
            curFile = null;
            Thread th = new Thread(() -> { FullPreview.discard(dir, c); synchronized (lock) { lock.notifyAll(); } }, "newz-previa-refaz");
            th.setDaemon(true);
            th.start();
        }
        long at = Math.max(c.startMs(), Math.min(ms, c.endMs() - 300));
        posMs = at;
        javafx.animation.PauseTransition wait = new javafx.animation.PauseTransition(Duration.millis(400));
        wait.setOnFinished(e -> { if (!closed && cur == null) load(at); });
        wait.play();
    }

    private void fix(long expectedInChunk) {
        long now = System.nanoTime();
        if (now - lastFixNs < 300_000_000L) return;
        lastFixNs = now;
        fixesForTest++;
        if (next != null) next.dispose(); // não reaproveita: abre um player novo
        next = null;
        nextIdx = -1;
        int i = curIdx;
        curIdx = -1;
        load(chunks.get(i).startMs() + expectedInChunk);
    }

    /** O arquivo do pedaço que dá para tocar já (nivelado, se o nivelamento está ligado), ou null. */
    private Path playable(FullPreview.Chunk c) {
        if (!FullPreview.ready(dir, c)) return null;
        if (!level) return FullPreview.rawFile(dir, c);
        Path exact = FullPreview.leveledFile(dir, c, gain());
        if (Files.isRegularFile(exact)) return exact;
        // com um ganho um pouco antigo serve (o novo vem logo)
        try (Stream<Path> s = Files.list(FullPreview.folder(dir))) {
            return s.filter(f -> { String n = f.getFileName().toString(); return n.startsWith(c.key() + ".g") && n.endsWith(".mp4") && !n.contains(".fazendo."); })
                    .findFirst().orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    private void disposeCurrent() {
        if (cur != null) { MediaPlayer p = cur; cur = null; view.setMediaPlayer(null); p.dispose(); }
    }

    private void dispose() {
        disposeCurrent();
        if (next != null) { next.dispose(); next = null; nextIdx = -1; }
    }

    /** A cada quadro: posição, barra, abrir o próximo pedaço antes do fim. */
    private final AnimationTimer clock = new AnimationTimer() {
        private long lastDraw, lastCheck;
        @Override public void handle(long now) {
            List<FullPreview.Chunk> l = chunks;
            if (cur != null && playing && cur.getStatus() != MediaPlayer.Status.PLAYING && System.nanoTime() - loadNs > (1_000_000_000L << Math.min(3, stuckTries)) && curIdx >= 0 && curIdx < l.size()) {
                long at = Math.max(posMs, l.get(curIdx).startMs());
                if (curIdx == l.size() - 1 && at >= totalMs() - 300) { atEnd(); return; } // já acabou: não reabre no fim
                at = Math.min(at, l.get(curIdx).endMs() - 300);
                fixesForTest++;
                stuckTries++;
                curIdx = -1;
                disposeCurrent();
                load(at);
                return;
            }
            if (cur != null && cur.getStatus() == MediaPlayer.Status.PLAYING) stuckTries = 0;
            // o player pulou mais de 1 s à frente do relógio: reabre no ponto certo
            long exp = expectedInChunk();
            if (exp >= 0 && cur != null && playing && cur.getStatus() == MediaPlayer.Status.PLAYING
                    && cur.getCurrentTime().toMillis() - exp > 1000 && curIdx < l.size() && exp < l.get(curIdx).durationMs() - 200) { fix(exp); return; }
            if (playing && !draggingBar && cur != null && curIdx >= 0 && curIdx < l.size() && cur.getStatus() != MediaPlayer.Status.UNKNOWN) {
                long p = l.get(curIdx).startMs() + (long) cur.getCurrentTime().toMillis();
                // logo depois de um pulo o player ainda diz o tempo de antes: não deixa a agulha voltar
                if (System.nanoTime() - seekNs > 1_000_000_000L || Math.abs(p - posMs) < 700) posMs = p;
            }
            watchFrames(now);
            if (now - lastDraw > 100_000_000L) { lastDraw = now; draw(); app.timelineView.setPosition(posMs); } // a agulha da timeline acompanha
            if (now - lastCheck < 250_000_000L) return; // olhar os arquivos 4 vezes por segundo basta
            lastCheck = now;
            // esperando um pedaço: começa a tocar assim que fica pronto
            if (cur == null && playing && curIdx >= 0 && curIdx < l.size() && playable(l.get(curIdx)) != null) load(Math.max(posMs, l.get(curIdx).startMs()));
            // abre o próximo uns 3 s antes do fim
            if (cur != null && playing && curIdx + 1 < l.size() && nextIdx != curIdx + 1
                    && l.get(curIdx).endMs() - posMs < 3000) {
                Path f = playable(l.get(curIdx + 1));
                if (f != null) {
                    if (next != null) next.dispose();
                    next = new MediaPlayer(new Media(f.toUri().toString()));
                    nextFile = f;
                    nextIdx = curIdx + 1;
                }
            }
        }
    };

    private void draw() {
        GraphicsContext g = bar.getGraphicsContext2D();
        double w = bar.getWidth(), h = bar.getHeight(), y = h / 2 - 3;
        g.clearRect(0, 0, w, h);
        long total = Math.max(1, totalMs());
        g.setFill(Color.web("#3a3a44"));
        g.fillRoundRect(0, y, w, 6, 6, 6);
        int done = 0;
        List<FullPreview.Chunk> l = chunks;
        g.setFill(Color.web("#8a8a96"));
        for (FullPreview.Chunk c : l) {
            if (!FullPreview.ready(dir, c)) continue;
            done++;
            g.fillRect(w * c.startMs() / total, y, Math.max(1, w * c.durationMs() / total), 6);
        }
        g.setFill(Color.web("#e5534b"));
        for (FullPreview.Chunk c : l) if (failed.contains(c.key())) g.fillRect(w * c.startMs() / total, y, Math.max(1, w * c.durationMs() / total), 6);
        Color accent = Color.web("#8b7cf6");
        g.setFill(accent);
        double x = w * posMs / total;
        g.fillRoundRect(0, y, x, 6, 6, 6);
        g.fillOval(x - 6, h / 2 - 6, 12, 12);
        time.setText(Main.fmt(posMs) + " / " + Main.fmt(totalMs()));
        // sem contagem de pedaços (a barra já mostra em cinza o que está pronto): só avisa se deu erro
        status.setText(lastError != null && !failed.isEmpty() ? t("Prévia pronta, com erro em {0} pedaço(s)", failed.size()) : "");
    }

    // ---------------- em segundo plano

    /** Faz os pedaços: primeiro o da agulha e os seguintes, depois os de antes; e nivela o som perto da agulha. */
    private void work(int helper) {
        TextFramesFx text = new TextFramesFx();
        while (!closed) {
            List<FullPreview.Chunk> l = chunks;
            // o 2º ajudante só entra com o pedaço da agulha pronto: antes, ele dividia o processador e a prévia demorava a começar
            int w = Math.max(0, Math.min(wanted, l.size() - 1));
            if (helper > 0 && !l.isEmpty() && !FullPreview.ready(dir, l.get(w))) {
                synchronized (lock) { try { lock.wait(300); } catch (InterruptedException e) { return; } }
                continue;
            }
            FullPreview.Chunk todo;
            synchronized (busy) { // dois ajudantes nunca pegam o mesmo pedaço
                todo = pick(l);
                if (todo != null) busy.add(todo.key());
            }
            if (todo != null) {
                Exporter[] mine = new Exporter[1];
                try {
                    if (!FullPreview.ready(dir, todo)) FullPreview.render(dir, todo, text, ex -> { mine[0] = ex; running.add(ex); });
                    else {
                        int g = gain();
                        FullPreview.leveled(dir, todo, g, true);
                        // os nivelados com ganho velho não servem mais (menos o que está aberto)
                        Set<Path> keep = new HashSet<>();
                        if (curFile != null) keep.add(curFile);
                        if (nextFile != null) keep.add(nextFile);
                        FullPreview.dropOtherGains(dir, todo, g, keep);
                    }
                    Platform.runLater(this::draw);
                } catch (IOException | RuntimeException e) {
                    if (closed) return;
                    failed.add(todo.key());
                    lastError = e.getMessage();
                    Platform.runLater(() -> { status.setText(t("Erro na prévia: {0}", lastError)); draw(); });
                } finally {
                    if (mine[0] != null) running.remove(mine[0]);
                    busy.remove(todo.key());
                }
                continue;
            }
            synchronized (lock) {
                try { lock.wait(700); } catch (InterruptedException e) { return; }
            }
        }
    }

    /** Ganho do som da prévia agora (ver gainUsed). */
    private int gain() {
        List<FullPreview.Chunk> l = chunks;
        int est = FullPreview.gainTenths(dir, l), g = gainUsed;
        if (g == Integer.MIN_VALUE || Math.abs(est - g) >= 20) gainUsed = g = est;
        else if (est != g && l.stream().allMatch(c -> FullPreview.ready(dir, c))) gainUsed = g = est; // tudo medido: o valor final
        return g;
    }

    /** O próximo trabalho: pedaço por fazer, ou pedaço perto da agulha sem o som nivelado com o ganho de agora. */
    private FullPreview.Chunk pick(List<FullPreview.Chunk> l) {
        if (l.isEmpty()) return null;
        int w = Math.max(0, Math.min(wanted, l.size() - 1));
        int gain = level ? gain() : 0;
        for (int k = 0; k < l.size(); k++) {
            FullPreview.Chunk c = l.get((w + k) % l.size());
            if (failed.contains(c.key()) || busy.contains(c.key())) continue;
            if (!FullPreview.ready(dir, c)) return c;
            if (level && k <= 2 && !Files.isRegularFile(FullPreview.leveledFile(dir, c, gain))) return c;
        }
        // tudo pronto: nivela o resto (rápido: só o som)
        for (int k = 0; level && k < l.size(); k++) {
            FullPreview.Chunk c = l.get((w + k) % l.size());
            if (!failed.contains(c.key()) && !busy.contains(c.key()) && !Files.isRegularFile(FullPreview.leveledFile(dir, c, gain))) return c;
        }
        return null;
    }

    /** O projeto mudou com a prévia aberta: refaz o plano (os pedaços iguais continuam valendo). */
    private void watchProject() {
        while (!closed) {
            try { Thread.sleep(1500); } catch (InterruptedException e) { return; }
            String[] json = new String[1];
            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            Platform.runLater(() -> { json[0] = app.project == null ? null : ProjectFile.toJson(app.project); done.countDown(); });
            try { done.await(); } catch (InterruptedException e) { return; }
            if (json[0] == null || json[0].equals(planJson)) continue;
            List<FullPreview.Chunk> old = chunks;
            replan(json[0]);
            Platform.runLater(() -> {
                if (curIdx >= 0 && curIdx < old.size()) {
                    String key = old.get(curIdx).key();
                    int i = chunkAt(posMs);
                    if (i >= chunks.size() || !chunks.get(i).key().equals(key)) load(posMs);
                    else curIdx = i;
                }
                draw();
            });
            synchronized (lock) { lock.notifyAll(); }
        }
    }

    private void replan(String json) {
        Project p = ProjectFile.parse(json, new ArrayList<>());
        chunks = FullPreview.plan(p, dir);
        planJson = json;
    }

    void close() {
        if (closed) return;
        if (fullStage != null) toggleFullScreen();
        closed = true;
        app.previewArea.getChildren().remove(root);
        // a agulha do editor fica onde a prévia parou
        app.handles.pane.setVisible(true);
        app.seekTo(Math.min(posMs, Math.max(0, totalMs() - 1)));
        clock.stop();
        for (Exporter ex : running) ex.cancel();
        dispose();
        synchronized (lock) { lock.notifyAll(); }
        if (app.fullPreview == this) app.fullPreview = null;
    }

    /** Só para o autoteste. */
    List<FullPreview.Chunk> chunksForTest() { return chunks; }
    long positionForTest() { return posMs; }
    boolean waitingForTest() { return waiting.isVisible(); }
    boolean playingForTest() { return playing && cur != null && cur.getStatus() == MediaPlayer.Status.PLAYING; }
    void seekForTest(long ms) { seek(ms); }
    void toggleForTest() { toggle(); }
}
