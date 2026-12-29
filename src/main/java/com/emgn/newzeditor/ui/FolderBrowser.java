package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.io.LinkedFolders;
import com.emgn.newzeditor.model.Project;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * Seção "PASTAS" da biblioteca: pastas vinculadas (ex.: Músicas), com as subpastas, iguais em todos os projetos.
 * Clique duplo num arquivo põe no projeto (música vai para uma faixa de áudio no cursor; vídeo, no corte mais perto do cursor).
 * O arquivo é usado de onde está (caminho completo), sem cópia.
 */
final class FolderBrowser {
    final LinkedFolders linked;
    final TreeView<Path> tree = new TreeView<>();
    private final TreeItem<Path> root = new TreeItem<>();
    private final VBox box;
    /** Pôr no projeto: arquivos (um depois do outro) e tipo de faixa (null = o padrão de cada arquivo). */
    private final BiConsumer<List<Path>, Project.TrackKind> use;
    private final java.util.function.Consumer<String> status;

    private final EditorApp app;

    FolderBrowser(EditorApp app, LinkedFolders linked, BiConsumer<List<Path>, Project.TrackKind> use, java.util.function.Consumer<String> status) {
        this.app = app;
        this.linked = linked;
        this.use = use;
        this.status = status;
        tree.setRoot(root);
        tree.setShowRoot(false);
        tree.setFocusTraversable(false);
        tree.setCellFactory(tv -> new Cell());
        // Ctrl, Shift e Ctrl+A escolhem vários arquivos, como na aba Mídias
        tree.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        found.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        for (Node list : List.of(tree, found)) {
            list.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_CLICKED, e -> app.sayChosen(chosen().size()));
            list.addEventHandler(javafx.scene.input.KeyEvent.KEY_RELEASED, e -> { if (e.isShiftDown() || e.getCode() == javafx.scene.input.KeyCode.A) app.sayChosen(chosen().size()); });
        }
        tree.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2) {
                Path p = selected();
                if (p != null && Files.isRegularFile(p)) use.accept(List.of(p), null);
            }
        });
        tree.setContextMenu(menu());

        Label title = new Label(t("PASTAS"));
        title.getStyleClass().add("titulo-secao");
        Button add = EditorApp.iconButton(Icons.ADD, t("Vincular uma pasta (vale para todos os projetos e para a IA)"), this::chooseFolder);
        Button refresh = EditorApp.iconButton(Icons.REPLAY, t("Atualizar as pastas"), this::refresh);
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        title.setVisible(false); // o nome fica na aba "Pastas" da biblioteca
        title.setManaged(false);
        HBox head = new HBox(4, space, refresh, add);
        head.setAlignment(Pos.CENTER_LEFT);
        // TreeView não tem "placeholder": o aviso fica por cima, enquanto não há pasta
        found.setFocusTraversable(false);
        found.setVisible(false);
        found.setCellFactory(lv -> new FoundCell());
        found.setPlaceholder(searching);
        searching.setWrapText(true);
        searching.getStyleClass().add("dica");
        found.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2) {
                Path p = selected();
                if (p != null && Files.isRegularFile(p)) use.accept(List.of(p), null);
            }
        });
        found.setContextMenu(menu());
        javafx.scene.layout.StackPane area = new javafx.scene.layout.StackPane(tree, found, empty);
        alignTopLeft(empty);
        VBox.setVgrow(area, Priority.ALWAYS);
        box = new VBox(6, head, area);
        refresh();
    }

    Node node() { return box; }

    /** Diz se o arquivo é de um item escolhido na timeline. */
    java.util.function.Predicate<Path> used = f -> false;
    private static final javafx.css.PseudoClass USED = javafx.css.PseudoClass.getPseudoClass("na-timeline");

    /** O que está escolhido na timeline mudou: marca os arquivos dele nas listas. */
    void markUsed() {
        for (javafx.scene.Node n : box.lookupAll(".indexed-cell"))
            if (n instanceof javafx.scene.control.IndexedCell<?> c) c.pseudoClassStateChanged(USED, c.getItem() instanceof Path f && used.test(f));
    }

    /** Tipo de arquivo à mostra (aba Música = só sons; Por cima = vídeos e imagens; null = tudo). Pastas continuam aparecendo. */
    static volatile Project.TrackKind kindFilter;

    static boolean fits(Path p) {
        if (kindFilter == null) return true;
        boolean audio = EditorApp.isAudioOnly(p.toString());
        return kindFilter == Project.TrackKind.AUDIO ? audio : !audio;
    }

    /** Troca o tipo à mostra e remonta a árvore (e a pesquisa). */
    void setKind(Project.TrackKind k) {
        if (k == kindFilter) return;
        kindFilter = k;
        refresh();
    }

    private final Label empty = placeholder();

    private static void alignTopLeft(Node n) { javafx.scene.layout.StackPane.setAlignment(n, Pos.TOP_LEFT); javafx.scene.layout.StackPane.setMargin(n, new javafx.geometry.Insets(8)); }

    private Label placeholder() {
        Label l = new Label(t("Nenhuma pasta vinculada. Clique em + para vincular uma pasta (ex.: Músicas); ela aparece em todos os projetos."));
        l.setWrapText(true);
        l.getStyleClass().add("dica");
        return l;
    }

    /** Lê o arquivo de novo e remonta a árvore, mantendo abertas as pastas que estavam abertas. */
    void refresh() {
        java.util.Set<Path> open = new java.util.HashSet<>();
        collectOpen(root, open);
        linked.reload();
        ObservableList<TreeItem<Path>> items = FXCollections.observableArrayList();
        for (LinkedFolders.Folder f : linked.folders()) {
            DirItem it = new DirItem(f.dir());
            items.add(it);
        }
        root.getChildren().setAll(items);
        empty.setVisible(items.isEmpty() && filter.isEmpty());
        reopen(root, open);
        if (!filter.isEmpty()) filter(filter); // pesquisando: procura de novo
    }

    private static void collectOpen(TreeItem<Path> it, java.util.Set<Path> open) {
        if (it.getValue() != null && it.isExpanded()) open.add(it.getValue());
        if (it instanceof DirItem d && !d.loaded) return;
        for (TreeItem<Path> c : it.getChildren()) collectOpen(c, open);
    }

    private static void reopen(TreeItem<Path> it, java.util.Set<Path> open) {
        for (TreeItem<Path> c : it.getChildren()) {
            if (open.contains(c.getValue())) { c.setExpanded(true); reopen(c, open); }
        }
    }

    Path selected() {
        if (found.isVisible()) return found.getSelectionModel().getSelectedItem();
        TreeItem<Path> it = tree.getSelectionModel().getSelectedItem();
        return it == null ? null : it.getValue();
    }

    /** Os arquivos escolhidos (as pastas ficam de fora), na ordem em que aparecem. */
    List<Path> chosen() {
        List<Path> all = found.isVisible()
                ? found.getSelectionModel().getSelectedIndices().stream().sorted().map(i -> i < found.getItems().size() ? found.getItems().get(i) : null).toList()
                : tree.getSelectionModel().getSelectedIndices().stream().sorted().map(tree::getTreeItem)
                        .map(it -> it == null || it instanceof DirItem ? null : it.getValue()).toList();
        return all.stream().filter(p -> p != null && Files.isRegularFile(p)).toList();
    }

    /** O que vai no arrasto que começou neste arquivo: todos os escolhidos, se ele é um deles; senão, só ele. */
    private void startDrag(Node cell, Path f, javafx.scene.input.MouseEvent e) {
        if (f == null || !Files.isRegularFile(f)) return;
        List<Path> all = chosen();
        if (!all.contains(f)) all = List.of(f);
        javafx.scene.input.Dragboard db = cell.startDragAndDrop(javafx.scene.input.TransferMode.COPY);
        javafx.scene.input.ClipboardContent cc = new javafx.scene.input.ClipboardContent();
        cc.putString(EditorApp.dragText(EditorApp.DRAG_FILE, all.stream().map(p -> p.toAbsolutePath().normalize()).toList()));
        db.setContent(cc);
        e.consume();
    }

    private boolean isLinkedRoot(Path p) {
        return p != null && linked.folders().stream().anyMatch(f -> f.dir().equals(p));
    }

    private void useChosen(Project.TrackKind kind) {
        List<Path> files = chosen();
        if (!files.isEmpty()) use.accept(files, kind);
    }

    private ContextMenu menu() {
        MenuItem add = new MenuItem(t("Pôr no projeto"));
        add.setOnAction(e -> useChosen(null));
        MenuItem music = new MenuItem(t("Pôr como música (no cursor)"));
        music.setOnAction(e -> useChosen(Project.TrackKind.AUDIO));
        MenuItem over = new MenuItem(t("Pôr por cima (no cursor)"));
        over.setOnAction(e -> useChosen(Project.TrackKind.VIDEO));
        MenuItem show = new MenuItem(t("Mostrar no Explorador"));
        show.setOnAction(e -> {
            Path p = selected();
            if (p == null) return;
            try {
                if (Files.isDirectory(p)) new ProcessBuilder("explorer.exe", p.toString()).start();
                else new ProcessBuilder("explorer.exe", "/select," + p).start();
            } catch (IOException ignored) { }
        });
        MenuItem unlink = new MenuItem(t("Desvincular a pasta"));
        unlink.setOnAction(e -> {
            Path p = selected();
            for (LinkedFolders.Folder f : linked.folders()) if (f.dir().equals(p)) {
                try {
                    linked.remove(f);
                    status.accept(t("Pasta {0} desvinculada (os arquivos continuam lá)", f.name()));
                } catch (IOException ex) {
                    status.accept(t("Não consegui gravar {0}: {1}", linked.file().getFileName(), ex.getMessage()));
                }
            }
            refresh();
        });
        ContextMenu m = new ContextMenu(add, music, over, new SeparatorMenuItem(), show, unlink);
        m.setOnShowing(e -> {
            Path p = selected();
            List<Path> files = chosen();
            add.setDisable(files.isEmpty());
            music.setDisable(files.isEmpty());
            over.setDisable(files.isEmpty() || files.stream().anyMatch(f -> EditorApp.isAudioOnly(f.toString())));
            show.setDisable(p == null);
            unlink.setVisible(isLinkedRoot(p));
        });
        return m;
    }

    private void chooseFolder() {
        DirectoryChooser dc = new DirectoryChooser();
        dc.setTitle(t("Vincular uma pasta"));
        Path start = linked.folders().isEmpty() ? null : linked.folders().get(linked.folders().size() - 1).dir().getParent();
        dc.setInitialDirectory(com.emgn.newzeditor.io.StartFolder.pick(start == null ? "" : start.toString(), null, com.emgn.newzeditor.io.StartFolder.videos()).toFile());
        File f = dc.showDialog(box.getScene() == null ? null : box.getScene().getWindow());
        if (f == null) return;
        link(f.toPath());
    }

    /** Vincula a pasta e mostra (também usado pelo autoteste). */
    boolean link(Path dir) {
        try {
            boolean added = linked.add(dir);
            status.accept(added ? t("Pasta {0} vinculada: aparece em todos os projetos", dir.getFileName())
                    : t("A pasta {0} já estava vinculada", dir.getFileName()));
            refresh();
            return added;
        } catch (IOException ex) {
            status.accept(t("Não consegui gravar {0}: {1}", linked.file().getFileName(), ex.getMessage()));
            return false;
        }
    }

    /** Pasta que carrega o que tem dentro só quando é aberta. */
    private static final class DirItem extends TreeItem<Path> {
        boolean loaded;
        DirItem(Path dir) {
            super(dir);
            expandedProperty().addListener((o, a, b) -> { if (b) load(); });
        }
        @Override public boolean isLeaf() { return false; }
        @Override public ObservableList<TreeItem<Path>> getChildren() {
            if (!loaded) load();
            return super.getChildren();
        }
        /** Lê a pasta fora da janela (pasta grande ou disco lento travava a janela ao abrir). */
        private void load() {
            if (loaded) return;
            loaded = true;
            Path dir = getValue();
            LIST.execute(() -> {
                java.util.List<Path> dirs = new java.util.ArrayList<>(), files = new java.util.ArrayList<>();
                for (Path p : LinkedFolders.children(dir)) { if (Files.isDirectory(p)) dirs.add(p); else if (fits(p)) files.add(p); }
                javafx.application.Platform.runLater(() -> {
                    ObservableList<TreeItem<Path>> list = FXCollections.observableArrayList();
                    for (Path p : dirs) list.add(new DirItem(p));
                    for (Path p : files) list.add(new TreeItem<>(p));
                    super.getChildren().setAll(list);
                });
            });
        }
    }

    private static final java.util.concurrent.ExecutorService LIST = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "newz-pastas");
        t.setDaemon(true);
        return t;
    });

    private final class Cell extends TreeCell<Path> {
        @Override protected void updateItem(Path p, boolean empty) {
            super.updateItem(p, empty);
            if (empty || p == null) { setText(null); setGraphic(null); setTooltip(null); return; }
            boolean dir = getTreeItem() instanceof DirItem;
            pseudoClassStateChanged(USED, !dir && used.test(p));
            String name = p.getFileName() == null ? p.toString() : p.getFileName().toString();
            if (isLinkedRoot(p)) {
                for (LinkedFolders.Folder f : linked.folders()) if (f.dir().equals(p)) name = f.name();
                if (!Files.isDirectory(p)) name += " · " + t("não encontrada");
            }
            setText(name);
            // o ícone do arquivo é o botão de ver ou ouvir antes de pôr
            setGraphic(dir ? Icons.icon(Icons.OPEN) : MediaPreview.button(app, p));
            setTooltip(new Tooltip(dir ? p.toString() : p + "\n" + t("Clique duplo: pôr no projeto (sem copiar)") + "\n" + t("Arraste para a timeline (Ctrl ou Shift escolhe vários; Ctrl+A, todos)")));
            setOnDragDetected(e -> { if (!(getTreeItem() instanceof DirItem)) startDrag(this, getItem(), e); });
        }
    }

    // ---------------------------------------------------------------- pesquisa

    /** Arquivos achados pela pesquisa da biblioteca (no lugar da árvore enquanto há texto). */
    final javafx.scene.control.ListView<Path> found = new javafx.scene.control.ListView<>();
    private final Label searching = new Label();
    private String filter = "";
    private int searchId;

    /** Pesquisa da biblioteca: procura arquivos com esse texto no nome, dentro das pastas vinculadas e subpastas. */
    void filter(String text) {
        filter = text == null ? "" : text.strip();
        int id = ++searchId;
        boolean on = !filter.isEmpty();
        found.setVisible(on);
        tree.setVisible(!on);
        if (!on) { found.getItems().clear(); return; }
        empty.setVisible(false);
        found.getItems().clear();
        searching.setText(t("Procurando…"));
        List<Path> roots = linked.folders().stream().map(LinkedFolders.Folder::dir).toList();
        String f = filter;
        Thread th = new Thread(() -> {
            List<Path> out = new java.util.ArrayList<>();
            for (Path r : roots) search(r, f, out, 0, id);
            javafx.application.Platform.runLater(() -> {
                if (id != searchId) return;
                found.getItems().setAll(out);
                searching.setText(roots.isEmpty() ? t("Nenhuma pasta vinculada.") : t("Nada com \"{0}\" nas pastas.", f));
            });
        }, "pesquisa-pastas");
        th.setDaemon(true);
        th.start();
    }

    private static final int MAX_FOUND = 300;

    private void search(Path dir, String f, List<Path> out, int depth, int id) {
        if (depth > 8 || out.size() >= MAX_FOUND || id != searchId) return;
        for (Path p : LinkedFolders.children(dir)) {
            if (out.size() >= MAX_FOUND) return;
            if (Files.isDirectory(p)) search(p, f, out, depth + 1, id);
            else if (fits(p) && EditorApp.matches(p.getFileName().toString(), f)) out.add(p);
        }
    }

    private final class FoundCell extends javafx.scene.control.ListCell<Path> {
        @Override protected void updateItem(Path p, boolean empty) {
            super.updateItem(p, empty);
            if (empty || p == null) { setText(null); setGraphic(null); setTooltip(null); setOnDragDetected(null); return; }
            pseudoClassStateChanged(USED, used.test(p));
            Label name = new Label(p.getFileName().toString());
            Label where = new Label(p.getParent() == null ? "" : p.getParent().toString().replace('\\', '/'));
            where.getStyleClass().add("dica");
            VBox text = new VBox(1, name, where);
            text.setMinWidth(0);
            HBox row = new HBox(8, MediaPreview.button(app, p), text);
            row.setAlignment(Pos.CENTER_LEFT);
            setText(null);
            setGraphic(row);
            setTooltip(new Tooltip(p + "\n" + t("Clique duplo: pôr no projeto (sem copiar)") + "\n" + t("Arraste para a timeline (Ctrl ou Shift escolhe vários; Ctrl+A, todos)")));
            setOnDragDetected(e -> startDrag(this, getItem(), e));
        }
    }
}
