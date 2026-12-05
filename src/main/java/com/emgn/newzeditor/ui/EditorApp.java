package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.Main;
import com.emgn.newzeditor.io.MediaLocator;
import com.emgn.newzeditor.io.MediaPaths;
import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.io.ProjectStore;
import com.emgn.newzeditor.io.ProjectValidator;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.ProjectDiff;
import com.emgn.newzeditor.model.Timeline;
import javafx.application.Application;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.media.MediaView;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
import java.util.prefs.Preferences;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Janela do NewzEditor. */
public final class EditorApp extends Application {
    static final Preferences PREFS = Preferences.userNodeForPackage(EditorApp.class);
    private static final Pattern ID_IN_WHERE = Pattern.compile("\\(([^)]+)\\)");
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm:ss");

    final MediaProbe probe = MediaProbe.ffprobe();
    final Theme theme = new Theme(PREFS);
    Stage stage;
    Stage exportStage;
    private Parent rootNode;

    // estado do projeto
    Path file;
    Project project;
    String diskText;          // texto que está no disco (para ignorar o eco das nossas gravações)
    boolean dirty;
    final Deque<String> undo = new ArrayDeque<>();
    final Deque<String> redo = new ArrayDeque<>();
    List<Problem> problems = List.of();
    /** O que Delete apaga: "clip" ou "caption" (o último que você escolheu). */
    String lastSelection = "clip";

    // janela em 4 áreas: biblioteca | prévia | detalhes, e a timeline embaixo
    final SplitPane hsplit = new SplitPane();
    final SplitPane vsplit = new SplitPane();
    Node libraryPane, previewPane, detailsPane;
    /** No autoteste as teclas não usam as suas trocas (começam no padrão). */
    Shortcuts keys;
    Node helpOverlay;
    final Label savedLabel = new Label();
    /** Os divisores só são guardados depois que a janela abriu com o tamanho certo. */
    boolean layoutReady;
    ProjectWatcher watcher;

    // prévia
    final MediaView mediaView = new MediaView();
    final Label captionOverlay = new Label();
    final Label emptyHint = new Label("Arraste um vídeo para cá\nou clique em Importar na biblioteca");
    PreviewPlayer player;
    /** Faixas extras (música, vídeo por cima) tocando junto com a principal. */
    LayerPlayer layers;
    /** Faixas em solo: só na prévia, não vai para o arquivo. */
    final Set<String> soloTracks = new HashSet<>();
    /** Painel que mostra quando o Claude está editando este projeto. */
    final ClaudePanel claude = new ClaudePanel(this::copyAiPrompt);
    final com.emgn.newzeditor.io.MediaCache mediaCache = new com.emgn.newzeditor.io.MediaCache(
            () -> javafx.application.Platform.runLater(this::redrawTimeline));
    final TimelineView timelineView = new TimelineView();
    final Button playButton = new Button();
    final Label timeLabel = new Label("0:00.000 / 0:00.000");
    final Label sourceLabel = new Label("");

    // barra e rodapé
    final Label fileLabel = new Label("");
    final Label statusLabel = new Label("Abra um projeto (.newz.json)");
    final HBox footer = new HBox(8);
    final Label problemSummary = new Label("Sem problemas");
    final StackPane problemIcon = new StackPane();
    final VBox problemsBox = new VBox();
    boolean problemsOpen;

    // painéis
    final TabPane tabs = new TabPane();
    final ListView<String> clipList = new ListView<>();
    final TextField clipIn = new TextField(), clipOut = new TextField(), clipLabel = new TextField();
    final TextField clipStart = new TextField(), clipVol = new TextField();
    /** Linhas da lista de trechos: primeiro os da faixa principal (na ordem), depois os das outras faixas. */
    List<Project.Clip> clipRows = new ArrayList<>();
    String formClipId;
    final ListView<String> captionList = new ListView<>();
    final ComboBox<String> capClip = new ComboBox<>();
    final TextField capStart = new TextField(), capEnd = new TextField();
    final TextArea capText = new TextArea();
    String formCaptionId;
    boolean filling;
    final ListView<String> mediaList = new ListView<>();
    final TextArea jsonArea = new TextArea();
    final Label jsonHint = new Label();
    boolean jsonTouched;
    final ListView<String> changeLog = new ListView<>();
    final ListView<Problem> problemList = new ListView<>();

    // ---------------------------------------------------------------- montagem da tela

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        player = new PreviewPlayer(mediaView);
        player.setOnPosition(this::onPosition);
        player.setOnPlayingChanged(this::updatePlayIcon);
        player.setVolumeFor(c -> mainVolume(c));
        timelineView.setTheme(theme);
        timelineView.setCache(mediaCache);

