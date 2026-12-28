package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.Main;
import com.emgn.newzeditor.model.Timeline;
import javafx.animation.AnimationTimer;
import javafx.animation.PauseTransition;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.util.Duration;

import static com.emgn.newzeditor.Idioma.t;

/**
 * "Ver em tela cheia": o próprio visor do editor ocupando a tela (o mesmo player, som, textos e imagens por cima), com
 * os botões de tocar embaixo, que somem quando o mouse para. Abre na hora: não prepara nem grava nenhum vídeo.
 * Esc, F ou dois cliques voltam a editar, com a agulha onde parou.
 */
final class FullScreen {
    /** Mouse parado por este tempo, tocando: os botões e a seta somem. */
    private static final long HIDE_NANOS = 2_500_000_000L;

    private final EditorApp app;
    private final StackPane root = new StackPane();
    private final Button play = new Button();
    private final Label time = new Label();
    private final Canvas bar = new Canvas(400, 22);
    private VBox controls;
    private Stage stage;
    private javafx.geometry.Rectangle2D monitor;
    private boolean closed, draggingBar, started;
    private long lastMoveNs = System.nanoTime();

    private FullScreen(EditorApp app) { this.app = app; }

    /** Abre a partir da agulha e já toca (se já está aberta, nada muda). */
    static void open(EditorApp app) {
        if (app.project == null || app.fullScreen != null) return;
        if (app.project.clips.isEmpty()) {
            app.setStatus(t("O projeto está vazio: adicione uma mídia antes."));
            return;
        }
        app.fullScreen = new FullScreen(app);
        app.fullScreen.show();
    }

    boolean isOpen() { return !closed; }

    private long totalMs() { return app.project == null ? 0 : new Timeline(app.project).mainTotalMs(); }

    private void show() {
        app.player.pause();
        // com a agulha no fim (ou quase), começa do começo, como um player
        if (app.player.positionMs() >= totalMs() - 1000) app.player.seek(0);

        play.getStyleClass().add("secundario");
        play.setFocusTraversable(false);
        play.setTooltip(new Tooltip(t("Tocar / pausar (Espaço)")));
        play.setOnAction(e -> app.player.togglePlay());
        Button back = small(Icons.REPLAY, t("Voltar 5 s (←)"), () -> jump(-5000));
        Button fwd = small(Icons.NEXT_CUT, t("Avançar 5 s (→)"), () -> jump(5000));
        Button done = small(Icons.CUT, t("Sai da tela cheia e deixa a agulha onde você parou (Esc)"), this::close);
        done.setText(t("Voltar a editar"));
        time.setStyle("-fx-font-family: 'Consolas', monospace; -fx-text-fill: white;");
        time.setMinWidth(Region.USE_PREF_SIZE);
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox buttons = new HBox(8, play, back, fwd, time, gap, done);
        buttons.setAlignment(Pos.CENTER_LEFT);

        Pane barBox = new Pane(bar);
        barBox.setMinHeight(22);
        barBox.setPrefHeight(22);
        bar.widthProperty().bind(barBox.widthProperty());
        bar.setCursor(Cursor.HAND);
        bar.setOnMousePressed(e -> { draggingBar = true; app.player.scrub(barTime(e.getX())); });
        bar.setOnMouseDragged(e -> app.player.scrub(barTime(e.getX())));
        bar.setOnMouseReleased(e -> { draggingBar = false; app.player.seek(barTime(e.getX())); });

        controls = new VBox(6, barBox, buttons);
        controls.setPadding(new Insets(10, 16, 12, 16));
        controls.setMaxHeight(Region.USE_PREF_SIZE);
        controls.setStyle("-fx-background-color: rgba(12,12,16,0.78);");
        controls.setOnMouseClicked(MouseEvent::consume); // clicar nos botões não pausa o vídeo
        StackPane.setAlignment(controls, Pos.BOTTOM_CENTER);

        app.handles.pane.setVisible(false); // aqui é só para ver: sem alças de edição
        app.screenBox.getChildren().remove(app.screen);
        root.getChildren().setAll(app.screen, controls);
        app.theme.apply(root);
        root.setStyle(root.getStyle() + "; -fx-background-color: black;");
        root.addEventFilter(MouseEvent.ANY, e -> { if (e.getEventType() == MouseEvent.MOUSE_MOVED || e.getEventType() == MouseEvent.MOUSE_PRESSED || e.getEventType() == MouseEvent.MOUSE_DRAGGED) lastMoveNs = System.nanoTime(); });
        root.setOnMouseClicked(e -> { if (e.getClickCount() == 2) close(); else app.player.togglePlay(); });

        openStage();
        clock.start();
    }

