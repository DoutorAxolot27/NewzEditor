package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.k;
import static com.emgn.newzeditor.Idioma.n;
import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.Main;
import com.emgn.newzeditor.io.MediaLocator;
import com.emgn.newzeditor.io.MediaPaths;
import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.io.ProjectStore;
import com.emgn.newzeditor.io.ProjectValidator;
import com.emgn.newzeditor.model.BlurRegion;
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
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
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
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
import java.util.prefs.Preferences;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Janela do NewzEditor. */
public final class EditorApp extends Application {
    static final Preferences PREFS = com.emgn.newzeditor.io.AppFolder.prefs();
    private static final Pattern ID_IN_WHERE = Pattern.compile("\\(([^)]+)\\)");
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm:ss");

    final MediaProbe probe = MediaProbe.ffprobe();
    /** Para a validação na tela: não espera o ffprobe (roda em segundo plano e valida de novo quando ele terminar). */
    private boolean probeRefreshQueued;
    List<Problem> lastParse = List.of();
    final MediaProbe probeLater = ((MediaProbe.Ffprobe) probe).later(() -> javafx.application.Platform.runLater(() -> {
        if (probeRefreshQueued) return;
        probeRefreshQueued = true;
        // junta várias mídias terminando juntas numa validação só
        javafx.animation.PauseTransition p = new javafx.animation.PauseTransition(javafx.util.Duration.millis(300));
        p.setOnFinished(e -> { probeRefreshQueued = false; if (this.project != null) { refreshAll(lastParse); cutPastEnd(); } });
        p.play();
    }));
    Theme theme = new Theme(PREFS);
    Stage stage;
    WindowChrome chrome;
    Stage exportStage;
    /** O visor em tela cheia (null = no lugar dele, no editor). */
    FullScreen fullScreen;
    /** O visor (vídeo, camadas, textos e legenda) e a caixa dele no editor: a tela cheia pega o visor emprestado. */
    StackPane screen, screenBox;
    private Parent rootNode;

    // estado do projeto
    Path file;
    /** A pasta do projeto aberto (null = menu inicial), para quem trabalha fora da janela. */
    volatile Path openDir;
    Project project;
    String diskText;          // texto que está no disco (para ignorar o eco das nossas gravações)
    boolean dirty;
    final Deque<String> undo = new ArrayDeque<>();
    final Deque<String> redo = new ArrayDeque<>();
    List<Problem> problems = List.of();
    /** O que Delete apaga: "clip" ou "caption" (o último que você escolheu). */
    String lastSelection = "clip";

    // janela em 4 áreas: biblioteca | prévia | detalhes, e a timeline embaixo
    final SteadySplit hsplit = new SteadySplit();
    final SteadySplit vsplit = new SteadySplit();
    /** A linha dos botões em cima da timeline. */
    private HBox timelineHead;
    Node libraryPane, previewPane, detailsPane;
    /** No autoteste as teclas não usam as suas trocas (começam no padrão). */
    Shortcuts keys;
    Node helpOverlay;
    final Label savedLabel = new Label();
    /** Os divisores só são guardados depois que a janela abriu com o tamanho certo. */
    boolean layoutReady;
    ProjectWatcher watcher;

    // prévia
    final javafx.scene.image.ImageView mediaView = new javafx.scene.image.ImageView();
    /** O quadro do vídeo na prévia (posição e tamanho das imagens contam nele). */
    PreviewFrame frame;
    final Label captionOverlay = new Label();
    final Label emptyHint = new Label(t("Arraste um vídeo para cá\nou clique em Importar na biblioteca"));
    PreviewPlayer player;
    /** Faixas extras (música, vídeo por cima) tocando junto com a principal. */
    LayerPlayer layers;
    TextLayer textLayer;
    /** Faixas em solo: só na prévia, não vai para o arquivo. */
    final Set<String> soloTracks = new HashSet<>();
    /** Som da prévia: um misturador e um relógio só (o vídeo segue ele). */
    final com.emgn.newzeditor.io.AudioEngine audio = new com.emgn.newzeditor.io.AudioEngine();
    com.emgn.newzeditor.io.PcVolume pcVolume;
    /** Painel que mostra quando o Claude está editando este projeto. */
    final ClaudePanel claude = new ClaudePanel(this::copyAiPrompt);
    final com.emgn.newzeditor.io.MediaCache mediaCache = new com.emgn.newzeditor.io.MediaCache(
            () -> javafx.application.Platform.runLater(this::redrawTimeline));
    /** Cópias para a prévia das mídias que o JavaFX não toca (o original e o MP4 não mudam). */
    final com.emgn.newzeditor.io.PreviewCopies copies = new com.emgn.newzeditor.io.PreviewCopies(
            javafx.application.Platform::runLater, new com.emgn.newzeditor.io.PreviewCopies.Listener() {
                @Override public void started(Path original) {
                    backgroundStatus(t("Preparando uma cópia leve de {0} para a prévia tocar liso…", original.getFileName()));
                }
                @Override public void noRoom(Path original, com.emgn.newzeditor.io.DiskSpace.FullException why) { room.background(why); }
                @Override public void finished(Path original, boolean ok) {
                    backgroundStatus(ok ? t("{0} pronto na prévia", original.getFileName())
                            : t("Não deu para fazer a cópia leve de {0}: a prévia usa o arquivo original", original.getFileName()));
                    // tocando, a cópia entra no próximo corte (ou ao parar): recarregar agora daria um engasgo no meio
                    if (ok && !player.isPlaying()) reloadPlayers();
                }
            });
    /** Disco cheio (um aviso só), liberar espaço e a limpeza sozinha. */
    final DiskRoom room = new DiskRoom(this);
    /** Pastas vinculadas (ex.: Músicas): as mesmas em todos os projetos; o Claude lê o mesmo arquivo. */
    final FolderBrowser folders = new FolderBrowser(this,
            new com.emgn.newzeditor.io.LinkedFolders(com.emgn.newzeditor.io.LinkedFolders.defaultFile()), this::useFromFolder, this::setStatus);
    /** Modelos (M5): blocos guardados em modelos/, os mesmos em todos os projetos; o Claude lê a mesma pasta. */
    final ModelBrowser modelBrowser = new ModelBrowser(new com.emgn.newzeditor.io.Models(com.emgn.newzeditor.io.Models.defaultDir()), this);
    final TimelineView timelineView = new TimelineView();
    {
        // um arquivo apareceu ou sumiu (o disco voltou, o arquivo foi apagado): a timeline redesenha
        com.emgn.newzeditor.io.FileExists.onChange(() -> javafx.application.Platform.runLater(timelineView::redrawSoon));
    }
    final javafx.scene.control.Slider rowHeight = new javafx.scene.control.Slider();
    final Button playButton = new Button();
    /** Voltar e avançar 5 s, dos lados do tocar. */
    Button back5, fwd5;

    /** Seta em círculo com um "5" no meio (para a frente: espelhada). */
    private static Node skipIcon(boolean forward) {
        Node arrow = Icons.icon(Icons.REPLAY);
        if (forward) arrow.setScaleX(-1);
        Label five = new Label("5");
        five.getStyleClass().add("icone-numero");
        StackPane p = new StackPane(arrow, five);
        StackPane.setMargin(five, new Insets(3, 0, 0, 0));
        return p;
    }
    final Label timeLabel = new Label(t("0:00.000 / 0:00.000"));
    final Label sourceLabel = new Label("");

    // barra e rodapé
    final Label fileLabel = new Label("");
    final Label statusLabel = new Label(t("Abra um projeto (.newz.json)"));
    final HBox footer = new HBox(8);
    final Label problemSummary = new Label(t("Sem problemas"));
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
        // caixa-preta: travada de mais de 1 s vai para travadas.log (o que a tela estava fazendo)
        if (!AutoTest.running) new FreezeWatch(com.emgn.newzeditor.io.AppFolder.resolve("travadas.log")).start();
        chrome = new WindowChrome(stage);
        // voltar para a janela relê as pastas vinculadas (o Claude pode ter mudado o arquivo)
        stage.focusedProperty().addListener((o, a, b) -> { if (b) { folders.refresh(); modelBrowser.refresh(); } });
        player = new PreviewPlayer(mediaView);
        player.setCopies(copies);
        player.setAudio(audio); // todos os sons num lugar só, com um relógio só
        player.setOnPosition(this::onPosition);
        player.setOnPlayingChanged(this::updatePlayIcon);
        player.setVolumeFor(c -> mainVolume(c));
        timelineView.setTheme(theme);
        timelineView.setCache(mediaCache);
        mediaCache.setOnFull(room::background);
        audio.setOnFull(room::background);
        timelineView.setRowScale(PREFS.getDouble("alturaFaixas", 1.0));
        timelineView.setOnRowScale(this::rowScaleChanged);
        timelineView.setOnAddAudio(() -> addMedia(2)); // faixa "+ Adicionar áudio": música entra no cursor
        timelineView.setOnAddText(this::addTextAtCursor); // faixa "+ Adicionar texto": texto novo no cursor

