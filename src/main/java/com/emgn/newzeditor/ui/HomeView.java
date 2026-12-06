package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.k;
import static com.emgn.newzeditor.Idioma.n;
import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.Main;
import com.emgn.newzeditor.io.ProjectStore;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Menu inicial: seus projetos em cartões. Um clique abre. */
final class HomeView extends BorderPane {
    private static final double CARD_W = 240, THUMB_H = 135;
    private static final ExecutorService COVERS = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "newz-capas");
        t.setDaemon(true);
        return t;
    });

    private final EditorApp app;
    private final FlowPane grid = new FlowPane(16, 16);
    private final Label empty = new Label(t("Nenhum projeto ainda. Clique em Novo projeto ou arraste um vídeo para cá."));
    private final Label folderLabel = new Label();

    HomeView(EditorApp app) {
        this.app = app;
        getStyleClass().add("inicio");

        Text name = new Text("NewzEditor");
        name.getStyleClass().add("marca");
        name.setStyle("-fx-fill: -texto;");
        Text dot = new Text(".");
        dot.getStyleClass().addAll("marca", "marca-ponto");
        TextFlow brand = new TextFlow(name, dot);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox top = new HBox(8, app.logoView(40), brand, spacer);
        top.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        top.getChildren().addAll(app.themeControls());
        top.getChildren().add(app.helpButton());
        top.getChildren().add(EditorApp.iconButton(Icons.SETTINGS, t("Configurações: idioma, aparência e mais"), app::settingsDialog));
        Region gapBeforeWindow = new Region();
        gapBeforeWindow.setMinWidth(10);
        top.getChildren().addAll(gapBeforeWindow, app.windowControls());
        top.setAlignment(Pos.CENTER_LEFT);
        top.setPadding(new Insets(0, 0, 0, 14));
        top.setMinHeight(56);
        top.getStyleClass().add("barra");
        app.chrome.dragArea(top);
        setTop(top);

        Label title = new Label(t("Projetos"));
        title.getStyleClass().add("titulo-inicio");
        Button create = new Button(t("Novo projeto"), Icons.icon(Icons.NEW));
        create.getStyleClass().add("primario");
        create.setOnAction(e -> app.newProjectDialog());
        Button other = new Button(t("Abrir outro…"), Icons.icon(Icons.OPEN));
        other.getStyleClass().add("secundario");
        other.setOnAction(e -> app.chooseAndOpen());
        folderLabel.getStyleClass().add("dica");
        create.setTooltip(app.keys.tip(t("Novo projeto"), "Novo projeto"));
        other.setTooltip(app.keys.tip(t("Abrir um projeto de qualquer pasta"), "Abrir projeto"));
        HBox actions = new HBox(8, create, other, folderLabel);
        actions.setAlignment(Pos.CENTER_LEFT);

        grid.setPrefWrapLength(CARD_W * 4 + 16 * 3);
        empty.getStyleClass().add("dica");
        VBox body = new VBox(16, title, actions, empty, grid);
        body.setPadding(new Insets(28, 32, 32, 32));
        ScrollPane scroll = new ScrollPane(body);
        scroll.setFitToWidth(true);
        setCenter(scroll);
    }

    /** Lista: recentes primeiro, depois os da pasta de projetos. */
    HomeView refresh() {
        Map<Path, Boolean> files = new LinkedHashMap<>();
        for (Path p : app.recentProjects()) files.put(p, true);
        for (Path p : ProjectStore.scan(app.projectsFolder())) files.putIfAbsent(p, true);
        List<ProjectStore.Entry> entries = new ArrayList<>();
        for (Path p : files.keySet()) if (Files.isRegularFile(p)) entries.add(ProjectStore.describe(p));
        // recentes na ordem de uso; o resto do mais novo para o mais velho
        List<Path> recent = app.recentProjects();
        entries.sort(Comparator.comparingInt((ProjectStore.Entry e) -> {
            int i = recent.indexOf(e.file());
            return i < 0 ? Integer.MAX_VALUE : i;
        }).thenComparing(ProjectStore.Entry::modified, Comparator.reverseOrder()));

        grid.getChildren().clear();
        for (ProjectStore.Entry e : entries) grid.getChildren().add(card(e));
        empty.setVisible(entries.isEmpty());
        empty.setManaged(entries.isEmpty());
        folderLabel.setText(t("Novos projetos ficam em {0}", app.projectsFolder()));
        return this;
    }

    int cardCount() { return grid.getChildren().size(); }

    private Node card(ProjectStore.Entry e) {
        StackPane thumb = new StackPane(Icons.icon(Icons.MOVIE));
        thumb.getStyleClass().add("capa");
        thumb.setMinSize(CARD_W, THUMB_H);
        thumb.setMaxSize(CARD_W, THUMB_H);
        ImageView iv = new ImageView();
        iv.setFitWidth(CARD_W);
        iv.setFitHeight(THUMB_H);
        iv.setPreserveRatio(true);
        thumb.getChildren().add(iv);
        if (e.durationMs() > 0) {
            Label dur = new Label(Main.fmt(e.durationMs()).replaceAll("\\.\\d+$", ""));
            dur.getStyleClass().add("duracao");
            StackPane.setAlignment(dur, Pos.BOTTOM_RIGHT);
            StackPane.setMargin(dur, new Insets(6));
            thumb.getChildren().add(dur);
        }
        loadCover(e.file(), img -> iv.setImage(img));

        Label title = new Label(e.title());
        title.getStyleClass().add("titulo-cartao");
        title.setMaxWidth(CARD_W - 16);
        Label info = new Label(e.readable()
                ? (e.clips() == 0 ? t("vazio") : n(e.clips(), "{0} trecho", "{0} trechos")) + " · " + when(e)
                : t("não abre: JSON com erro") + " · " + when(e));
        info.getStyleClass().add("dica");
        VBox text = new VBox(2, title, info);
        text.setPadding(new Insets(8, 10, 10, 10));

        VBox card = new VBox(thumb, text);
        card.getStyleClass().add("cartao");
        card.setPrefWidth(CARD_W);
        card.setMaxWidth(CARD_W);
        Tooltip.install(card, new Tooltip(e.file().toString()));
        card.setOnMouseClicked(ev -> {
            if (ev.getButton() == javafx.scene.input.MouseButton.PRIMARY) app.open(e.file());
        });
        MenuItem show = new MenuItem(t("Mostrar na pasta"));
        show.setOnAction(ev -> app.showInFolder(e.file()));
        MenuItem forget = new MenuItem(t("Tirar da lista de recentes"));
        forget.setOnAction(ev -> { app.forgetRecent(e.file()); refresh(); });
        ContextMenu menu = new ContextMenu(show, forget);
        card.setOnContextMenuRequested(ev -> menu.show(card, ev.getScreenX(), ev.getScreenY()));
        return card;
    }

    private static String when(ProjectStore.Entry e) {
        LocalDate d = e.modified().atZone(ZoneId.systemDefault()).toLocalDate();
        LocalDate today = LocalDate.now();
        String hour = e.modified().atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"));
        if (d.equals(today)) return t("hoje {0}", hour);
        if (d.equals(today.minusDays(1))) return t("ontem {0}", hour);
        return d.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
    }

    private static void loadCover(Path file, Consumer<Image> onImage) {
        COVERS.submit(() -> {
            Path cover = ProjectStore.cover(file);
            if (cover == null) return;
            try (java.io.InputStream in = Files.newInputStream(cover)) {
                Image img = new Image(in, CARD_W, THUMB_H, true, true);
                Platform.runLater(() -> onImage.accept(img));
            } catch (java.io.IOException ignored) {
                // sem capa: fica o ícone
            }
        });
    }
}