        boolean autotest = !getParameters().getRaw().isEmpty() && getParameters().getRaw().get(0).equals("--autoteste");
        keys = new Shortcuts(autotest ? null : PREFS.node("atalhos"));
        registerShortcuts();
        BorderPane root = new BorderPane();
        editorRoot = root;
        root.setTop(buildToolbar());
        libraryPane = buildLibrary();
        previewPane = buildPreview();
        detailsPane = buildSide();
        SplitPane.setResizableWithParent(libraryPane, false);
        SplitPane.setResizableWithParent(detailsPane, false);
        // como nos editores de vídeo do Windows: ícones | biblioteca | (prévia em cima da timeline) | detalhes | ícones
        Node timelinePane = buildTimelinePane();
        SplitPane.setResizableWithParent(timelinePane, false);
        vsplit.setOrientation(javafx.geometry.Orientation.VERTICAL);
        vsplit.getItems().setAll(previewPane, timelinePane);
        vsplit.getDividers().get(0).positionProperty().addListener((o, a, b) -> { if (layoutReady) PREFS.putDouble("divTimeline", b.doubleValue()); });
        layoutTopRow();
        root.setLeft(buildLeftRail());
        root.setRight(buildRightRail());
        root.setCenter(hsplit);
        root.setBottom(buildFooter());
        // Claude: lê o aviso dele uma vez por segundo; enquanto edita, o ícone acende e o painel abre
        claude.setOnNews(this::setStatus);
        claude.setOnActive(on -> {
            if (rightRail.size() > 4) rightRail.get(4).pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("claude"), on);
            if (on) showDetails(4);
        });
        javafx.animation.Timeline claudePoll = new javafx.animation.Timeline(new javafx.animation.KeyFrame(javafx.util.Duration.seconds(1), e -> claude.poll()));
        claudePoll.setCycleCount(javafx.animation.Animation.INDEFINITE);
        claudePoll.play();
        home = new HomeView(this);
        shell.getChildren().setAll(root);
        rootNode = shell;
        setupDragAndDrop();

        Scene scene = new Scene(shell, PREFS.getDouble("janelaL", 1280), PREFS.getDouble("janelaA", 780));
        scene.getStylesheets().add(getClass().getResource("/newzeditor.css").toExternalForm());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, this::shortcuts);
        applyTheme();
        stage.setScene(scene);
        stage.setTitle("NewzEditor");
        stage.getIcons().add(new javafx.scene.image.Image(getClass().getResource("/logo-icone.png").toExternalForm()));
        stage.setMinWidth(900);
        stage.setMinHeight(560);
        double x = PREFS.getDouble("janelaX", Double.NaN), y = PREFS.getDouble("janelaY", Double.NaN);
        if (!Double.isNaN(x) && !Double.isNaN(y)) { stage.setX(x); stage.setY(y); }
        stage.setMaximized(PREFS.getBoolean("janelaMax", false));
        stage.setOnCloseRequest(e -> {
            if (!confirmDiscard("Fechar o NewzEditor?")) { e.consume(); return; }
            rememberWindow();
            shutdown();
        });
        stage.show();
        // a janela já tem o tamanho de verdade: agora sim põe os divisores e passa a guardá-los
        javafx.application.Platform.runLater(() -> { applyDividers(); layoutReady = true; });

        List<String> raw = getParameters().getRaw();
        if (raw.size() >= 2 && raw.get(0).equals("--autoteste")) {
            new AutoTest(this, Path.of(raw.get(1)), raw.size() >= 3 ? Path.of(raw.get(2)) : Path.of("testes")).start();
            return;
        }
        if (!raw.isEmpty() && Files.isRegularFile(Path.of(raw.get(0)))) open(Path.of(raw.get(0)));
        else showHome();
    }

    // ---------------------------------------------------------------- menu inicial

    final StackPane shell = new StackPane();
    BorderPane editorRoot;
    HomeView home;
    /** Pasta de projetos usada pelo autoteste (no lugar da sua). */
    Path projectsFolderOverride;

    void showHome() {
        if (shell.getChildren().contains(home)) { home.refresh(); return; }
        if (!confirmDiscard("Voltar ao início?")) return;
        player.pause();
        if (layers != null) layers.pauseAll();
        if (watcher != null) { watcher.close(); watcher = null; }
        file = null;
        claude.setProject(null);
        project = null;
        dirty = false;
        undo.clear();
        redo.clear();
        shell.getChildren().setAll(home.refresh());
        stage.setTitle("NewzEditor");
    }

    void showEditor() {
        if (!shell.getChildren().contains(editorRoot)) shell.getChildren().setAll(editorRoot);
    }

    /** Onde ficam os projetos novos: pasta "projetos" ao lado do editor (dá para trocar depois). */
    Path projectsFolder() {
        if (projectsFolderOverride != null) return projectsFolderOverride;
        return Path.of(PREFS.get("pastaProjetos", Path.of("projetos").toAbsolutePath().normalize().toString()));
    }

    List<Path> recentProjects() {
        if (AutoTest.running) return List.of();
        List<Path> out = new ArrayList<>();
        for (String s : PREFS.get("recentes", "").split("\n")) if (!s.isBlank()) out.add(Path.of(s));
        return out;
    }

    private void addRecent(Path f) {
        if (AutoTest.running) return;
        List<String> list = new ArrayList<>();
        list.add(f.toString());
        for (Path p : recentProjects()) if (!p.equals(f) && list.size() < 30) list.add(p.toString());
        PREFS.put("recentes", String.join("\n", list));
    }

    void forgetRecent(Path f) {
        List<String> list = new ArrayList<>();
        for (Path p : recentProjects()) if (!p.equals(f)) list.add(p.toString());
        PREFS.put("recentes", String.join("\n", list));
    }

    void newProjectDialog() {
        javafx.scene.control.TextInputDialog d = new javafx.scene.control.TextInputDialog("Meu vídeo");
        d.setTitle("Novo projeto");
        d.setHeaderText("Nome do projeto");
        d.setContentText(null);
        styleDialog(d);
        d.showAndWait().ifPresent(name -> {
            try {
                open(com.emgn.newzeditor.io.ProjectStore.create(projectsFolder(), name));
            } catch (IOException e) {
                alert(Alert.AlertType.ERROR, "Não consegui criar o projeto", e.getMessage());
            }
        });
    }

    /** Pede o arquivo de vídeo e já cria um projeto com ele. Usado ao arrastar um vídeo no menu inicial. */
    void newProjectFromMedia(List<Path> media) {
        String name = media.get(0).getFileName().toString().replaceAll("\\.[^.]+$", "");
        try {
            Path f = com.emgn.newzeditor.io.ProjectStore.create(projectsFolder(), name);
            open(f);
            addMediaFiles(media);
        } catch (IOException e) {
            alert(Alert.AlertType.ERROR, "Não consegui criar o projeto", e.getMessage());
        }
    }

    List<Node> themeControls() {
        Button themeB = iconButton(Icons.THEME, "Tema escuro / claro", () -> { theme.setDark(!theme.dark()); applyTheme(); });
        MenuButton colors = new MenuButton(null, Icons.icon(Icons.PALETTE));
        colors.setTooltip(new Tooltip("Estilo e cor de destaque"));
        javafx.scene.control.CustomMenuItem styleTitle = new javafx.scene.control.CustomMenuItem(new Label("Estilo"), false);
        styleTitle.getStyleClass().add("titulo-menu");
        colors.getItems().add(styleTitle);
        for (Theme.Style s : Theme.STYLES) {
            // amostra: fundo do estilo (no lado escuro) com a cor dele por cima
            javafx.scene.layout.StackPane chip = new javafx.scene.layout.StackPane(new Circle(5, Color.web(s.accent())));
            chip.setStyle("-fx-background-color: " + s.dark().superficie() + "; -fx-background-radius: 4; -fx-border-color: " + s.dark().borda() + "; -fx-border-radius: 4;");
            chip.setPrefSize(22, 16);
            MenuItem mi = new MenuItem(s.name(), chip);
            mi.setOnAction(e -> { theme.setStyle(s); applyTheme(); setStatus("Estilo: " + s.name() + " (a cor de destaque pode ser trocada aqui embaixo)"); });
            colors.getItems().add(mi);
        }
        colors.getItems().add(new javafx.scene.control.SeparatorMenuItem());
        javafx.scene.control.CustomMenuItem accentTitle = new javafx.scene.control.CustomMenuItem(new Label("Cor de destaque"), false);
        accentTitle.getStyleClass().add("titulo-menu");
        colors.getItems().add(accentTitle);
        for (Theme.Accent a : Theme.ACCENTS) {
            MenuItem mi = new MenuItem(a.name(), new Circle(7, Color.web(a.hex())));
            mi.setOnAction(e -> { theme.setAccent(a); applyTheme(); });
            colors.getItems().add(mi);
        }
        return List.of(themeB, colors);
    }

    void showInFolder(Path f) {
        if (System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")) {
            try {
                new ProcessBuilder("explorer.exe", "/select,", f.toAbsolutePath().toString()).start();
                return;
            } catch (IOException ignored) { /* cai no genérico */ }
        }
        getHostServices().showDocument(f.toAbsolutePath().getParent().toUri().toString());
    }

    // ---------------------------------------------------------------- arrastar arquivos

    private static final java.util.Set<String> MEDIA_EXT = java.util.Set.of("mp4", "m4v", "mov", "mkv", "webm", "avi", "mp3", "wav", "m4a", "aac", "ogg", "flac");

    static boolean isMediaFile(Path p) {
        String n = p.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        int dot = n.lastIndexOf('.');
        return dot > 0 && MEDIA_EXT.contains(n.substring(dot + 1));
    }

    private void setupDragAndDrop() {
        shell.setOnDragOver(e -> {
            if (e.getDragboard().hasFiles()) e.acceptTransferModes(javafx.scene.input.TransferMode.COPY);
            e.consume();
        });
        shell.setOnDragDropped(e -> {
            List<Path> files = e.getDragboard().hasFiles()
                    ? e.getDragboard().getFiles().stream().map(File::toPath).toList() : List.of();
            e.setDropCompleted(!files.isEmpty());
            e.consume();
            if (files.isEmpty()) return;
            Path projectFile = files.stream().filter(p -> p.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".json")).findFirst().orElse(null);
            List<Path> media = files.stream().filter(EditorApp::isMediaFile).toList();
            // o diálogo não pode abrir dentro do evento de soltar
            javafx.application.Platform.runLater(() -> {
                if (projectFile != null) { if (confirmDiscard("Abrir o projeto arrastado?")) open(projectFile); }
                else if (media.isEmpty()) setStatus("Arraste vídeos, áudios ou um projeto .newz.json");
                else if (project == null) newProjectFromMedia(media);
                else addMediaFiles(media);
            });
        });
    }

    private Node buildToolbar() {
        Text name = new Text("NewzEditor");
        name.getStyleClass().addAll("marca");
        name.setStyle("-fx-fill: -texto;");
        Text dot = new Text(".");
        dot.getStyleClass().addAll("marca", "marca-ponto");
        TextFlow brand = new TextFlow(name, dot);
        fileLabel.getStyleClass().add("arquivo");

        Button homeB = keyButton(Icons.HOME, "Voltar ao início: seus projetos", this::showHome, "Fechar projeto (voltar ao início)");
        Button save = keyButton(Icons.SAVE, "Salvar", this::save, "Salvar");
        Button undoB = keyButton(Icons.UNDO, "Desfazer", this::undo, "Desfazer");
        Button redoB = keyButton(Icons.REDO, "Refazer", this::redo, "Refazer");

        Button export = new Button("Exportar MP4", Icons.icon(Icons.EXPORT));
        export.getStyleClass().add("primario");
        export.setTooltip(keys.tip("Gera um MP4 igual à prévia", "Exportar MP4"));
        export.setOnAction(e -> ExportDialog.chooseAndExport(this));

        Button ai = iconButton(Icons.COPY, "Copiar pedido para IA: regras, mídias e JSON atual, para colar no Claude ou no GPT", this::copyAiPrompt);
        savedLabel.getStyleClass().add("salvo");
        HBox titleBox = new HBox(8, fileLabel, savedLabel);
        titleBox.setAlignment(Pos.CENTER);
        Region left = new Region(), right = new Region();
        HBox.setHgrow(left, Priority.ALWAYS);
        HBox.setHgrow(right, Priority.ALWAYS);
        HBox bar = new HBox(4, homeB, logoView(24), brand, gap(6), buildMenuBar(), gap(4), save, undoB, redoB, left, titleBox, right, ai);
        bar.getChildren().addAll(themeControls());
        bar.getChildren().addAll(helpButton(), gap(8), export);
        bar.setPadding(new Insets(8, 12, 8, 14));
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("barra");
        return bar;
    }

    private javafx.scene.control.MenuBar buildMenuBar() {
        javafx.scene.control.Menu fileMenu = new javafx.scene.control.Menu("Arquivo");
        fileMenu.getItems().addAll(
                keys.menuItem("Novo projeto"), keys.menuItem("Abrir projeto"), keys.menuItem("Salvar"),
                new javafx.scene.control.SeparatorMenuItem(),
                keys.menuItem("Exportar MP4"),
                Shortcuts.menuItem("Copiar pedido para IA", "", this::copyAiPrompt),
                Shortcuts.menuItem("Mostrar na pasta", "", () -> { if (file != null) showInFolder(file); }),
                keys.menuItem("Recarregar do disco"),
                new javafx.scene.control.SeparatorMenuItem(),
                keys.menuItem("Fechar projeto (voltar ao início)"));
        javafx.scene.control.Menu edit = new javafx.scene.control.Menu("Editar");
        edit.getItems().addAll(
                keys.menuItem("Desfazer"), keys.menuItem("Refazer"),
                new javafx.scene.control.SeparatorMenuItem(),
                keys.menuItem("Dividir no cursor"), keys.menuItem("Entrada do trecho = cursor"), keys.menuItem("Saída do trecho = cursor"),
                keys.menuItem("Nova legenda no cursor"), keys.menuItem("Apagar o selecionado"),
                keys.menuItem("Mover trecho para antes"), keys.menuItem("Mover trecho para depois"),
                new javafx.scene.control.SeparatorMenuItem(),
                keys.menuItem("Importar mídia"),
                Shortcuts.menuItem("Vídeo com vários áudios: perguntar de novo", "", () -> {
                    PREFS.remove("separarAudios");
                    setStatus("No próximo vídeo com vários áudios, o editor pergunta se quer separar");
                }));
        javafx.scene.control.Menu view = new javafx.scene.control.Menu("Exibir");
        view.getItems().addAll(
                keys.menuItem("Mostrar/esconder biblioteca"), keys.menuItem("Mostrar/esconder detalhes"),
                keys.menuItem("Mostrar/esconder problemas"),
                new javafx.scene.control.SeparatorMenuItem(),
                keys.menuItem("Tema escuro/claro"), keys.menuItem("Atalhos do teclado"));
        javafx.scene.control.MenuBar bar = new javafx.scene.control.MenuBar(fileMenu, edit, view);
        for (javafx.scene.control.Menu m : bar.getMenus())
            m.setOnShown(e -> { if (m.getParentPopup() != null && m.getParentPopup().getScene() != null) theme.apply(m.getParentPopup().getScene().getRoot()); });
        bar.getStyleClass().add("menu-principal");
        return bar;
    }

    Button helpButton() {
        return keyButton(Icons.KEYBOARD, "Atalhos do teclado: ver e trocar as teclas", this::toggleHelp, "Atalhos do teclado");
    }

    /** Coloca biblioteca | prévia | detalhes lado a lado, respeitando o que você escondeu. */
    private void layoutTopRow() {
        boolean lib = PREFS.getBoolean("verBiblioteca", true), det = PREFS.getBoolean("verDetalhes", true);
        List<Node> items = new ArrayList<>();
        if (lib) items.add(libraryPane);
        items.add(vsplit);
        if (det) items.add(detailsPane);
        hsplit.getItems().setAll(items);
        applyDividers();
        for (int i = 0; i < hsplit.getDividers().size(); i++) {
            boolean isLib = lib && i == 0;
            hsplit.getDividers().get(i).positionProperty().addListener((o, a, b) -> {
                // só guarda depois que a janela abriu com o tamanho de verdade (antes os valores são provisórios)
                if (layoutReady) PREFS.putDouble(isLib ? "divEsquerda" : "divDireita", b.doubleValue());
            });
        }
    }

    /** Põe os divisores onde você deixou da última vez. */
    private void applyDividers() {
        boolean lib = hsplit.getItems().contains(libraryPane), det = hsplit.getItems().contains(detailsPane);
        double l = PREFS.getDouble("divEsquerda", 0.17), r = PREFS.getDouble("divDireita", 0.74);
        if (l < 0.05 || l > 0.45) l = 0.17;
        if (r < 0.5 || r > 0.97) r = 0.74;
        if (lib && det) hsplit.setDividerPositions(l, r);
        else if (lib) hsplit.setDividerPositions(l);
        else if (det) hsplit.setDividerPositions(r);
        double t = PREFS.getDouble("divTimeline", 0.68);
        if (vsplit.getDividers().size() == 1) vsplit.setDividerPositions(t < 0.3 || t > 0.9 ? 0.68 : t);
    }

    void togglePane(String pref) {
        PREFS.putBoolean(pref, !PREFS.getBoolean(pref, true));
        layoutTopRow();
        updateRails();
    }

    void toggleHelp() {
        if (helpOverlay != null) { shell.getChildren().remove(helpOverlay); helpOverlay = null; return; }
        helpOverlay = keys.helpOverlay(this::toggleHelp);
        shell.getChildren().add(helpOverlay);
    }

    private Node buildLibrary() {
        Button importB = new Button("Importar", Icons.icon(Icons.ADD));
        importB.getStyleClass().add("secundario");
        importB.setTooltip(keys.tip("Importar mídia: entra como trecho inteiro no fim da timeline", "Importar mídia"));
        importB.setOnAction(e -> addMedia());
        importB.setFocusTraversable(false);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox head = new HBox(6, section("MÍDIAS"), spacer, importB);
        head.setAlignment(Pos.CENTER_LEFT);
        VBox.setVgrow(mediaList, Priority.ALWAYS);
        mediaList.setPlaceholder(hint("Nenhuma mídia. Importe ou arraste um vídeo para a janela."));
        mediaList.setCellFactory(lv -> new MediaCell());
        HBox tools = new HBox(2,
                iconButton(Icons.LINK, "Relocalizar: escolher onde o arquivo está agora", this::relocateSelected),
                iconButton(Icons.SEARCH, "Procurar automaticamente pelo nome", this::autoLocateMissing));
        Button music = new Button("Música");
        music.setTooltip(new Tooltip("Pôr a mídia escolhida como música, a partir do cursor (faixa de áudio)"));
        music.setOnAction(e -> placeOnTrack(selectedMedia(), Project.TrackKind.AUDIO));
        Button over = new Button("Por cima");
        over.setTooltip(new Tooltip("Pôr a mídia escolhida por cima do vídeo, a partir do cursor (faixa de vídeo)"));
        over.setOnAction(e -> placeOnTrack(selectedMedia(), Project.TrackKind.VIDEO));
        for (Button b : List.of(music, over)) { b.setFocusTraversable(false); b.getStyleClass().add("secundario"); }
        HBox place = new HBox(6, music, over);
        place.setVisible(false);
        place.setManaged(false); // ficam na barra de ícones da esquerda
        VBox box = new VBox(10, head, mediaList, tools, place,
                hint("Os arquivos de mídia nunca são alterados."));
        box.setPadding(new Insets(12));
        box.setMinWidth(170);
        box.getStyleClass().add("lateral");
        return box;
    }

    private Node buildTimelinePane() {
        // esquerda: ferramentas · meio: tocar e tempo · direita: faixa e zoom (como nos editores de vídeo do Windows)
        Button zoomOut = iconText("−", "Afastar", "Afastar (zoom −)"), zoomIn = iconText("+", "Aproximar (Ctrl+roda do mouse também)", "Aproximar (zoom +)");
        Button fitB = iconText("Tudo", "Ajustar à tela: mostra a montagem inteira", "Ajustar à tela");
        zoomOut.setOnAction(e -> timelineView.zoom(1 / 1.5));
        zoomIn.setOnAction(e -> timelineView.zoom(1.5));
        fitB.setOnAction(e -> timelineView.fit());
        javafx.scene.control.MenuButton addTrackB = new javafx.scene.control.MenuButton("Faixa", Icons.icon(Icons.ADD));
        addTrackB.setTooltip(new Tooltip("Nova faixa. Botão direito no nome de uma faixa: volume, renomear e mais"));
        MenuItem addAudio = new MenuItem("Nova faixa de áudio (música)");
        addAudio.setOnAction(e -> addTrack(Project.TrackKind.AUDIO));
        MenuItem addVideo = new MenuItem("Nova faixa de vídeo (por cima)");
        addVideo.setOnAction(e -> addTrack(Project.TrackKind.VIDEO));
        addTrackB.getItems().addAll(addAudio, addVideo);
        addTrackB.setOnShown(e -> { if (addTrackB.getContextMenu() != null) theme.apply(addTrackB.getContextMenu().getScene().getRoot()); });

        HBox tools = new HBox(2,
                keyButton(Icons.CUT, "Dividir no cursor", this::splitAtCursor, "Dividir no cursor"),
                keyButton(Icons.DELETE, "Apagar o selecionado", this::deleteSelected, "Apagar o selecionado"));
        tools.setAlignment(Pos.CENTER_LEFT);

        playButton.getStyleClass().add("tocar");
        playButton.setOnAction(e -> player.togglePlay());
        playButton.setTooltip(keys.tip("Tocar / pausar", "Tocar / pausar"));
        updatePlayIcon();
        Button toStart = keyButton(Icons.TO_START, "Ir para o início", () -> seekTo(0), "Início");
        Button prevCut = keyButton(Icons.PREV_CUT, "Corte anterior", () -> jumpCut(-1), "Corte anterior");
        Button nextCut = keyButton(Icons.NEXT_CUT, "Próximo corte", () -> jumpCut(1), "Próximo corte");
        timeLabel.getStyleClass().add("tempo");
        sourceLabel.getStyleClass().add("dica");
        HBox transport = new HBox(6, toStart, prevCut, playButton, nextCut, gap(6), timeLabel);
        transport.setAlignment(Pos.CENTER);
        transport.setMaxWidth(Region.USE_PREF_SIZE);

        HBox right = new HBox(4, sourceLabel, gap(8), addTrackB, gap(4), zoomOut, zoomIn, fitB);
        right.setAlignment(Pos.CENTER_RIGHT);
        for (Node n : List.of(zoomOut, zoomIn, fitB, addTrackB)) n.setFocusTraversable(false);

        BorderPane head = new BorderPane(transport, null, right, null, tools);
        BorderPane.setAlignment(transport, Pos.CENTER);
        head.setPadding(new Insets(6, 10, 4, 10));
        VBox.setVgrow(timelineView, Priority.ALWAYS);
        VBox box = new VBox(head, timelineView);
        box.setMinHeight(150);
        box.getStyleClass().add("area-timeline");
        return box;
    }

    private Button iconText(String text, String tip, String shortcut) {
        Button b = new Button(text);
        b.setTooltip(keys.tip(tip, shortcut));
        return b;
    }


    // ---------------------------------------------------------------- barras de ícones (esquerda e direita)

    private final List<Button> leftRail = new ArrayList<>(), rightRail = new ArrayList<>();
    private Button mediaRailB;

    private Button railButton(String icon, String text, String tip, Runnable r) {
        Label l = new Label(text);
        l.getStyleClass().add("trilho-texto");
        VBox g = new VBox(3, Icons.icon(icon), l);
        g.setAlignment(Pos.CENTER);
        Button b = new Button(null, g);
        b.getStyleClass().add("trilho-botao");
        b.setTooltip(new Tooltip(tip));
        b.setOnAction(e -> r.run());
        b.setFocusTraversable(false);
        return b;
    }

    private Node buildLeftRail() {
        mediaRailB = railButton(Icons.MOVIE, "Mídia", "Sua mídia: mostrar ou esconder a biblioteca", () -> togglePane("verBiblioteca"));
        Button music = railButton(Icons.MUSIC, "Música", "Pôr a mídia escolhida como música, a partir do cursor", () -> placeFromRail(Project.TrackKind.AUDIO));
        Button over = railButton(Icons.LAYERS, "Por cima", "Pôr a mídia escolhida por cima do vídeo, a partir do cursor", () -> placeFromRail(Project.TrackKind.VIDEO));
        Button text = railButton(Icons.TEXT, "Texto", "Nova legenda no cursor", () -> { showDetails(1); addCaptionAtCursor(); });
        Button rec = railButton(Icons.RECORD, "Gravar", "Gravador de tela e live: em breve", () -> {});
        rec.setDisable(true);
        leftRail.addAll(List.of(mediaRailB, music, over, text, rec));
        VBox rail = new VBox(4);
        rail.getChildren().addAll(leftRail);
        rail.setPadding(new Insets(8, 4, 8, 4));
        rail.getStyleClass().add("trilho");
        updateRails();
        return rail;
    }

    private void placeFromRail(Project.TrackKind kind) {
        if (selectedMedia() == null) {
            if (!PREFS.getBoolean("verBiblioteca", true)) togglePane("verBiblioteca");
            setStatus("Escolha uma mídia na biblioteca e clique de novo em " + (kind == Project.TrackKind.AUDIO ? "Música" : "Por cima"));
            return;
        }
        placeOnTrack(selectedMedia(), kind);
    }

    private Node buildRightRail() {
        String[][] items = {{Icons.LIST, "Trechos"}, {Icons.CAPTIONS, "Legendas"}, {Icons.CODE, "JSON"}, {Icons.HISTORY, "Mudanças"}, {Icons.SPARK, "Claude"}};
        for (int i = 0; i < items.length; i++) {
            int tab = i;
            rightRail.add(railButton(items[i][0], items[i][1], items[i][1] + ": clique de novo para esconder o painel", () -> railTab(tab)));
        }
        tabs.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> updateRails());
        VBox rail = new VBox(4);
        rail.getChildren().addAll(rightRail);
        rail.setPadding(new Insets(8, 4, 8, 4));
        rail.getStyleClass().add("trilho");
        updateRails();
        return rail;
    }

    /** Ícone da direita: abre o painel naquela aba; clicar na aba que já está aberta esconde o painel. */
    private void railTab(int tab) {
        boolean open = PREFS.getBoolean("verDetalhes", true);
        if (open && tabs.getSelectionModel().getSelectedIndex() == tab) togglePane("verDetalhes");
        else showDetails(tab);
    }

    private void showDetails(int tab) {
        if (!PREFS.getBoolean("verDetalhes", true)) togglePane("verDetalhes");
        tabs.getSelectionModel().select(tab);
        updateRails();
    }

    private void updateRails() {
        boolean lib = PREFS.getBoolean("verBiblioteca", true), det = PREFS.getBoolean("verDetalhes", true);
        if (mediaRailB != null) mediaRailB.pseudoClassStateChanged(ATIVO, lib);
        for (int i = 0; i < rightRail.size(); i++)
            rightRail.get(i).pseudoClassStateChanged(ATIVO, det && tabs.getSelectionModel().getSelectedIndex() == i);
    }

    private static final javafx.css.PseudoClass ATIVO = javafx.css.PseudoClass.getPseudoClass("ativo");

    private Node buildPreview() {
        emptyHint.getStyleClass().add("vazio");
        emptyHint.setVisible(false);
        StackPane video = new StackPane(mediaView, captionOverlay, emptyHint);
        layers = new LayerPlayer(video, 1); // camadas extras entre o vídeo principal e a legenda
        video.getStyleClass().add("video");
        video.setMinSize(320, 180);
        mediaView.setPreserveRatio(true);
        mediaView.fitWidthProperty().bind(video.widthProperty());
        mediaView.fitHeightProperty().bind(video.heightProperty());
        captionOverlay.getStyleClass().add("legenda");
        captionOverlay.setVisible(false);
        captionOverlay.setWrapText(true);
        StackPane.setAlignment(captionOverlay, Pos.BOTTOM_CENTER);
        StackPane.setMargin(captionOverlay, new Insets(0, 40, 28, 40));
        VBox.setVgrow(video, Priority.ALWAYS);

        timelineView.setOnSeek(ms -> player.seek(ms));
        timelineView.setOnClipClicked(id -> { tabs.getSelectionModel().select(0); selectClip(id); });
        timelineView.setOnCaptionClicked(id -> { tabs.getSelectionModel().select(1); selectCaption(id); });
        timelineView.setOnTrackToggle(this::toggleTrack);
        timelineView.setOnTrackMenu(this::trackMenu);
        timelineView.setOnEdit(this::dragEdit);
        timelineView.setOnDragInfo(this::setStatus);

        // a prévia fica solta no fundo, como nos editores de vídeo do Windows; os controles ficam na barra da timeline
        StackPane center = new StackPane(video);
        center.setPadding(new Insets(10, 10, 6, 10));
        center.getStyleClass().add("area-previa");
        center.setMinWidth(360);
        return center;
    }

    private Node buildSide() {
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().addAll(
                new Tab("Trechos", buildClipPanel()),
                new Tab("Legendas", buildCaptionPanel()),
                new Tab("JSON", buildJsonPanel()),
                new Tab("Mudanças", buildChangePanel()),
                new Tab("Claude", claude.node()));
        tabs.getSelectionModel().select(Math.min(PREFS.getInt("aba", 0), tabs.getTabs().size() - 1));
        tabs.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> PREFS.putInt("aba", b.intValue()));
        tabs.setMinWidth(300);
        tabs.getStyleClass().addAll("lateral", "sem-abas"); // as abas são escolhidas pelos ícones da direita
        return tabs;
    }

    private Node buildClipPanel() {
        clipList.setPrefHeight(170);
        clipList.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> { if (clipList.isFocused()) lastSelection = "clip"; fillClipForm(); });
        GridPane form = grid();
        form.addRow(0, new Label("Entrada"), clipIn, unit("ms no original"));
        form.addRow(1, new Label("Saída"), clipOut, unit("ms no original"));
        form.addRow(2, new Label("Nome"), clipLabel);
        form.addRow(3, new Label("Na timeline"), clipStart, unit("ms (música, vídeo por cima)"));
        form.addRow(4, new Label("Volume"), clipVol, unit("% (100 = original)"));
        clipStart.setTooltip(new Tooltip("Onde o trecho começa na timeline. Na faixa principal a posição é a ordem da lista."));
        autoApply(this::applyClipForm, clipIn, clipOut, clipLabel, clipStart, clipVol);
        HBox tools = new HBox(2,
                keyButton(Icons.MARK_IN, "Entrada do trecho = cursor: corta o começo", () -> clipFromCursor(true), "Entrada do trecho = cursor"),
                keyButton(Icons.MARK_OUT, "Saída do trecho = cursor: corta o fim", () -> clipFromCursor(false), "Saída do trecho = cursor"),
                keyButton(Icons.CUT, "Dividir no cursor", this::splitAtCursor, "Dividir no cursor"),
                keyButton(Icons.UP, "Mover para antes", () -> moveClip(-1), "Mover trecho para antes"),
                keyButton(Icons.DOWN, "Mover para depois", () -> moveClip(1), "Mover trecho para depois"),
                keyButton(Icons.DELETE, "Excluir trecho: a mídia não é apagada", this::deleteClip, "Apagar o selecionado"));
        VBox box = new VBox(10, section("TRECHOS NA ORDEM DA TIMELINE"), clipList, tools, form,
                hint("Enter ou sair do campo aplica."));
        box.setPadding(new Insets(12));
        return scroll(box);
    }

    private Node buildCaptionPanel() {
        captionList.setPrefHeight(150);
        captionList.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> { if (captionList.isFocused()) lastSelection = "caption"; fillCaptionForm(); });
        capText.setPrefRowCount(3);
        capText.setWrapText(true);
        GridPane form = grid();
        form.addRow(0, new Label("Trecho"), capClip);
        form.addRow(1, new Label("Início"), capStart, unit("ms no trecho"));
        form.addRow(2, new Label("Fim"), capEnd, unit("ms no trecho"));
        form.add(capText, 0, 3, 3, 1);
        autoApply(this::applyCaptionForm, capStart, capEnd, capText);
        capClip.setOnAction(e -> { if (!filling) applyCaptionForm(); });
        capText.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER && !e.isShiftDown()) { applyCaptionForm(); e.consume(); }
        });
        HBox tools = new HBox(2,
                keyButton(Icons.ADD, "Nova legenda de 2 s no cursor", this::addCaptionAtCursor, "Nova legenda no cursor"),
                iconButton(Icons.AT_CURSOR, "Legenda começa no cursor (mantém a duração)", this::captionStartAtCursor),
                keyButton(Icons.DELETE, "Excluir legenda", this::deleteCaption, "Apagar o selecionado"));
        VBox box = new VBox(10, section("LEGENDAS"), captionList, tools, form,
                hint("Tempos contados do início do trecho. Enter aplica; Shift+Enter quebra a linha."));
        box.setPadding(new Insets(12));
        return scroll(box);
    }

    private Node buildJsonPanel() {
        jsonArea.getStyleClass().add("codigo");
        jsonArea.setWrapText(false);
        jsonArea.textProperty().addListener((o, a, b) -> {
            if (jsonArea.isFocused()) { jsonTouched = true; jsonHint.setText("Mudanças não aplicadas"); }
        });
        VBox.setVgrow(jsonArea, Priority.ALWAYS);
        Button apply = new Button("Aplicar JSON");
        apply.getStyleClass().add("secundario");
        apply.setOnAction(e -> applyJson());
        Button reset = new Button("Descartar");
        reset.setOnAction(e -> { jsonTouched = false; refreshJson(); });
        jsonHint.getStyleClass().add("dica");
        HBox row = new HBox(6, apply, reset, jsonHint);
        row.setAlignment(Pos.CENTER_LEFT);
        VBox box = new VBox(10, section("O MESMO JSON QUE A IA ESCREVE"), jsonArea, row);
        box.setPadding(new Insets(12));
        return box;
    }

    private Node buildChangePanel() {
        VBox.setVgrow(changeLog, Priority.ALWAYS);
        Button clear = new Button("Limpar");
        clear.setOnAction(e -> changeLog.getItems().clear());
        VBox box = new VBox(10, section("O QUE MUDOU, POR VOCÊ OU FORA DO EDITOR"), changeLog, clear);
        box.setPadding(new Insets(12));
        return box;
    }

    private Node buildFooter() {
        problemList.setPrefHeight(110);
        problemList.setPlaceholder(new Label("Sem problemas"));
        problemList.setCellFactory(lv -> new ListCell<>() {
            @Override protected void updateItem(Problem p, boolean empty) {
                super.updateItem(p, empty);
                getStyleClass().removeAll("erro", "aviso");
                if (empty || p == null) { setText(null); return; }
                setText(p.toString());
                getStyleClass().add(p.isError() ? "erro" : "aviso");
            }
        });
        problemList.getSelectionModel().selectedItemProperty().addListener((o, a, p) -> {
            if (p == null) return;
            String id = idIn(p.where());
            if (id == null) return;
            if (p.where().contains("clips")) { tabs.getSelectionModel().select(0); selectClip(id); }
            else if (p.where().startsWith("captions")) { tabs.getSelectionModel().select(1); selectCaption(id); }
            else if (p.where().startsWith("media")) showLibrary();
        });
        problemsBox.getChildren().add(problemList);
        problemsBox.setPadding(new Insets(0, 12, 8, 12));
        setProblemsOpen(false);

        statusLabel.getStyleClass().add("status");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        footer.getChildren().addAll(problemIcon, problemSummary, spacer, statusLabel);
        footer.getStyleClass().add("rodape");
        footer.setCursor(javafx.scene.Cursor.HAND);
        footer.setOnMouseClicked(e -> setProblemsOpen(!problemsOpen));
        Tooltip.install(footer, new Tooltip("Clique para mostrar ou esconder a lista de problemas"));
        updateProblemSummary();
        return new VBox(problemsBox, footer);
    }

    private void setProblemsOpen(boolean open) {
        problemsOpen = open;
        problemsBox.setVisible(open);
        problemsBox.setManaged(open);
    }

    private void updateProblemSummary() {
        long errors = problems.stream().filter(Problem::isError).count();
        long warnings = problems.size() - errors;
        problemIcon.getChildren().setAll(Icons.icon(errors + warnings == 0 ? Icons.CHECK : Icons.WARN));
        problemIcon.setScaleX(0.7);
        problemIcon.setScaleY(0.7);
        footer.getStyleClass().remove("com-erro");
        if (errors > 0) footer.getStyleClass().add("com-erro");
        problemSummary.setText(errors + warnings == 0 ? "Sem problemas"
                : (errors > 0 ? errors + (errors == 1 ? " erro" : " erros") : "")
                + (errors > 0 && warnings > 0 ? " · " : "")
                + (warnings > 0 ? warnings + (warnings == 1 ? " aviso" : " avisos") : ""));
        if (errors > 0) setProblemsOpen(true);
        else if (errors + warnings == 0) setProblemsOpen(false);
    }

    /** Logo temporária: versão clara no tema escuro e escura no tema claro. */
    final List<javafx.scene.image.ImageView> logos = new ArrayList<>();

    javafx.scene.image.ImageView logoView(double size) {
        javafx.scene.image.ImageView v = new javafx.scene.image.ImageView();
        v.setFitWidth(size);
        v.setFitHeight(size);
        v.setPreserveRatio(true);
        v.setSmooth(true);
        logos.add(v);
        updateLogo(v);
        return v;
    }

    private void updateLogo(javafx.scene.image.ImageView v) {
        String res = theme.dark() ? "/logo-claro.png" : "/logo-escuro.png";
        v.setImage(new javafx.scene.image.Image(getClass().getResource(res).toExternalForm()));
    }

    void applyTheme() {
        for (javafx.scene.image.ImageView v : logos) updateLogo(v);
        if (rootNode != null) theme.apply(rootNode);
        if (exportStage != null && exportStage.getScene() != null) theme.apply(exportStage.getScene().getRoot());
        timelineView.setTheme(theme);
    }

    private void updatePlayIcon() {
        Node n = Icons.icon(player != null && player.isPlaying() ? Icons.PAUSE : Icons.PLAY);
        playButton.setGraphic(n);
        mediaCache.setHold(player != null && player.isPlaying());
        if (layers != null && player != null && project != null) {
            if (!player.isPlaying()) layers.pauseAll();
            layers.update(player.positionMs(), player.isPlaying());
        }
    }

    // ---------------------------------------------------------------- abrir / recarregar

    void chooseAndOpen() {
        if (!confirmDiscard("Abrir outro projeto?")) return;
        FileChooser fc = new FileChooser();
        fc.setTitle("Abrir projeto NewzEditor");
        fc.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Projeto NewzEditor", "*.newz.json", "*.json"),
                new FileChooser.ExtensionFilter("Todos os arquivos", "*.*"));
        File last = new File(PREFS.get("ultimaPasta", System.getProperty("user.home")));
        if (last.isDirectory()) fc.setInitialDirectory(last);
        File f = fc.showOpenDialog(stage);
        if (f != null) open(f.toPath());
    }

    /** Abre (ou reabre) o projeto do disco. */
    void open(Path f) {
        f = f.toAbsolutePath().normalize();
        String text;
        try {
            text = readText(f);
        } catch (IOException e) {
            alert(Alert.AlertType.ERROR, "Não consegui ler o arquivo", e.getMessage());
            return;
        }
        List<Problem> parse = new ArrayList<>();
        Project p = ProjectFile.parse(text, parse);
        if (p == null) {
            alert(Alert.AlertType.ERROR, "O projeto não pôde ser aberto",
                    String.join("\n", parse.stream().map(Problem::toString).toList()));
            return;
        }
        boolean sameFile = f.equals(file);
        Project before = sameFile ? project : null;
        file = f;
        diskText = text;
        project = p;
        dirty = false;
        undo.clear();
        redo.clear();
        jsonTouched = false;
        if (!AutoTest.running) PREFS.put("ultimaPasta", f.getParent().toString());
        addRecent(f);
        showEditor();
        startWatching();
        claude.setProject(file);
        setStatus((sameFile ? "Recarregado" : "Aberto") + " às " + LocalTime.now().format(HOUR)
                + " · mudanças feitas fora do editor aparecem sozinhas");
        log(sameFile ? "Recarregado do disco" : "Aberto: " + f.getFileName(), before == null ? List.of() : ProjectDiff.describe(before, p));
        refreshAll(parse);
        if (!sameFile) player.seek(0);
        offerMissingMediaSearch();
    }

    private void startWatching() {
        if (watcher != null) watcher.close();
        try {
            watcher = new ProjectWatcher(file, this::onExternalChange);
        } catch (IOException e) {
            watcher = null;
            setStatus("Aviso: não vou perceber mudanças feitas fora do editor (" + e.getMessage() + ")");
        }
    }

    /** O arquivo mudou no disco: normalmente o Claude (ou o GPT via você) editou o projeto. */
    void onExternalChange() {
        if (file == null) return;
        String text;
        try { text = readText(file); } catch (IOException e) { return; }
        if (text.equals(diskText)) return; // eco da nossa própria gravação
        List<Problem> parse = new ArrayList<>();
        Project incoming = ProjectFile.parse(text, parse);
        if (incoming == null) {
            setStatus("O arquivo foi alterado fora do editor, mas o JSON tem erro. Mantive a versão aberta.");
            problems = parse;
            problemList.setItems(FXCollections.observableArrayList(parse));
            updateProblemSummary();
            return;
        }
        List<String> diff = ProjectDiff.describe(project, incoming);
        if (dirty) {
            Alert a = new Alert(Alert.AlertType.CONFIRMATION);
            a.setTitle("Projeto alterado fora do editor");
            a.setHeaderText("O arquivo mudou no disco (talvez o Claude tenha editado), e você tem mudanças não salvas.");
            a.setContentText("Mudanças no arquivo:\n• " + String.join("\n• ", diff));
            ButtonType load = new ButtonType("Usar a versão do disco", ButtonBar.ButtonData.OK_DONE);
            ButtonType keep = new ButtonType("Manter as minhas", ButtonBar.ButtonData.CANCEL_CLOSE);
            a.getButtonTypes().setAll(load, keep);
            styleDialog(a);
            if (a.showAndWait().orElse(keep) != load) {
                diskText = text; // não perguntar de novo pela mesma versão
                log("Mudança externa ignorada (você manteve as suas)", diff);
                return;
            }
        }
        long pos = player.positionMs();
        diskText = text;
        project = incoming;
        dirty = false;
        undo.clear();
        redo.clear();
        jsonTouched = false;
        log("Alterado fora do editor", diff);
        claude.projectChanged(incoming.createdBy == null || incoming.createdBy.isBlank() ? "outro programa" : incoming.createdBy, diff);
        tabs.getSelectionModel().select(claude.active() ? 4 : 3);
        refreshAll(parse);
        player.seek(pos);
        setStatus("Recarregado: o arquivo foi alterado fora do editor às " + LocalTime.now().format(HOUR));
    }

    // ---------------------------------------------------------------- atualizar a tela

    void refreshAll(List<Problem> parseProblems) {
        List<Problem> all = new ArrayList<>(parseProblems);
        all.addAll(ProjectValidator.validate(project, file.getParent(), probe));
        problems = all;
        problemList.setItems(FXCollections.observableArrayList(problems));
        updateProblemSummary();

        Set<String> bad = new HashSet<>();
        for (Problem p : problems) if (p.isError()) { String id = idIn(p.where()); if (id != null) bad.add(id); }
        soloTracks.removeIf(id -> project.track(id) == null);
        timelineView.setProject(project, file.getParent(), bad, soloTracks);
        layers.setProject(project, file.getParent(), soloTracks);
        player.setProject(project, file.getParent());

        filling = true;
        Timeline tl = new Timeline(project);
        int ci = clipList.getSelectionModel().getSelectedIndex();
        List<String> clipItems = new ArrayList<>();
        clipRows = new ArrayList<>(project.clips);
        for (int i = 0; i < project.clips.size(); i++) {
            Project.Clip c = project.clips.get(i);
            clipItems.add((bad.contains(c.id) ? "⚠ " : "") + c.id + (c.label != null ? " · " + c.label : "")
                    + "    " + Main.fmt(tl.clipStartMs(i)) + " → " + Main.fmt(tl.clipEndMs(i)));
        }
        for (Project.Track t : project.extraTracks())
            for (Project.Clip c : t.clips) {
                clipRows.add(c);
                long s = c.timelineStartMs == null ? 0 : c.timelineStartMs;
                clipItems.add((bad.contains(c.id) ? "⚠ " : "") + "[" + t.id.toUpperCase(java.util.Locale.ROOT) + "] " + c.id
                        + (c.label != null ? " · " + c.label : "") + "    " + Main.fmt(s) + " → " + Main.fmt(s + c.durationMs()));
            }
        clipList.setItems(FXCollections.observableArrayList(clipItems));
        if (!clipItems.isEmpty()) clipList.getSelectionModel().select(Math.max(0, Math.min(ci, clipItems.size() - 1)));

        int ki = captionList.getSelectionModel().getSelectedIndex();
        List<String> capItems = new ArrayList<>();
        for (Project.Caption c : project.captions) {
            long s = tl.captionStartMs(c);
            capItems.add((bad.contains(c.id) ? "⚠ " : "") + (s < 0 ? "?" : Main.fmt(s)) + "  " + c.text);
        }
        captionList.setItems(FXCollections.observableArrayList(capItems));
        if (!capItems.isEmpty()) captionList.getSelectionModel().select(Math.max(0, Math.min(ki, capItems.size() - 1)));
        capClip.setItems(FXCollections.observableArrayList(project.allClips().stream().map(c -> c.id).toList()));
        filling = false;
        fillClipForm();
        fillCaptionForm();

        List<String> mediaItems = new ArrayList<>();
        for (Project.Media m : project.media) {
            Path f = MediaPaths.portabilityIssue(m.path) == null ? MediaPaths.resolve(file.getParent(), m.path) : null;
            boolean ok = f != null && Files.isRegularFile(f);
            mediaItems.add((ok ? "✓  " : "✗  não encontrada · ") + m.path
                    + (m.durationMs != null ? "   " + Main.fmt(m.durationMs) : ""));
        }
        mediaList.setItems(FXCollections.observableArrayList(mediaItems));
        if (mediaList.getSelectionModel().isEmpty() && !mediaItems.isEmpty()) mediaList.getSelectionModel().select(0);

        refreshJson();
        updateTitle();
        emptyHint.setVisible(project.clips.isEmpty());
        mediaView.setVisible(!project.clips.isEmpty());
        onPosition(player.positionMs());
    }

    void refreshJson() {
        if (jsonTouched) return;
        jsonArea.setText(project == null ? "" : ProjectFile.toJson(project));
        jsonHint.setText("");
    }

    private void updateTitle() {
        String name = file == null ? "" : file.getFileName().toString();
        fileLabel.setText(project != null && project.title != null ? project.title : name);
        savedLabel.setText(dirty ? "não salvo" : "salvo");
        savedLabel.getStyleClass().remove("nao-salvo");
        if (dirty) savedLabel.getStyleClass().add("nao-salvo");
        stage.setTitle((dirty ? "• " : "") + "NewzEditor — " + name);
    }

    void onPosition(long ms) {
        if (project == null) return;
        Timeline tl = new Timeline(project);
        timeLabel.setText(Main.fmt(ms) + " / " + Main.fmt(tl.totalMs()));
        timelineView.setPosition(ms);
        if (layers != null) layers.update(ms, player.isPlaying());
        Timeline.Position pos = tl.locate(ms);
        sourceLabel.setText(pos == null ? "" : project.clips.get(pos.clipIndex()).id + " · original " + Main.fmt(pos.sourceMs()));
        String text = captionTextAt(ms);
        captionOverlay.setText(text == null ? "" : text);
        captionOverlay.setVisible(text != null);
    }

    /** Legenda visível num instante da timeline (a última da lista vence se houver sobreposição). */
    String captionTextAt(long ms) {
        Timeline tl = new Timeline(project);
        String text = null;
        for (Project.Caption c : project.captions) {
            long s = tl.captionStartMs(c), e = tl.captionEndMs(c);
            if (s >= 0 && ms >= s && ms < e) text = c.text;
        }
        return text;
    }

    // ---------------------------------------------------------------- edição

    /** Toda edição passa por aqui: guarda o desfazer, marca como não salvo e atualiza a tela. */
    void edit(String what, Runnable change) {
        if (project == null) return;
        undo.push(ProjectFile.toJson(project));
        if (undo.size() > 100) undo.removeLast();
        redo.clear();
        Project before = ProjectFile.copy(project);
        change.run();
        dirty = true;
        jsonTouched = false;
        log("Você: " + what, ProjectDiff.describe(before, project));
        refreshAll(List.of());
    }

    void undo() {
        if (project == null) return;
        if (undo.isEmpty()) { setStatus("Nada para desfazer"); return; }
        redo.push(ProjectFile.toJson(project));
        restore(undo.pop(), "Desfeito");
    }

    void redo() {
        if (project == null) return;
        if (redo.isEmpty()) { setStatus("Nada para refazer"); return; }
        undo.push(ProjectFile.toJson(project));
        restore(redo.pop(), "Refeito");
    }

    private void restore(String json, String what) {
        Project before = project;
        project = ProjectFile.parse(json, new ArrayList<>());
        dirty = true;
        jsonTouched = false;
        log(what, ProjectDiff.describe(before, project));
        refreshAll(List.of());
        setStatus(what + " · " + (undo.size()) + " para desfazer, " + redo.size() + " para refazer");
    }

    private Project.Clip selectedClip() {
        int i = clipList.getSelectionModel().getSelectedIndex();
        return project == null || i < 0 || i >= clipRows.size() ? null : clipRows.get(i);
    }

    /** Faixa travada: não deixa mudar os trechos dela. */
    private boolean locked(Project.Clip c) {
        Project.Track t = c == null ? null : project.trackOf(c);
        if (t == null || !t.locked) return false;
        setStatus("A faixa " + t.id.toUpperCase(java.util.Locale.ROOT) + " está travada (cadeado no cabeçalho da timeline)");
        return true;
    }

    private Project.Caption selectedCaption() {
        int i = captionList.getSelectionModel().getSelectedIndex();
        return project == null || i < 0 || i >= project.captions.size() ? null : project.captions.get(i);
    }

    private Project.Caption caption(String id) {
        if (project == null || id == null) return null;
        for (Project.Caption c : project.captions) if (c.id.equals(id)) return c;
        return null;
    }

    void selectClip(String id) {
        lastSelection = "clip";
        int i = -1;
        for (int k = 0; k < clipRows.size(); k++) if (clipRows.get(k).id.equals(id)) i = k;
        if (i >= 0) { clipList.getSelectionModel().select(i); clipList.scrollTo(i); }
    }

    void selectCaption(String id) {
        lastSelection = "caption";
        for (int i = 0; i < project.captions.size(); i++)
            if (project.captions.get(i).id.equals(id)) { captionList.getSelectionModel().select(i); captionList.scrollTo(i); }
    }

    private void fillClipForm() {
        if (filling) return;
        Project.Clip c = selectedClip();
        formClipId = c == null ? null : c.id;
        timelineView.setSelectedClip(formClipId);
        clipIn.setText(c == null ? "" : String.valueOf(c.sourceInMs));
        clipOut.setText(c == null ? "" : String.valueOf(c.sourceOutMs));
        clipLabel.setText(c == null || c.label == null ? "" : c.label);
        boolean extra = c != null && c.timelineStartMs != null;
        clipStart.setText(extra ? String.valueOf(c.timelineStartMs) : "");
        clipStart.setDisable(!extra);
        clipStart.setPromptText(c != null && !extra ? "ordem da lista" : "");
        clipVol.setText(c == null ? "" : String.valueOf(Math.round((c.volume == null ? 1 : c.volume) * 100)));
        if (c != null && project.trackOf(c) != null) timelineView.selectTrack(project.trackOf(c).id);
    }

    /** Aplica o formulário ao trecho que estava nele (não ao selecionado agora). */
    private void applyClipForm() {
        if (filling || project == null) return;
        Project.Clip c = project.clip(formClipId);
        if (c == null) return;
        Long in = parseMs(clipIn, "Entrada"), out = parseMs(clipOut, "Saída");
        if (in == null || out == null) return;
        String label = clipLabel.getText().isBlank() ? null : clipLabel.getText().trim();
        Long start = c.timelineStartMs;
        if (c.timelineStartMs != null) { start = parseMs(clipStart, "Na timeline"); if (start == null) return; }
        Double vol;
        try {
            double pct = Double.parseDouble(clipVol.getText().trim().replace(',', '.').replace("%", ""));
            if (pct < 0 || pct > 200) { setStatus("Volume: de 0 a 200 %"); return; }
            vol = Math.abs(pct - 100) < 0.01 ? null : pct / 100.0;
        } catch (NumberFormatException e) {
            if (!clipVol.getText().isBlank()) { setStatus("Volume: use um número de 0 a 200 (%)"); return; }
            vol = null;
        }
        Long fStart = start;
        Double fVol = vol;
        if (in == c.sourceInMs && out == c.sourceOutMs && Objects.equals(label, c.label)
                && Objects.equals(fStart, c.timelineStartMs) && Objects.equals(fVol, c.volume)) return;
        if (locked(c)) { fillClipForm(); return; }
        edit("ajustou o trecho " + c.id, () -> { c.sourceInMs = in; c.sourceOutMs = out; c.label = label; c.timelineStartMs = fStart; c.volume = fVol; });
    }

    /** I / O: corta o começo ou o fim do trecho que está sob o cursor. */
    private void clipFromCursor(boolean entrada) {
        if (project == null) return;
        Timeline.Position pos = new Timeline(project).locate(player.positionMs());
        if (pos == null) return;
        Project.Clip c = project.clips.get(pos.clipIndex());
        long src = pos.sourceMs();
        if (src <= c.sourceInMs || src >= c.sourceOutMs) { setStatus("Coloque o cursor no meio de um trecho"); return; }
        if (locked(c)) return;
        selectClip(c.id);
        edit((entrada ? "entrada" : "saída") + " do trecho " + c.id + " no cursor", () -> {
            if (entrada) c.sourceInMs = src; else c.sourceOutMs = src;
        });
        selectClip(c.id);
        // depois de cortar o começo, o cursor fica no novo início do trecho
        if (entrada) seekTo(new Timeline(project).clipStartMs(project.clipIndex(c.id)));
        setStatus((entrada ? "Começo" : "Fim") + " do trecho " + c.id + " cortado no cursor · Ctrl+Z desfaz");
    }

    private void splitAtCursor() {
        if (project == null) return;
        Timeline tl = new Timeline(project);
        Timeline.Position pos = tl.locate(player.positionMs());
        if (pos == null) return;
        Project.Clip c = project.clips.get(pos.clipIndex());
        if (pos.sourceMs() <= c.sourceInMs || pos.sourceMs() >= c.sourceOutMs) { setStatus("Coloque o cursor no meio de um trecho"); return; }
        if (locked(c)) return;
        String newId = nextId("c", project.allClips().stream().map(x -> x.id).toList());
        long cut = pos.sourceMs();
        long cutInClip = cut - c.sourceInMs;
        edit("dividiu o trecho " + c.id, () -> {
            Project.Clip n = new Project.Clip();
            n.id = newId; n.mediaId = c.mediaId; n.sourceInMs = cut; n.sourceOutMs = c.sourceOutMs;
            c.sourceOutMs = cut;
            project.clips.add(pos.clipIndex() + 1, n);
            // legendas que começam depois do corte passam para o novo trecho, no mesmo instante
            for (Project.Caption cap : project.captions)
                if (cap.clipId.equals(c.id) && cap.startMs >= cutInClip) {
                    cap.clipId = newId; cap.startMs -= cutInClip; cap.endMs -= cutInClip;
                }
        });
        selectClip(newId);
    }

    private void deleteClip() {
        Project.Clip c = selectedClip();
        if (c == null || locked(c)) return;
        long caps = project.captions.stream().filter(x -> x.clipId.equals(c.id)).count();
        if (caps > 0 && !ask("Excluir o trecho " + c.id + "?", "As " + caps + " legenda(s) desse trecho também serão removidas.")) return;
        Project.Track from = project.trackOf(c);
        edit("excluiu o trecho " + c.id, () -> {
            from.clips.remove(c);
            project.captions.removeIf(x -> x.clipId.equals(c.id));
        });
    }

    /** Arrasto na timeline: confere numa cópia e, se der, faz a edição de verdade (com desfazer). */
    void dragEdit(ClipEdit.Op op) {
        if (project == null) return;
        Project test = ProjectFile.copy(project);
        String err = ClipEdit.apply(test, op);
        if (err != null) { setStatus("Não deu: " + err); return; }
        if (ProjectFile.toJson(test).equals(ProjectFile.toJson(project))) return; // soltou no mesmo lugar
        edit(ClipEdit.describe(op), () -> ClipEdit.apply(project, op));
        boolean caption = op.kind() == ClipEdit.Kind.CAP_MOVE || op.kind() == ClipEdit.Kind.CAP_IN || op.kind() == ClipEdit.Kind.CAP_OUT;
        if (caption) { tabs.getSelectionModel().select(1); selectCaption(op.id()); }
        else { tabs.getSelectionModel().select(0); selectClip(op.id()); }
        setStatus(ClipEdit.describe(op).substring(0, 1).toUpperCase() + ClipEdit.describe(op).substring(1) + undoHint());
    }

    /** " · Ctrl+Z desfaz", com a tecla que estiver configurada. */
    private String undoHint() {
        String k = keys.find("Desfazer").keys();
        return k.isBlank() ? "" : " · " + k + " desfaz";
    }

    private void moveClip(int dir) {
        Project.Clip c = selectedClip();
        if (c == null || locked(c)) return;
        if (project.clipIndex(c.id) < 0) { setStatus("Só os trechos da faixa principal mudam de ordem; nas outras faixas, mude \"Na timeline\""); return; }
        int i = project.clips.indexOf(c), j = i + dir;
        if (j < 0 || j >= project.clips.size()) return;
        edit("moveu o trecho " + c.id, () -> { project.clips.remove(i); project.clips.add(j, c); });
        clipList.getSelectionModel().select(j);
    }

    private void fillCaptionForm() {
        if (filling) return;
        filling = true;
        Project.Caption c = selectedCaption();
        formCaptionId = c == null ? null : c.id;
        timelineView.setSelectedCaption(formCaptionId);
        capClip.setValue(c == null ? null : c.clipId);
        capStart.setText(c == null ? "" : String.valueOf(c.startMs));
        capEnd.setText(c == null ? "" : String.valueOf(c.endMs));
        capText.setText(c == null ? "" : c.text);
        filling = false;
    }

    /** Aplica o formulário à legenda que estava nele (não à selecionada agora). */
    private void applyCaptionForm() {
        if (filling || project == null) return;
        Project.Caption c = caption(formCaptionId);
        if (c == null) return;
        Long s = parseMs(capStart, "Início"), e = parseMs(capEnd, "Fim");
        if (s == null || e == null) return;
        String clip = capClip.getValue(), text = capText.getText();
        if (clip == null || text.isBlank()) { setStatus("Escolha o trecho e escreva o texto"); return; }
        if (s == c.startMs && e == c.endMs && clip.equals(c.clipId) && text.equals(c.text)) return;
        edit("ajustou a legenda " + c.id, () -> { c.clipId = clip; c.startMs = s; c.endMs = e; c.text = text; });
    }

    private void captionStartAtCursor() {
        Project.Caption c = selectedCaption();
        if (c == null) return;
        Timeline tl = new Timeline(project);
        Timeline.Position pos = tl.locate(player.positionMs());
        if (pos == null) return;
        String clipId = project.clips.get(pos.clipIndex()).id;
        long start = player.positionMs() - tl.clipStartMs(pos.clipIndex());
        long dur = c.endMs - c.startMs;
        edit("legenda " + c.id + " no cursor", () -> { c.clipId = clipId; c.startMs = start; c.endMs = start + dur; });
    }

    private void addCaptionAtCursor() {
        if (project == null || project.clips.isEmpty()) return;
        Timeline tl = new Timeline(project);
        Timeline.Position pos = tl.locate(player.positionMs());
        String clipId = project.clips.get(pos.clipIndex()).id;
        long start = Math.min(player.positionMs(), tl.totalMs() - 1) - tl.clipStartMs(pos.clipIndex());
        long end = Math.min(start + 2000, tl.totalMs() - tl.clipStartMs(pos.clipIndex()));
        String id = nextId("t", project.captions.stream().map(x -> x.id).toList());
        edit("criou a legenda " + id, () -> {
            Project.Caption c = new Project.Caption();
            c.id = id; c.clipId = clipId; c.startMs = Math.max(0, start); c.endMs = Math.max(start + 1, end); c.text = "Nova legenda";
            project.captions.add(c);
        });
        tabs.getSelectionModel().select(1);
        selectCaption(id);
        capText.requestFocus();
        capText.selectAll();
    }

    private void deleteCaption() {
        Project.Caption c = selectedCaption();
        if (c == null) return;
        edit("excluiu a legenda " + c.id, () -> project.captions.remove(c));
    }

    private void applyJson() {
        List<Problem> parse = new ArrayList<>();
        Project p = ProjectFile.parse(jsonArea.getText(), parse);
        if (p == null || parse.stream().anyMatch(Problem::isError)) {
            problems = parse;
            problemList.setItems(FXCollections.observableArrayList(parse));
            updateProblemSummary();
            setStatus("O JSON tem erro: nada foi aplicado. Veja a lista de problemas.");
            return;
        }
        jsonTouched = false;
        edit("editou o JSON", () -> {
            project.title = p.title; project.createdBy = p.createdBy; project.notes = p.notes;
            project.output = p.output;
            project.media.clear(); project.media.addAll(p.media);
            project.clips.clear(); project.clips.addAll(p.clips);
            // faixa principal: mesmas opções; as outras faixas vêm do JSON, na mesma ordem de camadas
            Project.Track pm = p.main, m = project.main;
            m.id = pm.id; m.label = pm.label; m.muted = pm.muted; m.hidden = pm.hidden; m.locked = pm.locked; m.volume = pm.volume;
            project.tracks.clear();
            for (Project.Track t : p.tracks) project.tracks.add(t == pm ? m : t);
            project.captions.clear(); project.captions.addAll(p.captions);
        });
    }

    // ---------------------------------------------------------------- mídias

    private void relocateSelected() {
        int i = mediaList.getSelectionModel().getSelectedIndex();
        if (project == null || i < 0) return;
        Project.Media m = project.media.get(i);
        FileChooser fc = new FileChooser();
        fc.setTitle("Onde está " + m.path + "?");
        fc.setInitialDirectory(file.getParent().toFile());
        File f = fc.showOpenDialog(stage);
        if (f != null) relocate(m, f.toPath());
    }

    void relocate(Project.Media m, Path newFile) {
        importFile(newFile, (path, real) -> {
            OptionalLong dur = probe.durationMs(real);
            long size;
            try { size = Files.size(real); } catch (IOException e) { size = -1; }
            long finalSize = size;
            edit("relocalizou a mídia " + m.id, () -> {
                m.path = path;
                if (dur.isPresent()) m.durationMs = dur.getAsLong();
                if (finalSize >= 0) m.sizeBytes = finalSize;
            });
        });
    }

    /**
     * Traz um arquivo para o projeto. Se ele está fora da pasta do projeto, pergunta se copia para midia/
     * (cópia em segundo plano) ou se usa de onde está. done recebe o caminho do JSON e o arquivo real.
     */
    void importFile(Path f, java.util.function.BiConsumer<String, Path> done) {
        Path dir = file.getParent();
        boolean inside = ProjectStore.isInside(dir, f);
        ProjectStore.ImportMode mode = inside ? ProjectStore.ImportMode.COPY : askImportMode(f);
        if (mode == null) return;
        if (inside || mode == ProjectStore.ImportMode.KEEP) {
            try {
                done.accept(ProjectStore.importMedia(dir, f, mode), f);
            } catch (IOException e) {
                alert(Alert.AlertType.ERROR, "Não consegui usar o arquivo", e.getMessage());
            }
            return;
        }
        Path projectAtStart = file;
        setStatus("Copiando " + f.getFileName() + " para midia/…");
        Thread t = new Thread(() -> {
            try {
                String path = ProjectStore.importMedia(dir, f, mode);
                Path copied = MediaPaths.resolve(dir, path);
                javafx.application.Platform.runLater(() -> {
                    if (!projectAtStart.equals(file)) return; // trocou de projeto no meio da cópia
                    setStatus("Copiado para " + path + " (o original não foi alterado)");
                    done.accept(path, copied);
                });
            } catch (IOException e) {
                javafx.application.Platform.runLater(() -> alert(Alert.AlertType.ERROR, "Não consegui copiar o arquivo", e.getMessage()));
            }
        }, "newz-copia");
        t.setDaemon(true);
        t.start();
    }

    /** Arquivo fora do projeto: copiar para midia/ (recomendado) ou usar de onde está. null = cancelou. */
    private ProjectStore.ImportMode askImportMode(Path f) {
        if (AutoTest.running) return ProjectStore.ImportMode.COPY;
        String saved = PREFS.get("modoImportar", "");
        if (!saved.isEmpty()) return ProjectStore.ImportMode.valueOf(saved);
        Alert a = new Alert(Alert.AlertType.CONFIRMATION);
        a.setTitle("Arquivo fora do projeto");
        a.setHeaderText("Esse arquivo está fora da pasta do projeto");
        javafx.scene.control.CheckBox remember = new javafx.scene.control.CheckBox("Lembrar minha escolha");
        Label path = new Label(f.toString());
        path.getStyleClass().add("dica");
        path.setWrapText(true);
        Label why = new Label("Copiar deixa o projeto completo: dá para mover a pasta ou levar para outro PC. "
                + "Usar de onde está não ocupa espaço, mas o projeto só funciona neste computador. O original nunca é alterado.");
        why.setWrapText(true);
        VBox box = new VBox(10, path, why, remember);
        box.setPrefWidth(460);
        a.getDialogPane().setContent(box);
        ButtonType copy = new ButtonType("Copiar para o projeto", ButtonBar.ButtonData.OK_DONE);
        ButtonType keep = new ButtonType("Usar de onde está", ButtonBar.ButtonData.OTHER);
        ButtonType cancel = new ButtonType("Cancelar", ButtonBar.ButtonData.CANCEL_CLOSE);
        a.getButtonTypes().setAll(copy, keep, cancel);
        styleDialog(a);
        ButtonType r = a.showAndWait().orElse(cancel);
        if (r == cancel) return null;
        ProjectStore.ImportMode mode = r == copy ? ProjectStore.ImportMode.COPY : ProjectStore.ImportMode.KEEP;
        if (remember.isSelected()) PREFS.put("modoImportar", mode.name());
        return mode;
    }

    private void offerMissingMediaSearch() {
        boolean missing = problems.stream().anyMatch(p -> p.kind() == Problem.Kind.MEDIA_MISSING);
        if (missing) autoLocateMissing();
    }

    private void autoLocateMissing() {
        if (project == null) return;
        for (Project.Media m : project.media) {
            if (MediaPaths.portabilityIssue(m.path) != null) continue;
            if (Files.isRegularFile(MediaPaths.resolve(file.getParent(), m.path))) continue;
            List<Path> found = MediaLocator.find(file.getParent(), m.path, m.sizeBytes);
            if (found.isEmpty()) {
                alert(Alert.AlertType.INFORMATION, "Mídia não encontrada: " + m.path,
                        "Não achei esse arquivo perto do projeto. Na biblioteca (à esquerda), use Relocalizar para escolher onde ele está.");
                showLibrary();
                continue;
            }
            Path pick = found.get(0);
            if (ask("Mídia " + m.id + " mudou de pasta", "Era: " + m.path + "\nAchei: " + pick
                    + (found.size() > 1 ? "\n(" + found.size() + " arquivos com esse nome; usando o primeiro)" : "") + "\n\nUsar este arquivo?"))
                relocate(m, pick);
        }
    }

    private void addMedia() {
        if (project == null) return;
        FileChooser fc = new FileChooser();
        fc.setTitle("Adicionar mídia");
        File last = new File(PREFS.get("ultimaPastaMidia", file.getParent().toString()));
        fc.setInitialDirectory(last.isDirectory() ? last : file.getParent().toFile());
        fc.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Vídeo e áudio", "*.mp4", "*.m4v", "*.mov", "*.m4a", "*.mp3", "*.wav", "*.aac"),
                new FileChooser.ExtensionFilter("Todos os arquivos", "*.*"));
        List<File> files = fc.showOpenMultipleDialog(stage);
        if (files == null || files.isEmpty()) return;
        if (!AutoTest.running) PREFS.put("ultimaPastaMidia", files.get(0).getParent());
        addMediaFiles(files.stream().map(File::toPath).toList());
    }

    /** Adiciona cada arquivo como mídia + um trecho inteiro no fim da timeline. */
    void addMediaFiles(List<Path> files) {
        if (project == null) return;
        for (Path f : files) importFile(f, this::addMediaEntry);
    }

    private void addMediaEntry(String path, Path real) {
        OptionalLong dur = probe.durationMs(real);
        if (dur.isEmpty()) { alert(Alert.AlertType.WARNING, "Não consegui ler a duração", "O ffprobe não leu " + real.getFileName() + "."); return; }
        long size;
        try { size = Files.size(real); } catch (IOException e) { size = -1; }
        long finalSize = size;
        String mid = nextId("m", project.media.stream().map(x -> x.id).toList());
        String cid = nextId("c", project.allClips().stream().map(x -> x.id).toList());
        if (isAudioOnly(path)) {
            // só áudio (MP3, WAV…): vira música numa faixa de áudio, a partir do cursor
            edit("adicionou " + real.getFileName(), () -> {
                Project.Media m = new Project.Media();
                m.id = mid; m.path = path; m.durationMs = dur.getAsLong();
                if (finalSize >= 0) m.sizeBytes = finalSize;
                project.media.add(m);
            });
            placeOnTrack(project.media(mid), Project.TrackKind.AUDIO);
            return;
        }
        edit("adicionou " + real.getFileName(), () -> {
            Project.Media m = new Project.Media();
            m.id = mid; m.path = path; m.durationMs = dur.getAsLong();
            if (finalSize >= 0) m.sizeBytes = finalSize;
            project.media.add(m);
            Project.Clip c = new Project.Clip();
            c.id = cid; c.mediaId = mid; c.sourceInMs = 0; c.sourceOutMs = dur.getAsLong();
            project.clips.add(c);
        });
        offerSplitAudio(cid, real);
    }

    /** Para o autoteste: resposta da pergunta "separar os áudios?" (null = perguntar). */
    static Boolean testSplitAnswer;

    /**
     * Vídeo com 2 ou mais faixas de áudio: pergunta (ou usa a resposta lembrada) e põe da 2ª em diante
     * em faixas de áudio próprias, alinhadas ao trecho. A 1ª continua junto com o vídeo.
     */
    private void offerSplitAudio(String clipId, Path video) {
        com.emgn.newzeditor.io.MediaInfo info;
        try { info = com.emgn.newzeditor.io.MediaInfo.probe(video); } catch (IOException e) { return; }
        int n = info.audioStreams();
        if (n < 2) return;
        boolean split;
        String saved = PREFS.get("separarAudios", "");
        if (AutoTest.running) split = testSplitAnswer != null && testSplitAnswer;
        else if (!saved.isEmpty()) split = saved.equals("sim");
        else {
            Alert a = new Alert(Alert.AlertType.CONFIRMATION);
            a.setTitle("Vídeo com " + n + " áudios");
            a.setHeaderText(video.getFileName() + " tem " + n + " faixas de áudio");
            Label why = new Label("Separar põe cada áudio numa faixa da timeline, para ajustar o volume, deixar mudo ou cortar cada um. "
                    + "O 1º áudio continua junto com o vídeo; os outros viram arquivos .m4a em midia/. O vídeo original não muda.\n\n"
                    + "Sem separar, só o 1º áudio toca.");
            why.setWrapText(true);
            javafx.scene.control.CheckBox remember = new javafx.scene.control.CheckBox("Lembrar minha resposta (dá para mudar em Editar)");
            VBox box = new VBox(12, why, remember);
            box.setPrefWidth(460);
            a.getDialogPane().setContent(box);
            ButtonType yes = new ButtonType("Separar em faixas", ButtonBar.ButtonData.OK_DONE);
            ButtonType no = new ButtonType("Não separar", ButtonBar.ButtonData.CANCEL_CLOSE);
            a.getButtonTypes().setAll(yes, no);
            styleDialog(a);
            split = a.showAndWait().orElse(no) == yes;
            if (remember.isSelected()) PREFS.put("separarAudios", split ? "sim" : "nao");
        }
        if (!split) { setStatus(video.getFileName() + " tem " + n + " áudios; só o 1º toca (não separado)"); return; }

        Path dir = file.getParent(), projectAtStart = file;
        setStatus("Separando " + (n - 1) + " áudio(s) de " + video.getFileName() + "…");
        Thread t = new Thread(() -> {
            try {
                List<Path> files = com.emgn.newzeditor.io.AudioSplitter.extract(video, dir.resolve(ProjectStore.MEDIA_DIR), info);
                List<Long> durs = new ArrayList<>();
                for (Path f : files) durs.add(probe.durationMs(f).orElse(-1));
                javafx.application.Platform.runLater(() -> {
                    if (!projectAtStart.equals(file) || project == null || project.clip(clipId) == null) return;
                    addSplitAudio(clipId, video, files, durs, info.audioTitles());
                });
            } catch (IOException e) {
                javafx.application.Platform.runLater(() -> alert(Alert.AlertType.ERROR, "Não consegui separar os áudios", e.getMessage()));
            }
        }, "newz-audios");
        t.setDaemon(true);
        t.start();
    }

    private void addSplitAudio(String clipId, Path video, List<Path> files, List<Long> durs, List<String> titles) {
        Project.Clip vc = project.clip(clipId);
        long start = new Timeline(project).clipStartMs(clipId);
        List<String> tracks = new ArrayList<>();
        edit("separou " + files.size() + " áudio(s) de " + video.getFileName(), () -> {
            for (int i = 0; i < files.size(); i++) {
                if (durs.get(i) <= 0) continue;
                Project.Media m = new Project.Media();
                m.id = nextId("m", project.media.stream().map(x -> x.id).toList());
                m.path = ProjectStore.MEDIA_DIR + "/" + files.get(i).getFileName();
                m.durationMs = durs.get(i);
                try { m.sizeBytes = Files.size(files.get(i)); } catch (IOException ignored) { /* sem tamanho */ }
                project.media.add(m);
                Project.Track t = ClipEdit.newTrack(project, Project.TrackKind.AUDIO, null);
                String title = i + 1 < titles.size() ? titles.get(i + 1) : "";
                t.label = title.isBlank() ? "Áudio " + (i + 2) : title;
                Project.Clip c = new Project.Clip();
                c.id = nextId("c", project.allClips().stream().map(x -> x.id).toList());
                c.mediaId = m.id;
                c.sourceInMs = vc.sourceInMs;
                c.sourceOutMs = Math.min(vc.sourceOutMs, m.durationMs);
                c.timelineStartMs = start;
                t.clips.add(c);
                tracks.add(t.id.toUpperCase(java.util.Locale.ROOT));
            }
        });
        setStatus("Áudios separados em " + String.join(", ", tracks) + " (alinhados ao trecho " + clipId + "; ao mover o vídeo, mova os áudios junto)" + undoHint());
    }

    // ---------------------------------------------------------------- salvar

    boolean save() {
        if (project == null) return false;
        if (jsonTouched && !ask("Há mudanças no JSON não aplicadas", "Salvar sem elas?")) return false;
        String prevAuthor = project.createdBy;
        project.createdBy = "editor";
        try {
            List<Problem> result = ProjectFile.save(project, file, probe);
            boolean blocked = result.stream().anyMatch(p -> p.isError() && p.kind() != Problem.Kind.MEDIA_MISSING);
            if (blocked) {
                project.createdBy = prevAuthor;
                problems = result;
                problemList.setItems(FXCollections.observableArrayList(result));
                updateProblemSummary();
                Problem first = result.stream().filter(Problem::isError).findFirst().orElseThrow();
                problemList.getSelectionModel().select(first);
                alert(Alert.AlertType.WARNING, "Não salvei: há intervalos com problema",
                        String.join("\n", result.stream().filter(Problem::isError).map(Problem::toString).toList()));
                return false;
            }
            diskText = readText(file);
            dirty = false;
            log("Salvo", List.of());
            refreshAll(List.of());
            setStatus("Salvo às " + LocalTime.now().format(HOUR));
            return true;
        } catch (IOException e) {
            project.createdBy = prevAuthor;
            alert(Alert.AlertType.ERROR, "Erro ao salvar", e.getMessage());
            return false;
        }
    }

    // ---------------------------------------------------------------- integração com IA

    private void copyAiPrompt() {
        if (project == null) { setStatus("Abra um projeto primeiro"); return; }
        StringBuilder sb = new StringBuilder(AiPrompt.rules());
        sb.append("\nMINHAS MÍDIAS (caminho e duração)\n");
        for (Project.Media m : project.media) {
            Path f = MediaPaths.resolve(file.getParent(), m.path);
            OptionalLong d = Files.isRegularFile(f) ? probe.durationMs(f) : OptionalLong.empty();
            long ms = d.isPresent() ? d.getAsLong() : (m.durationMs == null ? -1 : m.durationMs);
            sb.append("- ").append(m.path).append(" (id ").append(m.id).append(") — ")
              .append(ms < 0 ? "duração desconhecida" : ms + " ms").append('\n');
        }
        sb.append("\nMEU PEDIDO\n(escreva aqui o que você quer mudar)\n\nPROJETO ATUAL\n").append(ProjectFile.toJson(project));
        ClipboardContent cc = new ClipboardContent();
        cc.putString(sb.toString());
        Clipboard.getSystemClipboard().setContent(cc);
        setStatus("Pedido copiado: cole no Claude ou no GPT e troque \"MEU PEDIDO\"");
    }

    // ---------------------------------------------------------------- utilidades

    private void shortcuts(KeyEvent e) {
        if (keys.capturing()) { keys.handle(e, null); return; }
        if (helpOverlay != null && (e.getCode() == KeyCode.ESCAPE)) { toggleHelp(); e.consume(); return; }
        keys.handle(e, stage.getScene().getFocusOwner());
    }

    private boolean inEditor() { return project != null && shell.getChildren().contains(editorRoot); }

    /** Todas as teclas. A mesma lista aparece nos menus e na tela de atalhos (F1). */
    private void registerShortcuts() {
        java.util.function.BooleanSupplier always = () -> true, ed = this::inEditor;
        String play = "Tocar e navegar", edit = "Editar", tl = "Timeline", proj = "Projeto", win = "Janela";
        keys.add(play, "Tocar / pausar", false, ed, () -> player.togglePlay(), "Space");
        keys.add(play, "Tocar", false, ed, () -> { if (!player.isPlaying()) player.togglePlay(); }, "L");
        keys.add(play, "Pausar", false, ed, () -> player.pause(), "K");
        keys.add(play, "Voltar 1 segundo", false, ed, () -> seekTo(player.positionMs() - 1000), "J", "Shift+Left");
        keys.add(play, "Avançar 1 segundo", false, ed, () -> seekTo(player.positionMs() + 1000), "Shift+Right");
        keys.add(play, "1 quadro para trás", false, ed, () -> stepFrame(-1), "Left");
        keys.add(play, "1 quadro para frente", false, ed, () -> stepFrame(1), "Right");
        keys.add(play, "Corte anterior", false, ed, () -> jumpCut(-1), "Up");
        keys.add(play, "Próximo corte", false, ed, () -> jumpCut(1), "Down");
        keys.add(play, "Início", false, ed, () -> seekTo(0), "Home");
        keys.add(play, "Fim", false, ed, () -> seekTo(new Timeline(project).mainTotalMs()), "End");

        keys.add(edit, "Dividir no cursor", false, ed, this::splitAtCursor, "S");
        keys.add(edit, "Entrada do trecho = cursor", false, ed, () -> clipFromCursor(true), "I");
        keys.add(edit, "Saída do trecho = cursor", false, ed, () -> clipFromCursor(false), "O");
        keys.add(edit, "Nova legenda no cursor", false, ed, this::addCaptionAtCursor, "T");
        keys.add(edit, "Apagar o selecionado", false, ed, this::deleteSelected, "Delete", "Backspace");
        keys.add(edit, "Mover trecho para antes", false, ed, () -> moveClip(-1), "Alt+Up");
        keys.add(edit, "Mover trecho para depois", false, ed, () -> moveClip(1), "Alt+Down");
        keys.add(edit, "Desfazer", true, ed, this::undo, "Shortcut+Z");
        keys.add(edit, "Refazer", true, ed, this::redo, "Shortcut+Shift+Z", "Shortcut+Y");
        keys.add(edit, "Importar mídia", true, ed, this::addMedia, "Shortcut+I");

        keys.add(tl, "Aproximar (zoom +)", false, ed, () -> timelineView.zoom(1.5), "Equals", "Add");
        keys.add(tl, "Afastar (zoom −)", false, ed, () -> timelineView.zoom(1 / 1.5), "Minus", "Subtract");
        keys.add(tl, "Ajustar à tela", false, ed, () -> timelineView.fit(), "Shift+Z");
        keys.add(tl, "Mudo na faixa selecionada", false, ed, () -> toggleTrack("mudo"), "M");
        keys.add(tl, "Solo na faixa selecionada", false, ed, () -> toggleTrack("solo"), "Shift+S");

        keys.add(proj, "Novo projeto", true, always, this::newProjectDialog, "Shortcut+N");
        keys.add(proj, "Abrir projeto", true, always, this::chooseAndOpen, "Shortcut+O");
        keys.add(proj, "Salvar", true, ed, this::save, "Shortcut+S");
        keys.add(proj, "Exportar MP4", true, ed, () -> ExportDialog.chooseAndExport(this), "Shortcut+E");
        keys.add(proj, "Recarregar do disco", true, ed, () -> { if (confirmDiscard("Recarregar do disco?")) open(file); }, "F5");
        keys.add(proj, "Fechar projeto (voltar ao início)", true, ed, this::showHome, "Shortcut+W");

        keys.add(win, "Atalhos do teclado", true, always, this::toggleHelp, "F1");
        keys.add(win, "Mostrar/esconder biblioteca", true, ed, () -> togglePane("verBiblioteca"), "Shortcut+1");
        keys.add(win, "Mostrar/esconder detalhes", true, ed, () -> togglePane("verDetalhes"), "Shortcut+2");
        keys.add(win, "Mostrar/esconder problemas", true, ed, () -> setProblemsOpen(!problemsOpen), "Shortcut+3");
        keys.add(win, "Tema escuro/claro", true, always, () -> { theme.setDark(!theme.dark()); applyTheme(); }, "Shortcut+Shift+L");
        keys.setOnChanged(() -> setStatus(keys.lastMessage()));
    }
    void showLibrary() {
        if (!PREFS.getBoolean("verBiblioteca", true)) togglePane("verBiblioteca");
    }

    // ---------------------------------------------------------------- faixas

    void redrawTimeline() { timelineView.redraw(); mediaList.refresh(); }

    /** Volume de um trecho da faixa principal na prévia (mudo e solo zeram; a prévia não passa de 100 %). */
    double mainVolume(Project.Clip c) {
        if (project == null) return 1;
        Project.Track t = project.main;
        if (t.muted || (!soloTracks.isEmpty() && !soloTracks.contains(t.id))) return 0;
        double v = (t.volume == null ? 1 : t.volume) * (c.volume == null ? 1 : c.volume);
        return Math.max(0, Math.min(1, v));
    }

    /** M / Shift+S: na faixa escolhida na timeline. */
    void toggleTrack(String what) {
        if (project == null) return;
        String id = timelineView.selectedTrack();
        toggleTrack(id == null ? project.main.id : id, what);
    }

    /** what: "mudo", "solo", "escondida" ou "travada". Solo vale só na prévia; o resto vai para o arquivo. */
    void toggleTrack(String trackId, String what) {
        Project.Track t = project == null ? null : project.track(trackId);
        if (t == null) return;
        String name = t.id.toUpperCase(java.util.Locale.ROOT);
        switch (what) {
            case "solo" -> {
                if (!soloTracks.remove(t.id)) soloTracks.add(t.id);
                setStatus(soloTracks.isEmpty() ? "Solo desligado: todas as faixas tocam"
                        : "Solo: só toca " + String.join(", ", soloTracks.stream().map(s -> s.toUpperCase(java.util.Locale.ROOT)).sorted().toList())
                        + " (o solo não vai para o arquivo)");
                timelineView.redraw();
                layers.update(player.positionMs(), player.isPlaying());
            }
            case "mudo" -> edit((t.muted ? "tirou o mudo da faixa " : "deixou muda a faixa ") + name, () -> t.muted = !t.muted);
            case "escondida" -> {
                if (t.kind != Project.TrackKind.VIDEO) return;
                edit((t.hidden ? "mostrou a faixa " : "escondeu a faixa ") + name, () -> t.hidden = !t.hidden);
            }
            case "travada" -> edit((t.locked ? "destravou a faixa " : "travou a faixa ") + name, () -> t.locked = !t.locked);
            default -> { }
        }
    }

    /** Botão direito (ou dois cliques) no cabeçalho da faixa: volume, nome, nova faixa, apagar. */
    void trackMenu(String trackId, double sx, double sy) {
        Project.Track t = project == null ? null : project.track(trackId);
        if (t == null) return;
        javafx.scene.control.ContextMenu menu = new javafx.scene.control.ContextMenu();
        javafx.scene.control.Slider vol = new javafx.scene.control.Slider(0, 200, Math.round((t.volume == null ? 1 : t.volume) * 100));
        vol.setPrefWidth(160);
        Label volText = new Label();
        volText.textProperty().bind(vol.valueProperty().asString("%.0f %%"));
        volText.setMinWidth(46);
        HBox volRow = new HBox(8, new Label("Volume"), vol, volText);
        volRow.setAlignment(Pos.CENTER_LEFT);
        javafx.scene.control.CustomMenuItem volItem = new javafx.scene.control.CustomMenuItem(volRow, false);
        vol.setOnMouseReleased(e -> setTrackVolume(t, vol.getValue()));
        vol.setOnKeyReleased(e -> setTrackVolume(t, vol.getValue()));
        menu.getItems().add(volItem);
        menu.getItems().add(Shortcuts.menuItem("Volume 100 %", "", () -> setTrackVolume(t, 100)));
        menu.getItems().add(new javafx.scene.control.SeparatorMenuItem());
        menu.getItems().add(Shortcuts.menuItem("Renomear faixa…", "", () -> renameTrack(t)));
        menu.getItems().add(Shortcuts.menuItem("Nova faixa de áudio", "", () -> addTrack(Project.TrackKind.AUDIO)));
        menu.getItems().add(Shortcuts.menuItem("Nova faixa de vídeo (por cima)", "", () -> addTrack(Project.TrackKind.VIDEO)));
        if (!t.main) menu.getItems().add(Shortcuts.menuItem("Apagar faixa", "", () -> deleteTrack(t)));
        menu.setOnShown(e -> { if (menu.getScene() != null) theme.apply(menu.getScene().getRoot()); });
        menu.show(stage, sx, sy);
    }

    void setTrackVolume(Project.Track t, double pct) {
        Double v = Math.abs(pct - 100) < 0.5 ? null : Math.round(pct) / 100.0;
        if (Objects.equals(v, t.volume)) return;
        edit("volume da faixa " + t.id.toUpperCase(java.util.Locale.ROOT) + " em " + Math.round(pct) + " %", () -> t.volume = v);
    }

    private void renameTrack(Project.Track t) {
        javafx.scene.control.TextInputDialog d = new javafx.scene.control.TextInputDialog(t.label == null ? "" : t.label);
        d.setTitle("Renomear faixa");
        d.setHeaderText("Nome da faixa " + t.id.toUpperCase(java.util.Locale.ROOT));
        d.setContentText(null);
        styleDialog(d);
        d.showAndWait().ifPresent(name -> {
            String v = name.isBlank() ? null : name.trim();
            if (!Objects.equals(v, t.label)) edit("renomeou a faixa " + t.id, () -> t.label = v);
        });
    }

    /** Nova faixa vazia; devolve o ID. Áudio: a1, a2…; vídeo por cima: v2, v3… */
    String addTrack(Project.TrackKind kind) {
        if (project == null) return null;
        String id = nextId(kind == Project.TrackKind.AUDIO ? "a" : "v", project.tracks.stream().map(x -> x.id).toList());
        edit("criou a faixa " + id.toUpperCase(java.util.Locale.ROOT), () -> {
            Project.Track t = new Project.Track();
            t.id = id;
            t.kind = kind;
            t.label = kind == Project.TrackKind.AUDIO ? "Música" : "Vídeo por cima";
            project.tracks.add(t);
        });
        timelineView.selectTrack(id);
        return id;
    }

    private void deleteTrack(Project.Track t) {
        if (t.main) return;
        long caps = project.captions.stream().filter(c -> t.clips.stream().anyMatch(x -> x.id.equals(c.clipId))).count();
        if (!t.clips.isEmpty() && !ask("Apagar a faixa " + t.id.toUpperCase(java.util.Locale.ROOT) + "?",
                t.clips.size() + " trecho(s)" + (caps > 0 ? " e " + caps + " legenda(s)" : "") + " saem junto. As mídias não são apagadas.")) return;
        edit("apagou a faixa " + t.id.toUpperCase(java.util.Locale.ROOT), () -> {
            project.tracks.remove(t);
            project.captions.removeIf(c -> t.clips.stream().anyMatch(x -> x.id.equals(c.clipId)));
        });
    }

    /**
     * Põe a mídia inteira numa faixa extra, começando no cursor: numa faixa desse tipo que esteja livre
     * nesse tempo, ou numa faixa nova. Devolve o ID do trecho.
     */
    String placeOnTrack(Project.Media m, Project.TrackKind kind) {
        if (project == null || m == null) return null;
        long dur = m.durationMs != null ? m.durationMs : -1;
        if (dur <= 0) {
            Path f = MediaPaths.resolve(file.getParent(), m.path);
            dur = Files.isRegularFile(f) ? probe.durationMs(f).orElse(-1) : -1;
        }
        if (dur <= 0) { setStatus("Não sei a duração de " + m.path); return null; }
        long start = player.positionMs(), len = dur;
        Project.Track target = null;
        for (Project.Track t : project.extraTracks()) {
            if (t.kind != kind || t.locked) continue;
            boolean free = t.clips.stream().allMatch(c -> c.timelineStartMs == null
                    || c.timelineStartMs + c.durationMs() <= start || c.timelineStartMs >= start + len);
            if (free) { target = t; break; }
        }
        String trackId = target != null ? target.id
                : nextId(kind == Project.TrackKind.AUDIO ? "a" : "v", project.tracks.stream().map(x -> x.id).toList());
        boolean create = target == null;
        String cid = nextId("c", project.allClips().stream().map(x -> x.id).toList());
        String what = (kind == Project.TrackKind.AUDIO ? "pôs como música " : "pôs por cima ") + m.path + " em " + Main.fmt(start);
        edit(what, () -> {
            Project.Track t = create ? new Project.Track() : project.track(trackId);
            if (create) {
                t.id = trackId;
                t.kind = kind;
                t.label = kind == Project.TrackKind.AUDIO ? "Música" : "Vídeo por cima";
                project.tracks.add(t);
            }
            Project.Clip c = new Project.Clip();
            c.id = cid; c.mediaId = m.id; c.sourceInMs = 0; c.sourceOutMs = len; c.timelineStartMs = start;
            t.clips.add(c);
            t.clips.sort(java.util.Comparator.comparingLong(x -> x.timelineStartMs == null ? 0 : x.timelineStartMs));
        });
        timelineView.selectTrack(trackId);
        selectClip(cid);
        if (start + len > new Timeline(project).mainTotalMs())
            setStatus("Entrou em " + trackId.toUpperCase(java.util.Locale.ROOT) + ". Aviso: passa do fim do vídeo principal; essa parte não toca na prévia.");
        else setStatus("Entrou em " + trackId.toUpperCase(java.util.Locale.ROOT) + " a partir de " + Main.fmt(start) + " · Ctrl+Z desfaz");
        return cid;
    }

    private Project.Media selectedMedia() {
        int i = mediaList.getSelectionModel().getSelectedIndex();
        return project == null || i < 0 || i >= project.media.size() ? null : project.media.get(i);
    }

    static boolean isAudioOnly(String path) {
        String n = path.toLowerCase(java.util.Locale.ROOT);
        return n.endsWith(".mp3") || n.endsWith(".wav") || n.endsWith(".m4a") || n.endsWith(".aac") || n.endsWith(".ogg") || n.endsWith(".flac");
    }

    void seekTo(long ms) {
        if (project == null) return;
        player.seek(Math.max(0, Math.min(ms, new Timeline(project).mainTotalMs())));
    }

    /** Duração de 1 quadro: fps da saída do projeto, ou 30. */
    long frameMs() {
        double fps = project != null && project.output != null && project.output.fps > 0 ? project.output.fps : 30;
        return Math.max(1, Math.round(1000 / fps));
    }

    void stepFrame(int dir) {
        if (player.isPlaying()) player.pause();
        seekTo(player.positionMs() + dir * frameMs());
    }

    /** ↑ / ↓: vai para o corte anterior ou o próximo (início de cada trecho e o fim). */
    void jumpCut(int dir) {
        if (project == null || project.clips.isEmpty()) return;
        Timeline tl = new Timeline(project);
        List<Long> cuts = new ArrayList<>();
        for (int i = 0; i < project.clips.size(); i++) cuts.add(tl.clipStartMs(i));
        cuts.add(tl.mainTotalMs());
        long pos = player.positionMs();
        long target = dir < 0 ? 0 : tl.mainTotalMs();
        // tocando, o cursor anda: 300 ms de folga para não "voltar" para o corte que acabou de passar
        long slack = player.isPlaying() ? 300 : 1;
        for (long c : cuts) {
            if (dir < 0 && c <= pos - slack) target = c;
            if (dir > 0 && c > pos) { target = c; break; }
        }
        seekTo(target);
    }

    /** Delete: apaga o trecho ou a legenda que você escolheu por último. */
    void deleteSelected() {
        if ("caption".equals(lastSelection) && selectedCaption() != null) {
            String id = selectedCaption().id;
            deleteCaption();
            setStatus("Legenda " + id + " apagada · Ctrl+Z desfaz");
        } else if (selectedClip() != null) {
            String id = selectedClip().id;
            int before = project.clips.size();
            deleteClip();
            if (project.clips.size() < before) setStatus("Trecho " + id + " apagado · Ctrl+Z desfaz");
        }
    }

    void log(String title, List<String> details) {
        String h = LocalTime.now().format(HOUR) + "  " + title;
        changeLog.getItems().add(0, h);
        for (int i = 0; i < details.size(); i++) changeLog.getItems().add(1 + i, "      • " + details.get(i));
    }

    void setStatus(String s) { statusLabel.setText(s); }

    private boolean confirmDiscard(String header) {
        if (!dirty) return true;
        Alert a = new Alert(Alert.AlertType.CONFIRMATION);
        a.setTitle("Mudanças não salvas");
        a.setHeaderText(header);
        a.setContentText("Há mudanças não salvas neste projeto.");
        ButtonType saveB = new ButtonType("Salvar", ButtonBar.ButtonData.YES);
        ButtonType discard = new ButtonType("Descartar", ButtonBar.ButtonData.NO);
        ButtonType cancel = new ButtonType("Cancelar", ButtonBar.ButtonData.CANCEL_CLOSE);
        a.getButtonTypes().setAll(saveB, discard, cancel);
        styleDialog(a);
        ButtonType r = a.showAndWait().orElse(cancel);
        if (r == saveB) return save();
        return r == discard;
    }

    boolean ask(String header, String text) {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, text, ButtonType.YES, ButtonType.NO);
        a.setHeaderText(header);
        styleDialog(a);
        return a.showAndWait().orElse(ButtonType.NO) == ButtonType.YES;
    }

    void alert(Alert.AlertType type, String header, String text) {
        if (AutoTest.running) { log("[alerta] " + header, List.of(text)); return; }
        Alert a = new Alert(type, text, ButtonType.OK);
        a.setHeaderText(header);
        styleDialog(a);
        a.showAndWait();
    }

    private void styleDialog(Dialog<?> a) {
        a.initOwner(stage);
        a.setGraphic(null);
        a.getDialogPane().getStylesheets().add(getClass().getResource("/newzeditor.css").toExternalForm());
        a.getDialogPane().getStyleClass().add("root");
        theme.apply(a.getDialogPane());
    }

    private Long parseMs(TextField f, String name) {
        try {
            return Long.parseLong(f.getText().trim());
        } catch (NumberFormatException e) {
            setStatus(name + ": use milissegundos inteiros (ex.: 4000)");
            return null;
        }
    }

    /** Enter ou sair do campo aplica o formulário. */
    private void autoApply(Runnable apply, TextInputControl... fields) {
        for (TextInputControl f : fields) {
            f.focusedProperty().addListener((o, was, now) -> { if (was && !now) apply.run(); });
            if (f instanceof TextField tf) tf.setOnAction(e -> apply.run());
        }
    }

    static String nextId(String prefix, List<String> existing) {
        int n = 1;
        while (existing.contains(prefix + n)) n++;
        return prefix + n;
    }

    static String idIn(String where) {
        // "tracks[0] (v1).clips[1] (c2)": o último ID é o do item (c2), não o da faixa
        Matcher m = ID_IN_WHERE.matcher(where);
        String last = null;
        while (m.find()) last = m.group(1);
        return last;
    }

    static String readText(Path f) throws IOException {
        String t = Files.readString(f, StandardCharsets.UTF_8);
        return t.startsWith("﻿") ? t.substring(1) : t;
    }

    /** Botão de ícone cuja dica mostra a tecla atual do atalho (acompanha a troca de tecla). */
    Button keyButton(String icon, String text, Runnable r, String shortcut) {
        Button b = iconButton(icon, text, r);
        b.setTooltip(keys.tip(text, shortcut));
        return b;
    }

    private static Button iconButton(String icon, String tip, Runnable r) {
        Button b = new Button(null, Icons.icon(icon));
        b.setTooltip(new Tooltip(tip));
        b.setOnAction(e -> r.run());
        b.setFocusTraversable(false);
        return b;
    }

    private static Label hint(String s) {
        Label l = new Label(s);
        l.setWrapText(true);
        l.getStyleClass().add("dica");
        return l;
    }

    private static Label section(String s) {
        Label l = new Label(s);
        l.getStyleClass().add("titulo-secao");
        return l;
    }

    private static Label unit(String s) {
        Label l = new Label(s);
        l.getStyleClass().add("dica");
        return l;
    }

    private static Region gap(double w) {
        Region r = new Region();
        r.setMinWidth(w);
        return r;
    }

    private static GridPane grid() {
        GridPane g = new GridPane();
        g.setHgap(8);
        g.setVgap(8);
        return g;
    }

    private static ScrollPane scroll(Node n) {
        ScrollPane s = new ScrollPane(n);
        s.setFitToWidth(true);
        return s;
    }

    private void rememberWindow() {
        PREFS.putBoolean("janelaMax", stage.isMaximized());
        if (!stage.isMaximized()) {
            PREFS.putDouble("janelaX", stage.getX());
            PREFS.putDouble("janelaY", stage.getY());
            PREFS.putDouble("janelaL", stage.getScene().getWidth());
            PREFS.putDouble("janelaA", stage.getScene().getHeight());
        }
    }

    void shutdown() {
        if (watcher != null) watcher.close();
        player.dispose();
        if (layers != null) layers.dispose();
        mediaCache.close();
    }

    @Override
    public void stop() {
        shutdown();
    }

    // ---------------------------------------------------------------- prévia das mídias na biblioteca

    private final java.util.Map<Path, javafx.scene.image.Image> mediaThumbs = new java.util.HashMap<>();

    /** Mídia na biblioteca: miniatura (com a duração por cima), nome e pasta. Áudio mostra uma nota musical. */
    private final class MediaCell extends ListCell<String> {
        @Override protected void updateItem(String item, boolean empty) {
            super.updateItem(item, empty);
            setText(null);
            int i = getIndex();
            if (empty || project == null || i < 0 || i >= project.media.size()) { setGraphic(null); return; }
            Project.Media m = project.media.get(i);
            Path f = MediaPaths.portabilityIssue(m.path) == null ? MediaPaths.resolve(file.getParent(), m.path) : null;
            boolean ok = f != null && Files.isRegularFile(f);

            StackPane thumb = new StackPane();
            thumb.getStyleClass().add("miniatura-midia");
            thumb.setMinSize(96, 54);
            thumb.setPrefSize(96, 54);
            thumb.setMaxSize(96, 54);
            javafx.scene.image.Image img = ok ? thumbFor(m, f) : null;
            if (img != null) {
                javafx.scene.image.ImageView iv = new javafx.scene.image.ImageView(img);
                iv.setPreserveRatio(true);
                iv.setFitWidth(96);
                iv.setFitHeight(54);
                javafx.scene.shape.Rectangle clip = new javafx.scene.shape.Rectangle(96, 54);
                clip.setArcWidth(10);
                clip.setArcHeight(10);
                thumb.setClip(clip);
                thumb.getChildren().add(iv);
            } else {
                thumb.getChildren().add(Icons.icon(!ok ? Icons.WARN : isAudioOnly(m.path) ? Icons.MUSIC : Icons.MOVIE));
            }
            if (m.durationMs != null && !MediaPaths.isImage(m.path)) {
                Label d = new Label(Main.fmt(m.durationMs).replaceFirst("[.][0-9]+$", ""));
                d.getStyleClass().add("duracao");
                StackPane.setAlignment(d, Pos.BOTTOM_RIGHT);
                StackPane.setMargin(d, new Insets(0, 4, 4, 0));
                thumb.getChildren().add(d);
            }
            String name = m.path.replaceFirst("^.*/", "");
            Label title = new Label(name);
            title.getStyleClass().add("nome-midia");
            Label where = new Label(ok ? m.path.substring(0, Math.max(0, m.path.length() - name.length())) : "não encontrada · " + m.path);
            where.getStyleClass().add(ok ? "dica" : "erro-midia");
            VBox text = new VBox(2, title, where);
            text.setAlignment(Pos.CENTER_LEFT);
            text.setMinWidth(0);
            HBox row = new HBox(10, thumb, text);
            row.setAlignment(Pos.CENTER_LEFT);
            setGraphic(row);
            setTooltip(new Tooltip(m.path + (m.durationMs != null ? "\n" + Main.fmt(m.durationMs) : "")));
        }
    }

    /** Imagem: o próprio arquivo. Vídeo: uma miniatura de perto do começo (do cache da timeline). Áudio: nada. */
    private javafx.scene.image.Image thumbFor(Project.Media m, Path f) {
        Path src;
        if (MediaPaths.isImage(m.path)) src = f;
        else if (isAudioOnly(m.path)) return null;
        else {
            long dur = m.durationMs != null ? m.durationMs : 0;
            com.emgn.newzeditor.io.MediaCache.Thumbs t = mediaCache.thumbs(file.getParent().resolve(".newz-cache"), f, dur);
            if (t == null || t.frames().isEmpty()) return null; // fica pronto daqui a pouco (a lista se atualiza)
            src = t.frames().get(Math.min(t.frames().size() - 1, t.frames().size() / 10));
        }
        return mediaThumbs.computeIfAbsent(src, p -> new javafx.scene.image.Image(p.toUri().toString(), 0, 108, true, true, false));
    }
}