        boolean autotest = !getParameters().getRaw().isEmpty() && getParameters().getRaw().get(0).equals("--autoteste");
        // no autoteste ele não mexe no som do computador de ninguém: sem ajudante, só anota a ordem
        pcVolume = new com.emgn.newzeditor.io.PcVolume(autotest ? null : com.emgn.newzeditor.io.PcVolume.helper(), com.emgn.newzeditor.io.AppFolder.resolve(".newz-cache").resolve("som-do-pc.txt"));
        keys = new Shortcuts(autotest ? null : PREFS.node("atalhos"));
        if (autotest) theme = new Theme(new AutoTest.MemoryPrefs()); // começa sempre igual e nunca grava nas suas cores
        registerShortcuts();
        colorPanel.keyTips();
        zoomPanel.keyTips();
        keys.options = () -> {
            Label title = new Label(t("OPÇÕES"));
            title.getStyleClass().add("titulo-secao");
            VBox box = new VBox(6, title, audioFollowsBox());
            box.setPadding(new Insets(10, 0, 0, 0));
            return box;
        };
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
        // tamanhos: só guarda quando VOCÊ arrasta um divisor; quando a janela muda de tamanho, volta ao que você deixou
        if (!autotest) {
            timelinePx = PREFS.getDouble("pxTimeline", -1);
            timelineGrown = PREFS.getDouble("pxTimelineCresceu", 0);
            timelineScale = PREFS.getDouble("alturaFaixasBase", timelineView.rowScale());
        }
        watchDividerDrag(hsplit, this::saveSideWidths);
        watchDividerDrag(vsplit, this::saveTimelineHeight);
        hsplit.setPlace(() -> { if (!draggingDivider) applySideWidths(); });
        vsplit.setPlace(() -> { if (!draggingDivider) applyTimelineHeight(); });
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
            updateLiveBanner();
        });
        javafx.animation.Timeline claudePoll = new javafx.animation.Timeline(new javafx.animation.KeyFrame(javafx.util.Duration.seconds(1), e -> { claude.poll(); updateLiveBanner(); }));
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
        stage.setTitle(t("NewzEditor"));
        stage.getIcons().add(new javafx.scene.image.Image(getClass().getResource("/logo-icone.png").toExternalForm()));
        double x = PREFS.getDouble("janelaX", Double.NaN), y = PREFS.getDouble("janelaY", Double.NaN);
        boolean onScreen = !Double.isNaN(x) && !Double.isNaN(y)
                && !javafx.stage.Screen.getScreensForRectangle(x + 40, y + 10, 1, 1).isEmpty(); // monitor desligado, por exemplo
        if (!onScreen) x = y = Double.NaN;
        javafx.geometry.Rectangle2D area = Fit.area(x + 40, y + 10);
        stage.setMinWidth(Math.min(900, area.getWidth()));
        stage.setMinHeight(Math.min(520, area.getHeight()));
        // posição e tamanho antes de mostrar: a janela já nasce no tamanho certo (maximizada, se era assim),
        // senão a biblioteca e os detalhes ficariam com a largura da janela pequena
        double[] at = Fit.place(x, y, scene.getWidth(), scene.getHeight(), area);
        stage.setX(at[0]); stage.setY(at[1]);
        stage.setWidth(at[2]); stage.setHeight(at[3]);
        chrome.install(scene);
        stage.setOnCloseRequest(e -> {
            if (!confirmDiscard(t("Fechar o NewzEditor?"))) { e.consume(); return; }
            rememberWindow();
            shutdown();
        });
        // primeira vez, ou tela menor que a janela padrão: ocupa a tela toda, como os outros editores
        boolean roomy = area.getWidth() >= 1280 && area.getHeight() >= 780;
        chrome.setMaximized(PREFS.getBoolean("janelaMax", !roomy || PREFS.get("janelaL", null) == null) || autotest);
        if (autotest && AutoTest.HIDDEN) AutoTest.keepWindowsAway(); // para não cobrir o que você está fazendo
        stage.show();
        // a barra de tarefas pede o ícone na hora em que a janela aparece; se o editor ainda está ocupado abrindo,
        // ela fica com o ícone padrão do Windows. Mandar o ícone de novo depois de abrir faz ela redesenhar o botão.
        for (int ms : new int[]{1500, 5000}) {
            javafx.animation.PauseTransition icon = new javafx.animation.PauseTransition(javafx.util.Duration.millis(ms));
            icon.setOnFinished(e -> stage.getIcons().setAll(List.copyOf(stage.getIcons())));
            icon.play();
        }
        // a janela já tem o tamanho de verdade: agora sim põe os divisores e passa a guardá-los
        // a janela sem moldura recebe o tamanho final um pouco depois de aparecer: espera assentar
        // (enquanto abre, cada mudança de largura repõe as divisórias onde você deixou)
        javafx.beans.InvalidationListener reapply = o -> { if (!layoutReady) applyDividers(); };
        hsplit.widthProperty().addListener(reapply);
        javafx.animation.PauseTransition settle = new javafx.animation.PauseTransition(javafx.util.Duration.millis(1200));
        settle.setOnFinished(e -> { applyDividers(); layoutReady = true; hsplit.widthProperty().removeListener(reapply); });
        javafx.application.Platform.runLater(() -> { applyDividers(); settle.play(); });

        List<String> raw = getParameters().getRaw();
        if (raw.size() >= 2 && raw.get(0).equals("--autoteste")) {
            new AutoTest(this, Path.of(raw.get(1)), raw.size() >= 3 ? Path.of(raw.get(2)) : Path.of("testes")).start();
            return;
        }
        if (!raw.isEmpty() && Files.isRegularFile(Path.of(raw.get(0)))) open(Path.of(raw.get(0)));
        else showHome();
        checkTools();
        room.tidySoon();
    }

    /** Sem o ffmpeg nada importa, toca ou exporta: avisa já na abertura e diz como resolver, em vez de falhar lá na frente. */
    private void checkTools() {
        Thread th = new Thread(() -> {
            if (com.emgn.newzeditor.io.AppFolder.toolsWork()) return;
            javafx.application.Platform.runLater(() -> alert(Alert.AlertType.WARNING, t("Falta o ffmpeg"), toolsHelp()));
        }, "newz-ffmpeg-existe");
        th.setDaemon(true);
        th.start();
    }

    static String toolsHelp() {
        String install = t("Abra o PowerShell, rode este comando e abra o editor de novo:") + "\n\nwinget install Gyan.FFmpeg";
        return t("O NewzEditor usa o ffmpeg para ler, tocar e exportar os vídeos, e não conseguiu abrir ele neste computador.") + "\n\n"
                + (com.emgn.newzeditor.io.AppFolder.DOWNLOADED
                ? t("Ele vem na pasta ffmpeg, ao lado do NewzEditor.exe. Baixe o arquivo de novo e extraia tudo antes de abrir. Se ainda faltar, o antivírus pode ter tirado a pasta.") + "\n\n" + t("Outro jeito:") + " " : "")
                + install;
    }

    // ---------------------------------------------------------------- menu inicial

    final StackPane shell = new StackPane();
    BorderPane editorRoot;
    HomeView home;
    /** Pasta de projetos usada pelo autoteste (no lugar da sua). */
    Path projectsFolderOverride;

    void showHome() {
        if (shell.getChildren().contains(home)) { home.refresh(); return; }
        if (!confirmDiscard(t("Voltar ao início?"))) return;
        player.pause();
        if (fullScreen != null) fullScreen.close();
        rememberZoom();
        if (watcher != null) { watcher.close(); watcher = null; }
        releaseFiles();
        file = null;
        openDir = null;
        claude.setProject(null);
        project = null;
        dirty = false;
        undo.clear();
        redo.clear();
        shell.getChildren().setAll(home.refresh());
        stage.setTitle(t("NewzEditor"));
        room.tidySoon();
    }

    /**
     * Larga tudo o que o editor tem aberto do projeto: som, imagem, cópias e o ffmpeg de fundo. O Windows não exclui, não
     * renomeia nem leva para outro disco uma pasta com um arquivo aberto (era o próprio editor que segurava).
     */
    void releaseFiles() {
        MediaPreview.stop();
        player.release();
        if (layers != null) layers.clear();
        audio.release();
        copies.release();
        mediaCache.release();
        mediaThumbs.clear();
        libraryWaiting.clear();
        splitRound++;
        splitting.clear();
        com.emgn.newzeditor.io.Background.stopAll(0);
    }

    /** Depois de {@link #releaseFiles} com um projeto aberto: tudo de novo, na mesma posição. */
    void reopenAfterRelease() {
        if (project == null || file == null) return;
        long at = player.positionMs();
        com.emgn.newzeditor.io.WorkFolder.touch(file.getParent());
        refreshAll(lastParse);
        player.seek(at);
        resumeSplits();
    }

    /** Há espaço no disco de novo: som, cópias, ondas e miniaturas que não couberam são pedidas já. */
    void retryWork() {
        audio.retryFull();
        copies.retryFull();
        mediaCache.retryFull();
        if (project != null && !player.isPlaying()) reloadPlayers();
    }

    void showEditor() {
        if (!shell.getChildren().contains(editorRoot)) shell.getChildren().setAll(editorRoot);
    }

    /** Onde ficam os projetos novos: a pasta escolhida nas Configurações ou "projetos", na pasta do editor. */
    Path projectsFolder() {
        if (projectsFolderOverride != null) return projectsFolderOverride;
        Path p = com.emgn.newzeditor.io.WorkFolder.pref("pastaProjetos");
        return p == null ? defaultProjectsFolder() : p;
    }

    Path defaultProjectsFolder() { return com.emgn.newzeditor.io.AppFolder.resolve("projetos"); }

    /** Pastas de onde os projetos não vieram todos ("Só os novos"): os que ficaram continuam no menu inicial. */
    private List<Path> olderProjectsFolders() {
        if (AutoTest.running) return List.of();
        List<Path> out = new ArrayList<>();
        for (String s : PREFS.get("pastasProjetosAntes", "").split("\n")) if (!s.isBlank()) out.add(Path.of(s));
        return out;
    }

    /** Todas as pastas com projetos: a dos novos e as de antes. */
    List<Path> projectRoots() {
        if (AutoTest.running && projectsFolderOverride == null) return List.of(); // o autoteste não olha os seus projetos
        List<Path> out = new ArrayList<>(List.of(projectsFolder()));
        for (Path p : olderProjectsFolders()) if (!out.contains(p)) out.add(p);
        return out;
    }

    /** A pasta de projetos em que este está (renomear e excluir levam a pasta dele inteira só dentro de uma delas). */
    Path rootOf(Path project) {
        Path p = project.toAbsolutePath().normalize();
        return projectRoots().stream().filter(r -> p.startsWith(r.toAbsolutePath().normalize())).findFirst().orElse(projectsFolder());
    }

    void useProjectsFolder(Path to) {
        Path before = projectsFolder();
        if (AutoTest.running) { projectsFolderOverride = to; return; }
        List<Path> older = new ArrayList<>(olderProjectsFolders());
        older.add(before);
        older.removeIf(p -> p.equals(to) || com.emgn.newzeditor.io.DiskSpace.diskThere(p) && com.emgn.newzeditor.io.MoveFolder.inside(p).isEmpty());
        PREFS.put("pastasProjetosAntes", String.join("\n", older.stream().map(Path::toString).distinct().toList()));
        if (to.equals(defaultProjectsFolder())) PREFS.remove("pastaProjetos"); else PREFS.put("pastaProjetos", to.toString());
        StoragePanel.saveWhere(this);
    }

    void useModelsFolder(Path to) {
        modelBrowser.models.useDir(to);
        modelBrowser.refresh();
        if (AutoTest.running) return;
        if (to.equals(com.emgn.newzeditor.io.AppFolder.resolve(com.emgn.newzeditor.io.Models.DIR))) PREFS.remove(com.emgn.newzeditor.io.Models.PREF);
        else PREFS.put(com.emgn.newzeditor.io.Models.PREF, to.toString());
        StoragePanel.saveWhere(this);
    }

    /** Pastas de projeto foram para outro lugar: recentes, onde a agulha estava, zoom e mídias que um usava do outro vão junto. */
    void projectsMoved(Map<Path, Path> moved) {
        if (moved.isEmpty()) return;
        java.util.function.UnaryOperator<Path> now = p -> {
            for (Map.Entry<Path, Path> e : moved.entrySet()) if (p.startsWith(e.getKey())) return e.getValue().resolve(e.getKey().relativize(p));
            return p;
        };
        for (Path p : recentProjects()) if (!now.apply(p).equals(p)) replaceRecent(p, now.apply(p));
        List<Path> all = new ArrayList<>();
        for (Path r : projectRoots()) all.addAll(ProjectStore.scan(r));
        for (Path p : recentProjects()) if (Files.isRegularFile(p) && !all.contains(p)) all.add(p);
        for (Map.Entry<Path, Path> e : moved.entrySet()) for (Path f : ProjectStore.scan(e.getValue())) {
            String was = zoomKey(e.getKey().resolve(e.getValue().relativize(f))), is = zoomKey(f);
            long at = positions().getLong(was, 0);
            if (at > 0) positions().putLong(is, at);
            String z = AutoTest.running ? null : PREFS.node("zoom").get(was, null);
            if (z != null) PREFS.node("zoom").put(is, z);
        }
        if (Files.isRegularFile(folders.linked.file())) all.add(folders.linked.file());
        com.emgn.newzeditor.io.MoveFolder.relink(all, moved);
        folders.refresh();
        com.emgn.newzeditor.io.WorkFolder.recheck();
    }

    /** Pastas de todos os projetos conhecidos (chame fora da janela: olha o disco). */
    List<Path> projectDirs() {
        java.util.LinkedHashSet<Path> out = new java.util.LinkedHashSet<>();
        for (Path r : projectRoots()) for (Path f : ProjectStore.scan(r)) out.add(f.getParent());
        for (Path f : recentProjects()) if (f.getParent() != null) out.add(f.toAbsolutePath().normalize().getParent());
        Path open = openDir;
        if (open != null) out.add(open);
        return List.copyOf(out);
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

    /** Projeto renomeado (a pasta mudou): o recente aponta para o caminho novo, no mesmo lugar da lista. */
    void replaceRecent(Path old, Path now) {
        if (AutoTest.running) return;
        List<String> list = new ArrayList<>();
        for (Path p : recentProjects()) list.add((p.equals(old) ? now : p).toString());
        PREFS.put("recentes", String.join("\n", list));
    }

    /** Manda para a Lixeira do Windows (nunca apaga de vez). O autoteste troca por uma que apaga só a cópia de teste. */
    static java.util.function.Predicate<Path> trash = EditorApp::moveToTrash;

    static boolean moveToTrash(Path p) {
        try {
            return java.awt.Desktop.isDesktopSupported()
                    && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.MOVE_TO_TRASH)
                    && java.awt.Desktop.getDesktop().moveToTrash(p.toFile());
        } catch (RuntimeException e) {
            return false;
        }
    }

    void forgetRecent(Path f) {
        List<String> list = new ArrayList<>();
        for (Path p : recentProjects()) if (!p.equals(f)) list.add(p.toString());
        PREFS.put("recentes", String.join("\n", list));
    }

    /** O MP4 saiu: quem estava como "editado, falta exportar" passa para "exportado". Os outros ficam como estão. */
    void markExported(Path project) {
        try {
            if (com.emgn.newzeditor.io.ProjectStatus.of(project) == com.emgn.newzeditor.io.ProjectStatus.EDITED)
                com.emgn.newzeditor.io.ProjectStatus.set(project, com.emgn.newzeditor.io.ProjectStatus.EXPORTED);
        } catch (IOException e) {
            log(t("Não consegui guardar a situação do projeto"), List.of(String.valueOf(e.getMessage())));
        }
    }

    void newProjectDialog() {
        javafx.scene.control.TextInputDialog d = new javafx.scene.control.TextInputDialog(t("Meu vídeo"));
        d.setTitle(t("Novo projeto"));
        d.setHeaderText(t("Nome do projeto"));
        d.setContentText(null);
        styleDialog(d);
        d.showAndWait().ifPresent(name -> {
            try {
                open(com.emgn.newzeditor.io.ProjectStore.create(projectsFolder(), name));
            } catch (IOException e) {
                createFailed(e, name, f -> open(f));
            }
        });
    }

    private void createFailed(IOException e, String name, java.util.function.Consumer<Path> then) {
        if (e instanceof com.emgn.newzeditor.io.DiskSpace.FullException full) {
            room.failed(full, t("criar o projeto {0}", name), () -> {
                try { then.accept(ProjectStore.create(projectsFolder(), name)); } catch (IOException again) { createFailed(again, name, then); }
            });
        } else alert(Alert.AlertType.ERROR, t("Não consegui criar o projeto"), why(e, projectsFolder()));
    }

    /** O motivo de um erro de disco em palavras: o disco desligado é o mais comum com os projetos em outro disco. */
    static String why(IOException e, Path where) {
        return com.emgn.newzeditor.io.DiskSpace.diskThere(where) ? String.valueOf(e.getMessage())
                : t("O disco {0} não está ligado. Ligue ele e tente de novo.", com.emgn.newzeditor.io.DiskSpace.diskName(where));
    }

    /** Pede o arquivo de vídeo e já cria um projeto com ele. Usado ao arrastar um vídeo no menu inicial. */
    void newProjectFromMedia(List<Path> media) {
        String name = media.get(0).getFileName().toString().replaceAll("\\.[^.]+$", "");
        try {
            Path f = com.emgn.newzeditor.io.ProjectStore.create(projectsFolder(), name);
            open(f);
            addMediaFiles(media, true); // projeto criado a partir do vídeo: ele já entra na timeline
        } catch (IOException e) {
            createFailed(e, name, f -> { open(f); addMediaFiles(media, true); });
        }
    }

    List<Node> themeControls() {
        Button themeB = iconButton(Icons.THEME, t("Tema escuro / claro"), () -> { theme.setDark(!theme.dark()); applyTheme(); });
        return List.of(themeB, new ThemeMenu(this));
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

    /** O que o editor aceita do Windows: a mesma lista das pastas vinculadas e da janela de abrir (vídeo, som e imagem). */
    static boolean isMediaFile(Path p) { return com.emgn.newzeditor.io.LinkedFolders.isMedia(p); }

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
                if (projectFile != null) { if (confirmDiscard(t("Abrir o projeto arrastado?"))) open(projectFile); }
                else if (media.isEmpty()) setStatus(t("Arraste vídeos, áudios, imagens ou um projeto .newz.json"));
                else if (project == null) newProjectFromMedia(media);
                else addMediaFiles(media);
            });
        });
    }

    private Runnable barFit = () -> { };

    private Node buildToolbar() {
        Text name = new Text("NewzEditor");
        name.getStyleClass().addAll("marca");
        name.setStyle("-fx-fill: -texto;");
        Text dot = new Text(".");
        dot.getStyleClass().addAll("marca", "marca-ponto");
        TextFlow brand = new TextFlow(name, dot);
        brand.setMaxHeight(Region.USE_PREF_SIZE); // no meio da barra, não no alto
        fileLabel.getStyleClass().add("arquivo");

        Button homeB = keyButton(Icons.HOME, t("Voltar ao início: seus projetos"), this::showHome, "Fechar projeto (voltar ao início)");
        Button save = keyButton(Icons.SAVE, t("Salvar"), this::save, "Salvar");
        Button undoB = keyButton(Icons.UNDO, t("Desfazer"), this::undo, "Desfazer");
        Button redoB = keyButton(Icons.REDO, t("Refazer"), this::redo, "Refazer");

        Button export = new Button(t("Exportar MP4"), Icons.icon(Icons.EXPORT));
        export.getStyleClass().add("primario");
        export.setTooltip(keys.tip(t("Gera um MP4 igual à prévia"), "Exportar MP4"));
        export.setOnAction(e -> ExportDialog.chooseAndExport(this));

        Button ai = iconButton(Icons.COPY, t("Copiar pedido para IA: regras, mídias e JSON atual, para colar no chat da IA"), this::copyAiPrompt);
        savedLabel.getStyleClass().add("salvo");
        HBox titleBox = new HBox(8, fileLabel, savedLabel);
        titleBox.setAlignment(Pos.CENTER);
        Region left = new Region(), right = new Region();
        HBox.setHgrow(left, Priority.ALWAYS);
        HBox.setHgrow(right, Priority.ALWAYS);
        Node logo = logoView(24);
        Button help = helpButton();
        List<Node> themes = themeControls();
        javafx.scene.control.MenuBar menus = buildMenuBar();
        HBox bar = new HBox(4, homeB, logo, brand, gap(6), menus, gap(4), save, undoB, redoB, left, titleBox, right, ai);
        bar.getChildren().addAll(themes);
        bar.getChildren().addAll(help, gap(8), export, gap(10), windowControls());
        for (Node n : bar.getChildren()) if (n instanceof Region r && n != titleBox && n != left && n != right) r.setMinWidth(Region.USE_PREF_SIZE); // só o nome do projeto encolhe
        savedLabel.setMinWidth(Region.USE_PREF_SIZE);
        titleBox.setMinWidth(0);
        // tela estreita: some primeiro o que também está nos menus
        barFit = Fit.collapse(bar, () -> Fit.needed(bar, titleBox, 170), List.of(Fit.hide(brand), Fit.hide(help), Fit.iconOnly((ThemeMenu) themes.get(1)),
                Fit.hide(ai), Fit.hide(themes.get(0)), Fit.hide(logo), Fit.hide(undoB, redoB)));
        bar.setPadding(new Insets(0, 0, 0, 14));
        bar.setMinHeight(48);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("barra");
        chrome.dragArea(bar);
        return bar;
    }

    /** Minimizar, maximizar e fechar, na própria barra (a barra branca do Windows não aparece). */
    Node windowControls() {
        return chrome.controls(() -> stage.fireEvent(new javafx.stage.WindowEvent(stage, javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST)));
    }

    private javafx.scene.control.MenuBar buildMenuBar() {
        javafx.scene.control.Menu fileMenu = new javafx.scene.control.Menu(t("Arquivo"));
        fileMenu.getItems().addAll(
                keys.menuItem("Novo projeto"), keys.menuItem("Abrir projeto"), keys.menuItem("Salvar"),
                new javafx.scene.control.SeparatorMenuItem(),
                keys.menuItem("Exportar MP4"),
                Shortcuts.menuItem(t("Copiar pedido para IA"), "", this::copyAiPrompt),
                Shortcuts.menuItem(t("Mostrar na pasta"), "", () -> { if (file != null) showInFolder(file); }),
                keys.menuItem("Recarregar do disco"),
                new javafx.scene.control.SeparatorMenuItem(),
                keys.menuItem("Fechar projeto (voltar ao início)"));
        javafx.scene.control.Menu edit = new javafx.scene.control.Menu(t("Editar"));
        edit.getItems().addAll(
                keys.menuItem("Desfazer"), keys.menuItem("Refazer"),
                new javafx.scene.control.SeparatorMenuItem(),
                keys.menuItem("Dividir no cursor"), keys.menuItem("Dividir só o trecho escolhido"), keys.menuItem("Entrada do trecho = cursor"), keys.menuItem("Saída do trecho = cursor"),
                keys.menuItem("Nova legenda no cursor"), keys.menuItem("Apagar o selecionado"), keys.menuItem("Copiar"), keys.menuItem("Colar no cursor"), keys.menuItem("Duplicar"),
                keys.menuItem("Mover trecho para antes"), keys.menuItem("Mover trecho para depois"),
                new javafx.scene.control.SeparatorMenuItem(),
                keys.menuItem("Importar mídia"),
                Shortcuts.menuItem(t("Vídeo com vários áudios: perguntar de novo"), "", () -> {
                    PREFS.remove("separarAudios");
                    setStatus(t("No próximo vídeo com vários áudios, o editor pergunta se quer separar"));
                }));
        javafx.scene.control.Menu view = new javafx.scene.control.Menu(t("Exibir"));
        view.getItems().addAll(
                keys.menuItem("Mostrar/esconder biblioteca"), keys.menuItem("Mostrar/esconder detalhes"),
                keys.menuItem("Mostrar/esconder problemas"),
                new javafx.scene.control.SeparatorMenuItem(),
                keys.menuItem("Tema escuro/claro"), keys.menuItem("Atalhos do teclado"),
                new javafx.scene.control.SeparatorMenuItem(),
                Shortcuts.menuItem(t("Configurações"), "", this::showSettings));
        javafx.scene.control.MenuBar bar = new javafx.scene.control.MenuBar(fileMenu, edit, view);
        for (javafx.scene.control.Menu m : bar.getMenus())
            m.setOnShown(e -> { if (m.getParentPopup() != null && m.getParentPopup().getScene() != null) theme.apply(m.getParentPopup().getScene().getRoot()); });
        bar.getStyleClass().add("menu-principal");
        return bar;
    }

    /** Configurações numa janela (no início, onde não há o painel da direita). */
    void settingsDialog() {
        Dialog<Void> d = new Dialog<>();
        styleDialog(d);
        d.setTitle(t("Configurações"));
        Node n = new SettingsPanel(this).node();
        ((javafx.scene.layout.Region) n).setPrefSize(460, Math.min(560, Fit.area(stage.getX() + 40, stage.getY() + 40).getHeight() - 150));
        d.getDialogPane().setContent(n);
        d.getDialogPane().getButtonTypes().add(new ButtonType(t("Fechar"), ButtonBar.ButtonData.CANCEL_CLOSE));
        d.showAndWait();
    }

    Button helpButton() {
        return keyButton(Icons.KEYBOARD, t("Atalhos do teclado: ver e trocar as teclas"), this::toggleHelp, "Atalhos do teclado");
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
    }

    /** Você está arrastando um divisor agora (aí a janela não repõe os tamanhos guardados). */
    private boolean draggingDivider;
    /** Onde estava a divisória que você apertou: um clique sem arrastar não escolhe tamanho nenhum. */
    private double[] dividerFrom;
    private SplitPane dividerOf;

    /** Guarda o tamanho quando você solta um divisor que arrastou (e só aí). */
    private void watchDividerDrag(SplitPane sp, Runnable save) {
        // a divisória da timeline fica dentro do painel das laterais: cada um só cuida das suas (antes a de fora
        // atendia as duas, e a altura da timeline não era guardada)
        sp.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e -> {
            for (Node n = e.getPickResult().getIntersectedNode(); n != null && n != sp; n = n.getParent())
                if (n.getStyleClass().contains("split-pane-divider") && n.getParent() == sp) { draggingDivider = true; dividerOf = sp; dividerFrom = sp.getDividerPositions(); return; }
        });
        sp.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_RELEASED, e -> {
            if (!draggingDivider || dividerOf != sp) return;
            draggingDivider = false;
            if (!java.util.Arrays.equals(dividerFrom, sp.getDividerPositions())) save.run();
        });
    }

    private void saveSideWidths() {
        boolean lib = hsplit.getItems().contains(libraryPane), det = hsplit.getItems().contains(detailsPane);
        double w = hsplit.getWidth();
        if (w <= 200 || AutoTest.running) return;
        double[] pos = hsplit.getDividerPositions();
        if (lib && pos.length > 0) PREFS.putDouble("pxBiblioteca", pos[0] * w);
        if (det && pos.length > 0) PREFS.putDouble("pxDetalhes", (1 - pos[pos.length - 1]) * w);
    }

    /**
     * Altura (px) que você escolheu para a área da timeline (-1 = a padrão) e a altura das faixas naquela hora. Faixas mais altas
     * que isso fazem a área crescer {@link #timelineGrown} px; voltando, ela volta ao tamanho escolhido.
     */
    private double timelinePx = -1, timelineGrown, timelineScale = 1;

    private void saveTimelineHeight() {
        double h = vsplit.getHeight();
        if (h <= 200 || vsplit.getDividers().size() != 1) return;
        timelinePx = (1 - vsplit.getDividerPositions()[0]) * h;
        timelineGrown = 0;
        timelineScale = timelineView.rowScale();
        keepTimelineHeight();
    }

    private void keepTimelineHeight() {
        if (AutoTest.running) return;
        if (timelinePx > 0) PREFS.putDouble("pxTimeline", timelinePx);
        PREFS.putDouble("pxTimelineCresceu", timelineGrown);
        PREFS.putDouble("alturaFaixasBase", timelineScale);
    }

    /** A altura escolhida, sem o que cresceu por causa das faixas. */
    private double chosenTimeline(double hh) {
        double usual = hh < 560 ? 0.56 : hh < 720 ? 0.62 : 0.68; // tela baixa: mais espaço para as faixas
        double t = AutoTest.running ? usual : PREFS.getDouble("divTimeline", usual);
        return timelinePx > 0 ? timelinePx : (1 - (t < 0.2 || t > 0.9 ? 0.68 : t)) * hh;
    }

    private void applyTimelineHeight() {
        double hh = vsplit.getHeight();
        if (hh <= 0 || vsplit.getDividers().size() != 1) return;
        double chosen = chosenTimeline(hh);
        // crescer sozinha vai até três quartos; o tamanho escolhido por você pode passar disso
        double px = timelineGrown > 0 ? Math.max(chosen, Math.min(chosen + timelineGrown, hh * 0.75)) : chosen;
        vsplit.setDividerPositions(Math.max(0.1, Math.min(0.9, 1 - px / hh)));
    }

    /** Põe os divisores onde você deixou da última vez. */
    private void applyDividers() {
        applySideWidths();
        applyTimelineHeight();
    }

    private void applySideWidths() {
        boolean lib = hsplit.getItems().contains(libraryPane), det = hsplit.getItems().contains(detailsPane);
        // o autoteste sempre parte das larguras padrão (não das que o usuário deixou)
        double l = AutoTest.running ? 0.17 : PREFS.getDouble("divEsquerda", 0.17), r = AutoTest.running ? 0.74 : PREFS.getDouble("divDireita", 0.74);
        // larguras guardadas em pixels: a janela pode abrir de outro tamanho (pequena e depois maximizada)
        double w = hsplit.getWidth();
        if (!AutoTest.running && w > 200) {
            double lpx = PREFS.getDouble("pxBiblioteca", -1), rpx = PREFS.getDouble("pxDetalhes", -1);
            // janela estreita: encolhe só nesta vez (o tamanho guardado não muda)
            if (lpx > 0) l = Math.max(0.05, Math.min(0.45, lpx / w));
            if (rpx > 0) r = Math.max(0.5, Math.min(0.97, 1 - rpx / w));
        }
        if (l < 0.05 || l > 0.45) l = 0.17;
        if (r < 0.5 || r > 0.97) r = 0.74;
        if (lib && det) hsplit.setDividerPositions(l, r);
        else if (lib) hsplit.setDividerPositions(l);
        else if (det) hsplit.setDividerPositions(r);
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

    /** Abas da biblioteca: 0 = Mídias, 1 = Pastas, 2 = Modelos. */
    static final int LIB_MEDIA = 0, LIB_FOLDERS = 1, LIB_MODELS = 2;
    final javafx.scene.control.TextField librarySearch = new javafx.scene.control.TextField();
    private final List<Button> libTabs = new ArrayList<>();
    private final StackPane libContent = new StackPane();
    private Node[] libPages;
    int libraryTab;

    private Node buildLibrary() {
        Button importB = new Button(t("Importar"), Icons.icon(Icons.ADD));
        importB.getStyleClass().add("secundario");
        importB.setTooltip(keys.tip(t("Importar mídia: entra como trecho inteiro no corte mais perto do cursor"), "Importar mídia"));
        importB.setOnAction(e -> addMedia());
        importB.setFocusTraversable(false);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox mediaHead = new HBox(6, spacer, importB);
        mediaHead.setAlignment(Pos.CENTER_RIGHT);
        VBox.setVgrow(mediaList, Priority.ALWAYS);
        mediaList.setPlaceholder(hint(t("Nenhuma mídia. Importe ou arraste um vídeo para a janela.")));
        mediaList.setCellFactory(lv -> new MediaCell());
        mediaList.setContextMenu(mediaMenu());
        mediaList.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE); // Ctrl, Shift e Ctrl+A
        mediaList.setOnMouseClicked(e -> { if (e.isStillSincePress() && selectedMedia() != null) { lastSelection = "media"; sayChosen(chosenMedia().size()); } });
        mediaList.setOnKeyReleased(e -> { if (selectedMedia() != null && (e.isShiftDown() || e.getCode() == KeyCode.A)) { lastSelection = "media"; sayChosen(chosenMedia().size()); } });
        VBox mediaPage = new VBox(6, mediaHead, mediaList);
        folders.used = this::isUsed;
        mediaList.widthProperty().addListener((o, a, b) -> { if (a.doubleValue() < 250 != b.doubleValue() < 250) javafx.application.Platform.runLater(mediaList::refresh); }); // miniatura menor na lista estreita
        libPages = new Node[]{mediaPage, folders.node(), modelBrowser.node()};
        for (Node n : libPages) VBox.setVgrow(n, Priority.ALWAYS);
        libContent.getChildren().setAll(libPages);
        VBox.setVgrow(libContent, Priority.ALWAYS);

        // abas no topo, como no Clipchamp: Mídias | Pastas | Modelos
        HBox tabsBar = new HBox(2);
        tabsBar.getStyleClass().add("grupo-abas");
        String[] names = {t("Mídias"), t("Pastas"), t("Modelos")};
        for (int i = 0; i < names.length; i++) {
            int idx = i;
            Button b = new Button(names[i]);
            b.getStyleClass().add("aba-grupo");
            b.setFocusTraversable(false);
            b.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(b, Priority.ALWAYS);
            b.setOnAction(e -> showLibraryTab(idx));
            libTabs.add(b);
            tabsBar.getChildren().add(b);
        }
        librarySearch.setPromptText(t("Pesquisar"));
        librarySearch.setFocusTraversable(false);
        librarySearch.getStyleClass().add("pesquisa");
        librarySearch.textProperty().addListener((o, a, b) -> applyLibrarySearch());
        librarySearch.setOnKeyPressed(e -> { if (e.getCode() == KeyCode.ESCAPE) { librarySearch.clear(); e.consume(); } });
        Node glass = Icons.icon(Icons.SEARCH);
        StackPane search = new StackPane(librarySearch, glass);
        StackPane.setAlignment(glass, Pos.CENTER_LEFT);
        StackPane.setMargin(glass, new Insets(0, 0, 0, 8));
        glass.setMouseTransparent(true);
        librarySearch.setPadding(new Insets(5, 8, 5, 30));

        libTitle.getStyleClass().add("titulo-secao");
        libTitle.setVisible(false); libTitle.setManaged(false);
        VBox box = new VBox(10, libTitle, tabsBar, search, libContent, hint(t("Os arquivos de mídia nunca são alterados.")));
        box.setPadding(new Insets(12));
        box.setMinWidth(200);
        tabsBar.widthProperty().addListener((o, a, b) -> tabsBar.pseudoClassStateChanged(Fit.COMPACT, b.doubleValue() < 230));
        for (Button b : libTabs) b.setMinWidth(Region.USE_PREF_SIZE);
        box.getStyleClass().add("lateral");
        showLibraryTab(AutoTest.running ? LIB_MEDIA : Math.max(0, Math.min(2, PREFS.getInt("abaBiblioteca", LIB_MEDIA))));
        return box;
    }

    /** Mostra uma aba da biblioteca (Mídias, Pastas ou Modelos); a pesquisa vale para ela. */
    void showLibraryTab(int idx) {
        libraryTab = idx;
        for (int i = 0; i < libPages.length; i++) {
            libPages[i].setVisible(i == idx);
            libPages[i].setManaged(i == idx);
            libTabs.get(i).pseudoClassStateChanged(ATIVO, i == idx);
        }
        if (!AutoTest.running) PREFS.putInt("abaBiblioteca", idx);
        applyLibrarySearch();
    }

    private void applyLibrarySearch() {
        String q = librarySearch.getText() == null ? "" : librarySearch.getText().strip();
        // cada aba filtra só ela; as outras voltam a mostrar tudo
        folders.filter(libraryTab == LIB_FOLDERS ? q : "");
        modelBrowser.filter(libraryTab == LIB_MODELS ? q : "");
        fillMediaList();
    }

    /** O texto aparece no nome? (sem ligar para maiúsculas e acentos) */
    static boolean matches(String name, String filter) {
        if (filter == null || filter.isBlank()) return true;
        return fold(name).contains(fold(filter.strip()));
    }

    private static String fold(String s) {
        return java.text.Normalizer.normalize(s == null ? "" : s, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(java.util.Locale.ROOT);
    }

    /** A lista de mídias (com a pesquisa da biblioteca, se estiver na aba Mídias). Os itens são os IDs das mídias. */
    private String mediaSig;

    private void fillMediaList() {
        if (project == null) { mediaList.getItems().clear(); mediaSig = null; return; }
        String q = libraryTab == LIB_MEDIA ? librarySearch.getText() : "";
        List<String> sel = chosenMedia();
        owners = com.emgn.newzeditor.model.LinkedAudio.owners(project);
        List<String> ids = project.media.stream().filter(m -> libKind == null || isAudioOnly(m.path) == (libKind == Project.TrackKind.AUDIO))
                .filter(m -> matches(m.path.replaceFirst("^.*/", ""), q)).filter(m -> !insideVideo(m)).map(m -> m.id).toList();
        // a mesma lista (mesmas mídias, caminhos e durações): não refaz (piscava a cada edição)
        StringBuilder sig = new StringBuilder();
        for (String id : ids) {
            Project.Media m = project.media(id);
            sig.append(id).append('|').append(m.path).append('|').append(m.durationMs).append('|').append(audioNote(m)).append(';');
        }
        if (!sig.toString().equals(mediaSig)) {
            mediaSig = sig.toString();
            mediaList.setItems(FXCollections.observableArrayList(ids));
            chooseMedia(sel);
        }
        if (mediaList.getSelectionModel().isEmpty() && !ids.isEmpty()) mediaList.getSelectionModel().select(0);
    }

    /** As mídias escolhidas na biblioteca, na ordem da lista. */
    List<String> chosenMedia() {
        List<String> all = mediaList.getItems();
        return mediaList.getSelectionModel().getSelectedIndices().stream().filter(i -> i != null && i >= 0 && i < all.size()).sorted().map(all::get).toList();
    }

    /** Escolhe estas mídias na lista (as que estão à mostra). */
    void chooseMedia(java.util.Collection<String> ids) {
        mediaList.getSelectionModel().clearSelection();
        for (int i = 0; i < mediaList.getItems().size(); i++) if (ids.contains(mediaList.getItems().get(i))) mediaList.getSelectionModel().select(i);
    }

    /** Com dois ou mais arquivos escolhidos na biblioteca (ou nas Pastas), diz o que dá para fazer com eles. */
    void sayChosen(int count) { if (count > 1) setStatus(t("{0} arquivos escolhidos: arraste para a timeline e entram um depois do outro", count)); }

    /**
     * Áudio separado de um vídeo do projeto: fica guardado com o vídeo (a linha dele mostra "+ 1 áudio") e só aparece na
     * timeline. Se o arquivo dele sumiu, volta para a lista, para dar para relocalizar.
     */
    private boolean insideVideo(Project.Media m) {
        if (!owners.containsKey(m) || file == null || MediaPaths.portabilityIssue(m.path) != null) return false;
        return com.emgn.newzeditor.io.FileExists.isFile(MediaPaths.resolve(file.getParent(), m.path));
    }

    /** Áudio separado → vídeo dele, como estava na última vez que a lista foi montada (a cada edição). */
    private java.util.Map<Project.Media, Project.Media> owners = java.util.Map.of();

    /** Na linha do vídeo: "separando os áudios…" ou quantos áudios separados ele tem (vazio = nenhum). */
    private String audioNote(Project.Media m) {
        if (isAudioOnly(m.path)) return "";
        if (!splitting.isEmpty() && splitting.contains(MediaPaths.resolve(file.getParent(), m.path))) return t("separando os áudios…");
        int count = (int) owners.values().stream().filter(v -> v == m).count();
        return count == 0 ? "" : n(count, "+ 1 áudio separado", "+ {0} áudios separados");
    }

    /** Botão direito numa mídia: achar o arquivo quando ele saiu do lugar. */
    private ContextMenu mediaMenu() {
        MenuItem relocate = new MenuItem(t("Relocalizar: escolher onde o arquivo está agora"));
        relocate.setOnAction(e -> relocateSelected());
        MenuItem split = new MenuItem(t("Separar os áudios do vídeo"));
        split.setOnAction(e -> splitChosen());
        MenuItem back = new MenuItem(t("Pôr de volta o áudio separado"));
        back.setOnAction(e -> restoreSplitAudio(clipsWithoutSplit(chosenMedia())));
        MenuItem auto = new MenuItem(t("Procurar automaticamente pelo nome"));
        auto.setOnAction(e -> autoLocateMissing());
        MenuItem remove = new MenuItem(t("Tirar da biblioteca (o arquivo não é apagado)"));
        remove.setOnAction(e -> removeMedia(chosenMedia(), false));
        remove.getStyleClass().add("perigo");
        ContextMenu m = new ContextMenu(split, back, new javafx.scene.control.SeparatorMenuItem(), relocate, auto, new javafx.scene.control.SeparatorMenuItem(), remove);
        m.setOnShowing(e -> {
            theme.apply(m.getScene().getRoot());
            List<String> chosen = project == null ? List.of() : chosenMedia();
            relocate.setDisable(chosen.size() != 1);
            remove.setDisable(chosen.isEmpty());
            split.setDisable(chosen.stream().map(project::media).noneMatch(this::canSplit));
            back.setDisable(chosen.isEmpty() || clipsWithoutSplit(chosen).isEmpty());
        });
        return m;
    }

    boolean removeMedia(String mediaId, boolean sure) { return removeMedia(List.of(mediaId), sure); }

    /**
     * Tira as mídias da lista do projeto, e com cada vídeo os áudios separados dele; os arquivos no disco não são tocados.
     * Se estão na timeline, pergunta antes (a não ser com {@code sure}), porque os itens delas saem junto. Devolve se tirou.
     */
    boolean removeMedia(List<String> mediaIds, boolean sure) {
        if (project == null) return false;
        List<Project.Media> list = mediaIds.stream().map(project::media).filter(Objects::nonNull).toList();
        if (list.isEmpty()) return false;
        java.util.Set<Project.Media> all = new java.util.LinkedHashSet<>(list);
        for (Project.Media m : list) all.addAll(com.emgn.newzeditor.model.LinkedAudio.splitsOf(project, m));
        String name = list.size() == 1 ? Project.fileName(list.get(0).path) : t("{0} arquivos", list.size());
        java.util.Set<String> gone = new java.util.HashSet<>(), mids = new java.util.HashSet<>();
        for (Project.Media m : all) mids.add(m.id);
        for (Project.Clip c : project.allClips()) if (c.mediaId != null && mids.contains(c.mediaId)) {
            if (locked(c)) return false; // o status diz qual faixa está travada
            gone.add(c.id);
        }
        long caps = project.captions.stream().filter(x -> gone.contains(x.clipId)).count();
        if (!gone.isEmpty() && !sure) {
            String text = (list.size() == 1 ? n(gone.size(), "1 item da timeline usa este arquivo e sai junto.", "{0} itens da timeline usam este arquivo e saem junto.")
                    : n(gone.size(), "1 item da timeline usa estes arquivos e sai junto.", "{0} itens da timeline usam estes arquivos e saem junto."))
                    + (caps > 0 ? " " + n((int) caps, "1 legenda também sai.", "{0} legendas também saem.") : "")
                    + "\n" + t("O arquivo no disco não é apagado.");
            if (!ask(t("Tirar {0} da biblioteca?", name), text)) return false;
        }
        edit(t("tirou {0} da biblioteca", name), () -> {
            ClipEdit.delete(project, gone, audioFollows());
            project.media.removeAll(all);
        });
        for (Project.Media m : list) com.emgn.newzeditor.io.AudioSplitter.pending(com.emgn.newzeditor.io.WorkFolder.of(file.getParent()), m.path, false);
        MediaPreview.stop();
        setStatus((list.size() == 1 ? t("{0} saiu da biblioteca (o arquivo continua no disco)", name)
                : t("{0} saíram da biblioteca (os arquivos continuam no disco)", name)) + undoHint());
        return true;
    }

    javafx.scene.control.ToggleButton selectButton;

    /** Botão Selecionar: ligado, arrastar na timeline (até em cima de um trecho) escolhe uma área. Esc desliga. */
    void selectMode(boolean on) {
        timelineView.setSelectMode(on);
        selectButton.setSelected(on);
        setStatus(on ? t("Selecionar ligado: arraste para escolher uma área, clique para pôr ou tirar um item. Esc sai.") : t("Selecionar desligado"));
    }

    /** Contas de "o que cabe" das barras: refeitas quando muda a letra (tema) ou o idioma. */
    private final List<Runnable> fits = new ArrayList<>();

    private Node buildTimelinePane() {
        // esquerda: ferramentas · meio: tocar e tempo · direita: faixa e zoom (como nos editores de vídeo do Windows)
        Button zoomOut = iconText("−", t("Afastar"), "Afastar (zoom −)"), zoomIn = iconText("+", t("Aproximar (Ctrl+roda do mouse também)"), "Aproximar (zoom +)");
        Button fitB = iconText(t("Tudo"), t("Ajustar à tela: mostra a montagem inteira"), "Ajustar à tela");
        zoomOut.setOnAction(e -> timelineView.zoom(1 / 1.5));
        zoomIn.setOnAction(e -> timelineView.zoom(1.5));
        fitB.setOnAction(e -> timelineView.fit());
        javafx.scene.control.MenuButton addTrackB = new javafx.scene.control.MenuButton(t("Faixa"), Icons.icon(Icons.ADD));
        addTrackB.setTooltip(new Tooltip(t("Nova faixa. Botão direito no nome de uma faixa: volume, renomear e mais")));
        MenuItem addAudio = new MenuItem(t("Nova faixa embaixo"));
        addAudio.setOnAction(e -> addTrack(Project.TrackKind.AUDIO));
        MenuItem addVideo = new MenuItem(t("Nova faixa em cima"));
        addVideo.setOnAction(e -> addTrack(Project.TrackKind.VIDEO));
        addTrackB.getItems().addAll(addVideo, addAudio);
        addTrackB.setOnShown(e -> { if (addTrackB.getContextMenu() != null) theme.apply(addTrackB.getContextMenu().getScene().getRoot()); });

        selectButton = new javafx.scene.control.ToggleButton(t("Selecionar"), Icons.icon(Icons.SELECT));
        selectButton.setId("selecionar");
        selectButton.getStyleClass().add("liga-area");
        selectButton.setFocusTraversable(false);
        selectButton.setMinWidth(Region.USE_PREF_SIZE);
        selectButton.setTooltip(keys.tip(t("Selecionar: arraste na timeline para escolher uma área; clique para pôr ou tirar um item"), "Selecionar uma área"));
        selectButton.setOnAction(e -> selectMode(selectButton.isSelected()));
        HBox tools = new HBox(2, selectButton,
                keyButton(Icons.CUT, t("Dividir no cursor"), this::splitAtCursor, "Dividir no cursor"),
                keyButton(Icons.DELETE, t("Apagar o selecionado"), this::deleteSelected, "Apagar o selecionado"));
        tools.setAlignment(Pos.CENTER_LEFT);

        playButton.getStyleClass().add("tocar");
        playButton.setOnAction(e -> player.togglePlay());
        playButton.setTooltip(keys.tip(t("Tocar / pausar"), "Tocar / pausar"));
        updatePlayIcon();
        Button toStart = keyButton(Icons.TO_START, t("Ir para o início"), () -> seekTo(0), "Início");
        Button prevCut = keyButton(Icons.PREV_CUT, t("Corte anterior"), () -> jumpCut(-1), "Corte anterior");
        Button nextCut = keyButton(Icons.NEXT_CUT, t("Próximo corte"), () -> jumpCut(1), "Próximo corte");
        // voltar / avançar 5 s, dos dois lados do tocar (como no Clipchamp)
        back5 = keyButton(Icons.REPLAY, t("Voltar 5 segundos"), () -> seekTo(player.positionMs() - 5000), "Voltar 5 segundos");
        back5.setGraphic(skipIcon(false));
        fwd5 = keyButton(Icons.REPLAY, t("Avançar 5 segundos"), () -> seekTo(player.positionMs() + 5000), "Avançar 5 segundos");
        fwd5.setGraphic(skipIcon(true));
        timeLabel.getStyleClass().add("tempo");
        timeLabel.setMinWidth(Region.USE_PREF_SIZE); // o tempo nunca é cortado com "…"
        sourceLabel.getStyleClass().add("dica");
        Button full = keyButton(Icons.FULLSCREEN, t("Ver em tela cheia"), () -> FullScreen.open(this), "Ver em tela cheia");
        full.setId("tela-cheia");
        HBox transport = new HBox(6, toStart, prevCut, back5, playButton, fwd5, nextCut, gap(6), timeLabel, full);
        transport.setAlignment(Pos.CENTER);
        transport.setMaxWidth(Region.USE_PREF_SIZE);

        // altura das faixas: régua deslizante (também Alt+roda do mouse e atalhos)
        rowHeight.setMin(TimelineView.MIN_ROW_SCALE);
        rowHeight.setMax(TimelineView.MAX_ROW_SCALE);
        rowHeight.setPrefWidth(80);
        rowHeight.setValue(timelineView.rowScale());
        rowHeight.setTooltip(keys.tip(t("Altura das faixas (Alt+roda do mouse também)"), "Faixas mais altas"));
        rowHeight.valueProperty().addListener((o, a, b) -> timelineView.setRowScale(b.doubleValue()));
        Label heightIcon = new Label("↕");
        heightIcon.getStyleClass().add("dica");
        HBox heightBox = new HBox(4, heightIcon, rowHeight);
        heightBox.setAlignment(Pos.CENTER);

        Region sourceGap = gap(8), trackGap = gap(8), heightGap = gap(8);
        HBox right = new HBox(4, sourceLabel, sourceGap, addTrackB, trackGap, heightBox, heightGap, zoomOut, zoomIn, fitB);
        right.setAlignment(Pos.CENTER_RIGHT);
        for (Node n : List.of(zoomOut, zoomIn, fitB, addTrackB, rowHeight)) n.setFocusTraversable(false);
        for (Region r : List.of(zoomOut, zoomIn, fitB, addTrackB)) r.setMinWidth(Region.USE_PREF_SIZE); // quem encolhe é o texto do trecho, nunca o nome do botão

        // tocar no meio de verdade: os dois lados têm a mesma largura (a do maior), então o centro fica no centro da linha;
        // se faltar espaço, o centro anda um pouco, mas nada se sobrepõe
        StackPane leftSide = new StackPane(tools), rightSide = new StackPane(right);
        StackPane.setAlignment(tools, Pos.CENTER_LEFT);
        StackPane.setAlignment(right, Pos.CENTER_RIGHT);
        for (StackPane side : List.of(leftSide, rightSide)) HBox.setHgrow(side, Priority.ALWAYS);
        HBox head = new HBox(8, leftSide, transport, rightSide);
        timelineHead = head;
        head.setAlignment(Pos.CENTER);
        head.setPadding(new Insets(6, 10, 4, 10));
        // (a linha não exige largura: assim nunca empurra a biblioteca e os detalhes; o que não cabe some antes)
        head.setMinWidth(0);
        javafx.scene.shape.Rectangle headClip = new javafx.scene.shape.Rectangle();
        headClip.widthProperty().bind(head.widthProperty());
        headClip.heightProperty().bind(head.heightProperty());
        head.setClip(headClip);
        for (Node n : transport.getChildren()) if (n instanceof Region r) r.setMinWidth(Region.USE_PREF_SIZE);
        // janela estreita: some primeiro o que tem outro jeito de fazer (Alt+roda muda a altura, ↑ e ↓ vão de corte em corte,
        // Ctrl+roda dá zoom); por último os nomes viram só o desenho
        java.util.function.DoubleSupplier needed = () -> {
            double l = tools.prefWidth(-1), r = right.prefWidth(-1);
            leftSide.setMinWidth(l);
            rightSide.setMinWidth(r);
            leftSide.setPrefWidth(Math.max(l, r));
            rightSide.setPrefWidth(Math.max(l, r));
            // com o tempo do original à mostra, só se o tocar continuar bem no meio
            return (sourceLabel.isManaged() ? 2 * Math.max(l, r) : l + r) + transport.prefWidth(-1) + 2 * head.getSpacing() + 20;
        };
        fits.add(Fit.collapse(head, needed, List.of(Fit.hide(sourceLabel, sourceGap), Fit.hide(heightBox, heightGap), Fit.hide(prevCut, nextCut), Fit.iconOnly(selectButton),
                Fit.hide(toStart), Fit.iconOnly(addTrackB), Fit.hide(zoomOut, zoomIn, trackGap), Fit.hide(back5, fwd5), Fit.hide(addTrackB),
                yes -> { timeLabel.pseudoClassStateChanged(Fit.COMPACT, yes); timeLabel.applyCss(); }, Fit.hide(fitB), Fit.hide(full), Fit.hide(selectButton))));
        timeLabel.textProperty().addListener((o, a, b) -> { if (a == null || a.length() != b.length()) fits.get(0).run(); });
        VBox.setVgrow(timelineView, Priority.ALWAYS);
        VBox box = new VBox(head, timelineView);
        box.setMinHeight(150);
        box.getStyleClass().add("area-timeline");
        return box;
    }

    /** Faixas mudaram de altura: lembra, acerta a régua e, se elas não cabem, a área cresce só o que elas cresceram (e volta com elas). */
    private void rowScaleChanged(double s) {
        if (!AutoTest.running) PREFS.putDouble("alturaFaixas", s);
        if (Math.abs(rowHeight.getValue() - s) > 1e-6) rowHeight.setValue(s);
        setStatus(t("Altura das faixas: {0}%", Math.round(s * 100)));
        double hh = vsplit.getHeight();
        if (hh <= 0 || project == null) return;
        // o que falta para caber todas (contando a linha dos botões e a divisória), mas nunca mais do que as faixas cresceram
        double missing = timelineView.neededHeight() + timelineHead.getHeight() + 14 - chosenTimeline(hh);
        timelineGrown = Math.max(0, Math.min(missing, timelineView.grownSince(timelineScale)));
        applyTimelineHeight();
        keepTimelineHeight();
    }

    private Button iconText(String text, String tip, String shortcut) {
        Button b = new Button(text);
        b.setTooltip(keys.tip(tip, shortcut));
        return b;
    }


    // ---------------------------------------------------------------- barras de ícones (esquerda e direita)

    private final List<Button> leftRail = new ArrayList<>(), rightRail = new ArrayList<>();
    private Button mediaRailB;
    private Button musicRailB, overRailB;
    /** O que a biblioteca mostra: null = tudo; AUDIO = só sons (Música); VIDEO = vídeos e imagens (Por cima). */
    Project.TrackKind libKind;
    private final Label libTitle = new Label();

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
        mediaRailB = railButton(Icons.MOVIE, t("Mídia"), t("Sua mídia: mostrar ou esconder a biblioteca"), () -> togglePane("verBiblioteca"));
        mediaRailB.setOnAction(e -> libraryMode(null));
        musicRailB = railButton(Icons.MUSIC, t("Música"), t("Músicas e efeitos sonoros (do projeto e das pastas vinculadas): ouvir e arrastar para a timeline"), () -> libraryMode(Project.TrackKind.AUDIO));
        overRailB = railButton(Icons.LAYERS, t("Por cima"), t("Vídeos e imagens para pôr por cima (do projeto e das pastas vinculadas)"), () -> libraryMode(Project.TrackKind.VIDEO));
        Button text = railButton(Icons.TEXT, t("Texto"), t("Novo texto animado no cursor"), this::addTextAtCursor);
        leftRail.addAll(List.of(mediaRailB, musicRailB, overRailB, text));
        VBox rail = new VBox(4);
        rail.getChildren().addAll(leftRail);
        rail.setPadding(new Insets(8, 4, 8, 4));
        rail.getStyleClass().add("trilho");
        updateRails();
        return Fit.rail(rail);
    }

    /**
     * Botões Mídia, Música e Por cima da esquerda: a biblioteca mostrando tudo, só sons ou só vídeos e imagens
     * (na lista do projeto e nas pastas vinculadas). Clicar de novo no que está aceso esconde a biblioteca.
     */
    void libraryMode(Project.TrackKind kind) {
        boolean lib = PREFS.getBoolean("verBiblioteca", true);
        if (lib && kind == libKind) { togglePane("verBiblioteca"); return; }
        libKind = kind;
        folders.setKind(kind);
        if (!lib) togglePane("verBiblioteca");
        if (kind != null && libraryTab == LIB_MODELS) showLibraryTab(LIB_MEDIA); else applyLibrarySearch();
        libTitle.setText(kind == null ? "" : kind == Project.TrackKind.AUDIO ? t("Música: sons e efeitos") : t("Por cima: vídeos e imagens"));
        libTitle.setVisible(kind != null); libTitle.setManaged(kind != null);
        mediaList.setPlaceholder(hint(kind == null ? t("Nenhuma mídia. Importe ou arraste um vídeo para a janela.")
                : kind == Project.TrackKind.AUDIO ? t("Nenhum som no projeto. Veja a aba Pastas ou importe uma música.")
                : t("Nenhum vídeo ou imagem no projeto. Veja a aba Pastas ou importe um arquivo.")));
        MediaPreview.stop();
        updateRails();
    }

    private Node buildRightRail() {
        String[][] items = {{Icons.LIST, t("Trechos")}, {Icons.CAPTIONS, t("Legendas")}, {Icons.CODE, "JSON"}, {Icons.HISTORY, t("Mudanças")}, {Icons.SPARK, t("IA")}};
        for (int i = 0; i < items.length; i++) {
            int tab = i;
            rightRail.add(railButton(items[i][0], items[i][1], t("{0}: clique de novo para esconder o painel", items[i][1]), () -> railTab(tab)));
        }
        tabs.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> updateRails());
        // Configurações embaixo, separada dos painéis do projeto
        Button settingsB = railButton(Icons.SETTINGS, t("Config."), t("Configurações: idioma, aparência e mais"), () -> railTab(SETTINGS_TAB));
        rightRail.add(settingsB);
        // ajustes do trecho escolhido (como no Clipchamp): ficam num grupo separado, acesos só com um trecho escolhido
        audioRailB = railButton(Icons.VOLUME, t("Áudio"), t("Áudio do trecho escolhido: volume, mudo e efeitos na voz"), () -> railTab(AUDIO_TAB));
        audioRailB.setDisable(true);
        rightRail.add(audioRailB); // índice 6 = aba 6
        textRailB = railButton(Icons.TEXT, t("Texto"), t("Texto escolhido: conteúdo, estilo e animação"), () -> railTab(TEXT_TAB));
        textRailB.setDisable(true);
        rightRail.add(textRailB); // índice 7 = aba 7
        colorRailB = railButton(Icons.PALETTE, t("Cores"), t("Cores do trecho escolhido ou do vídeo todo"), () -> railTab(COLOR_TAB));
        colorRailB.setDisable(true);
        rightRail.add(colorRailB); // índice 8 = aba 8
        markerRailB = railButton(Icons.FLAG, t("Marcadores"), t("Marcadores: anotações e pedidos para a IA em pontos do vídeo"), () -> railTab(MARKER_TAB));
        rightRail.add(markerRailB); // índice 9 = aba 9
        speedRailB = railButton(Icons.SPEED, t("Velocidade"), t("Velocidade do trecho escolhido: mais lento ou mais rápido"), () -> railTab(SPEED_TAB));
        speedRailB.setDisable(true);
        rightRail.add(speedRailB); // índice 10 = aba 10
        fadeRailB = railButton(Icons.FADE, t("Fade"), t("Fade do item escolhido: aparecer e sumir aos poucos (imagem e som)"), () -> railTab(FADE_TAB));
        fadeRailB.setDisable(true);
        rightRail.add(fadeRailB); // índice 11 = aba 11
        positionRailB = railButton(Icons.POSITION, t("Posição"), t("Posição e tamanho do vídeo ou imagem escolhido: mover, redimensionar, girar e espelhar"), () -> railTab(POSITION_TAB));
        positionRailB.setDisable(true);
        rightRail.add(positionRailB); // índice 12 = aba 12
        zoomRailB = railButton(Icons.ZOOM, t("Zoom"), t("Zoom no vídeo ou imagem escolhido: a imagem se aproxima, fica e volta"), () -> railTab(ZOOM_TAB));
        zoomRailB.setDisable(true);
        rightRail.add(zoomRailB); // índice 13 = aba 13
        Region sep = new Region();
        sep.getStyleClass().add("trilho-separador");
        Region railSpace = new Region();
        VBox.setVgrow(railSpace, Priority.ALWAYS);
        VBox rail = new VBox(4);
        // JSON e Mudanças ficam dentro do Claude (botões no topo do painel); Claude fica logo acima do Config.
        rightRail.get(4).setOnAction(e -> {
            int sel = tabs.getSelectionModel().getSelectedIndex();
            boolean open = PREFS.getBoolean("verDetalhes", true);
            if (open && CLAUDE_GROUP.contains(sel)) togglePane("verDetalhes");
            else showDetails(lastClaudeTab);
        });
        rightRail.get(4).setTooltip(new Tooltip(t("IA, JSON e Mudanças: clique de novo para esconder o painel")));
        // "Trechos" saiu da barra: cortar, mover, apagar e o volume já estão na timeline e no painel Áudio
        rail.getChildren().addAll(rightRail.get(1), markerRailB);
        rail.getChildren().addAll(sep, audioRailB, fadeRailB, positionRailB, zoomRailB, speedRailB, colorRailB, textRailB, railSpace, rightRail.get(4), settingsB);
        rail.setPadding(new Insets(8, 4, 8, 4));
        rail.getStyleClass().add("trilho");
        updateRails();
        return Fit.rail(rail);
    }

    /** Ícone da direita: abre o painel naquela aba; clicar na aba que já está aberta esconde o painel. */
    private void railTab(int tab) {
        boolean open = PREFS.getBoolean("verDetalhes", true);
        if (open && tabs.getSelectionModel().getSelectedIndex() == tab) togglePane("verDetalhes");
        else showDetails(tab);
    }

    void showDetails(int tab) {
        if (!PREFS.getBoolean("verDetalhes", true)) togglePane("verDetalhes");
        tabs.getSelectionModel().select(tab);
        updateRails();
    }

    private void updateRails() {
        boolean lib = PREFS.getBoolean("verBiblioteca", true), det = PREFS.getBoolean("verDetalhes", true);
        if (mediaRailB != null) mediaRailB.pseudoClassStateChanged(ATIVO, lib && libKind == null);
        if (musicRailB != null) musicRailB.pseudoClassStateChanged(ATIVO, lib && libKind == Project.TrackKind.AUDIO);
        if (overRailB != null) overRailB.pseudoClassStateChanged(ATIVO, lib && libKind == Project.TrackKind.VIDEO);
        int sel = tabs.getSelectionModel().getSelectedIndex();
        if (CLAUDE_GROUP.contains(sel)) lastClaudeTab = sel;
        for (int i = 0; i < rightRail.size(); i++)
            rightRail.get(i).pseudoClassStateChanged(ATIVO, det && (i == 4 ? CLAUDE_GROUP.contains(sel) : sel == i));
        for (var e : groupButtons.entrySet()) e.getKey().pseudoClassStateChanged(ATIVO, sel == e.getValue());
    }

    /** Abas que abrem pelo ícone Claude (Claude, JSON, Mudanças), com botões no topo para trocar entre elas. */
    private static final List<Integer> CLAUDE_GROUP = List.of(4, 2, 3);
    private int lastClaudeTab = 4;
    private final java.util.Map<Button, Integer> groupButtons = new java.util.LinkedHashMap<>();

    /** Põe os botões Claude | JSON | Mudanças no topo do painel. */
    private Node claudeGroup(Node content, int self) {
        String[][] items = {{Icons.SPARK, t("IA")}, {Icons.CODE, "JSON"}, {Icons.HISTORY, t("Mudanças")}};
        HBox bar = new HBox(2);
        bar.getStyleClass().add("grupo-abas");
        for (int i = 0; i < items.length; i++) {
            int tab = CLAUDE_GROUP.get(i);
            Button b = new Button(items[i][1], Icons.icon(items[i][0]));
            b.getStyleClass().add("aba-grupo");
            b.setFocusTraversable(false);
            b.setOnAction(e -> showDetails(tab));
            b.pseudoClassStateChanged(ATIVO, tab == self);
            groupButtons.put(b, tab);
            bar.getChildren().add(b);
        }
        HBox head = new HBox(bar);
        head.setPadding(new Insets(10, 12, 0, 12));
        VBox box = new VBox(head, content);
        VBox.setVgrow(content, Priority.ALWAYS);
        return box;
    }

    /** Aba das configurações (a última do painel da direita). */
    static final int SETTINGS_TAB = 5;
    final SettingsPanel settings = new SettingsPanel(this);
    /** Aba "Áudio" do trecho escolhido (ícone abaixo dos painéis do projeto). */
    static final int AUDIO_TAB = 6;
    final AudioPanel audioPanel = new AudioPanel(this);
    /** Aba "Texto" do texto animado escolhido. */
    static final int TEXT_TAB = 7;
    final TextPanel textPanel = new TextPanel(this);
    final com.emgn.newzeditor.io.SavedColors savedColors = new com.emgn.newzeditor.io.SavedColors(com.emgn.newzeditor.io.SavedColors.defaultFile());
    /** Aba "Ajustar cores" (v4) do trecho de vídeo ou imagem escolhido. */
    static final int COLOR_TAB = 8;
    final ColorPanel colorPanel = new ColorPanel(this);
    /** Aba "Marcadores" (v5): pedidos para o Claude na timeline. */
    static final int MARKER_TAB = 9;
    final MarkerPanel markerPanel = new MarkerPanel(this);
    /** Aba "Velocidade" (v6) do trecho de vídeo ou som escolhido. */
    static final int SPEED_TAB = 10;
    final SpeedPanel speedPanel = new SpeedPanel(this);
    Button speedRailB;
    /** Aba "Fade" de qualquer item escolhido (imagem e som aparecem e somem aos poucos). */
    static final int FADE_TAB = 11;
    final FadePanel fadePanel = new FadePanel(this);
    Button fadeRailB;
    /** Aba "Posição" (v8) do vídeo ou imagem escolhido; na prévia, as alças fazem o mesmo. */
    static final int POSITION_TAB = 12;
    final PositionPanel positionPanel = new PositionPanel(this);
    Button positionRailB;
    /** Aba "Zoom" (v15) do vídeo ou imagem escolhido. */
    static final int ZOOM_TAB = 13;
    final ZoomPanel zoomPanel = new ZoomPanel(this);
    Button zoomRailB;
    final TransformHandles handles = new TransformHandles(this);
    Button markerRailB;
    Button colorRailB;
    Button textRailB;
    Button audioRailB;

    /** Abre as configurações (também pelo menu e pelo início). */
    void showSettings() { showDetails(SETTINGS_TAB); }

    static final javafx.css.PseudoClass ATIVO = javafx.css.PseudoClass.getPseudoClass("ativo");

    /** Faixa "Claude" por cima da prévia (ver a edição ao vivo). */
    final Label liveBanner = new Label();
    /** Até quando a faixa mostra "Claude mudou..." (nanos), em vez de "está editando". */
    private long liveChangeUntil;
    private String liveChangeText = "";

    /** Atualiza a faixa: mudança recente (5 s), ou o que o Claude está fazendo agora, ou some. */
    void updateLiveBanner() {
        String text = null;
        if (System.nanoTime() < liveChangeUntil) text = liveChangeText;
        else if (claude.active() && !claude.message().isBlank()) text = t("A IA está editando: {0}", claude.message());
        else if (claude.active()) text = t("A IA está editando este projeto");
        liveBanner.setText(text == null ? "" : text);
        liveBanner.setVisible(text != null && PREFS.getBoolean("aoVivo", true));
    }

    private Node buildPreview() {
        emptyHint.getStyleClass().add("vazio");
        emptyHint.setVisible(false);
        // vídeo principal numa caixa cortada no quadro: com posição/tamanho (v8) o que sai do quadro não aparece
        StackPane mainBox = new StackPane(mediaView);
        mainBox.setMouseTransparent(true);
        StackPane video = new StackPane(mainBox, captionOverlay, emptyHint);
        frame = new PreviewFrame(video, mediaView);
        mainBox.setClip(frame.newClip());
        // o quadro mudou de tamanho: a posição (em fração do quadro) é recalculada
        frame.widthProperty().addListener((o, a, b) -> { if (project != null) onPosition(player.positionMs()); });
        frame.heightProperty().addListener((o, a, b) -> { if (project != null) onPosition(player.positionMs()); });
        // "ao vivo": o que o Claude está fazendo (e o que acabou de mudar), no canto de cima da prévia
        liveBanner.getStyleClass().add("claude-ao-vivo");
        liveBanner.setGraphic(Icons.icon(Icons.SPARK));
        liveBanner.setMouseTransparent(true);
        liveBanner.setVisible(false);
        liveBanner.setWrapText(true);
        liveBanner.maxWidthProperty().bind(video.widthProperty().multiply(0.8));
        // numa caixa que deixa a faixa do tamanho do texto (até 80 % da largura)
        javafx.scene.layout.HBox liveBox = new javafx.scene.layout.HBox(liveBanner);
        liveBox.setMouseTransparent(true);
        liveBox.setPickOnBounds(false);
        liveBox.setAlignment(Pos.TOP_LEFT);
        liveBox.setPadding(new Insets(10));
        liveBanner.setMinWidth(0);
        video.getChildren().add(liveBox);
        handles.setArea(video);
        video.getChildren().add(handles.pane); // alças de posição/tamanho, por cima de tudo
        // clicar numa imagem da prévia escolhe o trecho dela (a de cima primeiro) e abre o painel Posição
        video.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e -> {
            if (fullScreen != null || e.isConsumed() || e.getButton() != javafx.scene.input.MouseButton.PRIMARY) return;
            // texto fica por cima das imagens: clicar nele escolhe o texto e abre o painel Texto
            String txt = textLayer == null ? null : textLayer.textAt(e.getSceneX(), e.getSceneY());
            if (txt != null) {
                selectClip(txt);
                fillClipForm();
                showDetails(TEXT_TAB);
                return;
            }
            String id = visualClipAt(e.getSceneX(), e.getSceneY());
            if (id == null) return;
            selectClip(id);
            fillClipForm();
            showDetails(POSITION_TAB);
        });
        textLayer = new TextLayer(video, mediaView);
        video.getChildren().add(1, textLayer.canvas); // textos animados: por cima dos vídeos, abaixo da legenda
        layers = new LayerPlayer(video, 1); // camadas extras entre o vídeo principal e a legenda
        layers.setCopies(copies);
        layers.setOnShown(handles::refresh);
        layers.setFrame(frame);
        video.getStyleClass().add("video");
        video.setMinSize(160, 90);
        mediaView.setPreserveRatio(true);
        mediaView.fitWidthProperty().bind(video.widthProperty());
        mediaView.fitHeightProperty().bind(video.heightProperty());
        captionOverlay.getStyleClass().add("legenda");
        captionOverlay.setVisible(false);
        captionOverlay.setWrapText(true);
        StackPane.setAlignment(captionOverlay, Pos.BOTTOM_CENTER);
        // tamanho e altura da legenda em fração do quadro, como no MP4 (5 % e 7 %): igual no visor e em tela cheia
        Runnable fitCaption = () -> {
            double h = frame.height();
            captionOverlay.setStyle(String.format(java.util.Locale.ROOT, "-fx-font-size: %.1fpx;", Math.max(8, h * 0.05)));
            StackPane.setMargin(captionOverlay, new Insets(0, 40, Math.max(0, (video.getHeight() - h) / 2 + h * 0.07 - 6), 40));
        };
        frame.heightProperty().addListener((o, a, b) -> fitCaption.run());
        video.heightProperty().addListener((o, a, b) -> fitCaption.run());
        fitCaption.run();
        VBox.setVgrow(video, Priority.ALWAYS);

        // play com o vídeo ainda abrindo (computador lento): diz que está vindo, em vez de parecer travado
        opening.getStyleClass().add("abrindo-video");
        opening.setMouseTransparent(true);
        opening.setVisible(false);
        video.getChildren().add(opening);
        javafx.animation.PauseTransition soon = new javafx.animation.PauseTransition(javafx.util.Duration.millis(300)); // abriu logo: nem aparece
        soon.setOnFinished(e -> opening.setVisible(true));
        player.onStarting = on -> { if (on) soon.playFromStart(); else { soon.stop(); opening.setVisible(false); } };

        timelineView.setOnSeek(ms -> player.seek(ms));
        timelineView.setOnScrub(ms -> player.scrub(ms));
        // clique num trecho: abre Trechos, menos quando o painel Áudio está aberto (ele passa a mostrar o trecho clicado)
        timelineView.setOnClipClicked(id -> { selectClip(id); Project.Clip c = project == null ? null : project.clip(id); if (c != null && c.isText()) showDetails(TEXT_TAB); }); // o painel Trechos saiu da barra: a aba aberta continua
        timelineView.setOnCaptionClicked(id -> { tabs.getSelectionModel().select(1); selectCaption(id); });
        timelineView.setOnMarkerClicked(id -> { showDetails(MARKER_TAB); markerPanel.select(id); });
        timelineView.setOnMarkerMoved((id, ms) -> changeMarker(id, t("instante {0}", Main.fmt(ms)), m -> m.atMs = ms));
        timelineView.setOnTrackToggle(this::toggleTrack);
        timelineView.setOnTrackMenu(this::trackMenu);
        timelineView.setOnClipMenu(this::clipMenu);
        timelineView.setOnEdit(this::dragEdit);
        timelineView.setAudioFollows(EditorApp::audioFollows);
        timelineView.setOnDragInfo(this::setStatus);
        setupTimelineDrop();
        timelineView.setOnSelection(s -> {
            if (!s.isEmpty()) {
                lastSelection = "clip";
                // os painéis mexem em todos os escolhidos a partir do que está neles: tem de ser um dos escolhidos
                Project.Clip now = selectedClip();
                if (now == null || !s.contains(now.id)) selectClip(s.iterator().next());
            }
            if (selectedClip() != null) fillClipForm();
        });

        // a prévia fica solta no fundo, como nos editores de vídeo do Windows; os controles ficam na barra da timeline
        StackPane center = new StackPane(video);
        center.setPadding(new Insets(10, 10, 6, 10));
        center.getStyleClass().add("area-previa");
        center.setMinWidth(260);
        center.setMinHeight(110);
        screen = video;
        screenBox = center;
        return center;
    }

    final Label opening = new Label(t("Abrindo o vídeo…"));

    /** Onde está a biblioteca na tela (a prévia de um arquivo abre ao lado dela); null = escondida. */
    javafx.geometry.Bounds libraryBounds() {
        return libraryPane == null || libraryPane.getScene() == null || libraryPane.getParent() == null ? null : libraryPane.localToScreen(libraryPane.getLayoutBounds());
    }

    /** A cópia leve deste arquivo, se já existe (senão ele mesmo; não pede para fazer). */
    Path lightCopy(Path f) { return copies.playable(f); }

    Region previewForTest() { return (Region) previewPane; }
    TabPane tabsForTest() { return tabs; }

    private Node buildSide() {
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().addAll(
                new Tab(t("Trechos"), buildClipPanel()),
                new Tab(t("Legendas"), buildCaptionPanel()),
                new Tab(t("JSON"), claudeGroup(buildJsonPanel(), 2)),
                new Tab(t("Mudanças"), claudeGroup(buildChangePanel(), 3)),
                new Tab(t("IA"), claudeGroup(Fit.scrollFill((Region) claude.node()), 4)),
                new Tab(t("Configurações"), settings.node()),
                new Tab(t("Áudio"), Fit.scroll(audioPanel.node())),
                new Tab(t("Texto"), textPanel.node()),
                new Tab(t("Cores"), Fit.scroll(colorPanel.node())),
                new Tab(t("Marcadores"), Fit.scrollFill((Region) markerPanel.node())),
                new Tab(t("Velocidade"), Fit.scroll(speedPanel.node())),
                new Tab(t("Fade"), Fit.scroll(fadePanel.node())),
                new Tab(t("Posição"), Fit.scroll(positionPanel.node())),
                new Tab(t("Zoom"), Fit.scroll(zoomPanel.node())));
        int savedTab = Math.min(PREFS.getInt("aba", 1), tabs.getTabs().size() - 1);
        tabs.getSelectionModel().select(savedTab <= 0 ? 1 : savedTab); // Trechos não tem mais ícone: abre em Legendas
        tabs.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> PREFS.putInt("aba", b.intValue()));
        tabs.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> { if (b.intValue() == 2 && jsonStale) refreshJson(); });
        tabs.setMinWidth(260);
        tabs.getStyleClass().addAll("lateral", "sem-abas"); // as abas são escolhidas pelos ícones da direita
        return tabs;
    }

    private Node buildClipPanel() {
        clipList.setPrefHeight(170);
        clipList.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> { if (clipList.isFocused()) lastSelection = "clip"; fillClipForm(); });
        GridPane form = grid();
        form.addRow(0, new Label(t("Entrada")), clipIn, unit(t("ms no original")));
        form.addRow(1, new Label(t("Saída")), clipOut, unit(t("ms no original")));
        form.addRow(2, new Label(t("Nome")), clipLabel);
        form.addRow(3, new Label(t("Na timeline")), clipStart, unit(t("ms (música, vídeo por cima)")));
        form.addRow(4, new Label(t("Volume")), clipVol, unit(t("dB (0 = original)")));
        clipStart.setTooltip(new Tooltip(t("Onde o trecho começa na timeline. Na faixa principal a posição é a ordem da lista.")));
        autoApply(this::applyClipForm, clipIn, clipOut, clipLabel, clipStart, clipVol);
        HBox tools = new HBox(2,
                keyButton(Icons.MARK_IN, t("Entrada do trecho = cursor: corta o começo"), () -> clipFromCursor(true), "Entrada do trecho = cursor"),
                keyButton(Icons.MARK_OUT, t("Saída do trecho = cursor: corta o fim"), () -> clipFromCursor(false), "Saída do trecho = cursor"),
                keyButton(Icons.CUT, t("Dividir no cursor"), this::splitAtCursor, "Dividir no cursor"),
                keyButton(Icons.UP, t("Mover para antes"), () -> moveClip(-1), "Mover trecho para antes"),
                keyButton(Icons.DOWN, t("Mover para depois"), () -> moveClip(1), "Mover trecho para depois"),
                keyButton(Icons.DELETE, t("Excluir trecho: a mídia não é apagada"), this::deleteClip, "Apagar o selecionado"));
        VBox box = new VBox(10, section(t("TRECHOS NA ORDEM DA TIMELINE")), clipList, tools, form,
                hint(t("Enter ou sair do campo aplica.")));
        box.setPadding(new Insets(12));
        return scroll(box);
    }

    private Node buildCaptionPanel() {
        captionList.setPrefHeight(150);
        captionList.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> { if (captionList.isFocused()) lastSelection = "caption"; fillCaptionForm(); });
        capText.setPrefRowCount(3);
        capText.setWrapText(true);
        capText.getProperties().put(Shortcuts.PROJECT_UNDO, true); // Ctrl+Z aqui desfaz o projeto (até tirar a legenda criada)
        GridPane form = grid();
        form.addRow(0, new Label(t("Trecho")), capClip);
        form.addRow(1, new Label(t("Início")), capStart, unit(t("ms no trecho")));
        form.addRow(2, new Label(t("Fim")), capEnd, unit(t("ms no trecho")));
        form.add(capText, 0, 3, 3, 1);
        autoApply(this::applyCaptionForm, capStart, capEnd, capText);
        // na lista, o nome do arquivo junto do código (vários trechos podem ser do mesmo arquivo)
        capClip.setConverter(new javafx.util.StringConverter<>() {
            @Override public String toString(String id) { Project.Clip c = id == null || project == null ? null : project.clip(id); return c == null ? id : id + " · " + shorten(project.titleOf(c), 28); }
            @Override public String fromString(String s) { return s; }
        });
        capClip.setMaxWidth(170);
        capClip.setOnAction(e -> { if (!filling) applyCaptionForm(); });
        capText.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER && !e.isShiftDown()) { applyCaptionForm(); e.consume(); }
        });
        HBox tools = new HBox(2,
                keyButton(Icons.ADD, t("Nova legenda de 2 s no cursor"), this::addCaptionAtCursor, "Nova legenda no cursor"),
                iconButton(Icons.AT_CURSOR, t("Legenda começa no cursor (mantém a duração)"), this::captionStartAtCursor),
                keyButton(Icons.DELETE, t("Excluir legenda"), this::deleteCaption, "Apagar o selecionado"));
        VBox box = new VBox(10, section(t("LEGENDAS")), captionList, tools, form,
                hint(t("Tempos contados do início do trecho. Enter aplica; Shift+Enter quebra a linha.")));
        box.setPadding(new Insets(12));
        return scroll(box);
    }

    private Node buildJsonPanel() {
        jsonArea.getStyleClass().add("codigo");
        jsonArea.setWrapText(false);
        jsonArea.textProperty().addListener((o, a, b) -> {
            if (jsonArea.isFocused()) { jsonTouched = true; jsonHint.setText(t("Mudanças não aplicadas")); }
        });
        VBox.setVgrow(jsonArea, Priority.ALWAYS);
        Button apply = new Button(t("Aplicar JSON"));
        apply.getStyleClass().add("secundario");
        apply.setOnAction(e -> applyJson());
        Button reset = new Button(t("Descartar"));
        reset.setOnAction(e -> { jsonTouched = false; refreshJson(); });
        jsonHint.getStyleClass().add("dica");
        HBox row = new HBox(6, apply, reset, jsonHint);
        row.setAlignment(Pos.CENTER_LEFT);
        VBox box = new VBox(10, section(t("O MESMO JSON QUE A IA ESCREVE")), jsonArea, row);
        box.setPadding(new Insets(12));
        return box;
    }

    private Node buildChangePanel() {
        VBox.setVgrow(changeLog, Priority.ALWAYS);
        Button clear = new Button(t("Limpar"));
        clear.setOnAction(e -> changeLog.getItems().clear());
        VBox box = new VBox(10, section(t("O QUE MUDOU, POR VOCÊ OU FORA DO EDITOR")), changeLog, clear);
        box.setPadding(new Insets(12));
        return box;
    }

    private Node buildFooter() {
        problemList.setPrefHeight(110);
        problemList.setPlaceholder(new Label(t("Sem problemas")));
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
            if (p.where().contains("clips")) selectClip(id);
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
        Tooltip.install(footer, new Tooltip(t("Clique para mostrar ou esconder a lista de problemas")));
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
        problemSummary.setText(errors + warnings == 0 ? t("Sem problemas")
                : (errors > 0 ? n(errors, "{0} erro", "{0} erros") : "")
                + (errors > 0 && warnings > 0 ? " · " : "")
                + (warnings > 0 ? n(warnings, "{0} aviso", "{0} avisos") : ""));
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
        handles.setTheme(theme);
        settings.syncTheme();
        fits.forEach(Runnable::run); // cada tema tem a sua letra: o que cabe muda
        barFit.run();
        mediaList.refresh(); // o canto das miniaturas muda com o tema
    }

    /** Tocando: a música e os outros programas do PC ficam baixos (Configurações); parou: voltam. */
    void updatePcVolume() {
        if (pcVolume == null) return;
        if (player != null && player.isPlaying() && PREFS.getBoolean(com.emgn.newzeditor.io.PcVolume.PREF_ON, true))
            pcVolume.lower(PREFS.getInt(com.emgn.newzeditor.io.PcVolume.PREF_LEVEL, com.emgn.newzeditor.io.PcVolume.DEFAULT_LEVEL));
        else pcVolume.restore();
    }

    private void updatePlayIcon() {
        Node n = Icons.icon(player != null && player.isPlaying() ? Icons.PAUSE : Icons.PLAY);
        playButton.setGraphic(n);
        mediaCache.setHold(player != null && player.isPlaying());
        if (player != null && player.isPlaying()) MediaPreview.stop(); // um som de cada vez
        updatePcVolume();
        if (layers != null && player != null && project != null) {
            layers.update(player.positionMs(), player.isPlaying());
        }
    }

    // ---------------------------------------------------------------- abrir / recarregar

    void chooseAndOpen() {
        if (!confirmDiscard(t("Abrir outro projeto?"))) return;
        FileChooser fc = new FileChooser();
        fc.setTitle(t("Abrir projeto NewzEditor"));
        fc.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter(t("Projeto NewzEditor"), "*.newz.json", "*.json"),
                new FileChooser.ExtensionFilter(t("Todos os arquivos"), "*.*"));
        fc.setInitialDirectory(startFolder("ultimaPastaAbrir", false));
        File f = fc.showOpenDialog(stage);
        if (f == null) return;
        rememberFolder("ultimaPastaAbrir", f);
        open(f.toPath());
    }

    /**
     * Onde abre uma janela de escolher arquivo: a última pasta usada nela, senão a pasta Vídeos. outsideOnly: uma pasta de
     * dentro do editor (as dos projetos) não vale como última: quem procura mídia quer a pasta dos vídeos, não a do projeto.
     */
    static File startFolder(String pref, boolean outsideOnly) {
        String last = PREFS.get(pref, "");
        Path projects = com.emgn.newzeditor.io.WorkFolder.pref("pastaProjetos"); // em outro disco, também é "de dentro do editor"
        if (outsideOnly && projects != null && !last.isBlank() && new File(last).toPath().startsWith(projects)) last = "";
        return com.emgn.newzeditor.io.StartFolder.pick(last, outsideOnly ? com.emgn.newzeditor.io.AppFolder.dir() : null,
                com.emgn.newzeditor.io.StartFolder.videos()).toFile();
    }

    static void rememberFolder(String pref, File chosen) {
        if (!AutoTest.running && chosen.getParent() != null) PREFS.put(pref, chosen.getParent());
    }

    /** Abre (ou reabre) o projeto do disco. */
    void open(Path f) {
        f = f.toAbsolutePath().normalize();
        String text;
        try {
            text = readText(f);
        } catch (IOException e) {
            alert(Alert.AlertType.ERROR, t("Não consegui ler o arquivo"), why(e, f));
            return;
        }
        List<Problem> parse = new ArrayList<>();
        Project p = ProjectFile.parse(text, parse);
        if (p != null) p.textAnimFadesToFades(); // "Esmaecer" do texto vira o fade da aba Fade
        if (p == null) {
            alert(Alert.AlertType.ERROR, t("O projeto não pôde ser aberto"),
                    String.join("\n", parse.stream().map(Problem::toString).toList()));
            return;
        }
        boolean sameFile = f.equals(file);
        if (!sameFile && fullScreen != null) fullScreen.close(); // era do projeto que estava aberto
        if (!sameFile) rememberZoom();
        Project before = sameFile ? project : null;
        if (!sameFile) {
            releaseFiles(); // o que era do projeto anterior
            turns.clear();
            com.emgn.newzeditor.io.WorkFolder.recheck();
            com.emgn.newzeditor.io.WorkFolder.touch(f.getParent());
        }
        file = f;
        openDir = f.getParent();
        diskText = text;
        liveTextBefore = null;
        project = p;
        dirty = false;
        undo.clear();
        redo.clear();
        jsonTouched = false;
        addRecent(f);
        showEditor();
        startWatching();
        claude.setProject(file);
        setStatus(t(sameFile ? "Recarregado às {0} · mudanças feitas fora do editor aparecem sozinhas" : "Aberto às {0} · mudanças feitas fora do editor aparecem sozinhas", LocalTime.now().format(HOUR)));
        log(sameFile ? t("Recarregado do disco") : t("Aberto: {0}", f.getFileName()), before == null ? List.of() : ProjectDiff.describe(before, p));
        refreshAll(parse);
        if (!sameFile) player.seek(positions().getLong(zoomKey(file), 0)); // onde você parou
        if (!sameFile) restoreZoomSoon();
        cutPastEnd();
        offerMissingMediaSearch();
        if (!sameFile) {
            com.emgn.newzeditor.io.ProjectStore.dropOldMontage(f.getParent());
            Path dir = f.getParent();
            copies.dropUnused(project.media.stream().filter(m -> MediaPaths.portabilityIssue(m.path) == null).map(m -> MediaPaths.resolve(dir, m.path)).toList());
            room.warnIfWorkDiskOff();
            room.tidySoon();
        }
        if (sameFile) com.emgn.newzeditor.io.Recovery.clear(file); // recarregou por cima das mudanças: elas foram descartadas
        else offerRecovery();
        if (!sameFile) resumeSplits();
    }

    private void startWatching() {
        if (watcher != null) watcher.close();
        try {
            watcher = new ProjectWatcher(file, this::onExternalChange);
        } catch (IOException e) {
            watcher = null;
            setStatus(t("Aviso: não vou perceber mudanças feitas fora do editor ({0})", e.getMessage()));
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
        if (incoming != null) incoming.textAnimFadesToFades();
        if (incoming == null) {
            setStatus(t("O arquivo foi alterado fora do editor, mas o JSON tem erro. Mantive a versão aberta."));
            problems = parse;
            problemList.setItems(FXCollections.observableArrayList(parse));
            updateProblemSummary();
            return;
        }
        List<String> diff = ProjectDiff.describe(project, incoming);
        if (dirty) {
            Alert a = new Alert(Alert.AlertType.CONFIRMATION);
            a.setTitle(t("Projeto alterado fora do editor"));
            a.setHeaderText(t("O arquivo mudou no disco (talvez a IA tenha editado), e você tem mudanças não salvas."));
            // o Claude pode mudar centenas de trechos: só as primeiras linhas aqui, a lista toda rola em "Mostrar detalhes"
            int shown = Math.min(diff.size(), 6);
            String head = t("Mudanças no arquivo:") + "\n• " + String.join("\n• ", diff.subList(0, shown));
            if (diff.size() > shown) {
                head += "\n" + t("… e mais {0} (lista completa nos detalhes abaixo e na aba Mudanças)", diff.size() - shown);
                TextArea all = new TextArea("• " + String.join("\n• ", diff));
                all.setEditable(false);
                all.setWrapText(true);
                all.setPrefRowCount(14);
                a.getDialogPane().setExpandableContent(all);
            }
            a.setContentText(head);
            ButtonType load = new ButtonType(t("Usar a versão do disco"), ButtonBar.ButtonData.OK_DONE);
            ButtonType keep = new ButtonType(t("Manter as minhas"), ButtonBar.ButtonData.CANCEL_CLOSE);
            a.getButtonTypes().setAll(load, keep);
            styleDialog(a);
            if (a.showAndWait().orElse(keep) != load) {
                diskText = text; // não perguntar de novo pela mesma versão
                log(t("Mudança externa ignorada (você manteve as suas)"), diff);
                return;
            }
        }
        long pos = player.positionMs();
        ProjectDiff.Spots spots = ProjectDiff.spots(project, incoming);
        diskText = text;
        project = incoming;
        dirty = false;
        undo.clear();
        redo.clear();
        jsonTouched = false;
        log(t("Alterado fora do editor"), diff);
        claude.projectChanged(incoming.createdBy == null || incoming.createdBy.isBlank() ? t("outro programa") : incoming.createdBy, diff);
        tabs.getSelectionModel().select(claude.active() ? 4 : 3);
        refreshAll(parse);
        showLiveChange(spots, diff, pos);
        setStatus(t("Recarregado: o arquivo foi alterado fora do editor às {0}", LocalTime.now().format(HOUR)));
        cutPastEnd();
    }

    /**
     * Vídeo ou som que passa do fim do arquivo é encurtado até onde ele vai (antes ficava vermelho e não exportava).
     * Roda quando o projeto abre ou recarrega e quando a duração de uma mídia acaba de ser lida. Não conta como mudança
     * sua (o arquivo do projeto só muda quando você salvar), mas o Ctrl+Z volta.
     */
    private void cutPastEnd() {
        if (project == null || file == null) return;
        java.util.Map<String, Long> real = new java.util.HashMap<>();
        for (Project.Media m : project.media) {
            if (m.path == null || MediaPaths.portabilityIssue(m.path) != null || MediaPaths.anyLength(m.path)) continue;
            Path f = MediaPaths.resolve(file.getParent(), m.path);
            if (Files.isRegularFile(f)) probeLater.durationMs(f).ifPresent(d -> real.put(m.id, d)); // só com o arquivo lido de verdade
        }
        boolean any = project.allClips().stream().anyMatch(c -> c.mediaId != null && real.containsKey(c.mediaId)
                && c.sourceOutMs > real.get(c.mediaId) && c.sourceInMs < real.get(c.mediaId) && !MediaPaths.anyLength(project.media(c.mediaId).path));
        if (!any) return;
        Project before = ProjectFile.copy(project);
        List<String> cut = ClipEdit.cutPastEnd(project, real, audioFollows());
        for (String id : cut) { Project.Media m = project.media(project.clip(id).mediaId); m.durationMs = real.get(m.id); }
        undo.push(ProjectFile.toJson(before));
        redo.clear();
        log(t("Passava do fim do arquivo: encurtei sozinho"), ProjectDiff.describe(before, project));
        refreshAll(lastParse);
        notice(cutNote(cut));
    }

    private String cutNote(List<String> cut) {
        String names = String.join(", ", cut.stream().map(id -> project.titleOf(project.clip(id))).distinct().limit(3).toList());
        return n(cut.size(), "1 item passava do fim do arquivo e foi encurtado até onde ele vai", "{0} itens passavam do fim do arquivo e foram encurtados até onde ele vai") + ": " + names + undoHint();
    }

    /**
     * Ver a edição ao vivo: pisca na timeline o que mudou, leva a agulha até a primeira mudança (se não estiver
     * tocando) e mostra na prévia "Claude mudou: ..." por 5 s. Dá para desligar em Configurações ("aoVivo").
     */
    void showLiveChange(ProjectDiff.Spots spots, List<String> diff, long pos) {
        boolean on = PREFS.getBoolean("aoVivo", true);
        if (on) timelineView.flash(spots.ids());
        if (on && spots.firstMs() >= 0 && !player.isPlaying()) {
            player.seek(spots.firstMs());
            spots.ids().stream().filter(id -> project.clip(id) != null).findFirst().ifPresent(timelineView::reveal);
        } else player.seek(pos);
        String what = diff.isEmpty() ? t("o arquivo do projeto") : diff.get(0) + (diff.size() > 1 ? " " + t("(+{0})", diff.size() - 1) : "");
        liveChangeText = t("A IA mudou: {0}", what);
        liveChangeUntil = System.nanoTime() + TimelineView.FLASH_NS;
        updateLiveBanner();
        javafx.animation.PauseTransition hide = new javafx.animation.PauseTransition(javafx.util.Duration.millis(TimelineView.FLASH_NS / 1_000_000 + 50));
        hide.setOnFinished(e -> updateLiveBanner());
        hide.play();
    }

    // ---------------------------------------------------------------- atualizar a tela

    void refreshAll(List<Problem> parseProblems) {
        lastParse = parseProblems;
        List<Problem> all = new ArrayList<>(parseProblems);
        all.addAll(ProjectValidator.validate(project, file.getParent(), probeLater));
        problems = all;
        problemList.setItems(FXCollections.observableArrayList(problems));
        updateProblemSummary();

        Set<String> bad = new HashSet<>();
        for (Problem p : problems) if (p.isError()) { String id = idIn(p.where()); if (id != null) bad.add(id); }
        soloTracks.removeIf(id -> project.track(id) == null);
        copies.setProjectDir(file.getParent());
        folders.refresh(); // o Claude (ou outra janela) pode ter vinculado pastas
        modelBrowser.refresh();
        timelineView.setProject(project, file.getParent(), bad, soloTracks);
        timelineView.setLinked(linkedIds());
        layers.setProject(project, file.getParent(), soloTracks);
        audio.setProject(project, file.getParent(), soloTracks);
        textLayer.setProject(project);
        player.setProject(project, file.getParent());
        markerPanel.refresh();

        filling = true;
        Timeline tl = new Timeline(project);
        int ci = clipList.getSelectionModel().getSelectedIndex();
        List<String> clipItems = new ArrayList<>();
        clipRows = new ArrayList<>(project.clips);
        for (int i = 0; i < project.clips.size(); i++) {
            Project.Clip c = project.clips.get(i);
            clipItems.add((bad.contains(c.id) ? "⚠ " : "") + project.titleOf(c)
                    + "    " + Main.fmt(tl.clipStartMs(i)) + " → " + Main.fmt(tl.clipEndMs(i)));
        }
        for (Project.Track t : project.extraTracks())
            for (Project.Clip c : t.clips) {
                clipRows.add(c);
                long s = c.timelineStartMs == null ? 0 : c.timelineStartMs;
                clipItems.add((bad.contains(c.id) ? "⚠ " : "") + "[" + t.id.toUpperCase(java.util.Locale.ROOT) + "] " + project.titleOf(c) + "    " + Main.fmt(s) + " → " + Main.fmt(s + c.durationMs()));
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

        fillMediaList();

        refreshJson();
        updateTitle();
        emptyHint.setVisible(project.clips.isEmpty());
        mediaView.setVisible(!project.clips.isEmpty());
        onPosition(player.positionMs());
    }

    /** O JSON muda a cada edição: num projeto longo, escrever o texto todo custa caro. Só escreve com a aba JSON aberta. */
    private boolean jsonStale;

    void refreshJson() {
        if (jsonTouched) return;
        if (tabs.getSelectionModel().getSelectedIndex() != 2) { jsonStale = true; return; }
        jsonStale = false;
        jsonArea.setText(project == null ? "" : ProjectFile.toJson(project));
        jsonHint.setText("");
    }

    private void updateTitle() {
        String name = file == null ? "" : file.getFileName().toString();
        fileLabel.setText(project != null && project.title != null ? project.title : name);
        savedLabel.setText(dirty ? t("não salvo") : t("salvo"));
        savedLabel.getStyleClass().remove("nao-salvo");
        if (dirty) savedLabel.getStyleClass().add("nao-salvo");
        stage.setTitle((dirty ? "• " : "") + "NewzEditor — " + name);
    }

    void onPosition(long ms) {
        if (project == null) return;
        Timeline tl = new Timeline(project);
        timeLabel.setText(Main.fmt(ms) + " / " + Main.fmt(tl.totalMs()));
        timelineView.setPosition(ms, player.isPlaying() || seeking);
        // arrastando a agulha: música e vídeo por cima buscam junto com o vídeo principal (não a cada evento)
        if (layers != null && !player.scrubHeld()) layers.update(ms, player.isPlaying());
        if (textLayer != null) textLayer.update(ms);
        Timeline.Position pos = tl.locate(ms);
        // fade da imagem do trecho da principal (some até o preto)
        player.setImageFade(pos == null ? 1 : project.clips.get(pos.clipIndex()).fadeGain(ms - tl.clipStartMs(pos.clipIndex())));
        // posição, tamanho, giro e espelho (v8) do trecho da principal
        Project.Clip under = pos == null ? null : project.clips.get(pos.clipIndex());
        frame.apply(mediaView, under == null ? null : under.transform, under == null ? null : under.zoomAt(ms - tl.clipStartMs(pos.clipIndex())));
        // a agulha passou para a cópia do desfoque que fica em cima do trecho seguinte: as alças vão junto
        if (liveTfId == null && timelineView.blur(handles.clipId()).size() > 1) {
            Project.Clip now = onScreen(project.clip(handles.clipId()));
            if (now != null && !now.id.equals(handles.clipId())) { handles.setClip(now.id); positionPanel.show(now); }
        }
        handles.refresh();
        zoomPanel.position();
        sourceLabel.setText(pos == null ? "" : t("original {0}", Main.fmt(pos.sourceMs())));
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
        flushLiveText();
        undo.push(ProjectFile.toJson(project));
        if (undo.size() > 100) undo.removeLast();
        redo.clear();
        Project before = ProjectFile.copy(project);
        java.util.Set<String> hadClips = ClipEdit.withClips(project);
        change.run();
        if (audioFollows() && !noFollow) com.emgn.newzeditor.model.LinkedAudio.follow(before, project); // áudios separados andam junto com o vídeo
        BlurRegion.follow(before, project); // "Desfocar uma parte" continua em cima do que ela borra
        ClipEdit.removeEmptied(project, hadClips); // faixa que ficou sem nada some sozinha
        if (!project.groups.isEmpty()) ClipEdit.pruneGroups(project); // bloco que ficou com 1 item se desfaz
        ClipEdit.fitCaptions(project); // legenda não passa do fim do vídeo
        dirty = true;
        jsonTouched = false;
        log(t("Você: {0}", what), ProjectDiff.describe(before, project));
        refreshAll(List.of());
        guardSoon();
    }

    // ---------------------------------------------------------------- recuperar o que não foi salvo

    private static final java.util.concurrent.ExecutorService GUARD = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread th = new Thread(r, "newz-recuperar");
        th.setDaemon(true);
        return th;
    });
    private javafx.animation.PauseTransition guard;

    /** Daqui a 2 s guarda uma cópia do que não foi salvo (uma por vez: muitas edições seguidas não enfileiram gravações). */
    private void guardSoon() {
        if (guard != null) return;
        guard = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(2));
        guard.setOnFinished(e -> {
            guard = null;
            if (project == null || file == null || !dirty) return;
            Path f = file;
            String json = ProjectFile.toJson(project);
            long asOf = com.emgn.newzeditor.io.Recovery.generation();
            GUARD.execute(() -> {
                try { com.emgn.newzeditor.io.Recovery.write(f, json, asOf); } catch (IOException ignored) { } // disco cheio, por exemplo: a edição continua
            });
        });
        guard.play();
    }

    /** O editor (ou o computador) fechou do nada com mudanças não salvas? Oferece de volta. */
    private void offerRecovery() {
        java.time.LocalDateTime when = file == null ? null : com.emgn.newzeditor.io.Recovery.pending(file);
        if (when == null || AutoTest.running) return;
        Path f = file;
        javafx.application.Platform.runLater(() -> {
            if (!f.equals(file) || dirty) return;
            if (ask(t("Recuperar mudanças não salvas?"), t("O editor fechou sem salvar este projeto. Guardei suas mudanças até {0}. \"Sim\" traz elas de volta (Ctrl+Z desfaz); \"Não\" fica com o que está salvo.",
                    when.format(DateTimeFormatter.ofPattern("dd/MM HH:mm"))))) recoverUnsaved();
            else com.emgn.newzeditor.io.Recovery.clear(f);
        });
    }

    /** Traz de volta o que não foi salvo, como um passo que o Ctrl+Z desfaz. */
    boolean recoverUnsaved() {
        try {
            String json = com.emgn.newzeditor.io.Recovery.read(file);
            if (ProjectFile.parse(json, new ArrayList<>()) == null) return false;
            undo.push(ProjectFile.toJson(project));
            redo.clear();
            restore(json, t("Mudanças não salvas recuperadas"));
            resumeSplits();
            return true;
        } catch (IOException e) {
            setStatus(t("Não consegui recuperar as mudanças: {0}", e.getMessage()));
            return false;
        }
    }

    void undo() {
        if (project == null) return;
        flushLiveText();
        if (capText.isFocused()) applyCaptionForm(); // o que foi digitado na legenda vira um passo, e o Ctrl+Z tira ele primeiro
        if (undo.isEmpty()) { setStatus(t("Nada para desfazer")); return; }
        redo.push(ProjectFile.toJson(project));
        restore(undo.pop(), t("Desfeito"));
    }

    void redo() {
        if (project == null) return;
        flushLiveText();
        if (redo.isEmpty()) { setStatus(t("Nada para refazer")); return; }
        undo.push(ProjectFile.toJson(project));
        restore(redo.pop(), t("Refeito"));
    }

    private void restore(String json, String what) {
        Project before = project;
        project = ProjectFile.parse(json, new ArrayList<>());
        dirty = true;
        jsonTouched = false;
        log(what, ProjectDiff.describe(before, project));
        guardSoon();
        refreshAll(List.of());
        setStatus(t("{0} · {1} para desfazer, {2} para refazer", what, undo.size(), redo.size()));
    }

    Project.Clip selectedClip() {
        int i = clipList.getSelectionModel().getSelectedIndex();
        return project == null || i < 0 || i >= clipRows.size() ? null : clipRows.get(i);
    }

    /** Faixa travada: não deixa mudar os trechos dela. */
    private boolean locked(Project.Clip c) {
        Project.Track t = c == null ? null : project.trackOf(c);
        if (t == null || !t.locked) return false;
        setStatus(t("A faixa {0} está travada (cadeado no cabeçalho da timeline)", t.id.toUpperCase(java.util.Locale.ROOT)));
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

    /** Etiqueta do painel com o nome do que está escolhido (parar o mouse em cima mostra inteiro, com o código). */
    void nameChip(Label chip, Project.Clip c, int many) {
        chip.setMinWidth(0);
        chip.setText(many > 1 ? com.emgn.newzeditor.Idioma.n(many, "1 item escolhido", "{0} itens escolhidos") : project.titleOf(c));
        chip.setTooltip(many > 1 ? null : new Tooltip(project.titleOf(c) + "\n" + t("Código para a IA: {0}", c.id)));
    }

    /** Mídias dos itens escolhidos na timeline: ficam marcadas na biblioteca, para saber qual arquivo é qual. */
    private final Set<String> usedMedia = new HashSet<>();
    private static final javafx.css.PseudoClass USED = javafx.css.PseudoClass.getPseudoClass("na-timeline");

    boolean isUsed(String mediaId) { return usedMedia.contains(mediaId); }

    /** O arquivo desta mídia é de um item escolhido? (para as listas das pastas) */
    boolean isUsed(Path f) {
        if (project == null || file == null || usedMedia.isEmpty()) return false;
        Path real = f.toAbsolutePath().normalize();
        for (String id : usedMedia) {
            Project.Media m = project.media(id);
            if (m != null && MediaPaths.portabilityIssue(m.path) == null && MediaPaths.resolve(file.getParent(), m.path).equals(real)) return true;
        }
        return false;
    }

    /** Marca na biblioteca as mídias do que está escolhido e rola a lista até a primeira, se ela não está à vista. */
    private void markUsedMedia() {
        Set<String> now = new HashSet<>();
        Project.Clip one = selectedClip();
        if (project != null && one != null && one.mediaId != null) now.add(one.mediaId);
        if (project != null) for (String id : timelineView.selection()) { Project.Clip c = project.clip(id); if (c != null && c.mediaId != null) now.add(c.mediaId); }
        for (String id : List.copyOf(now)) { // o áudio separado não está na lista: marca o vídeo dele
            Project.Media video = com.emgn.newzeditor.model.LinkedAudio.videoOf(project, project.media(id));
            if (video != null) now.add(video.id);
        }
        if (now.equals(usedMedia)) return;
        usedMedia.clear();
        usedMedia.addAll(now);
        for (Node n : mediaList.lookupAll(".list-cell")) if (n instanceof ListCell<?> cell) cell.pseudoClassStateChanged(USED, cell.getItem() != null && isUsed((String) cell.getItem()));
        folders.markUsed();
        int first = -1;
        for (int i = 0; i < mediaList.getItems().size() && first < 0; i++) if (isUsed(mediaList.getItems().get(i))) first = i;
        if (first < 0) return;
        mediaList.getSelectionModel().clearAndSelect(first); // só marca: o Delete continua valendo para a timeline
        if (mediaList.lookup(".virtual-flow") instanceof javafx.scene.control.skin.VirtualFlow<?> flow && flow.getFirstVisibleCell() != null && flow.getLastVisibleCell() != null) {
            if (first > flow.getFirstVisibleCell().getIndex() && first < flow.getLastVisibleCell().getIndex()) return;
        }
        mediaList.scrollTo(Math.max(0, first - 1)); // com a de cima aparecendo um pouco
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
        clipStart.setPromptText(c != null && !extra ? t("ordem da lista") : "");
        clipVol.setText(c == null ? "" : c.volume != null && c.volume == 0 ? t("mudo") : com.emgn.newzeditor.model.Decibels.text(com.emgn.newzeditor.model.Decibels.of(c.volume)));
        if (c != null && project.trackOf(c) != null) timelineView.selectTrack(project.trackOf(c).id);
        markUsedMedia();
        // com vários escolhidos, cada painel mostra o primeiro em que ele mexe (o clicado pode ser um texto)
        Project.Clip sound = forPanel(c, this::hasSound), image = forPanel(c, this::hasImage), moving = forPanel(c, o -> SpeedPanel.accepts(project, o));
        audioPanel.show(sound);
        textPanel.show(c);
        colorPanel.show(image);
        speedPanel.show(moving);
        fadePanel.show(c);
        if (fadeRailB != null) fadeRailB.setDisable(c == null);
        positionPanel.show(onScreen(c));
        if (positionRailB != null) positionRailB.setDisable(!PositionPanel.accepts(project, c));
        zoomPanel.show(c);
        if (zoomRailB != null) zoomRailB.setDisable(!PositionPanel.accepts(project, c));
        handles.setClip(PositionPanel.accepts(project, c) ? onScreen(c).id : null);
        if (speedRailB != null) speedRailB.setDisable(!SpeedPanel.accepts(project, moving));
        if (colorRailB != null) colorRailB.setDisable(project == null || project.clips.isEmpty()); // sem trecho escolhido: a cor do vídeo todo
        if (textRailB != null) textRailB.setDisable(c == null || !c.isText());
        if (audioRailB != null) audioRailB.setDisable(c == null);
    }

    // enquanto arrasta a régua de volume, o som muda na hora (sem passo do desfazer); ao soltar, vira um passo só
    /** Volume sendo arrastado: o de antes de cada item (para o passo do desfazer guardar a mudança inteira). */
    private final java.util.Map<String, Double> liveVolumeBefore = new java.util.LinkedHashMap<>();

    /** O item e, se ele está entre os escolhidos na timeline, todos os escolhidos (sem os travados e sem texto). */
    List<Project.Clip> volumeTargets(String clipId) { return targets(clipId, this::hasSound); }

    /** Os itens em que o painel Cores mexe (vídeos e imagens). */
    List<Project.Clip> colorTargets(String clipId) { return targets(clipId, this::hasImage); }

    /** Os itens em que o painel Velocidade mexe (vídeos e sons). */
    List<Project.Clip> speedTargets(String clipId) { return targets(clipId, o -> SpeedPanel.accepts(project, o)); }

    /** O desfoque inteiro de que o item faz parte (uma cópia por trecho que ele cobre), ou só o item. */
    List<Project.Clip> wholeBlur(Project.Clip c) {
        List<Project.Clip> run = BlurRegion.run(project, c);
        return run.isEmpty() ? List.of(c) : run;
    }

    /** Quantos itens são estes para o usuário: as cópias de um desfoque contam como um só. */
    int items(List<Project.Clip> on) {
        java.util.Set<Project.Clip> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        int count = 0;
        for (Project.Clip c : on) if (!seen.contains(c)) { seen.addAll(wholeBlur(c)); count++; }
        return count;
    }

    /** Num desfoque que passa por cima de cortes: a cópia que aparece na agulha, que é onde se mexe nele na prévia. Senão, o próprio item. */
    private Project.Clip onScreen(Project.Clip c) {
        long now = player == null ? 0 : player.positionMs();
        if (c != null) for (Project.Clip o : timelineView.blur(c.id))
            if (now >= o.timelineStartMs && now < o.timelineStartMs + o.durationMs()) return project.clip(o.id);
        return c;
    }

    private Project.Clip forPanel(Project.Clip c, java.util.function.Predicate<Project.Clip> fits) {
        if (c == null || fits.test(c)) return c;
        return targets(c.id, fits).stream().filter(fits).findFirst().orElse(c);
    }

    /**
     * Mexer num painel com vários itens escolhidos (Shift+clique, Ctrl+clique, caixa): vale para todos os escolhidos
     * que aceitam a mudança ({@code fits}) e não estão travados. Sem vários escolhidos, só o item.
     */
    List<Project.Clip> targets(String clipId, java.util.function.Predicate<Project.Clip> fits) {
        Project.Clip c = project == null ? null : project.clip(clipId);
        if (c == null) return List.of();
        java.util.Set<String> sel = timelineView.selection();
        if (sel.size() < 2 || !sel.contains(clipId)) return wholeBlur(c);
        List<Project.Clip> out = new ArrayList<>();
        for (String id : sel) {
            Project.Clip o = project.clip(id);
            if (o != null && fits.test(o) && !locked(o)) out.add(o);
        }
        return out.isEmpty() ? List.of(c) : out;
    }

    /** Do começo do primeiro ao fim do último item escolhido na timeline, em ms (null = nenhum). */
    long[] selectedSpan() {
        java.util.Set<String> ids = new java.util.LinkedHashSet<>(timelineView.selection());
        if (selectedClip() != null) ids.add(selectedClip().id);
        Timeline tl = new Timeline(project);
        long[] out = null;
        for (String id : ids) {
            Project.Clip c = project.clip(id);
            if (c == null) continue;
            long s = tl.clipStartMs(id), e = s + c.durationMs();
            out = out == null ? new long[]{s, e} : new long[]{Math.min(out[0], s), Math.max(out[1], e)};
        }
        return out;
    }

    /** Itens com imagem (vídeo e foto), para cores e filtros. */
    private boolean hasImage(Project.Clip o) { return o.text == null && project.kindOf(o) == Project.TrackKind.VIDEO; }

    /** Itens que podem ter som (vídeo e som; texto, imagem e GIF não). */
    private boolean hasSound(Project.Clip o) {
        Project.Media m = o.text != null ? null : project.media(o.mediaId);
        return o.text == null && (m == null || !MediaPaths.anyLength(m.path));
    }
    private Project.Track liveTrack;
    private Double liveTrackBefore;

    /** Régua de volume do trecho sendo arrastada: aplica já na prévia, sem gravar. */
    void previewClipVolume(String clipId, double volume) {
        for (Project.Clip c : volumeTargets(clipId)) {
            if (locked(c)) continue;
            if (!liveVolumeBefore.containsKey(c.id)) liveVolumeBefore.put(c.id, c.volume);
            c.volume = Math.max(0, Math.min(com.emgn.newzeditor.model.Decibels.MAX_VOLUME, volume));
        }
        layers.update(player.positionMs(), player.isPlaying());
    }

    /** Régua de volume da faixa sendo arrastada: aplica já na prévia, sem gravar. */
    void previewTrackVolume(Project.Track t, double pct) {
        if (t != liveTrack) { liveTrack = t; liveTrackBefore = t.volume; }
        t.volume = Math.max(0, Math.min(200, pct)) / 100.0;
        layers.update(player.positionMs(), player.isPlaying());
    }

    // ---------------- Posição e tamanho (v8)

    /** O vídeo ou a imagem do trecho na prévia agora (null se ele não está na tela neste instante). */
    Node visualNodeFor(String clipId) {
        if (project == null || clipId == null) return null;
        long ms = player.positionMs();
        Timeline tl = new Timeline(project);
        Timeline.Position pos = tl.locate(ms);
        if (pos != null && project.clips.get(pos.clipIndex()).id.equals(clipId)) return mediaView.isVisible() ? mediaView : null;
        return layers == null ? null : layers.nodeFor(clipId);
    }

    /** O trecho de vídeo/imagem que aparece no ponto da tela (o de cima primeiro), ou null. */
    String visualClipAt(double sceneX, double sceneY) {
        if (project == null) return null;
        long ms = player.positionMs();
        List<Project.Track> extra = new ArrayList<>(project.extraTracks());
        java.util.Collections.reverse(extra); // a faixa de depois fica por cima
        for (Project.Track t : extra) {
            if (t.hidden || project.isBelowMain(t)) continue;
            for (Project.Clip c : t.clips) {
                if (c.timelineStartMs == null || c.isText() || ms < c.timelineStartMs || ms >= c.timelineStartMs + c.durationMs()) continue;
                Node n = layers.nodeFor(c.id);
                if (n != null && n.contains(n.sceneToLocal(sceneX, sceneY))) return c.id;
            }
        }
        Timeline.Position pos = new Timeline(project).locate(ms);
        if (pos != null && mediaView.isVisible() && mediaView.contains(mediaView.sceneToLocal(sceneX, sceneY)))
            return project.clips.get(pos.clipIndex()).id;
        return null;
    }

    // enquanto arrasta (alças ou réguas), muda só a prévia; ao soltar, um passo do desfazer com a mudança inteira
    private String liveTfId;
    private Project.Transform liveTfBefore;

    /** Posição/tamanho sendo arrastado: aplica já na prévia, sem gravar. */
    void previewTransform(String clipId, Project.Transform tf) {
        Project.Clip c = project == null ? null : project.clip(clipId);
        if (c == null || locked(c)) return;
        if (!clipId.equals(liveTfId)) {
            endLiveTransform();
            liveTfId = clipId;
            liveTfBefore = c.transform;
            for (Project.Clip r : BlurRegion.regionsOf(project, c)) liveRegions.put(r, r.transform);
        }
        c.transform = tf;
        for (Project.Clip r : liveRegions.keySet()) r.transform = BlurRegion.onto(c.tf(), r.tf().crop); // a parte desfocada vai junto
        onPosition(player.positionMs());
    }

    // ---------------- Zoom (v15)

    /** Zoom no item escolhido, na agulha; sem nenhum escolhido, no trecho da principal que está embaixo dela. */
    void zoomAtCursor() {
        if (project == null) return;
        if (!PositionPanel.accepts(project, selectedClip())) {
            Timeline.Position pos = new Timeline(project).locate(player.positionMs());
            if (pos == null) return;
            selectClip(project.clips.get(pos.clipIndex()).id);
        }
        showDetails(ZOOM_TAB);
        zoomPanel.addAtCursor();
    }

    /** O zoom que aparece agora neste item (null = nenhum). */
    double[] zoomNow(Project.Clip c) { return c == null || !c.hasZooms() ? null : c.zoomAt(player.positionMs() - new Timeline(project).clipStartMs(c.id)); }

    /** Os zooms de antes de cada item, enquanto um está sendo arrastado (o trecho e as janelinhas de desfoque dele). */
    private final java.util.Map<Project.Clip, List<Project.Zoom>> liveZooms = new java.util.LinkedHashMap<>();

    void previewZooms(String clipId, List<Project.Zoom> zooms) {
        Project.Clip c = project == null ? null : project.clip(clipId);
        if (c == null || locked(c)) return;
        if (liveZooms.isEmpty()) {
            liveZooms.put(c, c.zooms);
            for (Project.Clip r : BlurRegion.regionsOf(project, c)) liveZooms.put(r, r.zooms);
        }
        for (Project.Clip o : liveZooms.keySet()) o.zooms = zooms.isEmpty() ? null : zooms;
        onPosition(player.positionMs());
        timelineView.redraw();
    }

    /** Os zooms do trecho (lista vazia = nenhum): um passo do desfazer. As janelinhas de desfoque dele vão junto (BlurRegion.follow). */
    void setZooms(String clipId, List<Project.Zoom> zooms, String what, String done) {
        liveZooms.forEach((o, z) -> o.zooms = z);
        liveZooms.clear();
        Project.Clip c = project == null ? null : project.clip(clipId);
        if (c == null || locked(c)) { onPosition(player.positionMs()); return; }
        List<Project.Zoom> to = zooms.isEmpty() ? null : zooms;
        if (Objects.equals(to, c.zooms)) { onPosition(player.positionMs()); zoomPanel.show(c); return; }
        edit(what, () -> c.zooms = to);
        onPosition(player.positionMs());
        setStatus(done + undoHint());
    }

    /** As janelinhas de desfoque em cima do item que está sendo arrastado, como estavam antes. */
    private final java.util.Map<Project.Clip, Project.Transform> liveRegions = new java.util.LinkedHashMap<>();

    /** Tira a mudança "ao vivo": o passo do desfazer guarda a mudança inteira. */
    private void endLiveTransform() {
        if (liveTfId == null) return;
        Project.Clip c = project == null ? null : project.clip(liveTfId);
        if (c != null) c.transform = liveTfBefore;
        liveRegions.forEach((r, tf) -> r.transform = tf);
        liveRegions.clear();
        liveTfId = null;
    }

    /**
     * De onde começa a mexida na posição do item. Na janelinha de "Desfocar uma parte" a imagem é sempre a do original:
     * se ela tinha saído de cima dele, volta, com a janelinha no lugar da tela onde está agora.
     */
    Project.Transform regionStart(Project.Clip c) {
        Project.Clip s = BlurRegion.sourceOf(project, c);
        if (s == null) return c.tf().copy();
        Node n = visualNodeFor(c.id);
        javafx.geometry.Bounds b = n == null ? null : n.getLayoutBounds();
        return b == null || b.getWidth() < 1 ? BlurRegion.onto(s.tf(), c.tf().crop)
                : BlurRegion.rebase(c.tf(), s.tf(), frame.width(), frame.height(), b.getWidth(), b.getHeight());
    }

    /** Posição, tamanho, giro e espelho do trecho (v8); o normal (meio, inteira, sem giro) tira o campo. */
    void setClipTransform(String clipId, Project.Transform tf) {
        Project.Clip c = project == null ? null : project.clip(clipId);
        if (c == null) return;
        endLiveTransform();
        Project.Transform nv = tf == null || tf.isIdentity() ? null : tf.copy();
        if (Objects.equals(nv, c.transform)) { onPosition(player.positionMs()); positionPanel.show(c); return; }
        if (locked(c)) { onPosition(player.positionMs()); fillClipForm(); return; }
        java.util.Map<Project.Clip, Project.Transform> mates = new java.util.LinkedHashMap<>(); // o desfoque inteiro muda, por cima de todos os trechos
        if (nv != null) for (Project.Clip o : BlurRegion.run(project, c)) if (o != c) mates.put(o, BlurRegion.onto(BlurRegion.sourceOf(project, o).tf(), nv.crop));
        edit(t("posição e tamanho do trecho {0}", project.titleOf(c)), () -> { c.transform = nv; mates.forEach((o, m) -> o.transform = m); });
        onPosition(player.positionMs());
        if (BlurRegion.is(project, c)) { setStatus(t("{0}: a parte desfocada mudou de lugar ou de tamanho", project.titleOf(c)) + undoHint()); return; }
        setStatus((nv == null ? t("{0} voltou ao normal (no meio, inteiro, sem giro)", project.titleOf(c))
                : t("{0}: tamanho {1}%, giro {2}°", project.titleOf(c), Math.round(nv.scale * 100), Math.round(nv.rotation))) + undoHint());
    }

    /** Fade do item (v7), em ms da timeline: imagem e som; os dois somados cabem no item. 0 = sem fade. */
    void setClipFades(String clipId, long inMs, long outMs) { changeClipFades(clipId, inMs, outMs); }

    /** Fade de um item ou de todos os escolhidos. null = cada um fica com a entrada (ou a saída) que já tem. */
    void changeClipFades(String clipId, Long inMs, Long outMs) {
        Project.Clip c = project == null ? null : project.clip(clipId);
        if (c == null) return;
        java.util.Map<String, long[]> to = new java.util.LinkedHashMap<>();
        for (Project.Clip o : targets(clipId, x -> true)) {
            List<Project.Clip> blur = wholeBlur(o); // num desfoque, só nas pontas: no corte ele não pode sumir
            boolean first = blur.get(0) == o, last = blur.get(blur.size() - 1) == o;
            long d = o.durationMs(), in = Math.max(0, Math.min(inMs == null || !first ? o.fadeIn() : inMs, d));
            long out = Math.max(0, Math.min(outMs == null || !last ? o.fadeOut() : outMs, d - in));
            if ((in != o.fadeIn() || out != o.fadeOut()) && !locked(o)) to.put(o.id, new long[]{in, out});
        }
        if (to.isEmpty()) { fadePanel.show(c); return; }
        String what, done;
        if (to.size() == 1) {
            var one = to.entrySet().iterator().next();
            String in = seconds(one.getValue()[0]), out = seconds(one.getValue()[1]);
            what = t("fade do item {0}: entrada {1} s, saída {2} s", one.getKey(), in, out);
            done = t("Fade do {0}: entrada {1} s, saída {2} s", one.getKey(), in, out);
        } else if (outMs == null) {
            what = t("fade de entrada de {0} itens: {1} s", to.size(), seconds(inMs));
            done = t("Fade de entrada de {0} itens: {1} s", to.size(), seconds(inMs));
        } else if (inMs == null) {
            what = t("fade de saída de {0} itens: {1} s", to.size(), seconds(outMs));
            done = t("Fade de saída de {0} itens: {1} s", to.size(), seconds(outMs));
        } else {
            what = t("fade de {0} itens: entrada {1} s, saída {2} s", to.size(), seconds(inMs), seconds(outMs));
            done = t("Fade de {0} itens: entrada {1} s, saída {2} s", to.size(), seconds(inMs), seconds(outMs));
        }
        edit(what, () -> to.forEach((id, f) -> {
            Project.Clip o = project.clip(id);
            o.fadeInMs = f[0] > 0 ? f[0] : null;
            o.fadeOutMs = f[1] > 0 ? f[1] : null;
        }));
        setStatus(done + undoHint());
    }

    private static String seconds(long ms) { return String.format(java.util.Locale.getDefault(), "%.1f", ms / 1000.0); }

    /** Volume do trecho pelo painel Áudio, no número do arquivo (1 = original, sem campo; 0 = mudo): igual em todos os escolhidos. */
    void setClipVolume(String clipId, double volume) {
        changeClipVolume(clipId, o -> volume, com.emgn.newzeditor.model.Decibels.label(volume));
    }

    /** Botões − e + do painel Áudio: cada escolhido sobe ou desce sozinho, e a diferença entre eles fica. */
    void stepClipVolume(String clipId, int by) {
        boolean several = volumeTargets(clipId).stream().anyMatch(o -> o.volume == null || o.volume > 0);
        changeClipVolume(clipId, o -> {
            double db = com.emgn.newzeditor.model.Decibels.of(o.volume);
            if (!Double.isInfinite(db)) return com.emgn.newzeditor.model.Decibels.toVolume(db + by);
            return by > 0 && !several ? com.emgn.newzeditor.model.Decibels.toVolume(com.emgn.newzeditor.model.Decibels.MIN + 1) : 0; // o mudo no meio dos outros continua mudo
        }, com.emgn.newzeditor.model.Decibels.text(by) + " dB");
    }

    private void changeClipVolume(String clipId, java.util.function.ToDoubleFunction<Project.Clip> to, String label) {
        Project.Clip c = project == null ? null : project.clip(clipId);
        if (c == null) return;
        // volta ao de antes: o passo do desfazer guarda a mudança inteira
        for (var e : liveVolumeBefore.entrySet()) { Project.Clip o = project.clip(e.getKey()); if (o != null) o.volume = e.getValue(); }
        liveVolumeBefore.clear();
        java.util.Map<String, Double> change = new java.util.LinkedHashMap<>();
        for (Project.Clip o : volumeTargets(clipId)) {
            double v = Math.max(0, Math.min(com.emgn.newzeditor.model.Decibels.MAX_VOLUME, to.applyAsDouble(o)));
            Double vol = v == 1 ? null : (Double) v;
            if (!Objects.equals(vol, o.volume) && !locked(o)) change.put(o.id, vol);
        }
        if (change.isEmpty()) { fillClipForm(); return; }
        Runnable apply = () -> change.forEach((id, v) -> project.clip(id).volume = v);
        if (change.size() == 1) {
            var one = change.entrySet().iterator().next();
            String db = com.emgn.newzeditor.model.Decibels.label(one.getValue());
            edit(one.getValue() != null && one.getValue() == 0 ? t("deixou o trecho {0} mudo", one.getKey()) : t("volume do trecho {0}: {1}", one.getKey(), db), apply);
            setStatus(t("Volume do {0}: {1}", one.getKey(), db) + undoHint());
            return;
        }
        edit(t("volume de {0} itens: {1}", change.size(), label), apply);
        setStatus(t("Volume de {0} itens: {1}", change.size(), label) + undoHint());
    }

    /** "Redefinir som": volume original e sem efeito na voz, em todos os escolhidos (um passo do desfazer). */
    void resetClipSound(String clipId) {
        if (project == null || project.clip(clipId) == null) return;
        List<String> ids = volumeTargets(clipId).stream().filter(o -> (o.volume != null || o.voice != null || o.duck != null) && !locked(o)).map(o -> o.id).toList();
        if (ids.isEmpty()) return;
        String what = ids.size() == 1 ? t("som do trecho {0} voltou ao original", nameOf(ids.get(0))) : t("som de {0} itens voltou ao original", ids.size());
        edit(what, () -> { for (String id : ids) { Project.Clip o = project.clip(id); o.volume = null; o.voice = null; o.duck = null; } });
        setStatus(what + undoHint());
    }

    /** O nome do item na tela (arquivo ou texto; o código dele é só para a IA). */
    private String nameOf(String id) { Project.Clip c = project.clip(id); return c == null ? id : project.titleOf(c); }

    /** Quantos dB o item (e os outros escolhidos das faixas extras) abaixa sozinho nas falas (v15); null = não abaixa. */
    void setClipDuck(String clipId, Double db) {
        if (project == null || project.clip(clipId) == null) return;
        List<Project.Clip> all = new ArrayList<>(volumeTargets(clipId));
        all.removeIf(o -> locked(o) || project.trackOf(o).main || Objects.equals(db, o.duck));
        if (all.isEmpty()) { audioPanel.show(project.clip(clipId)); return; }
        String what = all.size() > 1 ? (db == null ? t("{0} itens não abaixam mais nas falas", all.size()) : t("{0} itens abaixam {1} dB nas falas", all.size(), Math.round(db)))
                : db == null ? t("{0} não abaixa mais nas falas", project.titleOf(all.get(0))) : t("{0} abaixa {1} dB nas falas", project.titleOf(all.get(0)), Math.round(db));
        edit(what, () -> { for (Project.Clip o : all) o.duck = db; });
        setStatus(what + undoHint());
    }

    /** Efeito na voz (v14) do trecho e dos outros escolhidos que têm som; null tira. */
    void setClipVoice(String clipId, Project.VoiceFx fx) {
        Project.Clip c = project == null ? null : project.clip(clipId);
        if (c == null) return;
        List<Project.Clip> all = new ArrayList<>(volumeTargets(clipId));
        all.removeIf(o -> locked(o) || Objects.equals(fx, o.voice) || project.media(o.mediaId) == null || MediaPaths.anyLength(project.media(o.mediaId).path));
        if (all.isEmpty()) return;
        String name = fx == null ? AudioPanel.effectName(null) : AudioPanel.effectName(fx.effect) + " " + Math.round(fx.amount()) + "%";
        String what = all.size() == 1 ? t("efeito na voz do trecho {0}: {1}", all.get(0).id, name) : t("efeito na voz de {0} itens: {1}", all.size(), name);
        edit(what, () -> { for (Project.Clip o : all) o.voice = fx == null ? null : fx.copy(); });
        setStatus(what + undoHint());
    }

    // Ajustar cores: enquanto arrasta, muda só a prévia; ao soltar, um passo do desfazer com a mudança inteira

    /** O que fica gravado num trecho: a cor dele e se ele deixa de usar a do vídeo todo. */
    private record Own(Project.ColorAdjust color, Boolean skip) {
        static Own of(Project.Clip c) { return new Own(c.color, c.skipVideoColor); }
        void to(Project.Clip c) { c.color = color; c.skipVideoColor = skip; }
        boolean same(Own o) { return sameColor(color, o.color) && Objects.equals(skip, o.skip); }
    }

    /** Cores sendo arrastadas: as de antes de cada item (o passo do desfazer guarda a mudança inteira). */
    private final java.util.Map<String, Own> liveColorBefore = new java.util.LinkedHashMap<>();
    /** Cor do vídeo todo sendo arrastada: a de antes (dentro de uma lista: pode ser nenhuma). */
    private List<Project.ColorAdjust> liveVideoColorBefore;

    /** Como gravar no trecho o que deve aparecer nele: igual à do vídeo, ele só a segue; sem cor nenhuma, ele a dispensa. */
    private Own ownFor(Project.Clip o, Project.ColorAdjust shown) {
        Project.ColorAdjust s = shown == null ? new Project.ColorAdjust() : shown;
        if (project.color == null || project.color.isNeutral() || !project.ofMainVideo(o)) return new Own(orNull(s), o.skipVideoColor);
        if (s.withLook(project.color).equals(s)) return new Own(orNull(s.withLook(null)), null);
        return s.hasLook() ? new Own(s, null) : new Own(orNull(s), true);
    }

    private static Project.ColorAdjust orNull(Project.ColorAdjust c) { return c == null || c.isNeutral() ? null : c; }

    /** Uma régua do painel Cores sendo arrastada: muda só o ajuste dela, em cada um dos escolhidos. */
    void previewClipColor(String clipId, java.util.function.Consumer<Project.ColorAdjust> change) { previewColor(colorTargets(clipId), change); }

    void previewColor(List<Project.Clip> on, java.util.function.Consumer<Project.ColorAdjust> change) {
        for (Project.Clip clip : on) {
            if (locked(clip)) continue;
            liveColorBefore.putIfAbsent(clip.id, Own.of(clip));
            ownFor(clip, changed(project.colorOf(clip), change)).to(clip);
        }
        showColors();
    }

    /** A prévia com as cores de agora. */
    private void showColors() {
        player.refreshColor();
        layers.update(player.positionMs(), player.isPlaying());
    }

    private static Project.ColorAdjust changed(Project.ColorAdjust from, java.util.function.Consumer<Project.ColorAdjust> change) {
        Project.ColorAdjust c = from == null ? new Project.ColorAdjust() : from.copy();
        change.accept(c);
        return orNull(c);
    }

    /** Troca todas as cores do trecho, e dos outros escolhidos, por estas (null = Redefinir tudo: volta a seguir a cor do vídeo todo). */
    void setClipColor(String clipId, Project.ColorAdjust c) {
        changeColor(clipId, colorTargets(clipId), o -> orNull(c) == null ? new Own(null, null) : ownFor(o, c.copy()));
    }

    /** Muda um ajuste de cor em todos os escolhidos: os outros ajustes de cada um ficam como estão. */
    void changeClipColor(String clipId, java.util.function.Consumer<Project.ColorAdjust> change) {
        changeColor(clipId, colorTargets(clipId), o -> ownFor(o, changed(project.colorOf(o), change)));
    }

    /** O mesmo, só neste item (a força do desfoque da janelinha, no painel Posição: em cima de todos os trechos que ele cobre). */
    void changeColorOf(Project.Clip c, java.util.function.Consumer<Project.ColorAdjust> change) {
        changeColor(c.id, wholeBlur(c), o -> ownFor(o, changed(project.colorOf(o), change)));
    }

    /** Liga ou desliga a cor do vídeo todo no trecho e nos outros escolhidos. */
    void inheritVideoColor(String clipId, boolean on) {
        changeColor(clipId, colorTargets(clipId).stream().filter(project::ofMainVideo).toList(),
                o -> new Own(o.color == null ? null : orNull(o.color.withLook(null)), on ? null : Boolean.TRUE));
    }

    private void restoreLiveColors() {
        for (var e : liveColorBefore.entrySet()) { Project.Clip o = project.clip(e.getKey()); if (o != null) e.getValue().to(o); }
        liveColorBefore.clear();
        if (liveVideoColorBefore != null) project.color = liveVideoColorBefore.get(0);
        liveVideoColorBefore = null;
    }

    private void changeColor(String clipId, List<Project.Clip> on, java.util.function.Function<Project.Clip, Own> to) {
        if (project == null || project.clip(clipId) == null) return;
        restoreLiveColors();
        java.util.Map<String, Own> change = new java.util.LinkedHashMap<>();
        for (Project.Clip o : on) {
            Own v = to.apply(o);
            if (!v.same(Own.of(o)) && !locked(o)) change.put(o.id, v);
        }
        if (change.isEmpty()) { // voltou ao que era: a prévia também
            showColors();
            fillClipForm();
            return;
        }
        boolean off = change.values().stream().allMatch(v -> v.color == null);
        Runnable apply = () -> change.forEach((id, v) -> v.to(project.clip(id)));
        if (change.size() > 1) {
            edit(off ? t("tirou o ajuste de cores de {0} itens", change.size()) : t("ajustou as cores de {0} itens", change.size()), apply);
            setStatus((off ? t("Cores de {0} itens voltaram ao original", change.size()) : t("Cores de {0} itens ajustadas", change.size())) + undoHint());
            return;
        }
        String id = change.keySet().iterator().next();
        edit(off ? t("tirou o ajuste de cores do trecho {0}", nameOf(id)) : t("ajustou as cores do trecho {0}", nameOf(id)), apply);
        setStatus((off ? t("Cores do {0} voltaram ao original", nameOf(id)) : t("Cores do {0} ajustadas", nameOf(id))) + undoHint());
    }

    // ---------- cor do vídeo todo (v15) ----------

    void previewVideoColor(java.util.function.Consumer<Project.ColorAdjust> change) {
        if (project == null) return;
        if (liveVideoColorBefore == null) liveVideoColorBefore = java.util.Collections.singletonList(project.color);
        project.color = changed(project.color, change);
        showColors();
    }

    void changeVideoColor(java.util.function.Consumer<Project.ColorAdjust> change) {
        if (project == null) return;
        restoreLiveColors();
        setVideoColor(changed(project.color, change));
    }

    /** A cor do vídeo todo (null = nenhuma). O desfoque e a transparência não entram: são de cada trecho. */
    void setVideoColor(Project.ColorAdjust c) {
        if (project == null) return;
        restoreLiveColors();
        Project.ColorAdjust v = c == null ? null : orNull(new Project.ColorAdjust().withLook(c));
        if (sameColor(v, project.color)) { showColors(); fillClipForm(); return; }
        edit(v == null ? t("tirou a cor do vídeo todo") : t("ajustou a cor do vídeo todo"), () -> project.color = v);
        setStatus((v == null ? t("O vídeo todo ficou sem cor") : t("Cor do vídeo todo ajustada")) + undoHint());
    }

    /** A cor deste trecho passa a ser a do vídeo todo. Quem tinha a mesma cor gravada em cada trecho passa a seguir a do vídeo. */
    void clipColorToVideo(String clipId) {
        Project.Clip c = project == null ? null : project.clip(clipId);
        Project.ColorAdjust look = c == null || project.colorOf(c) == null ? null : new Project.ColorAdjust().withLook(project.colorOf(c));
        if (look == null || !look.hasLook()) return;
        int[] left = {0};
        edit(t("a cor de {0} virou a do vídeo todo", project.titleOf(c)), () -> {
            project.color = look;
            for (Project.Clip o : project.allClips()) {
                if (!project.ofMainVideo(o) || !ColorPanel.ownColor(o)) continue;
                if (o.color != null && o.color.withLook(look).equals(o.color)) new Own(orNull(o.color.withLook(null)), null).to(o); else left[0]++;
            }
        });
        setStatus((left[0] == 0 ? t("Agora o vídeo todo usa a cor de {0}", project.titleOf(c))
                : com.emgn.newzeditor.Idioma.n(left[0], "Agora o vídeo todo usa essa cor, menos 1 trecho que tem outra", "Agora o vídeo todo usa essa cor, menos {0} trechos que têm outra")) + undoHint());
    }

    /** Todos os trechos do vídeo principal deixam a cor própria e seguem a do vídeo todo. */
    void dropOwnColors() {
        if (project == null) return;
        List<Project.Clip> on = project.allClips().stream().filter(o -> project.ofMainVideo(o) && ColorPanel.ownColor(o) && !project.trackOf(o).locked).toList();
        if (on.isEmpty()) return;
        edit(t("{0} trechos passaram a usar a cor do vídeo todo", on.size()), () -> { for (Project.Clip o : on) new Own(o.color == null ? null : orNull(o.color.withLook(null)), null).to(o); });
        setStatus(com.emgn.newzeditor.Idioma.n(on.size(), "1 trecho agora usa a cor do vídeo todo", "{0} trechos agora usam a cor do vídeo todo") + undoHint());
    }

    // ---------- copiar, colar e guardar a cor ----------

    /** Só a cor copiada (sem desfoque nem transparência); vale entre projetos enquanto o editor está aberto. */
    Project.ColorAdjust copiedColor;

    void copyColor(Project.ColorAdjust c) {
        copiedColor = new Project.ColorAdjust().withLook(c);
        setStatus(copiedColor.hasLook() ? t("Cor copiada: escolha outros trechos e cole") : t("Este está sem cor: colar em outro tira a cor dele"));
        fillClipForm();
    }

    private void copyColorSelected() {
        Project.Clip c = forPanel(selectedClip(), this::hasImage);
        if (c != null && hasImage(c)) copyColor(project.colorOf(c));
    }

    private void pasteColorSelected() {
        Project.Clip c = forPanel(selectedClip(), this::hasImage);
        if (c != null && hasImage(c)) pasteColor(c.id);
    }

    /** Cola a cor no trecho e nos outros escolhidos (null = no vídeo todo). O desfoque e a transparência de cada um ficam. */
    void pasteColor(String clipId) { if (copiedColor != null) useColor(clipId, copiedColor, null); }

    void useColor(String clipId, Project.ColorAdjust look, String name) {
        if (project == null) return;
        if (clipId == null) setVideoColor(look);
        else changeColor(clipId, colorTargets(clipId), o -> {
            Project.ColorAdjust now = project.colorOf(o);
            return ownFor(o, (now == null ? new Project.ColorAdjust() : now).withLook(look));
        });
        if (name != null) setStatus(t("Cor {0} aplicada", name) + undoHint());
    }

    /** Guarda a cor com um nome, para todos os projetos. */
    void saveColor(Project.ColorAdjust c) {
        if (c == null || !c.hasLook()) return;
        javafx.scene.control.TextInputDialog d = new javafx.scene.control.TextInputDialog(t("Minha cor"));
        d.setTitle(t("Salvar esta cor"));
        d.setHeaderText(t("Nome da cor"));
        d.setContentText(null);
        styleDialog(d);
        String name = d.showAndWait().map(String::trim).orElse("");
        if (name.isEmpty()) return;
        if (savedColors.exists(name) && !ask(t("Já existe a cor {0}", name), t("Trocar pela que está aí agora?"))) return;
        saveColor(name, c);
    }

    void saveColor(String name, Project.ColorAdjust c) {
        try {
            savedColors.save(name, c);
            setStatus(t("Cor {0} salva: está em Minhas cores, em qualquer projeto", name));
        } catch (IOException e) {
            alert(Alert.AlertType.ERROR, t("Não consegui salvar a cor"), e.getMessage());
        }
        colorPanel.refreshSaved();
    }

    void forgetColor(String name) {
        if (!ask(t("Apagar a cor {0}?", name), t("Os vídeos que já usam essa cor não mudam."))) return;
        try {
            savedColors.remove(name);
            setStatus(t("Cor {0} apagada", name));
        } catch (IOException e) {
            alert(Alert.AlertType.ERROR, t("Não consegui apagar a cor"), e.getMessage());
        }
        colorPanel.refreshSaved();
    }

    /** Segurando "Ver sem a cor": a prévia mostra tudo sem cor até soltar. */
    void hideColors(boolean on) {
        if (project == null || project.hideColors == on) return;
        project.hideColors = on;
        showColors();
    }

    /**
     * Velocidade do trecho (v6): 1 = normal (sem campo no arquivo). As legendas do trecho acompanham o mesmo pedaço
     * do vídeo; numa faixa extra, se o trecho ficar maior e encostar no próximo, vai para uma faixa livre. Trecho curto
     * vai só até onde ainda aparece na timeline ({@link #speedLimit}).
     */
    void setClipSpeed(String clipId, double s) {
        Project.Clip clip = project == null ? null : project.clip(clipId);
        if (clip == null || !SpeedPanel.accepts(project, clip)) return;
        double v = Math.max(Project.Clip.MIN_SPEED, Math.min(Project.Clip.MAX_SPEED, s));
        java.util.Map<String, Double> to = new java.util.LinkedHashMap<>(); // cada item e a velocidade a que ele vai
        int limited = 0;
        for (Project.Clip o : speedTargets(clipId)) {
            double s1 = Math.min(v, Math.max(speedLimit(o), Math.min(v, o.speed()))); // o que já está mais rápido que o limite pode ficar
            if (s1 < v) limited++;
            if (Math.abs(s1 - o.speed()) > 1e-9 && !locked(o)) to.put(o.id, s1);
        }
        String few = limited == 0 ? "" : ". " + n(limited, "Um trecho é curto e foi só até onde ainda aparece", "{0} trechos são curtos e foram só até onde ainda aparecem");
        if (to.isEmpty()) {
            fillClipForm();
            if (limited == 1) setStatus(t("Este trecho é curto: vai até {0}.", TimelineView.speedLabel(clip.speed())));
            else if (limited > 1) setStatus(few.substring(2));
            return;
        }
        if (to.size() > 1) {
            edit(t("velocidade de {0} itens: {1}", to.size(), TimelineView.speedLabel(v)), () -> to.forEach(this::applySpeed));
            setStatus(t("Velocidade de {0} itens: {1}", to.size(), TimelineView.speedLabel(v)) + few + undoHint());
            return;
        }
        String id = to.keySet().iterator().next(), label = TimelineView.speedLabel(to.get(id));
        edit(t("velocidade do trecho {0}: {1}", nameOf(id), label), () -> to.forEach(this::applySpeed));
        setStatus(t("Velocidade do {0}: {1} (na timeline: {2})", nameOf(id), label, Main.fmt(project.clip(id).durationMs())) + few + undoHint());
    }

    /**
     * Até que velocidade o trecho pode ir ({@link Project.Clip#speedLimit}). O áudio separado vale pelo tamanho do vídeo
     * dele: com velocidades diferentes, os dois se soltariam.
     */
    double speedLimit(Project.Clip c) {
        if (audioFollows())
            for (com.emgn.newzeditor.model.LinkedAudio.Link l : com.emgn.newzeditor.model.LinkedAudio.find(project))
                if (l.audioId().equals(c.id)) { c = project.clip(l.videoId()); break; }
        return Project.Clip.speedLimit(c.sourceSpanMs());
    }

    /** Muda a velocidade de um item (dentro de um edit): legendas acompanham; numa faixa extra, se encostar no próximo, vai para uma faixa livre. */
    private void applySpeed(String clipId, double v) {
        {
            Double nv = Math.abs(v - 1) < 1e-9 ? null : v;
            Project.Clip c = project.clip(clipId);
            double factor = c.speed() / v; // quanto o trecho cresce na timeline
            c.speed = nv;
            c.fitFades(); // o fade do som é contado na timeline: continua cabendo
            for (Project.Caption cap : project.captions) {
                if (!cap.clipId.equals(c.id)) continue;
                cap.startMs = Math.round(cap.startMs * factor);
                cap.endMs = Math.max(cap.startMs + 1, Math.round(cap.endMs * factor));
            }
            Project.Track t = project.trackOf(c);
            if (t != null && !t.main && c.timelineStartMs != null) {
                long cs = c.timelineStartMs, ce = cs + c.durationMs();
                boolean hits = t.clips.stream().anyMatch(o -> o != c && o.timelineStartMs != null
                        && o.timelineStartMs < ce && cs < o.timelineStartMs + o.durationMs());
                if (hits) {
                    t.clips.remove(c);
                    ClipEdit.placeOnFreeTrack(project, c, project.isBelowMain(t) ? Project.TrackKind.AUDIO : Project.TrackKind.VIDEO);
                }
            }
        }
    }

    private static boolean sameColor(Project.ColorAdjust a, Project.ColorAdjust b) {
        if (a == null || b == null) return (a == null || a.isNeutral()) && (b == null || b.isNeutral());
        return a.equals(b);
    }

    /** Aplica o formulário ao trecho que estava nele (não ao selecionado agora). */
    private void applyClipForm() {
        if (filling || project == null) return;
        Project.Clip c = project.clip(formClipId);
        if (c == null) return;
        Long in = parseMs(clipIn, t("Entrada")), out = parseMs(clipOut, t("Saída"));
        if (in == null || out == null) return;
        String label = clipLabel.getText().isBlank() ? null : clipLabel.getText().trim();
        Long start = c.timelineStartMs;
        if (c.timelineStartMs != null) { start = parseMs(clipStart, t("Na timeline")); if (start == null) return; }
        Double vol = clipVol.getText().isBlank() ? Double.valueOf(1) : com.emgn.newzeditor.model.Decibels.parse(clipVol.getText());
        if (vol == null) { setStatus(t("Volume: use um número de −100 a +40 (dB)")); return; }
        if (com.emgn.newzeditor.model.Decibels.of(vol) == com.emgn.newzeditor.model.Decibels.of(c.volume)) vol = c.volume; // não mexeu: não arredonda o que está no arquivo
        else if (vol == 1) vol = null;
        Long fStart = start;
        Double fVol = vol;
        if (in == c.sourceInMs && out == c.sourceOutMs && Objects.equals(label, c.label)
                && Objects.equals(fStart, c.timelineStartMs) && Objects.equals(fVol, c.volume)) return;
        if (locked(c)) { fillClipForm(); return; }
        edit(t("ajustou o trecho {0}", project.titleOf(c)), () -> { c.sourceInMs = in; c.sourceOutMs = out; c.label = label; c.timelineStartMs = fStart; c.volume = fVol; });
    }

    /** I / O: corta o começo ou o fim do trecho que está sob o cursor. */
    private void clipFromCursor(boolean entrada) {
        if (project == null) return;
        Timeline.Position pos = new Timeline(project).locate(player.positionMs());
        if (pos == null) return;
        Project.Clip c = project.clips.get(pos.clipIndex());
        long src = pos.sourceMs();
        if (src <= c.sourceInMs || src >= c.sourceOutMs) { setStatus(t("Coloque o cursor no meio de um trecho")); return; }
        if (locked(c)) return;
        selectClip(c.id);
        edit(t(entrada ? "entrada do trecho {0} no cursor" : "saída do trecho {0} no cursor", c.id), () -> {
            if (entrada) c.sourceInMs = src; else c.sourceOutMs = src;
        });
        selectClip(c.id);
        // depois de cortar o começo, o cursor fica no novo início do trecho
        if (entrada) seekTo(new Timeline(project).clipStartMs(project.clipIndex(c.id)));
        setStatus(t(entrada ? "Começo do trecho {0} cortado no cursor" : "Fim do trecho {0} cortado no cursor", c.id) + undoHint());
    }

    /**
     * A tesoura: com algo escolhido na timeline, corta só isso e o que está vinculado (o vídeo e o áudio dele); sem nada
     * escolhido, corta todos os trechos debaixo da agulha, em todas as faixas destravadas.
     */
    void splitAtCursor() { split(timelineView.selection().isEmpty() ? null : timelineView.selection()); }

    /** Divide só o trecho escolhido (o do painel, se nada está escolhido na timeline). */
    private void splitSelectedAtCursor() {
        Project.Clip c = selectedClip();
        if (c == null) { setStatus(t("Escolha um trecho primeiro")); return; }
        if (timelineView.selection().isEmpty() && locked(c)) return;
        split(timelineView.selection().isEmpty() ? List.of(c.id) : timelineView.selection());
    }

    private void split(java.util.Collection<String> chosen) {
        if (project == null) return;
        long ms = player.positionMs();
        java.util.Collection<String> only = chosen == null || !audioFollows() ? chosen : com.emgn.newzeditor.model.LinkedAudio.together(project, chosen);
        // confere numa cópia: se nada estiver debaixo do cursor, não cria passo de desfazer
        List<String> would = ClipEdit.splitThese(ProjectFile.copy(project), ms, only);
        if (would.isEmpty() && only != null) {
            boolean stuck = only.stream().map(project::clip).filter(Objects::nonNull).allMatch(c -> project.trackOf(c).locked);
            setStatus(stuck ? t("O que você escolheu está numa faixa travada") : t("O que você escolheu não está debaixo da agulha. Aperte Esc para tirar a escolha: aí a tesoura corta tudo"));
            return;
        }
        if (would.isEmpty()) {
            boolean anyLocked = project.tracks.stream().anyMatch(t -> t.locked);
            setStatus(t("Coloque o cursor no meio de um trecho") + (anyLocked ? t(" (faixas travadas não são cortadas)") : ""));
            return;
        }
        List<String> made = new ArrayList<>();
        edit(n(would.size(), "dividiu o trecho no cursor", "dividiu {0} trechos no cursor"),
                () -> made.addAll(ClipEdit.splitThese(project, ms, only)));
        // a escolha passa para as metades da direita (dá para seguir cortando); quem não tinha escolhido nada continua sem escolha
        if (chosen != null) timelineView.select(made);
        if (!made.isEmpty()) selectClip(made.get(0));
        setStatus((only != null ? t("Dividido em {0}: só o que você escolheu. Esc tira a escolha", Main.fmt(ms))
                : made.size() == 1 ? t("Dividido em {0}", Main.fmt(ms))
                : t("{0} faixas divididas em {1} (para cortar só um item, clique nele antes)", made.size(), Main.fmt(ms))) + undoHint());
    }

    /** Durante uma edição que já cuida de todas as faixas (Apagar tudo neste pedaço): os áudios não seguem o vídeo sozinhos. */
    private boolean noFollow;

    /** Itens vinculados agora (áudio separado e o vídeo de onde saiu), para a correntinha na timeline. */
    private Set<String> linkedIds() {
        Set<String> out = new HashSet<>();
        if (project == null || !audioFollows()) return out;
        for (var l : com.emgn.newzeditor.model.LinkedAudio.find(project)) { out.add(l.audioId()); out.add(l.videoId()); }
        return out;
    }

    /**
     * Apagar tudo neste pedaço (Shift+Delete): em todas as faixas destravadas, tira o que está no tempo do item
     * escolhido e puxa para trás o que vem depois (textos, música e efeitos continuam no lugar certo).
     */
    void deleteRangeSelected() {
        Project.Clip c = selectedClip();
        if (c == null || project == null) return;
        Project.Track t = project.trackOf(c);
        Timeline tl = new Timeline(project);
        long s = t.main ? tl.clipStartMs(c.id) : (c.timelineStartMs == null ? 0 : c.timelineStartMs), e = s + c.durationMs();
        if (project.main.locked) { setStatus(t("A faixa principal está travada: destrave para apagar o pedaço")); return; }
        int[] n = {0};
        noFollow = true;
        try {
            edit(t("apagou tudo de {0} a {1}", Main.fmt(s), Main.fmt(e)), () -> n[0] = ClipEdit.deleteRange(project, s, e));
        } finally {
            noFollow = false;
        }
        setStatus(t("Apagado tudo de {0} a {1} ({2} itens); o resto andou junto", Main.fmt(s), Main.fmt(e), n[0]) + undoHint());
    }

    /** Desvincular (ou vincular de novo) o áudio separado do vídeo de onde saiu. */
    void toggleLinkSelected() {
        Project.Clip c = selectedClip();
        if (c == null || project == null) return;
        var links = com.emgn.newzeditor.model.LinkedAudio.linksOf(project, c.id, true);
        if (links.isEmpty()) { setStatus(t("Este item não tem áudio vinculado a um vídeo")); return; }
        // escolheu um áudio: só ele; escolheu o vídeo: todos os áudios dele
        List<String> audios = new ArrayList<>();
        for (var l : links) if (l.audioId().equals(c.id) || l.videoId().equals(c.id)) audios.add(l.audioId());
        boolean anyLinked = audios.stream().anyMatch(id -> !Boolean.TRUE.equals(project.clip(id).unlinked));
        edit(anyLinked ? t("desvinculou o áudio do vídeo ({0})", String.join(", ", audios)) : t("vinculou o áudio ao vídeo ({0})", String.join(", ", audios)),
                () -> { for (String id : audios) project.clip(id).unlinked = anyLinked ? Boolean.TRUE : null; });
        setStatus((anyLinked ? t("Desvinculado: agora o áudio e o vídeo andam separados") : t("Vinculado: o áudio volta a andar junto com o vídeo")) + undoHint());
    }

    /** Botão direito num item da timeline. */
    /** O que foi copiado com Ctrl+C: uma cópia do projeto naquela hora e os IDs escolhidos. */
    private Project copiedFrom;
    private List<String> copiedIds = List.of();

    /** Itens escolhidos na timeline (ou o último trecho escolhido), na ordem do projeto. */
    private List<String> chosenClipIds() {
        java.util.Set<String> sel = timelineView.selection();
        List<String> out = new ArrayList<>();
        for (Project.Clip c : project.allClips()) if (sel.contains(c.id)) out.add(c.id);
        if (out.isEmpty() && selectedClip() != null) out.add(selectedClip().id);
        return out;
    }

    /** Ctrl+C: guarda os itens escolhidos para colar depois (Ctrl+V), quantas vezes quiser. */
    void copySelected() {
        if (project == null) return;
        List<String> ids = chosenClipIds();
        if (ids.isEmpty()) { setStatus(t("Escolha um item na timeline para copiar")); return; }
        copiedFrom = ProjectFile.copy(project);
        copiedIds = ids;
        setStatus(n(ids.size(), "1 item copiado", "{0} itens copiados") + " · " + t("{0} cola no cursor", keys.find("Colar no cursor").keys()));
    }

    /** Ctrl+V: cola o que foi copiado no cursor (o que era da principal entra no corte mais perto do cursor). */
    void pasteAtCursor() {
        if (project == null || copiedFrom == null || copiedIds.isEmpty()) { setStatus(t("Nada copiado ainda: escolha um item e copie ({0})", keys.find("Copiar").keys())); return; }
        int at = insertIndexAtCursor();
        boolean hasMain = copiedIds.stream().anyMatch(id -> copiedFrom.clip(id) != null && copiedFrom.clips.contains(copiedFrom.clip(id)));
        long atMs = hasMain ? (at >= project.clips.size() ? new Timeline(project).mainTotalMs() : new Timeline(project).clipStartMs(at)) : player.positionMs();
        pasteCopies(copiedFrom, copiedIds, atMs, at, t("colou {0} itens", copiedIds.size()));
    }

    /** Ctrl+D: faz uma cópia dos itens escolhidos logo depois deles. */
    void duplicateSelected() {
        if (project == null) return;
        List<String> ids = chosenClipIds();
        if (ids.isEmpty()) { setStatus(t("Escolha um item na timeline para duplicar")); return; }
        Timeline tl = new Timeline(project);
        long end = 0;
        int at = -1;
        for (String id : ids) {
            Project.Clip c = project.clip(id);
            end = Math.max(end, tl.clipStartMs(id) + c.durationMs());
            if (project.clips.contains(c)) at = Math.max(at, project.clips.indexOf(c) + 1);
        }
        if (at >= 0) end = at >= project.clips.size() ? tl.mainTotalMs() : tl.clipStartMs(at);
        pasteCopies(ProjectFile.copy(project), ids, end, at < 0 ? project.clips.size() : at, t("duplicou {0} itens", ids.size()));
    }

    private void pasteCopies(Project snap, List<String> ids, long atMs, int mainIndex, String what) {
        List<String> made = new ArrayList<>();
        edit(what, () -> made.addAll(ClipEdit.paste(project, ProjectFile.copy(snap), ids, atMs, mainIndex, audioFollows())));
        if (made.isEmpty()) { setStatus(t("Não deu para colar aqui (faixa travada?)")); return; }
        timelineView.select(made);
        seekTo(atMs);
        setStatus(n(made.size(), "1 item novo", "{0} itens novos") + undoHint());
    }

    /**
     * Desfocar uma parte: faz uma cópia muda do vídeo ou imagem numa faixa por cima, no mesmo instante e lugar,
     * desfocada e recortada no meio. Na prévia ela é uma janelinha: arrastar leva para cima do que esconder e os cantos
     * mudam o tamanho ({@link BlurRegion}). Fica escolhida, com o painel Posição aberto.
     */
    void blurPart(String clipId) {
        Project.Clip c = project == null ? null : project.clip(clipId);
        if (c == null || !PositionPanel.accepts(project, c)) return;
        Project.Clip from = BlurRegion.sourceOf(project, c);
        if (from != null) { blurPart(from.id); return; } // já é uma parte desfocada: mais uma no mesmo original
        double[] crop = {0.3, 0.3, 0.3, 0.3};
        for (Project.Clip r : BlurRegion.regionsOf(project, c)) // outra no mesmo lugar: a nova sai um pouco para o lado
            if (java.util.Arrays.equals(r.tf().crop, crop)) crop = BlurRegion.move(crop, 0.08, 0.08);
        double[] window = crop;
        String id = nextId("c", project.allClips().stream().map(x -> x.id).toList());
        long start = new Timeline(project).clipStartMs(c.id);
        edit(t("desfocou uma parte de {0}", project.titleOf(c)), () -> {
            Project.Clip b = ProjectFile.copy(project).clip(c.id);
            b.id = id;
            b.timelineStartMs = start;
            b.groupId = null;
            b.volume = 0.0; // o som já sai do original
            b.fadeInMs = null;
            b.fadeOutMs = null;
            if (b.color == null) b.color = new Project.ColorAdjust();
            b.color.blur = 60;
            Project.Transform tf = b.tf().copy();
            tf.crop = window;
            b.transform = tf;
            BlurRegion.place(project, b, c); // sempre acima do original
        });
        if (project.clip(id) == null) return;
        timelineView.select(List.of(id));
        selectClip(id);
        // a agulha fora do trecho: vai para ele, senão a parte desfocada nem aparece na prévia
        long now = player.positionMs(), s = project.clip(id).timelineStartMs;
        if (now < s || now >= s + project.clip(id).durationMs()) seekTo(s);
        showDetails(POSITION_TAB);
        setStatus(t("Desfoque: na prévia, arraste para cima do que quer esconder; na timeline, puxe as bordas dele para durar mais ou menos") + undoHint());
    }

    void clipMenu(String clipId, double sx, double sy) {
        Project.Clip c = project == null ? null : project.clip(clipId);
        if (c == null) return;
        javafx.scene.control.ContextMenu menu = new javafx.scene.control.ContextMenu();
        menu.getItems().add(Shortcuts.menuItem(t("Apagar (com o que está vinculado)"), keys.find("Apagar o selecionado").keys(), this::deleteSelected));
        menu.getItems().add(Shortcuts.menuItem(t("Apagar tudo neste pedaço (todas as faixas)"), keys.find("Apagar tudo neste pedaço").keys(), this::deleteRangeSelected));
        var links = com.emgn.newzeditor.model.LinkedAudio.linksOf(project, c.id, true);
        if (!links.isEmpty()) {
            boolean anyLinked = links.stream().anyMatch(l -> (l.audioId().equals(c.id) || l.videoId().equals(c.id)) && !Boolean.TRUE.equals(project.clip(l.audioId()).unlinked));
            menu.getItems().add(new javafx.scene.control.SeparatorMenuItem());
            menu.getItems().add(Shortcuts.menuItem(anyLinked ? t("Desvincular áudio e vídeo") : t("Vincular áudio e vídeo"),
                    keys.find("Desvincular / vincular áudio e vídeo").keys(), this::toggleLinkSelected));
        }
        List<String> noSplit = com.emgn.newzeditor.model.LinkedAudio.lacking(project, (timelineView.selection().contains(c.id) ? timelineView.selection() : Set.of(c.id))
                .stream().map(project::clip).toList());
        if (!noSplit.isEmpty()) menu.getItems().add(Shortcuts.menuItem(t("Pôr de volta o áudio separado"), "", () -> restoreSplitAudio(noSplit)));
        menu.getItems().add(new javafx.scene.control.SeparatorMenuItem());
        menu.getItems().add(Shortcuts.menuItem(t("Dividir no cursor"), keys.find("Dividir no cursor").keys(), this::splitAtCursor));
        if (PositionPanel.accepts(project, c)) menu.getItems().add(Shortcuts.menuItem(t("Desfocar uma parte"), "", () -> blurPart(c.id)));
        if (PositionPanel.accepts(project, c)) menu.getItems().add(Shortcuts.menuItem(t("Pôr zoom na agulha"), keys.find("Pôr zoom na agulha").keys(), this::zoomAtCursor));
        menu.getItems().add(Shortcuts.menuItem(t("Duplicar"), keys.find("Duplicar").keys(), this::duplicateSelected));
        menu.getItems().add(Shortcuts.menuItem(t("Copiar"), keys.find("Copiar").keys(), this::copySelected));
        if (copiedFrom != null) menu.getItems().add(Shortcuts.menuItem(t("Colar no cursor"), keys.find("Colar no cursor").keys(), this::pasteAtCursor));
        if (hasImage(c)) {
            menu.getItems().add(Shortcuts.menuItem(t("Copiar só a cor"), keys.find("Copiar a cor").keys(), this::copyColorSelected));
            if (copiedColor != null) menu.getItems().add(Shortcuts.menuItem(t("Colar só a cor"), keys.find("Colar a cor").keys(), this::pasteColorSelected));
        }
        menu.getItems().add(new javafx.scene.control.SeparatorMenuItem());
        menu.getItems().add(Shortcuts.menuItem(t("Copiar o código para a IA ({0})", c.id), "", () -> {
            javafx.scene.input.ClipboardContent cc = new javafx.scene.input.ClipboardContent();
            cc.putString(c.id);
            javafx.scene.input.Clipboard.getSystemClipboard().setContent(cc);
            setStatus(t("Código {0} copiado: use no chat para dizer de qual trecho está falando", c.id));
        }));
        menu.setOnShown(ev -> { if (menu.getScene() != null) theme.apply(menu.getScene().getRoot()); });
        menu.show(stage, sx, sy);
    }

    private void deleteClip() {
        Project.Clip c = selectedClip();
        if (c == null || locked(c)) return;
        long caps = project.captions.stream().filter(x -> x.clipId.equals(c.id)).count();
        if (caps > 0 && !ask(t("Excluir o trecho {0}?", project.titleOf(c)), t("As {0} legenda(s) desse trecho também serão removidas.", caps))) return;
        edit(t("excluiu o trecho {0}", project.titleOf(c)), () -> rippled = ClipEdit.delete(project, List.of(c.id), audioFollows()));
    }

    /** O que andou junto na última edição que pôs ou tirou um trecho da principal. */
    private com.emgn.newzeditor.model.Ripple.Result rippled = com.emgn.newzeditor.model.Ripple.Result.NOTHING;

    /** Para a barra de status: o que mais mudou de lugar (vazio = nada). */
    private String rippleNote() {
        var r = rippled;
        rippled = com.emgn.newzeditor.model.Ripple.Result.NOTHING;
        String s = r.moved() > 0 ? t("; o que vem depois andou junto") : "";
        if (r.shortened() > 0) s += "; " + n(r.shortened(), "1 item acaba antes, para não ficar em cima do seguinte", "{0} itens acabam antes, para não ficar em cima do seguinte");
        if (r.relocated() > 0) s += "; " + n(r.relocated(), "1 item foi para outra faixa", "{0} itens foram para outra faixa");
        return s;
    }

    /** Arrasto na timeline: confere numa cópia e, se der, faz a edição de verdade (com desfazer). */
    void dragEdit(ClipEdit.Op op) {
        if (project == null) return;
        Project test = ProjectFile.copy(project);
        String err = ClipEdit.apply(test, op, audioFollows());
        if (err != null) { setStatus(t("Não deu: {0}", err)); return; }
        if (ProjectFile.toJson(test).equals(ProjectFile.toJson(project))) return; // soltou no mesmo lugar
        List<String> blur = BlurRegion.run(project, project.clip(op.id())).stream().map(c -> c.id).toList();
        edit(ClipEdit.describe(op), () -> ClipEdit.apply(project, op, audioFollows()));
        if (!blur.isEmpty()) { // esticou, encurtou ou andou: as cópias podem ser outras, mas é o mesmo desfoque
            String id = blur.stream().filter(x -> project.clip(x) != null).findFirst().orElse(op.id());
            timelineView.select(List.of(id));
            selectClip(id);
            List<Project.Clip> now = wholeBlur(project.clip(id));
            Project.Clip last = now.get(now.size() - 1);
            setStatus(t("{0}: vai de {1} até {2}", project.titleOf(now.get(0)), Main.fmt(now.get(0).timelineStartMs), Main.fmt(last.timelineStartMs + last.durationMs())) + undoHint());
            return;
        }
        boolean caption = op.kind() == ClipEdit.Kind.CAP_MOVE || op.kind() == ClipEdit.Kind.CAP_IN || op.kind() == ClipEdit.Kind.CAP_OUT;
        if (caption) { tabs.getSelectionModel().select(1); selectCaption(op.id()); }
        else selectClip(op.kind() == ClipEdit.Kind.MOVE_MANY ? op.ids().get(0) : op.id());
        setStatus(ClipEdit.describe(op).substring(0, 1).toUpperCase() + ClipEdit.describe(op).substring(1) + undoHint());
    }

    /** " · Ctrl+Z desfaz", com a tecla que estiver configurada. */
    private String undoHint() {
        String k = keys.find("Desfazer").keys();
        return k.isBlank() ? "" : " · " + t("{0} desfaz", k);
    }

    private void moveClip(int dir) {
        Project.Clip c = selectedClip();
        if (c == null || locked(c)) return;
        if (project.clipIndex(c.id) < 0) { setStatus(t("Só os trechos da faixa principal mudam de ordem; nas outras faixas, mude \"Na timeline\"")); return; }
        int i = project.clips.indexOf(c), j = i + dir;
        if (j < 0 || j >= project.clips.size()) return;
        edit(t("moveu o trecho {0}", project.titleOf(c)), () -> { project.clips.remove(i); project.clips.add(j, c); });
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
        Long s = parseMs(capStart, t("Início")), e = parseMs(capEnd, t("Fim"));
        if (s == null || e == null) return;
        String clip = capClip.getValue(), text = capText.getText();
        if (clip == null || text.isBlank()) { setStatus(t("Escolha o trecho e escreva o texto")); return; }
        if (s == c.startMs && e == c.endMs && clip.equals(c.clipId) && text.equals(c.text)) return;
        edit(t("ajustou a legenda {0}", c.id), () -> { c.clipId = clip; c.startMs = s; c.endMs = e; c.text = text; });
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
        edit(t("legenda {0} no cursor", c.id), () -> { c.clipId = clipId; c.startMs = start; c.endMs = start + dur; });
    }

    /** Texto animado novo de 3 s no cursor, numa faixa de texto livre (ou numa faixa nova, se todas estão ocupadas ali). */
    void addTextAtCursor() {
        if (project == null) return;
        long at = Math.max(0, player.positionMs());
        String id = nextId("x", project.allClips().stream().map(c -> c.id).toList());
        String[] track = new String[1];
        edit(t("criou o texto {0}", id), () ->
                track[0] = ClipEdit.placeOnFreeTrack(project, TextRenderer.newTextClip(id, at, 3000, t("Seu texto")), Project.TrackKind.TEXT).id);
        selectClip(id);
        timelineView.reveal(id);
        showDetails(TEXT_TAB);
        textPanel.focusContent();
        setStatus(t("Texto {0} na faixa {1}: escreva no painel Texto", id, track[0].toUpperCase(java.util.Locale.ROOT)) + undoHint());
    }

    // mudanças no painel Texto: aparecem na prévia na hora; o passo do desfazer guarda o projeto de antes da 1ª mudança
    private String liveTextBefore;

    void previewText(String clipId, java.util.function.Consumer<Project.Clip> change) {
        Project.Clip c = project == null ? null : project.clip(clipId);
        if (c == null || !c.isText()) return;
        if (liveTextBefore == null) {
            if (locked(c)) { textPanel.show(c); return; }
            liveTextBefore = ProjectFile.toJson(project);
        }
        change.accept(c);
        textLayer.redraw();
        timelineView.redrawSoon(); // o nome do texto na timeline (leve: não remonta as faixas)
    }

    private void flushLiveText() {
        if (liveTextBefore != null) commitText(textPanel.clipId() == null ? "?" : textPanel.clipId(), t("texto"));
    }

    /** Grava as mudanças ao vivo do painel Texto como um passo do desfazer. */
    void commitText(String clipId, String what) {
        if (liveTextBefore == null || project == null) return;
        String before = liveTextBefore;
        liveTextBefore = null;
        if (before.equals(ProjectFile.toJson(project))) return;
        undo.push(before);
        if (undo.size() > 100) undo.removeLast();
        redo.clear();
        dirty = true;
        jsonTouched = false;
        log(t("Você: {0}", t("{0} do texto {1}", what, clipId)), ProjectDiff.describe(ProjectFile.parse(before, new ArrayList<>()), project));
        guardSoon();
        refreshAll(List.of());
    }

    // ---------------------------------------------------------------- marcadores (anotações e pedidos para a IA)

    /** Tecla do marcador: marca na hora, sem perguntar (anotação sua; no painel dá para escrever e virar pedido para a IA). */
    void addMarkerAtCursor() {
        if (project == null) return;
        long at = player.positionMs();
        String id = addMarker(at, t("Marcador {0}", project.markers.size() + 1), true);
        showDetails(MARKER_TAB);
        markerPanel.select(id);
    }

    /** Marcador novo no instante at (ms da timeline). Devolve o ID. */
    String addMarker(long at, String note) { return addMarker(at, note, false); }

    /** personal = anotação do usuário (v10): a IA não faz nada com ela. */
    String addMarker(long at, String note, boolean personal) {
        String id = nextId("k", project.markers.stream().map(x -> x.id).toList());
        edit(t("marcador em {0}", Main.fmt(at)), () -> {
            Project.Marker m = new Project.Marker();
            m.id = id;
            m.atMs = Math.max(0, at);
            m.note = note;
            m.personal = personal;
            project.markers.add(m);
        });
        timelineView.selectMarker(id);
        setStatus(t("Marcador {0} em {1}: escreva a anotação no painel Marcadores", project.markers.size(), Main.fmt(at)) + undoHint());
        return id;
    }

    /** Muda um marcador (pedido, instante, trecho, feito) como um passo do desfazer. */
    void changeMarker(String id, String what, java.util.function.Consumer<Project.Marker> change) {
        Project.Marker m = project == null ? null : project.marker(id);
        if (m == null) return;
        edit(t("marcador {0}: {1}", id, what), () -> change.accept(project.marker(id)));
    }

    void removeMarker(String id) {
        if (project == null || project.marker(id) == null) return;
        edit(t("apagou o marcador {0}", id), () -> project.markers.removeIf(m -> m.id.equals(id)));
        setStatus(t("Marcador apagado") + undoHint());
    }

    void addCaptionAtCursor() {
        if (project == null || project.clips.isEmpty()) return;
        Timeline tl = new Timeline(project);
        // o cursor em cima de outra legenda: a nova entra logo depois dela (não fica uma por cima da outra)
        long at = player.positionMs();
        for (boolean moved = true; moved; ) {
            moved = false;
            for (Project.Caption o : project.captions) {
                long os = tl.captionStartMs(o), oe = os + (o.endMs - o.startMs);
                if (at >= os && at < oe) { at = oe; moved = true; }
            }
        }
        if (at >= tl.totalMs() - ClipEdit.MIN_MS) { setStatus(t("Não cabe outra legenda aqui: o cursor está numa legenda que vai até o fim")); return; }
        if (at != player.positionMs()) seekTo(at);
        Timeline.Position pos = tl.locate(at);
        String clipId = project.clips.get(pos.clipIndex()).id;
        long start = Math.min(at, tl.totalMs() - 1) - tl.clipStartMs(pos.clipIndex());
        long limit = tl.totalMs();
        for (Project.Caption o : project.captions) { long os = tl.captionStartMs(o); if (os > at) limit = Math.min(limit, os); } // para antes da próxima legenda
        long end = Math.min(start + 2000, limit - tl.clipStartMs(pos.clipIndex()));
        String id = nextId("t", project.captions.stream().map(x -> x.id).toList());
        edit(t("criou a legenda {0}", id), () -> {
            Project.Caption c = new Project.Caption();
            c.id = id; c.clipId = clipId; c.startMs = Math.max(0, start); c.endMs = Math.max(start + 1, end); c.text = t("Nova legenda");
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
        edit(t("excluiu a legenda {0}", c.id), () -> project.captions.remove(c));
    }

    private void applyJson() {
        List<Problem> parse = new ArrayList<>();
        Project p = ProjectFile.parse(jsonArea.getText(), parse);
        if (p != null) p.textAnimFadesToFades();
        if (p == null || parse.stream().anyMatch(Problem::isError)) {
            problems = parse;
            problemList.setItems(FXCollections.observableArrayList(parse));
            updateProblemSummary();
            setStatus(t("O JSON tem erro: nada foi aplicado. Veja a lista de problemas."));
            return;
        }
        jsonTouched = false;
        edit(t("editou o JSON"), () -> {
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
        Project.Media m = selectedMedia();
        if (m == null) return;
        FileChooser fc = new FileChooser();
        fc.setTitle(t("Onde está {0}?", m.path));
        fc.setInitialDirectory(startFolder("ultimaPastaMidia", true));
        File f = fc.showOpenDialog(stage);
        if (f == null) return;
        rememberFolder("ultimaPastaMidia", f);
        relocate(m, f.toPath());
    }

    void relocate(Project.Media m, Path newFile) {
        importFile(newFile, (path, real) -> {
            OptionalLong dur = MediaPaths.isImage(path) ? OptionalLong.empty() : probe.durationMs(real);
            long size;
            try { size = Files.size(real); } catch (IOException e) { size = -1; }
            long finalSize = size;
            List<String> cut = new ArrayList<>();
            edit(t("relocalizou a mídia {0}", m.id), () -> {
                m.path = path;
                if (dur.isPresent()) m.durationMs = dur.getAsLong();
                if (finalSize >= 0) m.sizeBytes = finalSize;
                // o arquivo novo é mais curto: os trechos acabam onde ele acaba
                if (dur.isPresent()) cut.addAll(ClipEdit.cutPastEnd(project, java.util.Map.of(m.id, dur.getAsLong()), audioFollows()));
            });
            if (!cut.isEmpty()) notice(cutNote(cut));
        });
    }

    /** Um arquivo que chegou ao projeto: o caminho para o JSON, o arquivo de verdade e a vez dele na fila de importar. */
    record Arrived(String path, Path real, int turn) {}

    /** A vez de cada mídia importada nesta sessão: a biblioteca fica na ordem em que você escolheu, não na que cada uma ficou pronta. */
    private final java.util.Map<String, Integer> turns = new java.util.HashMap<>();
    private int lastTurn;

    /** Traz um arquivo para o projeto (veja {@link #importAll}). done recebe o caminho do JSON e o arquivo real. */
    void importFile(Path f, java.util.function.BiConsumer<String, Path> done) { importAll(List.of(f), a -> done.accept(a.path(), a.real()), null); }

    /**
     * Traz arquivos para o projeto. Se há algum fora da pasta do projeto, pergunta uma vez se copia para midia/ (em segundo
     * plano, um de cada vez) ou se usa de onde está. {@code each}: cada um, assim que fica pronto; {@code all}: todos, na
     * ordem em que vieram, quando o último acaba (o que falhou fica de fora; se couber depois de liberar espaço, chega sozinho).
     */
    private void importAll(List<Path> files, java.util.function.Consumer<Arrived> each, java.util.function.Consumer<List<Arrived>> all) {
        Path dir = file.getParent();
        List<Path> outside = files.stream().filter(f -> !ProjectStore.isInside(dir, f)).toList();
        ProjectStore.ImportMode mode = outside.isEmpty() ? ProjectStore.ImportMode.KEEP : askImportMode(outside);
        if (mode == null) return;
        if (mode == ProjectStore.ImportMode.KEEP || outside.size() < files.size()) readAhead(files);
        Arrived[] got = new Arrived[files.size()];
        int[] left = {files.size()};
        Runnable one = () -> { if (--left[0] == 0 && all != null) all.accept(java.util.Arrays.stream(got).filter(Objects::nonNull).toList()); };
        for (int i = 0; i < got.length; i++) {
            Path f = files.get(i);
            int at = i, turn = ++lastTurn;
            java.util.function.BiConsumer<String, Path> done = (path, real) -> {
                got[at] = new Arrived(path, real, turn);
                if (each != null) each.accept(got[at]);
                one.run();
            };
            if (mode == ProjectStore.ImportMode.COPY && outside.contains(f)) { copyIn(f, done, one, all == null ? null : a -> all.accept(List.of(a)), each, turn); continue; }
            try {
                String path = ProjectStore.importMedia(dir, f, ProjectStore.ImportMode.KEEP);
                whenProbed(f, () -> done.accept(path, f));
            } catch (IOException e) {
                alert(Alert.AlertType.ERROR, t("Não consegui usar o arquivo"), e.getMessage());
                one.run();
            }
        }
    }

    /** Cópias para midia/: uma de cada vez, na ordem (várias juntas disputavam o disco e acabavam fora de ordem). */
    private final java.util.concurrent.ExecutorService copying = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "newz-copia");
        t.setDaemon(true);
        return t;
    });

    /**
     * Copia para midia/ em segundo plano. Sem espaço, entra no aviso único: {@code failed} é chamado para os outros não
     * esperarem, e este tenta de novo depois de liberar ({@code late} recebe ele sozinho).
     */
    private void copyIn(Path f, java.util.function.BiConsumer<String, Path> done, Runnable failed,
                        java.util.function.Consumer<Arrived> late, java.util.function.Consumer<Arrived> each, int turn) {
        Path projectAtStart = file, dir = file.getParent();
        setStatus(t("Copiando {0} para midia/…", f.getFileName()));
        copying.execute(() -> {
            try {
                String path = ProjectStore.importMedia(dir, f, ProjectStore.ImportMode.COPY);
                Path copied = MediaPaths.resolve(dir, path);
                if (!MediaPaths.isImage(path)) probe.durationMs(copied); // já deixa a duração lida: a janela não espera
                javafx.application.Platform.runLater(() -> {
                    if (!projectAtStart.equals(file)) return; // trocou de projeto no meio da cópia
                    setStatus(t("Copiado para {0} (o original não foi alterado)", path));
                    done.accept(path, copied);
                });
            } catch (IOException e) {
                javafx.application.Platform.runLater(() -> {
                    if (!projectAtStart.equals(file)) return;
                    if (e instanceof com.emgn.newzeditor.io.DiskSpace.FullException full)
                        room.failed(full, t("copiar {0}", f.getFileName()), () -> {
                            if (projectAtStart.equals(file)) copyIn(f, (path, real) -> {
                                Arrived a = new Arrived(path, real, turn);
                                if (each != null) each.accept(a);
                                if (late != null) late.accept(a);
                            }, () -> { }, late, each, turn);
                        });
                    else alert(Alert.AlertType.ERROR, t("Não consegui copiar o arquivo"), e.getMessage());
                    failed.run();
                });
            }
        });
    }

    /** Só no autoteste: lê a duração à parte, como no uso normal (sem isto ele espera, para conferir logo em seguida). */
    static boolean probeApart;
    /** Lê as durações uma de cada vez, na ordem em que os arquivos chegaram. */
    private final java.util.concurrent.ExecutorService probing = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "newz-duracao");
        t.setDaemon(true);
        return t;
    });
    private int probesWaiting;

    /**
     * Chama {@code then} com a duração do arquivo já lida. O ffprobe leva de 0,1 a 0,7 s (mais com o computador ocupado) e
     * parava a janela: agora roda à parte. O que já foi lido segue na hora, a não ser que haja outro arquivo na frente.
     */
    private void whenProbed(Path real, Runnable then) {
        boolean ready = probesWaiting == 0 && (MediaPaths.isImage(real.toString()) || ((MediaProbe.Ffprobe) probe).knows(real));
        if (ready || AutoTest.running && !probeApart) { then.run(); return; }
        Path projectNow = file;
        probesWaiting++;
        setStatus(t("Lendo {0}…", real.getFileName()));
        probing.execute(() -> {
            if (!MediaPaths.isImage(real.toString())) probe.durationMs(real);
            javafx.application.Platform.runLater(() -> {
                probesWaiting--;
                if (project != null && projectNow.equals(file)) then.run();
            });
        });
    }

    /** Lê as durações de vários arquivos, três ao mesmo tempo, para quem vier perguntar depois achar prontas. */
    private static final java.util.concurrent.ExecutorService AHEAD = java.util.concurrent.Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "newz-duracoes");
        t.setDaemon(true);
        return t;
    });

    private void readAhead(List<Path> files) {
        if (files.size() > 1) for (Path f : files) if (!MediaPaths.isImage(f.toString())) AHEAD.execute(() -> probe.durationMs(f));
    }

    /** O mesmo que {@link #whenProbed}, para vários arquivos. */
    private void whenAllProbed(List<Path> files, Runnable then) {
        if (files.size() == 1) { whenProbed(files.get(0), then); return; }
        if (AutoTest.running && !probeApart) { then.run(); return; }
        Path projectNow = file;
        probesWaiting++;
        setStatus(t("Lendo {0} arquivos…", files.size()));
        readAhead(files);
        probing.execute(() -> {
            for (Path f : files) if (!MediaPaths.isImage(f.toString())) probe.durationMs(f);
            javafx.application.Platform.runLater(() -> {
                probesWaiting--;
                if (project != null && projectNow.equals(file)) then.run();
            });
        });
    }

    /** Só no autoteste: copiar ou usar de onde está (sem perguntar). */
    static ProjectStore.ImportMode testImportMode = ProjectStore.ImportMode.COPY;

    /** Arquivos fora do projeto: copiar para midia/ (recomendado) ou usar de onde estão. null = cancelou. */
    private ProjectStore.ImportMode askImportMode(List<Path> files) {
        if (AutoTest.running) return testImportMode;
        String saved = PREFS.get("modoImportar", "");
        if (!saved.isEmpty()) return ProjectStore.ImportMode.valueOf(saved);
        Alert a = new Alert(Alert.AlertType.CONFIRMATION);
        a.setTitle(t("Arquivo fora do projeto"));
        a.setHeaderText(n(files.size(), "Esse arquivo está fora da pasta do projeto", "{0} arquivos estão fora da pasta do projeto"));
        javafx.scene.control.CheckBox remember = new javafx.scene.control.CheckBox(t("Lembrar minha escolha"));
        Label path = new Label(String.join("\n", files.stream().limit(5).map(Path::toString).toList()) + (files.size() > 5 ? "\n" + t("… e mais {0}", files.size() - 5) : ""));
        path.getStyleClass().add("dica");
        path.setWrapText(true);
        Label why = new Label(t("Copiar deixa o projeto completo: dá para mover a pasta ou levar para outro PC. Usar de onde está não ocupa espaço, mas o projeto só funciona neste computador. O original nunca é alterado."));
        why.setWrapText(true);
        VBox box = new VBox(10, path, why, remember);
        box.setPrefWidth(460);
        a.getDialogPane().setContent(box);
        ButtonType copy = new ButtonType(t("Copiar para o projeto"), ButtonBar.ButtonData.OK_DONE);
        ButtonType keep = new ButtonType(t("Usar de onde está"), ButtonBar.ButtonData.OTHER);
        ButtonType cancel = new ButtonType(t("Cancelar"), ButtonBar.ButtonData.CANCEL_CLOSE);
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

    /**
     * Procura as mídias sumidas perto do projeto. A procura vai ao disco (com um disco desligado, demora): roda fora
     * da janela, e no fim vem uma pergunta só para as achadas e um aviso só para as que faltam (antes era um aviso
     * por arquivo, com a janela parada).
     */
    private void autoLocateMissing() {
        if (project == null) return;
        Path projectNow = file, dir = file.getParent();
        List<Project.Media> media = new ArrayList<>(project.media);
        Thread th = new Thread(() -> {
            java.util.Map<Project.Media, List<Path>> found = new java.util.LinkedHashMap<>();
            List<Project.Media> notFound = new ArrayList<>();
            for (Project.Media m : media) {
                if (MediaPaths.portabilityIssue(m.path) != null) continue;
                if (Files.isRegularFile(MediaPaths.resolve(dir, m.path))) continue;
                List<Path> f = MediaLocator.find(dir, m.path, m.sizeBytes);
                if (f.isEmpty()) notFound.add(m); else found.put(m, f);
            }
            javafx.application.Platform.runLater(() -> { if (file != null && file.equals(projectNow)) showLocated(found, notFound); });
        }, "newz-procurar-midia");
        th.setDaemon(true);
        th.start();
    }

    private void showLocated(java.util.Map<Project.Media, List<Path>> found, List<Project.Media> notFound) {
        if (found.size() == 1) {
            var e = found.entrySet().iterator().next();
            Project.Media m = e.getKey();
            Path pick = e.getValue().get(0);
            if (ask(t("Mídia {0} mudou de pasta", m.id), t("Era: {0}\nAchei: {1}", m.path, pick)
                    + (e.getValue().size() > 1 ? "\n" + t("({0} arquivos com esse nome; usando o primeiro)", e.getValue().size()) : "") + "\n\n" + t("Usar este arquivo?")))
                relocate(m, pick);
        } else if (!found.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (var e : found.entrySet()) sb.append(t("Era: {0}\nAchei: {1}", e.getKey().path, e.getValue().get(0))).append("\n\n");
            if (ask(n(found.size(), "Achei 1 mídia que mudou de pasta", "Achei {0} mídias que mudaram de pasta"), sb + t("Usar estes arquivos?")))
                for (var e : found.entrySet()) relocate(e.getKey(), e.getValue().get(0));
        }
        if (notFound.size() == 1) {
            alert(Alert.AlertType.INFORMATION, t("Mídia não encontrada: {0}", notFound.get(0).path),
                    t("Não achei esse arquivo perto do projeto. Na biblioteca (à esquerda), use Relocalizar para escolher onde ele está."));
            showLibrary();
        } else if (!notFound.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (Project.Media m : notFound) sb.append("• ").append(m.path).append('\n');
            alert(Alert.AlertType.INFORMATION, n(notFound.size(), "1 mídia não encontrada", "{0} mídias não encontradas"),
                    sb + "\n" + t("Não achei esses arquivos perto do projeto. Na biblioteca (à esquerda), use Relocalizar para escolher onde cada um está."));
            showLibrary();
        }
    }

    private void addMedia() { addMedia(0); }

    /** Janela de escolher mídia; filter = filtro que já vem escolhido (0 tudo, 1 vídeo, 2 áudio, 3 imagem). */
    void addMedia(int filter) {
        if (project == null) return;
        FileChooser fc = new FileChooser();
        fc.setTitle(t("Adicionar mídia"));
        fc.setInitialDirectory(startFolder("ultimaPastaMidia", true));
        // o primeiro filtro já vem escolhido: tudo o que o editor aceita (vídeo, áudio e imagem)
        List<String> all = new ArrayList<>(), video = new ArrayList<>(), audio = new ArrayList<>(), image = new ArrayList<>();
        for (String ext : new java.util.TreeSet<>(com.emgn.newzeditor.io.LinkedFolders.MEDIA_EXT)) {
            String pat = "*." + ext;
            all.add(pat);
            if (MediaPaths.anyLength("x." + ext)) image.add(pat);
            else if (java.util.Set.of("mp3", "wav", "m4a", "aac", "ogg", "opus", "flac").contains(ext)) audio.add(pat);
            else video.add(pat);
        }
        fc.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter(t("Todas as mídias compatíveis"), all),
                new FileChooser.ExtensionFilter(t("Vídeo"), video),
                new FileChooser.ExtensionFilter(t("Áudio"), audio),
                new FileChooser.ExtensionFilter(t("Imagem"), image),
                new FileChooser.ExtensionFilter(t("Todos os arquivos"), "*.*"));
        fc.setSelectedExtensionFilter(fc.getExtensionFilters().get(Math.max(0, Math.min(3, filter))));
        List<File> files = fc.showOpenMultipleDialog(stage);
        if (files == null || files.isEmpty()) return;
        rememberFolder("ultimaPastaMidia", files.get(0));
        addMediaFiles(files.stream().map(File::toPath).toList());
    }

    /** A mídia do projeto que é este arquivo (null = ainda não está nele). */
    private Project.Media mediaAt(Path real) {
        Path r = real.toAbsolutePath().normalize();
        return project.media.stream().filter(x -> MediaPaths.portabilityIssue(x.path) == null && MediaPaths.resolve(file.getParent(), x.path).equals(r)).findFirst().orElse(null);
    }

    /** A mídia deste arquivo: a do projeto ou uma nova, ainda sem ID (entra nele com {@link #addToLibrary}). null se o ffprobe não leu. */
    private Project.Media mediaFor(Arrived a) {
        Project.Media m = mediaAt(a.real());
        if (m != null) return m;
        OptionalLong dur = MediaPaths.isImage(a.path()) ? OptionalLong.of(5000) : probe.durationMs(a.real());
        if (dur.isEmpty()) { setStatus(t("O ffprobe não leu {0}.", a.real().getFileName())); return null; }
        m = new Project.Media();
        m.path = a.path();
        if (!MediaPaths.isImage(a.path())) m.durationMs = dur.getAsLong();
        try { m.sizeBytes = Files.size(a.real()); } catch (IOException ignored) { /* sem tamanho */ }
        if (a.turn() > 0) turns.put(m.path, a.turn());
        com.emgn.newzeditor.io.FileExists.forget(a.real());
        return m;
    }

    /** Mídia nova na lista: no fim ou, se chegou atrasada, antes das que foram escolhidas depois dela. Chamar dentro de um {@code edit}. */
    private void addToLibrary(Project.Media m) {
        m.id = nextId("m", project.media.stream().map(x -> x.id).toList());
        int turn = turns.getOrDefault(m.path, 0), at = project.media.size();
        for (int i = 0; turn > 0 && i < project.media.size(); i++)
            if (turns.getOrDefault(project.media.get(i).path, 0) > turn) { at = i; break; }
        project.media.add(at, m);
    }

    // ---------------------------------------------------------------- arrastar para a timeline

    /** O que vai no arrasto: uma mídia do projeto ou um arquivo de pasta vinculada. */
    static final String DRAG_MEDIA = "newz-midia:", DRAG_FILE = "newz-arquivo:";
    /** Durações dos arquivos sendo arrastados (lidas em segundo plano: o arrasto não pode travar). */
    private volatile java.util.Map<Path, Long> dragLengths = new java.util.concurrent.ConcurrentHashMap<>();
    private List<Path> dragFiles = List.of();

    /**
     * O que está sendo arrastado para a timeline: mídias do projeto ou, com {@code medias} vazio, arquivos (de pasta vinculada
     * ou do Windows), na ordem em que vão entrar. lenMs: todos somados (-1 = ainda não se sabe); mainMs: só os vídeos, que são
     * os que entram na principal.
     */
    record Dragged(List<Project.Media> medias, List<Path> files, boolean linked, Project.TrackKind kind, boolean image, long lenMs, long mainMs, String label) {
        Dragged(Project.Media media, List<Path> files, boolean linked, Project.TrackKind kind, boolean image, long lenMs, String label) {
            this(media == null ? List.of() : List.of(media), files, linked, kind, image, lenMs, lenMs, label);
        }

        int count() { return Math.max(medias.size(), files.size()); }
    }

    /** Põe na área de arrastar vários itens do mesmo tipo (DRAG_MEDIA ou DRAG_FILE). */
    static String dragText(String kind, java.util.Collection<?> items) { return kind + String.join("\n", items.stream().map(Object::toString).toList()); }

    Dragged draggedFrom(javafx.scene.input.Dragboard db) {
        if (project == null || file == null) return null;
        if (db.hasString() && db.getString() != null) {
            Dragged d = draggedFrom(db.getString());
            if (d != null) return d;
        }
        if (db.hasFiles()) {
            List<Path> media = db.getFiles().stream().map(File::toPath).filter(EditorApp::isMediaFile).toList();
            if (!media.isEmpty()) return dragged(List.of(), media, false);
        }
        return null;
    }

    Dragged draggedFrom(String s) {
        if (s.startsWith(DRAG_MEDIA)) {
            List<Project.Media> list = s.substring(DRAG_MEDIA.length()).lines().map(project::media).filter(Objects::nonNull).toList();
            return list.isEmpty() ? null : dragged(list, List.of(), false);
        }
        if (s.startsWith(DRAG_FILE)) {
            List<Path> list = s.substring(DRAG_FILE.length()).lines().map(Path::of).filter(EditorApp::isMediaFile).toList();
            return list.isEmpty() ? null : dragged(List.of(), list, true);
        }
        return null;
    }

    private static boolean isVideo(String path) { return !isAudioOnly(path) && !MediaPaths.anyLength(path); }

    private static Project.TrackKind kindOfPath(String path) { return isAudioOnly(path) ? Project.TrackKind.AUDIO : Project.TrackKind.VIDEO; }

    private Dragged dragged(List<Project.Media> medias, List<Path> files, boolean linked) {
        if (medias.isEmpty()) readLengths(files);
        List<String> paths = medias.isEmpty() ? files.stream().map(Path::toString).toList() : medias.stream().map(m -> m.path).toList();
        long all = 0, main = 0, known = 0;
        boolean video = false, sound = true;
        for (int i = 0; i < paths.size(); i++) {
            long len = medias.isEmpty() ? dragLengths.getOrDefault(files.get(i), -1L) : MediaPaths.startLength(paths.get(i), medias.get(i).durationMs);
            if (len > 0) known++;
            all += len > 0 ? len : 5000;
            if (isVideo(paths.get(i))) { video = true; main += len > 0 ? len : 5000; }
            if (!isAudioOnly(paths.get(i))) sound = false;
        }
        String name = paths.size() > 1 ? t("{0} arquivos", paths.size()) : paths.get(0).replace('\\', '/').replaceFirst("^.*/", "");
        return new Dragged(medias, files, linked, sound ? Project.TrackKind.AUDIO : Project.TrackKind.VIDEO, !video && !sound,
                known == 0 ? -1 : all, video ? main : all, name);
    }

    /** Começou a arrastar arquivos de fora do projeto: lê a duração de cada um, uma vez, sem travar o arrasto. */
    private void readLengths(List<Path> files) {
        if (files.equals(dragFiles)) return;
        dragFiles = List.copyOf(files);
        java.util.Map<Path, Long> lens = dragLengths = new java.util.concurrent.ConcurrentHashMap<>();
        for (Path f : files) {
            if (MediaPaths.isImage(f.toString())) { lens.put(f, 5000L); continue; }
            AHEAD.execute(() -> {
                OptionalLong ms = probe.durationMs(f.toAbsolutePath().normalize());
                if (ms.isPresent()) lens.put(f, MediaPaths.startLength(f.toString(), ms.getAsLong()));
            });
        }
    }

    /** Modelo sendo arrastado da seção MODELOS (null se não é um modelo). */
    com.emgn.newzeditor.io.Models.Model draggedModel(javafx.scene.input.Dragboard db) {
        if (project == null || !db.hasString() || db.getString() == null || !db.getString().startsWith(ModelBrowser.DRAG_MODEL)) return null;
        return modelBrowser.byDir(db.getString().substring(ModelBrowser.DRAG_MODEL.length()));
    }

    /** Tipo da 1ª faixa do modelo (só para a cor da dica ao arrastar). */
    private static Project.TrackKind modelKind(com.emgn.newzeditor.io.Models.Model m) {
        Project p = m.project();
        return p.extraTracks().stream().flatMap(t -> t.clips.stream()).map(p::kindOf).findFirst().orElse(Project.TrackKind.VIDEO);
    }

    /** O arquivo do que está sendo arrastado (para a timeline mostrar a imagem dele onde vai cair); null = não achei. */
    private Path draggedFile(Dragged d) {
        if (d.count() != 1) return null; // vários: um retângulo só, com quantos são
        if (d.medias().isEmpty()) return d.files().get(0);
        Project.Media m = d.medias().get(0);
        if (MediaPaths.portabilityIssue(m.path) != null) return null;
        Path f = MediaPaths.resolve(file.getParent(), m.path);
        return com.emgn.newzeditor.io.FileExists.isFile(f) ? f : null;
    }

    private void setupTimelineDrop() {
        // clicou na timeline: Delete volta a valer para ela (e não para a mídia escolhida na biblioteca)
        timelineView.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e -> timelineView.requestFocus());
        timelineView.setOnDragOver(e -> {
            com.emgn.newzeditor.io.Models.Model mm = draggedModel(e.getDragboard());
            if (mm != null) {
                e.acceptTransferModes(javafx.scene.input.TransferMode.COPY);
                timelineView.showDrop(e.getX(), e.getY(), modelKind(mm), true, mm.durationMs(), mm.name());
                e.consume();
                return;
            }
            Dragged d = draggedFrom(e.getDragboard());
            if (d == null) return;
            e.acceptTransferModes(javafx.scene.input.TransferMode.COPY);
            long len = d.lenMs() > 0 ? d.lenMs() : 5000;
            TimelineView.Drop at = timelineView.dropAt(e.getX(), e.getY(), d.kind(), d.image(), len);
            timelineView.showDrop(e.getX(), e.getY(), d.kind(), d.image(), at != null && at.main() ? d.mainMs() : len, d.label(), draggedFile(d));
            e.consume();
        });
        timelineView.setOnDragExited(e -> timelineView.clearDrop());
        timelineView.setOnDragDropped(e -> {
            com.emgn.newzeditor.io.Models.Model mm = draggedModel(e.getDragboard());
            if (mm != null) {
                TimelineView.Drop drop = timelineView.dropAt(e.getX(), e.getY(), modelKind(mm), true, mm.durationMs());
                timelineView.clearDrop();
                e.setDropCompleted(drop != null);
                e.consume();
                if (drop != null) javafx.application.Platform.runLater(() -> insertModel(mm, drop.startMs()));
                return;
            }
            Dragged d = draggedFrom(e.getDragboard());
            if (d == null) return;
            TimelineView.Drop drop = timelineView.dropAt(e.getX(), e.getY(), d.kind(), d.image(), d.lenMs() > 0 ? d.lenMs() : 5000);
            timelineView.clearDrop();
            e.setDropCompleted(drop != null);
            e.consume();
            // perguntas (copiar? separar os áudios?) não podem abrir dentro do evento de soltar
            if (drop != null) javafx.application.Platform.runLater(() -> {
                if (d.medias().isEmpty() && d.linked()) whenAllProbed(d.files().stream().map(f -> f.toAbsolutePath().normalize()).toList(), () -> dropMedia(d, drop));
                else dropMedia(d, drop);
            });
        });
    }

    /** Põe o que foi solto na timeline onde o mouse estava. Devolve o ID do primeiro trecho novo (null se não entrou, ou se ainda está chegando). */
    String dropMedia(Dragged d, TimelineView.Drop drop) {
        if (project == null) return null;
        List<Project.Media> list = d.medias();
        if (list.isEmpty() && !d.linked()) { // do Windows: entra como na importação (pode perguntar se copia), no lugar do mouse
            importAll(d.files(), null, got -> placeAll(mediasOf(got), drop, null));
            return null;
        }
        if (list.isEmpty()) list = mediasOf(fromFolders(d.files()));
        List<String> made = placeAll(list, drop, null);
        return made.isEmpty() ? null : made.get(0);
    }

    /** Arquivos de pasta vinculada: usados de onde estão, sem cópia. */
    private List<Arrived> fromFolders(List<Path> files) {
        List<Arrived> out = new ArrayList<>();
        for (Path f : files) {
            Path real = f.toAbsolutePath().normalize();
            try { out.add(new Arrived(ProjectStore.importMedia(file.getParent(), real, ProjectStore.ImportMode.KEEP), real, ++lastTurn)); }
            catch (IOException e) { setStatus(e.getMessage()); }
        }
        return out;
    }

    private List<Project.Media> mediasOf(List<Arrived> got) {
        List<Project.Media> out = new ArrayList<>();
        for (Arrived a : got) { Project.Media m = mediaFor(a); if (m != null && out.stream().noneMatch(x -> x.path.equals(m.path))) out.add(m); }
        return out;
    }

    /** Onde entra o que não foi arrastado: vídeo no corte mais perto da agulha; som e imagem, na agulha. */
    private TimelineView.Drop dropAtCursor() { return new TimelineView.Drop(insertIndexAtCursor(), project.main.id, null, player.positionMs()); }

    /**
     * Põe as mídias inteiras na timeline, uma depois da outra na ordem da lista, numa edição só (um Ctrl+Z tira todas); as que
     * ainda não estão na biblioteca entram nela. Na principal vão os vídeos; o que for som ou imagem no meio deles vai para uma
     * faixa livre embaixo ou em cima, a partir do mesmo ponto. Numa faixa extra (ou nova), todas na mesma faixa. {@code forced}:
     * nunca na principal, numa faixa livre desse lado. Os áudios separados de cada vídeo entram junto. Devolve os IDs dos trechos.
     */
    List<String> placeAll(List<Project.Media> list, TimelineView.Drop drop, Project.TrackKind forced) {
        if (project == null || drop == null) return List.of();
        List<Project.Media> ok = new ArrayList<>();
        for (Project.Media m : list) if (lengthOf(m) > 0) ok.add(m); else setStatus(t("Não sei a duração de {0}", m.path));
        if (ok.isEmpty()) return List.of();
        List<Project.Media> fresh = ok.stream().filter(m -> m.id == null).toList();
        boolean sameTrack = forced == null && !drop.main();
        List<Project.Clip> clips = new ArrayList<>();
        int[] splits = {0};
        String first = Project.fileName(ok.get(0).path), at = Main.fmt(drop.startMs());
        Project.TrackKind kind1 = forced != null ? forced : kindOfPath(ok.get(0).path);
        boolean firstMain = forced == null && drop.main() && isVideo(ok.get(0).path);
        String what = ok.size() > 1 ? t("pôs {0} arquivos na timeline em {1}", ok.size(), at) : firstMain ? t("pôs {0} na faixa principal em {1}", first, at)
                : t(kind1 == Project.TrackKind.AUDIO ? "pôs como música {0} em {1}" : "pôs por cima {0} em {1}", first, at);
        edit(what, () -> {
            for (Project.Media m : fresh) addToLibrary(m);
            for (Project.Media m : ok) {
                Project.Clip c = new Project.Clip();
                c.mediaId = m.id;
                c.sourceOutMs = lengthOf(m);
                clips.add(c);
            }
            if (sameTrack) {
                long start = drop.startMs();
                for (Project.Clip c : clips) { c.id = newClipId(clips); c.timelineStartMs = start; start += c.durationMs(); }
                ClipEdit.placeRun(project, clips, ok.stream().allMatch(m -> isAudioOnly(m.path)) ? Project.TrackKind.AUDIO : Project.TrackKind.VIDEO, drop.trackId(), drop.nearId());
            } else {
                // primeiro os da principal: eles empurram o que vem depois
                int index = Math.max(0, Math.min(drop.mainIndex(), project.clips.size()));
                var all = com.emgn.newzeditor.model.Ripple.Result.NOTHING;
                for (int i = 0; i < ok.size(); i++) if (forced == null && isVideo(ok.get(i).path)) {
                    clips.get(i).id = newClipId(clips);
                    insertMain(index++, clips.get(i));
                    all = new com.emgn.newzeditor.model.Ripple.Result(Math.max(all.moved(), rippled.moved()), all.shortened() + rippled.shortened(), all.relocated() + rippled.relocated());
                }
                rippled = all;
                long[] next = {drop.startMs(), drop.startMs()}; // um lado de cada vez: os sons embaixo, as imagens em cima
                for (int i = 0; i < ok.size(); i++) {
                    Project.Clip c = clips.get(i);
                    if (c.id != null) continue;
                    Project.TrackKind k = forced != null ? forced : kindOfPath(ok.get(i).path);
                    int side = k == Project.TrackKind.AUDIO ? 0 : 1;
                    c.id = newClipId(clips);
                    c.timelineStartMs = next[side];
                    next[side] += c.durationMs();
                    ClipEdit.placeOnFreeTrack(project, c, k);
                }
            }
            if (forced != Project.TrackKind.AUDIO) for (Project.Clip c : clips) splits[0] += ClipEdit.placeSplits(project, c).size();
        });
        List<String> made = clips.stream().map(c -> c.id).toList();
        String audio = splits[0] > 0 ? ", " + t("com {0} áudio(s) separado(s) junto", splits[0]) : "";
        if (made.size() > 1) {
            lastSelection = "clip";
            timelineView.select(made);
            timelineView.reveal(made.get(0));
            setStatus(t("{0} arquivos na timeline, um depois do outro, a partir de {1}", made.size(), Main.fmt(new Timeline(project).clipStartMs(made.get(0)))) + audio + rippleNote() + undoHint());
        } else {
            Project.Clip c = project.clip(made.get(0));
            Project.Track track = project.trackOf(c);
            if (!track.main) timelineView.selectTrack(track.id);
            selectClip(c.id);
            timelineView.reveal(c.id);
            String name = track.id.toUpperCase(java.util.Locale.ROOT);
            if (track.main) setStatus(t("Entrou na faixa principal em {0}", Main.fmt(new Timeline(project).clipStartMs(c.id))) + audio + rippleNote() + undoHint());
            else if (c.timelineStartMs + c.durationMs() > new Timeline(project).mainTotalMs())
                setStatus(t("Entrou em {0}. Aviso: passa do fim do vídeo principal; essa parte não toca na prévia.", name) + audio);
            else setStatus(t("Entrou em {0} a partir de {1}", name, Main.fmt(c.timelineStartMs)) + audio + undoHint());
        }
        offerSplitAudio(fresh);
        return made;
    }

    /** ID livre no projeto e entre os trechos que ainda vão entrar. */
    private String newClipId(List<Project.Clip> coming) {
        return nextId("c", java.util.stream.Stream.concat(project.allClips().stream(), coming.stream()).map(x -> x.id).filter(Objects::nonNull).toList());
    }

    /** Tempo com que a mídia entra inteira na timeline; 0 ou menos = não se sabe. */
    private long lengthOf(Project.Media m) {
        long len = MediaPaths.startLength(m.path, m.durationMs);
        if (len > 0 || MediaPaths.portabilityIssue(m.path) != null) return len;
        Path f = MediaPaths.resolve(file.getParent(), m.path);
        return Files.isRegularFile(f) ? probe.durationMs(f).orElse(-1) : -1;
    }

    /** Põe um trecho novo na principal: tudo o que vem depois anda para a frente. Chamar dentro de um {@code edit}. */
    private void insertMain(int at, Project.Clip c) {
        Project was = ProjectFile.copy(project);
        rippled = ClipEdit.insert(project, at, c, audioFollows());
        // os áudios dos outros vídeos já saem da frente: o áudio deste entra na mesma faixa deles, em vez de criar mais uma
        if (audioFollows()) com.emgn.newzeditor.model.LinkedAudio.follow(was, project);
    }

    /** Mídia de uma pasta vinculada (veja {@link #useFromFolder(List, Project.TrackKind)}). */
    void useFromFolder(Path f, Project.TrackKind kind) { useFromFolder(List.of(f), kind); }

    /**
     * Mídias de uma pasta vinculada: entram pelo caminho completo, sem cópia, uma depois da outra. kind null = padrão (música
     * vai para uma faixa de áudio no cursor; vídeo, para o corte mais perto do cursor; imagem, por cima). Se a mídia já está no
     * projeto, reaproveita.
     */
    void useFromFolder(List<Path> files, Project.TrackKind kind) {
        if (files.isEmpty()) return;
        if (project == null) { setStatus(t("Abra um projeto primeiro")); return; }
        List<Path> real = files.stream().map(f -> f.toAbsolutePath().normalize()).filter(Files::isRegularFile).toList();
        if (real.isEmpty()) { setStatus(t("Arquivo não encontrado: {0}", files.get(0))); return; }
        whenAllProbed(real, () -> placeAtCursor(mediasOf(fromFolders(real)), kind));
    }

    /** Põe na agulha e, se entrou na principal, leva a agulha para o começo do primeiro. */
    private void placeAtCursor(List<Project.Media> list, Project.TrackKind kind) {
        List<String> made = placeAll(list, dropAtCursor(), kind);
        for (String id : made) if (project.clipIndex(id) >= 0) { seekTo(new Timeline(project).clipStartMs(id)); return; }
    }

    /**
     * Onde um vídeo ou imagem novo entra na faixa principal: no corte (começo de trecho ou fim) mais perto do cursor,
     * em vez de sempre no fim. Nunca divide um trecho.
     */
    int insertIndexAtCursor() {
        int n = project.clips.size();
        if (n == 0) return 0;
        Timeline tl = new Timeline(project);
        long pos = player.positionMs();
        int best = n;
        long bestD = Math.abs(tl.mainTotalMs() - pos);
        for (int i = 0; i < n; i++) {
            long d = Math.abs(tl.clipStartMs(i) - pos);
            if (d < bestD) { best = i; bestD = d; }
        }
        return best;
    }

    /** Importar: cada arquivo entra só na biblioteca; para a timeline, o usuário arrasta. */
    void addMediaFiles(List<Path> files) { addMediaFiles(files, false); }

    /** place = também põe na timeline, um depois do outro, no corte mais perto do cursor (projeto novo). */
    void addMediaFiles(List<Path> files, boolean place) {
        if (project == null || files.isEmpty()) return;
        if (place) { importAll(files, null, got -> placeAtCursor(mediasOf(got), null)); return; }
        List<Project.Media> fresh = new ArrayList<>();
        importAll(files, a -> {
            Project.Media m = mediaFor(a);
            if (m == null || m.id != null) return;
            edit(t("adicionou {0}", a.real().getFileName()), () -> addToLibrary(m));
            fresh.add(m);
        }, got -> {
            List<String> ids = got.stream().map(a -> mediaAt(a.real())).filter(Objects::nonNull).map(m -> m.id).toList();
            if (ids.isEmpty()) return;
            showLibraryTab(LIB_MEDIA);
            librarySearch.clear();
            chooseMedia(ids);
            mediaList.scrollTo(ids.get(0));
            Object name = got.get(0).real().getFileName();
            setStatus(got.size() > 1 ? t("{0} arquivos na biblioteca, já escolhidos: arraste para a timeline", ids.size())
                    : fresh.isEmpty() ? t("{0} já estava na biblioteca", name) : t("{0} está na biblioteca: arraste para a timeline", name));
            offerSplitAudio(List.copyOf(fresh));
            fresh.clear(); // um que só couber depois de liberar espaço chega aqui de novo, sozinho
        });
    }

    /** Para o autoteste: resposta da pergunta "separar os áudios?" (null = perguntar). */
    static Boolean testSplitAnswer;

    /** Vídeos (arquivos) cujos áudios estão sendo separados agora. */
    private final Set<Path> splitting = new HashSet<>();
    /** Sobe quando o projeto fecha: separação que ainda estava na fila não começa mais (continua quando ele abrir). */
    private volatile int splitRound;
    private static final java.util.concurrent.ExecutorService SPLITTER = java.util.concurrent.Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "newz-audios");
        t.setDaemon(true);
        return t;
    });

    /**
     * Vídeos novos no projeto: os que têm 2 ou mais faixas de áudio, pergunta uma vez (ou usa a resposta lembrada) e separa da
     * 2ª em diante em arquivos .m4a, que ficam guardados com o vídeo e entram na timeline com ele. A 1ª continua no vídeo.
     */
    private void offerSplitAudio(List<Project.Media> medias) { splitAll(medias.stream().filter(this::canSplit).toList(), false); }

    private boolean canSplit(Project.Media m) {
        return m != null && isVideo(m.path) && MediaPaths.portabilityIssue(m.path) == null && com.emgn.newzeditor.model.LinkedAudio.splitsOf(project, m).isEmpty()
                && !splitting.contains(MediaPaths.resolve(file.getParent(), m.path));
    }

    /** Botão direito na biblioteca: separa os áudios dos vídeos escolhidos (sem perguntar). */
    void splitChosen() { splitAll(chosenMedia().stream().map(project::media).filter(this::canSplit).toList(), true); }

    /** Vídeo que ficou sem o áudio porque o projeto fechou (ou o disco encheu) no meio da separação: termina agora. */
    private void resumeSplits() {
        List<String> left = com.emgn.newzeditor.io.AudioSplitter.pending(com.emgn.newzeditor.io.WorkFolder.of(file.getParent()));
        if (!left.isEmpty()) splitAll(project.media.stream().filter(m -> left.contains(m.path)).filter(this::canSplit).toList(), true);
    }

    /** O ffprobe de cada vídeo roda fora da janela (travava 2 a 5 s ao importar). {@code sure}: já foi respondido, não pergunta. */
    private void splitAll(List<Project.Media> medias, boolean sure) {
        if (medias.isEmpty()) return;
        List<Path> videos = medias.stream().map(m -> MediaPaths.resolve(file.getParent(), m.path)).toList();
        Path projectNow = file;
        Runnable work = () -> {
            java.util.Map<Path, com.emgn.newzeditor.io.MediaInfo> many = new java.util.LinkedHashMap<>();
            List<Path> bad = new ArrayList<>();
            for (Path v : videos) {
                try {
                    com.emgn.newzeditor.io.MediaInfo info = com.emgn.newzeditor.io.MediaInfo.probe(v);
                    if (info.audioStreams() >= 2) many.put(v, info);
                } catch (IOException e) { bad.add(v); }
            }
            Runnable then = () -> {
                if (file == null || !file.equals(projectNow)) return;
                if (!many.isEmpty() && (sure || askSplit(many))) many.forEach(this::splitAudio);
                else if (!bad.isEmpty()) setStatus(t("Não consegui ler os áudios de {0}. Para tentar de novo: botão direito nele, na biblioteca.", bad.get(0).getFileName()));
                else if (sure && many.isEmpty()) setStatus(t("{0} tem um áudio só: não há o que separar", videos.get(0).getFileName()));
            };
            if (javafx.application.Platform.isFxApplicationThread()) then.run(); else javafx.application.Platform.runLater(then);
        };
        if (AutoTest.running && !probeApart) { work.run(); return; }
        Thread th = new Thread(work, "newz-audios-do-video");
        th.setDaemon(true);
        th.start();
    }

    /** Separar os áudios destes vídeos? Pergunta uma vez por importação, ou usa a resposta lembrada. */
    private boolean askSplit(java.util.Map<Path, com.emgn.newzeditor.io.MediaInfo> many) {
        Path video = many.keySet().iterator().next();
        int count = many.get(video).audioStreams();
        boolean split;
        String saved = PREFS.get("separarAudios", "");
        if (AutoTest.running) split = testSplitAnswer != null && testSplitAnswer;
        else if (!saved.isEmpty()) split = saved.equals("sim");
        else {
            Alert a = new Alert(Alert.AlertType.CONFIRMATION);
            a.setTitle(t("Vídeo com vários áudios"));
            a.setHeaderText(many.size() > 1 ? t("{0} vídeos têm mais de uma faixa de áudio", many.size()) : t("{0} tem {1} faixas de áudio", video.getFileName(), count));
            Label why = new Label(t("Separar transforma cada áudio num arquivo .m4a em midia/, que entra na timeline junto com o vídeo, embaixo dele, para ajustar o volume, deixar mudo ou cortar cada um. O 1º áudio continua no vídeo. O vídeo original não muda.") + "\n\n"
                    + t("Sem separar, só o 1º áudio toca."));
            why.setWrapText(true);
            javafx.scene.control.CheckBox remember = new javafx.scene.control.CheckBox(t("Lembrar minha resposta (dá para mudar em Configurações)"));
            VBox box = new VBox(12, why, remember);
            box.setPrefWidth(460);
            a.getDialogPane().setContent(box);
            ButtonType yes = new ButtonType(t("Separar em faixas"), ButtonBar.ButtonData.OK_DONE);
            ButtonType no = new ButtonType(t("Não separar"), ButtonBar.ButtonData.CANCEL_CLOSE);
            a.getButtonTypes().setAll(yes, no);
            styleDialog(a);
            split = a.showAndWait().orElse(no) == yes;
            if (remember.isSelected()) PREFS.put("separarAudios", split ? "sim" : "nao");
        }
        if (!split) setStatus(t("{0} tem {1} áudios; só o 1º toca (não separado)", video.getFileName(), count));
        return split;
    }

    private void splitAudio(Path video, com.emgn.newzeditor.io.MediaInfo info) {
        Project.Media vm = mediaAt(video);
        if (vm == null || !splitting.add(video)) return;
        Path dir = file.getParent(), projectAtStart = file, work = com.emgn.newzeditor.io.WorkFolder.of(dir);
        String path = vm.path, base = Project.fileName(path).replaceFirst("\\.[^.]+$", "");
        boolean shared = project.media.stream().anyMatch(m -> m != vm && isVideo(m.path) && Project.fileName(m.path).replaceFirst("\\.[^.]+$", "").equals(base));
        int round = splitRound;
        com.emgn.newzeditor.io.AudioSplitter.pending(work, path, true); // se o projeto fechar no meio, continua quando abrir
        setStatus(t("Separando {0} áudio(s) de {1}…", info.audioStreams() - 1, video.getFileName()));
        fillMediaList();
        SPLITTER.execute(() -> {
            if (round != splitRound) return;
            try {
                List<Path> files = com.emgn.newzeditor.io.AudioSplitter.extract(video, dir.resolve(ProjectStore.MEDIA_DIR), info, probe.durationMs(video).orElse(0), shared);
                List<Long> durs = new ArrayList<>();
                for (Path f : files) durs.add(probe.durationMs(f).orElse(-1));
                javafx.application.Platform.runLater(() -> {
                    if (!projectAtStart.equals(file) || project == null || round != splitRound) return;
                    splitting.remove(video);
                    com.emgn.newzeditor.io.AudioSplitter.pending(work, path, false);
                    addSplitAudio(video, files, durs);
                });
            } catch (IOException e) {
                javafx.application.Platform.runLater(() -> {
                    if (!projectAtStart.equals(file) || round != splitRound) return; // fechou o projeto no meio: continua quando abrir
                    splitting.remove(video);
                    fillMediaList();
                    if (e instanceof com.emgn.newzeditor.io.DiskSpace.FullException full) {
                        room.failed(full, t("separar os áudios de {0}", video.getFileName()), () -> { if (projectAtStart.equals(file)) splitAudio(video, info); });
                        return;
                    }
                    com.emgn.newzeditor.io.AudioSplitter.pending(work, path, false);
                    alert(Alert.AlertType.ERROR, t("Não consegui separar os áudios"), video.getFileName() + ": " + e.getMessage());
                });
            }
        });
    }

    /** Os áudios separados ficam guardados logo depois do vídeo e entram embaixo dos trechos dele que já estão na timeline. */
    private void addSplitAudio(Path video, List<Path> files, List<Long> durs) {
        Project.Media vm = mediaAt(video);
        if (vm == null) return; // tirou o vídeo enquanto separava
        int[] placed = {0};
        edit(t("separou {0} áudio(s) de {1}", files.size(), video.getFileName()), () -> {
            int at = project.media.indexOf(vm) + 1;
            for (int i = 0; i < files.size(); i++) {
                com.emgn.newzeditor.io.FileExists.forget(files.get(i));
                if (durs.get(i) <= 0 || mediaAt(files.get(i)) != null) continue;
                Project.Media m = new Project.Media();
                m.id = nextId("m", project.media.stream().map(x -> x.id).toList());
                m.path = ProjectStore.MEDIA_DIR + "/" + files.get(i).getFileName();
                m.durationMs = durs.get(i);
                try { m.sizeBytes = Files.size(files.get(i)); } catch (IOException ignored) { /* sem tamanho */ }
                project.media.add(at++, m);
            }
            for (String id : clipsWithoutSplit(List.of(vm.id))) placed[0] += ClipEdit.placeSplits(project, project.clip(id)).size();
        });
        fillMediaList();
        if (placed[0] > 0) setStatus(t("{0} áudio(s) separado(s) na timeline, junto com o vídeo", placed[0]) + undoHint());
        else setStatus(t("Áudio de {0} separado: entra na timeline junto com o vídeo", video.getFileName()) + undoHint());
    }

    /** Os trechos destes vídeos que estão sem o áudio separado: os da principal ou, se não há nenhum lá, os de cima que não estão mudos. */
    private List<String> clipsWithoutSplit(java.util.Collection<String> mediaIds) {
        List<Project.Clip> all = new ArrayList<>();
        for (String mid : mediaIds) {
            List<Project.Clip> uses = project.clips.stream().filter(c -> mid.equals(c.mediaId)).toList();
            if (uses.isEmpty()) uses = project.allClips().stream().filter(c -> mid.equals(c.mediaId) && (c.volume == null || c.volume > 0)).toList();
            all.addAll(uses);
        }
        return com.emgn.newzeditor.model.LinkedAudio.lacking(project, all);
    }

    /** O áudio separado que foi apagado da timeline volta para baixo do vídeo dele, alinhado. */
    void restoreSplitAudio(List<String> clipIds) {
        if (project == null || clipIds.isEmpty()) return;
        List<String> made = new ArrayList<>();
        edit(t("pôs de volta o áudio separado"), () -> { for (String id : clipIds) made.addAll(ClipEdit.placeSplits(project, project.clip(id))); });
        if (!made.isEmpty()) timelineView.reveal(made.get(0));
        setStatus(t("{0} áudio(s) separado(s) na timeline, junto com o vídeo", made.size()) + undoHint());
    }

    // ---------------------------------------------------------------- salvar

    boolean save() {
        if (project == null) return false;
        flushLiveText();
        if (jsonTouched && !ask(t("Há mudanças no JSON não aplicadas"), t("Salvar sem elas?"))) return false;
        String prevAuthor = project.createdBy;
        project.createdBy = "editor";
        try {
            List<Problem> result = saveFirst();
            boolean blocked = result.stream().anyMatch(Problem::blocksSave);
            if (blocked) {
                project.createdBy = prevAuthor;
                problems = result;
                problemList.setItems(FXCollections.observableArrayList(result));
                updateProblemSummary();
                Problem first = result.stream().filter(Problem::isError).findFirst().orElseThrow();
                problemList.getSelectionModel().select(first);
                alert(Alert.AlertType.WARNING, t("Não salvei: há intervalos com problema"),
                        String.join("\n", result.stream().filter(Problem::isError).map(Problem::toString).toList()));
                return false;
            }
            diskText = readText(file);
            dirty = false;
            com.emgn.newzeditor.io.Recovery.clear(file);
            log(t("Salvo"), List.of());
            refreshAll(List.of());
            setStatus(t("Salvo às {0}", LocalTime.now().format(HOUR)));
            return true;
        } catch (IOException e) {
            project.createdBy = prevAuthor;
            if (e instanceof com.emgn.newzeditor.io.DiskSpace.FullException full) {
                Path f = file;
                room.failed(full, t("salvar o projeto"), () -> { if (f.equals(file)) save(); });
            } else alert(Alert.AlertType.ERROR, t("Erro ao salvar"), why(e, file));
            return false;
        }
    }

    /** Salvar vem antes dos arquivos de trabalho: com o disco cheio, eles saem (os dos outros projetos primeiro) até o projeto caber. */
    private List<Problem> saveFirst() throws IOException {
        try {
            return ProjectFile.save(project, file, probe);
        } catch (com.emgn.newzeditor.io.DiskSpace.FullException e) {
            if (!com.emgn.newzeditor.io.WorkFiles.makeRoom(projectDirs(), file, 100L << 20)) throw e;
            log(t("O disco estava cheio: apaguei arquivos de trabalho para o projeto salvar"), List.of());
            return ProjectFile.save(project, file, probe);
        }
    }

    // ---------------------------------------------------------------- integração com IA

    private void copyAiPrompt() {
        if (project == null) { setStatus(t("Abra um projeto primeiro")); return; }
        StringBuilder sb = new StringBuilder(AiPrompt.rules());
        sb.append("\nMINHAS MÍDIAS (caminho e duração)\n");
        for (Project.Media m : project.media) {
            Path f = MediaPaths.resolve(file.getParent(), m.path);
            OptionalLong d = Files.isRegularFile(f) ? probe.durationMs(f) : OptionalLong.empty();
            long ms = d.isPresent() ? d.getAsLong() : (m.durationMs == null ? -1 : m.durationMs);
            sb.append("- ").append(m.path).append(" (id ").append(m.id).append(") — ")
              .append(ms < 0 ? "duração desconhecida" : ms + " ms").append('\n');
        }
        if (!folders.linked.folders().isEmpty()) {
            sb.append("\nMINHAS PASTAS VINCULADAS (valem para todos os projetos; use o caminho completo, com /, e nunca altere os arquivos)\n");
            sb.append(folders.linked.catalog(300));
        }
        List<com.emgn.newzeditor.io.Models.Model> models = modelBrowser.models.list();
        if (!models.isEmpty()) {
            sb.append("\nMEUS MODELOS (blocos prontos; para usar, copie os itens das faixas extras com timelineStartMs somado ao instante escolhido, IDs novos e um bloco em groups)\n");
            for (com.emgn.newzeditor.io.Models.Model m : models)
                sb.append("- ").append(m.name()).append(" — ").append(m.items()).append(" itens, ").append(m.durationMs())
                  .append(" ms — ").append(m.file().toString().replace('\\', '/')).append('\n');
        }
        sb.append("\nMEU PEDIDO\n(escreva aqui o que você quer mudar)\n\nPROJETO ATUAL\n").append(ProjectFile.toJson(project));
        ClipboardContent cc = new ClipboardContent();
        cc.putString(sb.toString());
        Clipboard.getSystemClipboard().setContent(cc);
        setStatus(t("Pedido copiado: cole no chat da IA e troque \"MEU PEDIDO\""));
    }

    // ---------------------------------------------------------------- utilidades

    private void shortcuts(KeyEvent e) {
        if (fullScreen != null && fullScreen.handleKey(e)) return; // em tela cheia, Espaço, setas e Esc são dela
        if (keys.capturing()) { keys.handle(e, null); return; }
        if (helpOverlay != null && (e.getCode() == KeyCode.ESCAPE)) { toggleHelp(); e.consume(); return; }
        if (e.getCode() == KeyCode.ESCAPE && inEditor() && timelineView.selectMode()) { selectMode(false); e.consume(); return; }
        if (e.getCode() == KeyCode.ESCAPE && inEditor() && !timelineView.selection().isEmpty()
                && !(stage.getScene().getFocusOwner() instanceof javafx.scene.control.TextInputControl)) {
            timelineView.select(List.of());
            setStatus(t("Nada escolhido"));
            e.consume();
            return;
        }
        keys.handle(e, stage.getScene().getFocusOwner());
    }

    private boolean inEditor() { return project != null && shell.getChildren().contains(editorRoot); }

    /** Todas as teclas. A mesma lista aparece nos menus e na tela de atalhos (F1). */
    private void registerShortcuts() {
        java.util.function.BooleanSupplier always = () -> true, ed = this::inEditor;
        String play = k("Tocar e navegar"), edit = k("Editar"), tl = k("Timeline"), proj = k("Projeto"), win = k("Janela");
        keys.add(play, k("Tocar / pausar"), false, ed, () -> { if (!MediaPreview.toggleOpen()) player.togglePlay(); }, "Space");
        keys.add(play, k("Tocar"), false, ed, () -> { if (!player.isPlaying()) player.togglePlay(); }, "L");
        keys.add(play, k("Pausar"), false, ed, () -> player.pause(), "K");
        keys.add(play, k("Voltar 1 segundo"), false, ed, () -> seekTo(player.positionMs() - 1000), "J", "Shift+Left");
        keys.add(play, k("Avançar 1 segundo"), false, ed, () -> seekTo(player.positionMs() + 1000), "Shift+Right");
        keys.add(play, k("Voltar 5 segundos"), false, ed, () -> seekTo(player.positionMs() - 5000), "Shortcut+Left");
        keys.add(play, k("Avançar 5 segundos"), false, ed, () -> seekTo(player.positionMs() + 5000), "Shortcut+Right");
        keys.add(play, k("1 quadro para trás"), false, ed, () -> stepFrame(-1), "Left");
        keys.add(play, k("1 quadro para frente"), false, ed, () -> stepFrame(1), "Right");
        keys.add(play, k("Corte anterior"), false, ed, () -> jumpCut(-1), "Up");
        keys.add(play, k("Próximo corte"), false, ed, () -> jumpCut(1), "Down");
        keys.add(play, k("Início"), false, ed, () -> seekTo(0), "Home");
        keys.add(play, k("Fim"), false, ed, () -> seekTo(new Timeline(project).mainTotalMs()), "End");

        keys.add(edit, k("Dividir no cursor"), false, ed, this::splitAtCursor, "S");
        keys.add(edit, k("Dividir só o trecho escolhido"), false, ed, this::splitSelectedAtCursor, "Alt+S");
        keys.add(edit, k("Entrada do trecho = cursor"), false, ed, () -> clipFromCursor(true), "I");
        keys.add(edit, k("Saída do trecho = cursor"), false, ed, () -> clipFromCursor(false), "O");
        keys.add(edit, k("Nova legenda no cursor"), false, ed, this::addCaptionAtCursor, "T");
        keys.add(edit, k("Novo texto no cursor"), false, ed, this::addTextAtCursor, "Shift+T");
        keys.add(edit, k("Novo marcador no cursor"), false, ed, this::addMarkerAtCursor, "B");
        keys.add(edit, k("Apagar o selecionado"), false, ed, this::deleteSelected, "Delete", "Backspace");
        keys.add(edit, k("Apagar tudo neste pedaço"), false, ed, this::deleteRangeSelected, "Shift+Delete");
        keys.add(edit, k("Copiar"), false, ed, this::copySelected, "Shortcut+C");
        keys.add(edit, k("Colar no cursor"), false, ed, this::pasteAtCursor, "Shortcut+V");
        keys.add(edit, k("Copiar a cor"), false, ed, this::copyColorSelected, "Shift+C");
        keys.add(edit, k("Colar a cor"), false, ed, this::pasteColorSelected, "Shift+V");
        keys.add(edit, k("Duplicar"), false, ed, this::duplicateSelected, "Shortcut+D");
        keys.add(edit, k("Pôr zoom na agulha"), false, ed, this::zoomAtCursor, "Z");
        keys.add(edit, k("Desvincular / vincular áudio e vídeo"), false, ed, this::toggleLinkSelected, "Shortcut+L");
        keys.add(edit, k("Agrupar em bloco"), true, ed, this::groupSelected, "Shortcut+G");
        keys.add(edit, k("Desfazer o bloco"), true, ed, this::ungroupSelected, "Shortcut+Shift+G");
        keys.add(edit, k("Salvar como modelo"), false, ed, this::saveAsModel);
        keys.add(edit, k("Áudio separado junto com o vídeo (liga / desliga)"), false, always, this::toggleAudioFollows);
        keys.add(edit, k("Mover trecho para antes"), false, ed, () -> moveClip(-1), "Alt+Up");
        keys.add(edit, k("Mover trecho para depois"), false, ed, () -> moveClip(1), "Alt+Down");
        keys.add(edit, k("Desfazer"), true, ed, this::undo, "Shortcut+Z");
        keys.add(edit, k("Refazer"), true, ed, this::redo, "Shortcut+Shift+Z", "Shortcut+Y");
        keys.add(edit, k("Importar mídia"), true, ed, this::addMedia, "Shortcut+I");

        keys.add(tl, k("Selecionar uma área"), false, ed, () -> selectMode(!timelineView.selectMode()), "A");
        keys.add(tl, k("Aproximar (zoom +)"), false, ed, () -> timelineView.zoom(1.5), "Equals", "Add");
        keys.add(tl, k("Afastar (zoom −)"), false, ed, () -> timelineView.zoom(1 / 1.5), "Minus", "Subtract");
        keys.add(tl, k("Ajustar à tela"), false, ed, () -> timelineView.fit(), "Shift+Z");
        keys.add(tl, k("Faixas mais altas"), false, ed, () -> timelineView.growRows(1.25), "Shift+Up");
        keys.add(tl, k("Faixas mais baixas"), false, ed, () -> timelineView.growRows(1 / 1.25), "Shift+Down");
        keys.add(tl, k("Mudo na faixa selecionada"), false, ed, () -> toggleTrack("mudo"), "M");
        keys.add(tl, k("Solo na faixa selecionada"), false, ed, () -> toggleTrack("solo"), "Shift+S");

        keys.add(proj, k("Novo projeto"), true, always, this::newProjectDialog, "Shortcut+N");
        keys.add(proj, k("Abrir projeto"), true, always, this::chooseAndOpen, "Shortcut+O");
        keys.add(proj, k("Salvar"), true, ed, this::save, "Shortcut+S");
        keys.add(proj, k("Exportar MP4"), true, ed, () -> ExportDialog.chooseAndExport(this), "Shortcut+E");
        keys.add(proj, k("Ver em tela cheia"), true, ed, () -> FullScreen.open(this), "Shortcut+P");
        keys.add(proj, k("Recarregar do disco"), true, ed, () -> { if (confirmDiscard(t("Recarregar do disco?"))) open(file); }, "F5");
        keys.add(proj, k("Fechar projeto (voltar ao início)"), true, ed, this::showHome, "Shortcut+W");

        keys.add(win, k("Atalhos do teclado"), true, always, this::toggleHelp, "F1");
        keys.add(win, k("Mostrar/esconder biblioteca"), true, ed, () -> togglePane("verBiblioteca"), "Shortcut+1");
        keys.add(win, k("Mostrar/esconder detalhes"), true, ed, () -> togglePane("verDetalhes"), "Shortcut+2");
        keys.add(win, k("Mostrar/esconder problemas"), true, ed, () -> setProblemsOpen(!problemsOpen), "Shortcut+3");
        keys.add(win, k("Tema escuro/claro"), true, always, () -> { theme.setDark(!theme.dark()); applyTheme(); }, "Shortcut+Shift+L");
        keys.setOnChanged(() -> setStatus(keys.lastMessage()));
    }
    void showLibrary() {
        if (!PREFS.getBoolean("verBiblioteca", true)) togglePane("verBiblioteca");
    }

    // ---------------------------------------------------------------- faixas

    /** Vídeos da biblioteca ainda sem miniatura: quando a de um deles fica pronta, a lista é refeita (uma vez). */
    private final Set<Path> libraryWaiting = new HashSet<>();

    /**
     * Uma miniatura ou forma de onda ficou pronta. A timeline desenha de novo no próximo quadro (várias juntas = um desenho);
     * a lista de mídia só é refeita se ganhou uma miniatura: refazer sempre a deixava piscando.
     */
    void redrawTimeline() {
        timelineView.redrawSoon();
        if (libraryWaiting.isEmpty() || project == null || file == null) return;
        Path cache = com.emgn.newzeditor.io.WorkFolder.of(file.getParent());
        boolean got = libraryWaiting.removeIf(f -> mediaCache.thumbs(cache, f, 0) != null);
        if (got) mediaList.refresh();
    }

    /** Volume de um trecho da faixa principal na prévia (mudo e solo zeram). */
    double mainVolume(Project.Clip c) {
        if (project == null) return 1;
        Project.Track t = project.main;
        if (t.muted || (!soloTracks.isEmpty() && !soloTracks.contains(t.id))) return 0;
        double v = (t.volume == null ? 1 : t.volume) * (c.volume == null ? 1 : c.volume);
        return Math.max(0, v);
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
                if (file != null) audio.setProject(project, file.getParent(), soloTracks);
                setStatus(soloTracks.isEmpty() ? t("Solo desligado: todas as faixas tocam")
                        : t("Solo: só toca {0} (o solo não vai para o arquivo)", String.join(", ", soloTracks.stream().map(s -> s.toUpperCase(java.util.Locale.ROOT)).sorted().toList())));
                timelineView.redraw();
                layers.update(player.positionMs(), player.isPlaying());
            }
            case "mudo" -> edit(t(t.muted ? "tirou o mudo da faixa {0}" : "deixou muda a faixa {0}", name), () -> t.muted = !t.muted);
            case "escondida" -> {
                edit(t(t.hidden ? "mostrou a faixa {0}" : "escondeu a faixa {0}", name), () -> t.hidden = !t.hidden);
            }
            case "travada" -> edit(t(t.locked ? "destravou a faixa {0}" : "travou a faixa {0}", name), () -> t.locked = !t.locked);
            default -> { }
        }
    }

    /** Botão direito (ou dois cliques) no cabeçalho da faixa: nome, nova faixa, apagar. */
    void trackMenu(String trackId, double sx, double sy) {
        Project.Track t = project == null ? null : project.track(trackId);
        if (t == null) return;
        javafx.scene.control.ContextMenu menu = new javafx.scene.control.ContextMenu();
        // o volume fica no painel Áudio de cada item; a faixa só tem o "voltar a 0 dB" se um projeto antigo usava
        if (t.volume != null && Math.abs(t.volume - 1) > 0.001) {
            menu.getItems().add(Shortcuts.menuItem(t("Volume 0 dB"), "", () -> setTrackVolume(t, 100)));
            menu.getItems().add(new javafx.scene.control.SeparatorMenuItem());
        }
        menu.getItems().add(Shortcuts.menuItem(t("Renomear faixa…"), "", () -> renameTrack(t)));
        menu.getItems().add(Shortcuts.menuItem(t("Nova faixa em cima"), "", () -> addTrack(Project.TrackKind.VIDEO)));
        menu.getItems().add(Shortcuts.menuItem(t("Nova faixa embaixo"), "", () -> addTrack(Project.TrackKind.AUDIO)));
        if (!t.main) menu.getItems().add(Shortcuts.menuItem(t("Apagar faixa"), "", () -> deleteTrack(t)));
        menu.setOnShown(e -> { if (menu.getScene() != null) theme.apply(menu.getScene().getRoot()); });
        menu.show(stage, sx, sy);
    }

    void setTrackVolume(Project.Track t, double pct) {
        if (t == liveTrack) { t.volume = liveTrackBefore; liveTrack = null; }
        Double v = Math.abs(pct - 100) < 0.5 ? null : Math.round(pct) / 100.0;
        if (Objects.equals(v, t.volume)) return;
        edit(t("volume da faixa {0} em {1}", t.id.toUpperCase(java.util.Locale.ROOT), com.emgn.newzeditor.model.Decibels.label(v)), () -> t.volume = v);
    }

    private void renameTrack(Project.Track t) {
        javafx.scene.control.TextInputDialog d = new javafx.scene.control.TextInputDialog(t.label == null ? "" : t.label);
        d.setTitle(t("Renomear faixa"));
        d.setHeaderText(t("Nome da faixa {0}", t.id.toUpperCase(java.util.Locale.ROOT)));
        d.setContentText(null);
        styleDialog(d);
        d.showAndWait().ifPresent(name -> {
            String v = name.isBlank() ? null : name.trim();
            if (!Objects.equals(v, t.label)) edit(t("renomeou a faixa {0}", t.id), () -> t.label = v);
        });
    }

    /** Nova faixa livre vazia (f1, f2…); devolve o ID. AUDIO = embaixo de todas; o resto = em cima de todas. */
    String addTrack(Project.TrackKind kind) {
        if (project == null) return null;
        String[] made = new String[1];
        int n = 1;
        while (project.track("f" + n) != null) n++;
        String fid = ("f" + n).toUpperCase(java.util.Locale.ROOT);
        edit(t("criou a faixa {0}", fid), () -> made[0] = ClipEdit.newTrack(project, kind, null).id);
        String id = made[0];
        timelineView.selectTrack(id);
        return id;
    }

    private void deleteTrack(Project.Track t) {
        if (t.main) return;
        long caps = project.captions.stream().filter(c -> t.clips.stream().anyMatch(x -> x.id.equals(c.clipId))).count();
        if (!t.clips.isEmpty() && !ask(t("Apagar a faixa {0}?", t.id.toUpperCase(java.util.Locale.ROOT)),
                (caps > 0 ? t("{0} trecho(s) e {1} legenda(s) saem junto.", t.clips.size(), caps) : t("{0} trecho(s) saem junto.", t.clips.size())) + " " + t("As mídias não são apagadas."))) return;
        edit(t("apagou a faixa {0}", t.id.toUpperCase(java.util.Locale.ROOT)), () -> {
            project.tracks.remove(t);
            project.captions.removeIf(c -> t.clips.stream().anyMatch(x -> x.id.equals(c.clipId)));
        });
    }

    /**
     * Põe a mídia inteira numa faixa extra, começando no cursor: numa faixa desse lado da principal que esteja livre
     * nesse tempo, ou numa faixa nova. Devolve o ID do trecho.
     */
    String placeOnTrack(Project.Media m, Project.TrackKind kind) {
        List<String> made = placeAll(List.of(m), dropAtCursor(), kind);
        return made.isEmpty() ? null : made.get(0);
    }

    private Project.Media selectedMedia() {
        String id = mediaList.getSelectionModel().getSelectedItem();
        return project == null || id == null ? null : project.media(id);
    }

    static boolean isAudioOnly(String path) {
        String n = path.toLowerCase(java.util.Locale.ROOT);
        return n.endsWith(".mp3") || n.endsWith(".wav") || n.endsWith(".m4a") || n.endsWith(".aac") || n.endsWith(".ogg") || n.endsWith(".flac");
    }

    void seekTo(long ms) {
        if (project == null) return;
        seeking = true;
        try { player.seek(Math.max(0, Math.min(ms, new Timeline(project).mainTotalMs()))); }
        finally { seeking = false; }
    }

    /** Você mandou a agulha para outro lugar (tecla, marcador, item novo): a timeline mostra onde ela parou. */
    private boolean seeking;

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

    /** Ctrl+G: junta os itens escolhidos das faixas extras num bloco (andam juntos). */
    void groupSelected() {
        if (project == null) return;
        List<String> ids = timelineView.selection().stream()
                .filter(id -> project.clip(id) != null && !project.trackOf(project.clip(id)).main).toList();
        if (ids.size() < 2) {
            setStatus(t("Escolha 2 ou mais itens das faixas de cima (Ctrl+clique ou Shift+arrastar no vazio). A faixa principal não entra em bloco."));
            return;
        }
        String[] gid = new String[1];
        edit(t("juntou {0} itens num bloco", ids.size()), () -> gid[0] = ClipEdit.group(project, ids));
        if (gid[0] == null) return;
        timelineView.select(project.groupClips(gid[0]).stream().map(c -> c.id).toList());
        setStatus(t("Bloco {0}: os {1} itens andam juntos. Clique duplo entra no bloco; {2} desfaz o bloco.",
                gid[0].toUpperCase(java.util.Locale.ROOT), ids.size(), keys.find("Desfazer o bloco").keys()) + undoHint());
    }

    /** Ctrl+Shift+G: desfaz os blocos dos itens escolhidos (eles ficam onde estão). */
    void ungroupSelected() {
        if (project == null) return;
        java.util.Set<String> groups = new java.util.LinkedHashSet<>();
        for (String id : timelineView.selection()) {
            Project.Clip c = project.clip(id);
            if (c != null && c.groupId != null) groups.add(c.groupId);
        }
        if (timelineView.insideGroup() != null) groups.add(timelineView.insideGroup());
        Project.Clip sc = selectedClip();
        if (groups.isEmpty() && sc != null && sc.groupId != null) groups.add(sc.groupId);
        if (groups.isEmpty()) { setStatus(t("Nenhum bloco escolhido")); return; }
        edit(t("desfez o bloco {0}", String.join(", ", groups).toUpperCase(java.util.Locale.ROOT)), () -> {
            for (String g : groups) ClipEdit.ungroup(project, g);
        });
        timelineView.leaveGroup();
        setStatus(t("Bloco desfeito: cada item anda sozinho") + undoHint());
    }

    // ---------------------------------------------------------------- áudio separado junto com o vídeo

    /** Preferência: os áudios separados de um vídeo seguem o trecho dele na faixa principal (padrão: sim). */
    static final String PREF_AUDIO_FOLLOWS = "audioJunto";

    static boolean audioFollows() {
        if (AutoTest.running && autoTestAudioFollows != null) return autoTestAudioFollows;
        return PREFS.getBoolean(PREF_AUDIO_FOLLOWS, true);
    }

    /** Liga ou desliga (botão na tela F1, em Configurações e no menu Editar). */
    void setAudioFollows(boolean on) {
        if (!AutoTest.running) PREFS.putBoolean(PREF_AUDIO_FOLLOWS, on);
        else autoTestAudioFollows = on;
        audioFollowsChanged.forEach(r -> r.accept(on));
        setStatus(on ? t("Áudio separado junto com o vídeo: ligado. Ao mover, cortar, dividir ou apagar o vídeo da faixa principal, o áudio dele vai junto.")
                : t("Áudio separado junto com o vídeo: desligado. Cada um anda sozinho."));
    }

    void toggleAudioFollows() { setAudioFollows(!audioFollows()); }

    /** Autoteste: só estas partes, separadas por vírgula ({@link AutoTest#PARTS}). */
    public static void autoTestParts(String list) {
        AutoTest.only = java.util.Arrays.stream(list.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }
    /** No autoteste a escolha não vai para as suas preferências. */
    static Boolean autoTestAudioFollows;
    /** Caixas que mostram a escolha (F1 e Configurações) ficam iguais. */
    // static: o painel Configurações é criado junto com os campos da janela, antes desta linha
    static final List<java.util.function.Consumer<Boolean>> audioFollowsChanged = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Caixa de marcar "áudio separado junto com o vídeo" (a mesma escolha em todo lugar). */
    javafx.scene.control.CheckBox audioFollowsBox() {
        javafx.scene.control.CheckBox cb = new javafx.scene.control.CheckBox(t("Áudio separado anda junto com o vídeo da faixa principal"));
        cb.setSelected(audioFollows());
        cb.setWrapText(true);
        cb.setFocusTraversable(false);
        cb.setTooltip(new Tooltip(t("Ligado: ao mover, cortar, dividir ou apagar um trecho de vídeo, os áudios separados dele vão junto. Se você mexer só no áudio, ele passa a andar sozinho.")));
        java.util.function.Consumer<Boolean> sync = on -> { if (cb.isSelected() != on) cb.setSelected(on); };
        audioFollowsChanged.add(sync);
        cb.selectedProperty().addListener((o, a, b) -> { if (b != audioFollows()) setAudioFollows(b); });
        cb.sceneProperty().addListener((o, a, b) -> { if (a != null && b == null) audioFollowsChanged.remove(sync); });
        return cb;
    }

    // ---------------------------------------------------------------- modelos (M5)

    /** Onde o cursor (agulha) está. */
    long cursorMs() { return Math.max(0, player.positionMs()); }

    /** Itens que entram no modelo: os escolhidos; sem escolha, o item selecionado (com o bloco dele). Só faixas extras. */
    List<String> modelCandidates() {
        if (project == null) return List.of();
        java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>(timelineView.selection());
        Project.Clip sc = selectedClip();
        if (ids.isEmpty() && sc != null) {
            ids.add(sc.id);
            if (sc.groupId != null) project.groupClips(sc.groupId).forEach(c -> ids.add(c.id));
        }
        return com.emgn.newzeditor.io.Models.usable(project, ids).stream().map(c -> c.id).toList();
    }

    /** Editar > Salvar como modelo: pede o nome e guarda os itens escolhidos em modelos/ (vale para todos os projetos). */
    void saveAsModel() {
        if (project == null) return;
        List<String> ids = modelCandidates();
        if (ids.isEmpty()) {
            setStatus(t("Escolha itens das faixas de cima para salvar como modelo (a faixa principal não entra)"));
            return;
        }
        java.util.Set<String> gs = new java.util.HashSet<>();
        for (String id : ids) gs.add(String.valueOf(project.clip(id).groupId));
        Project.Group g = gs.size() == 1 ? project.group(gs.iterator().next()) : null;
        javafx.scene.control.TextInputDialog d = new javafx.scene.control.TextInputDialog(g != null && g.label != null ? g.label : t("Meu modelo"));
        d.setTitle(t("Salvar como modelo"));
        d.setHeaderText(n(ids.size(), "Nome do modelo (1 item)", "Nome do modelo ({0} itens)"));
        d.setContentText(null);
        styleDialog(d);
        String name = d.showAndWait().map(String::trim).orElse("");
        if (name.isEmpty()) return;
        if (modelBrowser.models.exists(name)
                && !ask(t("Já existe o modelo {0}", name), t("Trocar pelo que está escolhido agora?"))) return;
        saveModel(name, ids, null);
    }

    /** Grava o modelo em segundo plano (as mídias são copiadas). done recebe o modelo, ou null se deu errado. */
    void saveModel(String name, List<String> ids, java.util.function.Consumer<com.emgn.newzeditor.io.Models.Model> done) {
        Project snap = ProjectFile.copy(project);
        Path dir = file.getParent();
        setStatus(t("Salvando o modelo {0}…", name));
        Thread th = new Thread(() -> {
            com.emgn.newzeditor.io.Models.Model m = null;
            String err = null;
            try { m = modelBrowser.models.save(name, snap, dir, ids); }
            catch (IOException | RuntimeException ex) { err = ex.getMessage(); }
            com.emgn.newzeditor.io.Models.Model r = m;
            String e = err;
            javafx.application.Platform.runLater(() -> {
                modelBrowser.refresh();
                if (r != null) showLibraryTab(LIB_MODELS); // mostra onde ele ficou
                if (r != null) {
                    for (com.emgn.newzeditor.io.Models.Model x : modelBrowser.list.getItems())
                        if (x.file().equals(r.file())) modelBrowser.list.getSelectionModel().select(x);
                    setStatus(t("Modelo {0} salvo ({1}). Está na aba Modelos da biblioteca, para qualquer projeto.", r.name(),
                            n(r.items(), "1 item", "{0} itens")));
                } else setStatus(t("Não consegui salvar o modelo: {0}", e));
                if (done != null) done.accept(r);
            });
        }, "salvar-modelo");
        th.setDaemon(true);
        th.start();
    }

    /** Põe o modelo a partir de atMs: copia as mídias dele para midia/ (em segundo plano) e entra como um bloco. */
    void insertModel(com.emgn.newzeditor.io.Models.Model m, long atMs) {
        insertModel(m, atMs, null);
    }

    void insertModel(com.emgn.newzeditor.io.Models.Model m, long atMs, java.util.function.Consumer<List<String>> done) {
        if (project == null || m == null) return;
        Path dir = file.getParent();
        setStatus(t("Pondo o modelo {0}…", m.name()));
        Thread th = new Thread(() -> {
            java.util.Map<String, String> paths = null;
            String err = null;
            try { paths = com.emgn.newzeditor.io.Models.copyMedia(m, dir); }
            catch (IOException | RuntimeException ex) { err = ex.getMessage(); }
            java.util.Map<String, String> ps = paths;
            String e = err;
            javafx.application.Platform.runLater(() -> {
                if (ps == null || project == null || !dir.equals(file.getParent())) {
                    setStatus(t("Não consegui pôr o modelo: {0}", e));
                    if (done != null) done.accept(List.of());
                    return;
                }
                List<String> made = new ArrayList<>();
                edit(t("pôs o modelo {0} em {1}", m.name(), Main.fmt(atMs)),
                        () -> made.addAll(com.emgn.newzeditor.io.Models.insert(project, m, ps, atMs)));
                if (!made.isEmpty()) {
                    timelineView.select(made);
                    selectClip(made.get(0));
                    timelineView.reveal(made.get(0));
                    Project.Clip c = project.clip(made.get(0));
                    setStatus(t("Modelo {0} entrou em {1}", m.name(), Main.fmt(atMs))
                            + (c != null && c.groupId != null ? " · " + t("bloco {0}", c.groupId.toUpperCase(java.util.Locale.ROOT)) : "")
                            + undoHint());
                }
                if (done != null) done.accept(made);
            });
        }, "por-modelo");
        th.setDaemon(true);
        th.start();
    }

    /** Apaga vários trechos de uma vez (a faixa principal fica com pelo menos um). */
    private void deleteMany(java.util.Set<String> ids) {
        List<Project.Clip> cs = new ArrayList<>();
        for (String id : ids) { Project.Clip c = project.clip(id); if (c != null && !locked(c)) cs.add(c); }
        if (cs.isEmpty()) return;
        long mains = cs.stream().filter(c -> project.trackOf(c).main).count();
        if (mains >= project.clips.size()) { setStatus(t("A faixa principal precisa de pelo menos um trecho")); return; }
        java.util.Set<String> gone = new java.util.HashSet<>();
        for (Project.Clip c : cs) gone.add(c.id);
        long caps = project.captions.stream().filter(x -> gone.contains(x.clipId)).count();
        if (caps > 0 && !ask(t("Excluir {0} itens?", cs.size()), t("As {0} legenda(s) desses trechos também serão removidas.", caps))) return;
        edit(t("excluiu {0} itens", cs.size()), () -> rippled = ClipEdit.delete(project, gone, audioFollows()));
        setStatus(t("{0} itens apagados", cs.size()) + rippleNote() + undoHint());
    }

    /** Delete: apaga o trecho ou a legenda que você escolheu por último. */
    void deleteSelected() {
        // o último clique foi numa mídia da biblioteca: Delete tira ela da lista
        if ("media".equals(lastSelection) && mediaList.isFocused() && selectedMedia() != null) { removeMedia(chosenMedia(), false); return; }
        if (!"caption".equals(lastSelection) && timelineView.selection().size() > 1) { deleteMany(timelineView.selection()); return; }
        if ("caption".equals(lastSelection) && selectedCaption() != null) {
            String id = selectedCaption().id;
            deleteCaption();
            setStatus(t("Legenda {0} apagada", id) + undoHint());
        } else if (selectedClip() != null) {
            String id = selectedClip().id;
            int before = project.clips.size();
            deleteClip();
            if (project.clips.size() < before) setStatus(t("Trecho {0} apagado", id) + rippleNote() + undoHint());
        }
    }

    void log(String title, List<String> details) {
        String h = LocalTime.now().format(HOUR) + "  " + title;
        changeLog.getItems().add(0, h);
        for (int i = 0; i < details.size(); i++) changeLog.getItems().add(1 + i, "      • " + details.get(i));
    }

    void setStatus(String s) { statusLabel.setText(s); }

    /** Aviso do que o editor mudou sozinho: os recados de fundo ("pronto na prévia") não cobrem ele logo em seguida. */
    private void notice(String s) { setStatus(s); noticeUntil = System.nanoTime() + 15_000_000_000L; }
    private void backgroundStatus(String s) { if (System.nanoTime() - noticeUntil > 0) setStatus(s); }
    private long noticeUntil = System.nanoTime();

    boolean confirmDiscard(String header) {
        if (!dirty) return true;
        Alert a = new Alert(Alert.AlertType.CONFIRMATION);
        a.setTitle(t("Mudanças não salvas"));
        a.setHeaderText(header);
        a.setContentText(t("Há mudanças não salvas neste projeto."));
        ButtonType saveB = new ButtonType(t("Salvar"), ButtonBar.ButtonData.YES);
        ButtonType discard = new ButtonType(t("Descartar"), ButtonBar.ButtonData.NO);
        ButtonType cancel = new ButtonType(t("Cancelar"), ButtonBar.ButtonData.CANCEL_CLOSE);
        a.getButtonTypes().setAll(saveB, discard, cancel);
        styleDialog(a);
        ButtonType r = a.showAndWait().orElse(cancel);
        if (r == saveB) return save();
        if (r == discard && file != null) com.emgn.newzeditor.io.Recovery.clear(file);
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

    void styleDialog(Dialog<?> a) {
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
            setStatus(t("{0}: use milissegundos inteiros (ex.: 4000)", name));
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

    static Button iconButton(String icon, String tip, Runnable r) {
        Button b = new Button(null, Icons.icon(icon));
        b.setTooltip(new Tooltip(tip));
        b.setOnAction(e -> r.run());
        b.setFocusTraversable(false);
        return b;
    }

    static String shorten(String s, int max) { return s.length() <= max ? s : s.substring(0, max - 1) + "…"; }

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

    private static ScrollPane scroll(Node n) { return Fit.scroll(n); }

    // ---------------------------------------------------------------- zoom da timeline por projeto

    private static String zoomKey(Path f) {
        return Integer.toHexString(f.toAbsolutePath().normalize().toString().toLowerCase(java.util.Locale.ROOT).hashCode());
    }

    /** Guarda o zoom da timeline e onde a agulha está no projeto aberto (voltam iguais na próxima vez que ele abrir). */
    void rememberZoom() {
        if (file == null || project == null) return;
        positions().putLong(zoomKey(file), player.positionMs());
        if (AutoTest.running) return;
        PREFS.node("zoom").put(zoomKey(file), timelineView.zoomState());
    }

    private final java.util.prefs.Preferences testPositions = new AutoTest.MemoryPrefs();
    private java.util.prefs.Preferences positions() { return AutoTest.running ? testPositions : PREFS.node("posicao"); }

    /** Depois de abrir: põe o zoom que o projeto tinha (espera a timeline ter largura). */
    private void restoreZoomSoon() {
        if (AutoTest.running || file == null) return;
        String z = PREFS.node("zoom").get(zoomKey(file), null);
        if (z == null) { timelineView.fit(); return; } // projeto novo: mostra tudo, e não o zoom do projeto anterior
        Path f = file;
        javafx.animation.PauseTransition p = new javafx.animation.PauseTransition(javafx.util.Duration.millis(layoutReady ? 50 : 1400));
        p.setOnFinished(e -> { if (f.equals(file)) timelineView.restoreZoom(z); });
        p.play();
    }

    private void rememberWindow() {
        rememberZoom();
        PREFS.putBoolean("janelaMax", chrome.isMaximized());
        // sem a moldura do Windows, a janela e a cena têm o mesmo tamanho
        javafx.geometry.Rectangle2D b = chrome.normalBounds();
        PREFS.putDouble("janelaX", b.getMinX());
        PREFS.putDouble("janelaY", b.getMinY());
        PREFS.putDouble("janelaL", b.getWidth());
        PREFS.putDouble("janelaA", b.getHeight());
    }

    private boolean shut;

    /**
     * Desliga tudo ao fechar. É chamado duas vezes (no X da janela e no {@link #stop()} do JavaFX): só a primeira vale. Uma
     * parte que falhe não impede as outras; um erro solto aqui faria o Windows mostrar "Failed to launch JVM" ao fechar.
     */
    void shutdown() {
        if (shut) return;
        shut = true;
        List<Runnable> steps = List.of(
                () -> { if (pcVolume != null) pcVolume.close(); }, // primeiro: a música do PC volta de qualquer jeito
                () -> { if (watcher != null) watcher.close(); },
                () -> player.dispose(),
                () -> audio.close(),
                () -> { if (layers != null) layers.dispose(); },
                () -> mediaCache.close(),
                () -> copies.close());
        for (Runnable r : steps) {
            try { r.run(); } catch (RuntimeException e) { e.printStackTrace(); }
        }
    }

    /** Uma cópia da prévia ficou pronta: os players reabrem com ela, no mesmo ponto. */
    private void reloadPlayers() {
        if (project == null || file == null) return;
        layers.setProject(project, file.getParent(), soloTracks);
        audio.setProject(project, file.getParent(), soloTracks);
        player.setProject(project, file.getParent());
        layers.update(player.positionMs(), player.isPlaying());
    }

    @Override
    public void stop() {
        shutdown();
    }

    // ---------------------------------------------------------------- prévia das mídias na biblioteca

    private final java.util.Map<Path, javafx.scene.image.Image> mediaThumbs = new java.util.HashMap<>();

    /** Mídia na biblioteca: miniatura (com a duração por cima), nome e pasta. Áudio mostra uma nota musical. */
    private final class MediaCell extends ListCell<String> {
        { setPrefWidth(0); } // a linha tem a largura da lista: o nome quebra, em vez de aparecer uma barra de rolagem

        @Override protected void updateItem(String item, boolean empty) {
            super.updateItem(item, empty);
            setText(null);
            Project.Media m = empty || project == null || item == null ? null : project.media(item);
            pseudoClassStateChanged(USED, m != null && isUsed(item));
            if (m == null) { setGraphic(null); setTooltip(null); setOnDragDetected(null); return; }
            Path f = MediaPaths.portabilityIssue(m.path) == null ? MediaPaths.resolve(file.getParent(), m.path) : null;
            boolean ok = f != null && Files.isRegularFile(f);

            StackPane thumb = new StackPane();
            thumb.getStyleClass().add("miniatura-midia");
            // biblioteca estreita: miniatura menor, para sobrar lugar para o nome
            double tw = mediaList.getWidth() > 0 && mediaList.getWidth() < 250 ? 64 : 96, th = tw * 9 / 16;
            thumb.setMinSize(tw, th);
            thumb.setPrefSize(tw, th);
            thumb.setMaxSize(tw, th);
            javafx.scene.image.Image img = ok ? thumbFor(m, f) : null;
            if (img != null) {
                javafx.scene.image.ImageView iv = new javafx.scene.image.ImageView(img);
                iv.setPreserveRatio(true);
                iv.setFitWidth(tw);
                iv.setFitHeight(th);
                javafx.scene.shape.Rectangle clip = new javafx.scene.shape.Rectangle(tw, th);
                clip.setArcWidth(theme.film() ? 0 : 10);
                clip.setArcHeight(theme.film() ? 0 : 10);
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
            title.setWrapText(true); // nome comprido: até 2 linhas
            title.setMaxHeight(36);
            String folder = m.path.substring(0, Math.max(0, m.path.length() - name.length())), audios = audioNote(m);
            Label where = new Label(ok ? audios + (audios.isEmpty() || folder.isEmpty() ? "" : " · ") + folder : t("não encontrada") + " · " + m.path);
            where.getStyleClass().add(ok ? "dica" : "erro-midia");
            VBox text = new VBox(2, title, where);
            text.setAlignment(Pos.CENTER_LEFT);
            text.setMinWidth(0);
            HBox row = new HBox(tw < 96 ? 8 : 10, thumb, text);
            HBox.setHgrow(text, Priority.ALWAYS);
            if (ok) {
                // ver ou ouvir antes de pôr: o ▶ fica em cima da miniatura (sempre à vista no som; nos outros, com o mouse em cima)
                Button see = MediaPreview.button(EditorApp.this, f);
                see.getStyleClass().add("ver-midia");
                if (isAudioOnly(m.path)) thumb.getChildren().removeIf(n -> n.getStyleClass().contains("icone"));
                else see.visibleProperty().bind(hoverProperty().or(selectedProperty()));
                if (tw < 96) { StackPane.setAlignment(see, Pos.CENTER_LEFT); StackPane.setMargin(see, new Insets(0, 0, 0, 4)); } // sem tapar a duração
                thumb.getChildren().add(see);
                thumb.setCursor(javafx.scene.Cursor.HAND);
                thumb.setOnMouseClicked(e -> { if (e.isStillSincePress() && e.getButton() == javafx.scene.input.MouseButton.PRIMARY && e.getClickCount() == 1 && !e.isShortcutDown() && !e.isShiftDown()) MediaPreview.toggle(EditorApp.this, f, thumb); });
            }
            // lixeira: aparece com o mouse em cima (ou na mídia escolhida)
            Button remove = new Button(null, Icons.icon(Icons.DELETE));
            remove.getStyleClass().add("tirar-midia");
            remove.setMinWidth(Region.USE_PREF_SIZE);
            remove.setFocusTraversable(false);
            remove.setTooltip(new Tooltip(t("Tirar da biblioteca (o arquivo não é apagado)")));
            remove.visibleProperty().bind(hoverProperty().or(selectedProperty()));
            remove.setOnAction(e -> javafx.application.Platform.runLater(() -> removeMedia(item, false)));
            row.getChildren().add(remove);
            row.setAlignment(Pos.CENTER_LEFT);
            setGraphic(row);
            setTooltip(new Tooltip(m.path + (m.durationMs != null ? "\n" + Main.fmt(m.durationMs) : "") + "\n" + t("Clique na miniatura para ver ou ouvir antes de pôr") + "\n" + t("Arraste para a timeline (Ctrl ou Shift escolhe vários; Ctrl+A, todos)")));
            setOnDragDetected(e -> {
                if (getItem() == null) return;
                javafx.scene.input.Dragboard db = startDragAndDrop(javafx.scene.input.TransferMode.COPY);
                javafx.scene.input.ClipboardContent cc = new javafx.scene.input.ClipboardContent();
                List<String> chosen = chosenMedia();
                cc.putString(dragText(DRAG_MEDIA, chosen.contains(getItem()) ? chosen : List.of(getItem())));
                db.setContent(cc);
                javafx.scene.SnapshotParameters sp = new javafx.scene.SnapshotParameters();
                sp.setFill(javafx.scene.paint.Color.TRANSPARENT);
                db.setDragView(thumb.snapshot(sp, null));
                e.consume();
            });
        }
    }

    /** Imagem: o próprio arquivo. Vídeo: uma miniatura de perto do começo (do cache da timeline). Áudio: nada. */
    private javafx.scene.image.Image thumbFor(Project.Media m, Path f) {
        Path src;
        boolean own = MediaPaths.fxShows(f.toString());
        if (own) src = f;
        else if (isAudioOnly(m.path)) return null;
        else {
            long dur = m.durationMs != null ? m.durationMs : 0;
            com.emgn.newzeditor.io.MediaCache.Thumbs t = mediaCache.thumbs(com.emgn.newzeditor.io.WorkFolder.of(file.getParent()), f, dur);
            if (t == null || t.frames().isEmpty()) { if (t == null) libraryWaiting.add(f); return null; } // fica pronto daqui a pouco (a lista se atualiza)
            src = t.frames().get(Math.min(t.frames().size() - 1, t.frames().size() / 10));
        }
        return mediaThumbs.computeIfAbsent(src, p -> {
            javafx.scene.image.Image img = new javafx.scene.image.Image(p.toUri().toString(), 0, 108, true, true, true); // em segundo plano: uma foto grande travava a lista
            if (own) img.errorProperty().addListener((o, a, bad) -> { if (bad) { MediaPaths.fxFailed(p); mediaList.refresh(); } }); // WebP com nome de .png: usa a miniatura do ffmpeg
            return img;
        });
    }
}