    /** A janela sem bordas que cobre a tela do monitor onde o editor está. */
    private void openStage() {
        stage = new Stage();
        stage.initOwner(app.stage);
        stage.setTitle(t("Ver em tela cheia"));
        Screen at = Screen.getScreensForRectangle(app.stage.getX(), app.stage.getY(), Math.max(1, app.stage.getWidth()), Math.max(1, app.stage.getHeight()))
                .stream().findFirst().orElse(Screen.getPrimary());
        // uma janela comum, sem bordas, do tamanho do monitor. A tela cheia do JavaFX fica "sempre no topo" no Windows:
        // com ela, o Alt+Tab não trazia nenhum outro programa para a frente
        stage.initStyle(javafx.stage.StageStyle.UNDECORATED);
        javafx.geometry.Rectangle2D all = monitor = at.getBounds();
        stage.setX(all.getMinX());
        stage.setY(all.getMinY());
        stage.setWidth(all.getWidth());
        stage.setHeight(all.getHeight());
        Scene sc = new Scene(root, all.getWidth(), all.getHeight(), Color.BLACK);
        sc.getStylesheets().add(EditorApp.class.getResource("/newzeditor.css").toExternalForm());
        sc.addEventFilter(KeyEvent.KEY_PRESSED, this::handleKey);
        stage.setScene(sc);
        stage.getIcons().setAll(app.stage.getIcons());
        stage.setOnCloseRequest(e -> { e.consume(); close(); });
        stage.show();
        Label hint = new Label(t("Esc ou F para sair da tela cheia"));
        hint.setMouseTransparent(true);
        hint.setStyle("-fx-background-color: rgba(12,12,16,0.78); -fx-background-radius: 8; -fx-padding: 10 18; -fx-text-fill: white; -fx-font-size: 16px;");
        StackPane.setAlignment(hint, Pos.TOP_CENTER);
        StackPane.setMargin(hint, new Insets(40, 0, 0, 0));
        root.getChildren().add(hint);
        PauseTransition gone = new PauseTransition(Duration.seconds(3));
        gone.setOnFinished(e -> root.getChildren().remove(hint));
        gone.play();
    }

    /** Teclas da tela cheia (o editor pergunta aqui antes dos atalhos dele). true = era daqui. */
    boolean handleKey(KeyEvent e) {
        KeyCode k = e.getCode();
        if (closed || e.isControlDown() || e.isAltDown() || e.isMetaDown()) return false;
        if (k == KeyCode.SPACE || k == KeyCode.K) app.player.togglePlay();
        else if (k == KeyCode.LEFT || k == KeyCode.J) jump(-5000);
        else if (k == KeyCode.RIGHT || k == KeyCode.L) jump(5000);
        else if (k == KeyCode.HOME) app.player.seek(0);
        else if (k == KeyCode.F || k == KeyCode.ESCAPE) close();
        else return false;
        e.consume();
        return true;
    }

    private void jump(long ms) { app.player.seek(Math.max(0, Math.min(totalMs() - 1, app.player.positionMs() + ms))); }

    private Button small(String icon, String tip, Runnable r) {
        Button b = new Button(null, Icons.icon(icon));
        b.getStyleClass().add("secundario");
        b.setFocusTraversable(false);
        b.setTooltip(new Tooltip(tip));
        b.setOnAction(e -> r.run());
        return b;
    }

    private long barTime(double x) {
        return Math.max(0, Math.min(totalMs() - 1, Math.round(x / Math.max(1, bar.getWidth()) * totalMs())));
    }

    private final AnimationTimer clock = new AnimationTimer() {
        private double lastWidth;
        private int still;
        private long lastDraw;
        private Boolean shownPlaying;

        @Override public void handle(long now) {
            // começa a tocar quando a janela acabou de crescer: os quadros já são lidos no tamanho da tela
            if (!started) {
                double w = app.screen.getWidth();
                still = w > 1 && w == lastWidth ? still + 1 : 0;
                lastWidth = w;
                if (still < 3) return;
                started = true;
                app.player.resized();
                app.player.play();
            }
            boolean playing = app.player.isPlaying();
            if (shownPlaying == null || shownPlaying != playing) { shownPlaying = playing; play.setGraphic(Icons.icon(playing ? Icons.PAUSE : Icons.PLAY)); }
            boolean hide = playing && !draggingBar && System.nanoTime() - lastMoveNs > HIDE_NANOS;
            if (controls.isVisible() == hide) { controls.setVisible(!hide); root.setCursor(hide ? Cursor.NONE : Cursor.DEFAULT); }
            if (!hide && now - lastDraw > 50_000_000L) { lastDraw = now; draw(); }
        }
    };

    private void draw() {
        GraphicsContext g = bar.getGraphicsContext2D();
        double w = bar.getWidth(), h = bar.getHeight(), y = h / 2 - 3;
        long total = Math.max(1, totalMs()), pos = app.player.positionMs();
        g.clearRect(0, 0, w, h);
        g.setFill(Color.web("#5a5a66"));
        g.fillRoundRect(0, y, w, 6, 6, 6);
        g.setFill(Color.web("#8b7cf6"));
        double x = Math.max(6, Math.min(w - 6, w * pos / total));
        g.fillRoundRect(0, y, x, 6, 6, 6);
        g.fillOval(x - 6, h / 2 - 6, 12, 12);
        time.setText(Main.fmt(pos) + " / " + Main.fmt(total));
    }

    /** Volta a editar: o visor volta para o lugar dele, parado onde estava. */
    void close() {
        if (closed) return;
        closed = true;
        clock.stop();
        app.player.pause();
        root.getChildren().clear();
        app.screenBox.getChildren().add(app.screen);
        app.handles.pane.setVisible(true);
        app.fullScreen = null;
        stage.close();
        app.onPosition(app.player.positionMs());
    }

    /** Só para o autoteste. */
    Stage stageForTest() { return stage; }
    boolean fullScreenForTest() { return stage != null && stage.isShowing() && stage.getWidth() >= monitor.getWidth() - 1 && stage.getHeight() >= monitor.getHeight() - 1; }
    boolean controlsForTest() { return controls.isVisible(); }
    void mouseIdleForTest() { lastMoveNs = System.nanoTime() - HIDE_NANOS; }
}
