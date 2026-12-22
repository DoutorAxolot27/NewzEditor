package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.k;
import static com.emgn.newzeditor.Idioma.n;
import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.Main;
import com.emgn.newzeditor.io.ProjectStatus;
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
    /** Em cima o que falta editar; embaixo o que já foi editado (botão direito no cartão). */
    private final FlowPane grid = new FlowPane(16, 16), doneGrid = new FlowPane(16, 16);
    private final Label toEditTitle = new Label(), doneTitle = new Label();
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
        brand.setMaxHeight(Region.USE_PREF_SIZE);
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
        doneGrid.setPrefWrapLength(CARD_W * 4 + 16 * 3);
        toEditTitle.getStyleClass().add("secao-inicio");
        doneTitle.getStyleClass().add("secao-inicio");
        VBox body = new VBox(16, title, actions, empty, toEditTitle, grid, doneTitle, doneGrid);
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

        List<Node> toEdit = new ArrayList<>(), edited = new ArrayList<>(), exported = new ArrayList<>();
        for (ProjectStore.Entry e : entries) {
            ProjectStatus s = ProjectStatus.of(e.file());
            (s == ProjectStatus.TO_EDIT ? toEdit : s == ProjectStatus.EDITED ? edited : exported).add(card(e, s));
        }
        int done = edited.size() + exported.size();
        edited.addAll(exported); // primeiro os que ainda falta exportar
        grid.getChildren().setAll(toEdit);
        doneGrid.getChildren().setAll(edited);
        toEditTitle.setText(toEdit.isEmpty() ? t("Nada para editar") : t("Falta editar ({0})", toEdit.size()));
        doneTitle.setText(t("Já editados ({0})", done));
        // sem nenhum projeto marcado, a tela é a de sempre
        for (Node x : List.of(toEditTitle, doneTitle, doneGrid)) { x.setVisible(done > 0); x.setManaged(done > 0); }
        empty.setVisible(entries.isEmpty());
        empty.setManaged(entries.isEmpty());
        folderLabel.setText(t("Novos projetos ficam em {0}", app.projectsFolder()));
        return this;
    }

    int cardCount() { return grid.getChildren().size() + doneGrid.getChildren().size(); }
    int doneCount() { return doneGrid.getChildren().size(); }

    private static String statusName(ProjectStatus s) {
        return switch (s) {
            case TO_EDIT -> t("Falta editar");
            case EDITED -> t("Editado, falta exportar");
            case EXPORTED -> t("Exportado");
        };
    }

    /** Marca o projeto e ele muda de lugar na lista. */
    void setStatus(Path file, ProjectStatus s) {
        try {
            ProjectStatus.set(file, s);
            refresh();
        } catch (java.io.IOException ex) {
            app.alert(javafx.scene.control.Alert.AlertType.ERROR, t("Não consegui guardar a situação do projeto"), ex.getMessage());
        }
    }

    private Node card(ProjectStore.Entry e, ProjectStatus status) {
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
        if (status != ProjectStatus.TO_EDIT) {
            Label tag = new Label(statusName(status));
            tag.getStyleClass().addAll("situacao", status == ProjectStatus.EDITED ? "situacao-editado" : "situacao-exportado");
            StackPane.setAlignment(tag, Pos.TOP_LEFT);
            StackPane.setMargin(tag, new Insets(6));
            thumb.getChildren().add(tag);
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
        ContextMenu menu = menu(e, status);
        card.setOnContextMenuRequested(ev -> menu.show(card, ev.getScreenX(), ev.getScreenY()));

        // "⋯" no canto da capa: o mesmo menu do botão direito (renomear, excluir…)
        Button more = new Button("•••");
        more.getStyleClass().add("mais-cartao");
        more.setTooltip(new Tooltip(t("Mais opções")));
        more.setFocusTraversable(false);
        more.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_CLICKED, javafx.event.Event::consume); // não abre o projeto
        more.setOnAction(ev -> menu.show(more, javafx.geometry.Side.BOTTOM, 0, 2));
        StackPane.setAlignment(more, Pos.TOP_RIGHT);
        StackPane.setMargin(more, new Insets(6));
        thumb.getChildren().add(more);
        return card;
    }

    private ContextMenu menu(ProjectStore.Entry e, ProjectStatus status) {
        MenuItem open = new MenuItem(t("Abrir"));
        open.setOnAction(ev -> app.open(e.file()));
        MenuItem rename = new MenuItem(t("Renomear…"));
        rename.setDisable(!e.readable());
        rename.setOnAction(ev -> askRename(e));
        MenuItem show = new MenuItem(t("Mostrar na pasta"));
        show.setOnAction(ev -> app.showInFolder(e.file()));
        MenuItem forget = new MenuItem(t("Tirar da lista de recentes"));
        forget.setVisible(app.recentProjects().contains(e.file()));
        forget.setOnAction(ev -> { app.forgetRecent(e.file()); refresh(); });
        MenuItem delete = new MenuItem(t("Excluir…"));
        delete.getStyleClass().add("perigo");
        delete.setOnAction(ev -> askDelete(e));
        ContextMenu m = new ContextMenu(open, new javafx.scene.control.SeparatorMenuItem());
        javafx.scene.control.ToggleGroup group = new javafx.scene.control.ToggleGroup();
        for (ProjectStatus s : ProjectStatus.values()) {
            javafx.scene.control.RadioMenuItem mi = new javafx.scene.control.RadioMenuItem(statusName(s));
            mi.setToggleGroup(group);
            mi.setSelected(s == status);
            mi.setOnAction(ev -> setStatus(e.file(), s));
            m.getItems().add(mi);
        }
        m.getItems().addAll(new javafx.scene.control.SeparatorMenuItem(), rename, show, forget, new javafx.scene.control.SeparatorMenuItem(), delete);
        m.getStyleClass().add("menu-cartao");
        return m;
    }

    private void askRename(ProjectStore.Entry e) {
        javafx.scene.control.TextInputDialog d = new javafx.scene.control.TextInputDialog(e.title());
        d.setTitle(t("Renomear projeto"));
        d.setHeaderText(t("Novo nome para {0}", e.title()));
        d.setContentText(t("Nome:"));
        app.styleDialog(d);
        d.showAndWait().map(String::trim).filter(s -> !s.isEmpty() && !s.equals(e.title())).ifPresent(name -> renameProject(e.file(), name));
    }

    /** Renomeia (nome e, se der, a pasta) e atualiza a lista. Devolve o arquivo do projeto depois (null se falhou). */
    Path renameProject(Path file, String name) {
        try {
            Path now = ProjectStore.rename(file, name, app.projectsFolder(), app.probe);
            if (!now.equals(file)) app.replaceRecent(file, now);
            refresh();
            return now;
        } catch (java.io.IOException ex) {
            app.alert(javafx.scene.control.Alert.AlertType.ERROR, t("Não consegui renomear"), ex.getMessage());
            return null;
        }
    }

    private void askDelete(ProjectStore.Entry e) {
        boolean whole = ProjectStore.ownFolder(e.file(), app.projectsFolder());
        Path target = ProjectStore.deleteTarget(e.file(), app.projectsFolder());
        long[] media = whole ? ProjectStore.mediaFolderSize(e.file()) : new long[]{0, 0};
        String what = whole
                ? t("A pasta inteira do projeto vai para a Lixeira:") + "\n" + target
                  + (media[0] > 0 ? "\n\n" + t("Inclui {0} arquivo(s) de mídia copiados para midia/ ({1} MB).", media[0], Math.round(media[1] / 1e6)) : "")
                : t("Só o arquivo do projeto vai para a Lixeira (a pasta dele tem outras coisas):") + "\n" + target;
        String keep = t("Vídeos e músicas usados de onde estão (de fora do projeto) não são tocados. Dá para recuperar pela Lixeira do Windows.");
        if (!app.ask(t("Excluir o projeto {0}?", e.title()), what + "\n\n" + keep)) return;
        deleteProject(e.file());
    }

    /** Manda o projeto para a Lixeira (nunca apaga de vez) e tira dos recentes. */
    boolean deleteProject(Path file) {
        Path target = ProjectStore.deleteTarget(file, app.projectsFolder());
        if (!EditorApp.trash.test(target)) {
            app.alert(javafx.scene.control.Alert.AlertType.ERROR, t("Não consegui mandar para a Lixeira"),
                    t("Feche programas que estejam usando arquivos dessa pasta e tente de novo.") + "\n" + target);
            return false;
        }
        app.forgetRecent(file);
        try { if (Files.isDirectory(file.getParent())) ProjectStatus.set(file, ProjectStatus.TO_EDIT); } catch (java.io.IOException ignored) { } // a marca vai junto
        refresh();
        app.setStatus(t("Projeto foi para a Lixeira: {0}", target.getFileName()));
        return true;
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
