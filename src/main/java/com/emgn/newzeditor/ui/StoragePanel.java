package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.n;
import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.io.AppFolder;
import com.emgn.newzeditor.io.DiskSpace;
import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.io.Models;
import com.emgn.newzeditor.io.MoveFolder;
import com.emgn.newzeditor.io.ProjectStore;
import com.emgn.newzeditor.io.StartFolder;
import com.emgn.newzeditor.io.WorkFiles;
import com.emgn.newzeditor.io.WorkFolder;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Configurações > "Onde ficam os arquivos": projetos, arquivos de trabalho, modelos e vídeos prontos, cada um no disco que você escolher. */
final class StoragePanel {
    static final int[] LIMITS = {5, 10, 20, 50, 0};

    private final EditorApp app;
    private final Label size = new Label();
    private final Button free = new Button(t("Liberar espaço"));
    private final List<Runnable> refresh = new ArrayList<>();
    private final VBox box = new VBox(14);

    StoragePanel(EditorApp app) {
        this.app = app;
        box.getChildren().addAll(
                place("projetos", t("Projetos"), app::projectsFolder, null, p -> changeProjects(p, app.defaultProjectsFolder()), null),
                work(),
                place("modelos", t("Modelos"), () -> app.modelBrowser.models.dir(), null, p -> changeModels(p == null ? AppFolder.resolve(Models.DIR) : p), null),
                place("exportados", t("Vídeos exportados"), Exporter::exportFolderPref, t("Padrão: a última pasta em que você salvou um vídeo (na primeira vez, a pasta Vídeos)"), p -> {
                    if (p == null) EditorApp.PREFS.remove(Exporter.PREF_FOLDER);
                    else EditorApp.PREFS.put(Exporter.PREF_FOLDER, p.toString());
                    saveWhere(app);
                }, t("Só o vídeo pronto vai para esta pasta; o teste rápido fica em exportado/, na pasta do projeto.")));
        refresh();
        // o tamanho muda enquanto o editor trabalha: mede de novo quando o painel aparece
        box.sceneProperty().addListener((o, a, s) -> { if (s != null) refresh(); });
    }

    Node node() { return box; }

    void refresh() {
        refresh.forEach(Runnable::run);
        app.room.measure((all, can) -> {
            size.setText(all < 1_000_000 ? t("Não ocupam quase nada agora.") : t("Ocupam {0} no total.", DiskSpace.size(all))
                    + (can > 0 && can < all ? " " + t("{0} são de outros projetos.", DiskSpace.size(can)) : ""));
            free.setDisable(can < 1_000_000);
        });
    }

    private Node place(String id, String title, Supplier<Path> now, String byDefault, Consumer<Path> change, String hint, Node... more) {
        Label name = new Label(title), path = new Label(), room = new Label();
        name.getStyleClass().add("nome-pasta");
        path.setId("config-pasta-" + id);
        path.setWrapText(true);
        room.setWrapText(true);
        room.getStyleClass().add("dica");
        refresh.add(() -> {
            Path p = now.get();
            path.setText(p == null ? byDefault : p.toString());
            long f = p == null ? -1 : DiskSpace.free(p);
            boolean off = p != null && !DiskSpace.diskThere(p);
            room.setText(off ? t("O disco {0} não está ligado", DiskSpace.diskName(p)) : f < 0 ? "" : t("{0} livres no disco {1}", DiskSpace.size(f), DiskSpace.diskName(p)));
            room.setVisible(!room.getText().isEmpty());
            room.setManaged(room.isVisible());
        });
        Button pick = new Button(t("Escolher pasta…")), standard = new Button(t("Padrão"));
        pick.getStyleClass().add("secundario");
        standard.getStyleClass().add("secundario");
        pick.setOnAction(e -> {
            javafx.stage.DirectoryChooser dc = new javafx.stage.DirectoryChooser();
            dc.setTitle(title);
            Path cur = now.get();
            dc.setInitialDirectory(StartFolder.pick(cur == null ? "" : cur.toString(), null, StartFolder.videos()).toFile());
            java.io.File f = dc.showDialog(box.getScene().getWindow());
            if (f == null) return;
            Path p = f.toPath().toAbsolutePath().normalize();
            // o disco inteiro (Z:\): uma pasta só do editor, para não misturar com o resto
            change.accept(p.getParent() == null && !id.equals("exportados") ? p.resolve("NewzEditor").resolve(id) : p);
            refresh();
        });
        standard.setOnAction(e -> { change.accept(null); refresh(); });
        VBox v = new VBox(4, name, path, room);
        if (hint != null) v.getChildren().add(dica(hint));
        v.getChildren().add(new FlowPane(6, 6, pick, standard));
        v.getChildren().addAll(more);
        return v;
    }

    private static Label dica(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.getStyleClass().add("dica");
        return l;
    }

    // ---------------------------------------------------------------- arquivos de trabalho

    private Node work() {
        size.setId("config-tamanho-trabalho");
        size.setWrapText(true);
        free.setId("config-liberar-espaco");
        free.getStyleClass().add("secundario");
        free.setOnAction(e -> {
            free.setDisable(true);
            app.setStatus(t("Liberando espaço…"));
            app.room.free(null, freed -> { app.setStatus(t("{0} liberados", DiskSpace.size(freed))); refresh(); });
        });
        ComboBox<String> limit = new ComboBox<>();
        int cur = EditorApp.PREFS.getInt(WorkFiles.PREF_LIMIT, WorkFiles.DEFAULT_LIMIT_GB), at = 1;
        for (int i = 0; i < LIMITS.length; i++) {
            limit.getItems().add(LIMITS[i] == 0 ? t("Sem limite") : t("Até {0} GB", LIMITS[i]));
            if (LIMITS[i] == cur) at = i;
        }
        limit.getSelectionModel().select(at);
        limit.setMaxWidth(Double.MAX_VALUE);
        limit.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> {
            EditorApp.PREFS.putInt(WorkFiles.PREF_LIMIT, LIMITS[b.intValue()]);
            if (!AutoTest.running) app.room.tidyNow();
        });
        return place("trabalho", t("Arquivos de trabalho"), WorkFolder::chosen, t("Padrão: dentro de cada projeto"), this::changeWork,
                t("Cópias leves e som pronto, para a prévia tocar liso. O editor refaz sozinho e limpa os de projetos exportados ou parados há dias."), size, free, new Label(t("Limite, somando todos os projetos")), limit);
    }

    void changeWork(Path to) {
        if (java.util.Objects.equals(to, WorkFolder.chosen())) return;
        if (to != null && !canWrite(to)) return;
        app.releaseFiles();
        WorkFolder.choose(to);
        saveWhere(app);
        app.reopenAfterRelease();
        app.setStatus(t("Os arquivos de trabalho vão ser refeitos no lugar novo"));
        if (!AutoTest.running) app.room.tidyNow(); // os do lugar antigo não servem mais
    }

    private boolean canWrite(Path dir) {
        try {
            Files.createDirectories(dir);
            Files.delete(Files.createTempFile(dir, "newz-", ".tmp"));
            return true;
        } catch (IOException | RuntimeException e) {
            app.alert(Alert.AlertType.ERROR, t("Não dá para gravar nessa pasta"), dir + "\n" + e.getMessage());
            return false;
        }
    }

    // ---------------------------------------------------------------- projetos e modelos

    void changeProjects(Path chosen, Path standard) {
        Path to = chosen == null ? standard : chosen, from = app.projectsFolder();
        if (to.equals(from) || !canWrite(to)) return;
        if (Files.isRegularFile(to.resolve(ProjectStore.PROJECT_FILE))) {
            app.alert(Alert.AlertType.WARNING, t("Essa é a pasta de um projeto"), t("Escolha a pasta onde os projetos vão ficar, um em cada pasta dentro dela."));
            return;
        }
        List<Path> dirs = MoveFolder.inside(from);
        if (dirs.isEmpty()) { app.useProjectsFolder(to); return; }
        Boolean take = askTake(n(dirs.size(), "Levar também {0} projeto que já existe?", "Levar também os {0} projetos que já existem?"), from, to, MoveFolder.size(dirs), true);
        if (take == null) return;
        if (!take) { app.useProjectsFolder(to); app.home.refresh(); return; }
        if (app.file != null) app.showHome();
        if (app.file != null) return; // tinha mudanças não salvas e você cancelou
        app.releaseFiles();
        run(dirs, to, r -> {
            if (!r.moved().isEmpty() || !r.cancelled()) app.useProjectsFolder(to);
            app.projectsMoved(r.moved());
            app.home.refresh();
        });
    }

    private void changeModels(Path to) {
        Path from = app.modelBrowser.models.dir();
        if (to.equals(from) || !canWrite(to)) return;
        List<Path> dirs = MoveFolder.inside(from);
        Consumer<MoveFolder.Result> done = r -> {
            if (r != null && r.moved().isEmpty()) return; // nenhum foi: continua na de antes
            app.useModelsFolder(to);
        };
        if (dirs.isEmpty()) { done.accept(null); return; }
        if (askTake(n(dirs.size(), "Levar {0} modelo para a pasta nova?", "Levar os {0} modelos para a pasta nova?"), from, to, MoveFolder.size(dirs), false) == null) return;
        run(dirs, to, done);
    }

    /** Resposta do autoteste (não há quem clique na janela). */
    static Boolean takeForTest;

    /** @return true = levar, false = só os novos, null = cancelar */
    private Boolean askTake(String header, Path from, Path to, long bytes, boolean onlyNew) {
        if (AutoTest.running) return takeForTest;
        Alert a = new Alert(Alert.AlertType.CONFIRMATION);
        a.setTitle(t("Onde ficam os arquivos"));
        a.setHeaderText(header);
        boolean same = DiskSpace.sameDisk(from, to);
        a.setContentText(t("De: {0}", from) + "\n" + t("Para: {0}", to) + "\n\n"
                + (same ? t("É no mesmo disco: vai na hora.")
                : t("São {0}, e o disco {1} tem {2} livres. Cada pasta é copiada e conferida, e só depois sai do lugar antigo.", DiskSpace.size(bytes), DiskSpace.diskName(to), DiskSpace.size(Math.max(0, DiskSpace.free(to))))));
        ButtonType take = new ButtonType(t("Levar tudo"), ButtonBar.ButtonData.OK_DONE);
        ButtonType news = new ButtonType(t("Só os novos"), ButtonBar.ButtonData.NO);
        ButtonType no = new ButtonType(t("Cancelar"), ButtonBar.ButtonData.CANCEL_CLOSE);
        if (onlyNew) a.getButtonTypes().setAll(take, news, no); else a.getButtonTypes().setAll(take, no);
        app.styleDialog(a);
        ButtonType r = a.showAndWait().orElse(no);
        return r == take ? Boolean.TRUE : r == news ? Boolean.FALSE : null;
    }

    /** Leva com uma janela de andamento; {@code done} roda na janela, no fim, também se parou no meio (com o que já foi). */
    private void run(List<Path> dirs, Path to, Consumer<MoveFolder.Result> done) {
        Label what = new Label(t("Preparando…"));
        ProgressBar bar = new ProgressBar(0);
        bar.setMaxWidth(Double.MAX_VALUE);
        Button cancel = new Button(t("Cancelar"));
        cancel.getStyleClass().add("secundario");
        AtomicBoolean stop = new AtomicBoolean();
        Stage st = new Stage();
        st.initOwner(app.stage);
        st.initModality(Modality.APPLICATION_MODAL);
        st.setTitle(t("Levando os arquivos"));
        cancel.setOnAction(e -> { stop.set(true); cancel.setDisable(true); what.setText(t("Cancelando…")); });
        st.setOnCloseRequest(e -> { e.consume(); cancel.fire(); }); // fecha sozinha no fim
        VBox root = new VBox(12, what, bar, new HBox(cancel));
        root.setPadding(new Insets(18));
        root.setPrefWidth(460);
        Fit.show(app, st, root);
        long[] shown = {0};
        Thread th = new Thread(() -> {
            MoveFolder.Result r = null;
            IOException bad = null;
            HomeView.handsOff(); // o menu inicial fazia a capa de um projeto bem na hora, e ele ficava para trás
            try {
                r = MoveFolder.move(dirs, to, (name, now, total) -> {
                    if (System.nanoTime() - shown[0] < 80_000_000L) return;
                    shown[0] = System.nanoTime();
                    Platform.runLater(() -> { bar.setProgress(now / (double) total); if (!stop.get() && !name.isEmpty()) what.setText(name); });
                }, stop::get);
            } catch (IOException e) { bad = e; } finally { HomeView.coversAgain(); }
            MoveFolder.Result res = r;
            IOException err = bad;
            Platform.runLater(() -> {
                st.close();
                if (err instanceof DiskSpace.FullException f) { app.room.failed(f, t("levar os arquivos para {0}", to), () -> run(dirs, to, done)); return; }
                if (err != null) { app.alert(Alert.AlertType.ERROR, t("Não consegui levar os arquivos"), err.getMessage()); return; }
                done.accept(res);
                refresh();
                report(res, to);
            });
        }, "newz-levar");
        th.start(); // não é daemon: fechar o editor no meio não corta uma cópia pela metade
    }

    private void report(MoveFolder.Result r, Path to) {
        app.setStatus(t(r.moved().size() == 1 ? "{0} pasta levada para {1}" : "{0} pastas levadas para {1}", r.moved().size(), to));
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Path, IOException> e : r.problems().entrySet())
            sb.append("• ").append(t("{0} ficou onde estava: {1}", e.getKey().getFileName(), e.getValue().getMessage())).append("\n");
        for (Path p : r.leftovers()) sb.append("• ").append(t("{0} foi levado, mas a pasta antiga não saiu toda (algum arquivo está aberto): {1}", p.getFileName(), p)).append("\n");
        if (sb.length() > 0) app.alert(Alert.AlertType.WARNING, t("Nem tudo foi levado"), sb.toString().trim());
    }

    // ---------------------------------------------------------------- para o Claude saber

    static final String WHERE = "onde-ficam.json";

    /** Grava, na raiz do editor, onde cada coisa ficou: o Claude lê para achar os projetos e modelos fora da pasta do editor. */
    static void saveWhere(EditorApp app) {
        if (AutoTest.running) return;
        JsonObject o = new JsonObject();
        o.addProperty("format", "newzeditor-onde-ficam");
        o.addProperty("projetos", slashes(app.projectsFolder()));
        o.addProperty("modelos", slashes(app.modelBrowser.models.dir()));
        if (WorkFolder.chosen() != null) o.addProperty("trabalho", slashes(WorkFolder.chosen()));
        if (Exporter.exportFolderPref() != null) o.addProperty("exportados", slashes(Exporter.exportFolderPref()));
        try {
            Files.writeString(AppFolder.resolve(WHERE), new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(o) + "\n", StandardCharsets.UTF_8);
        } catch (IOException ignored) { } // só ajuda a IA; o editor não lê
    }

    private static String slashes(Path p) { return p.toAbsolutePath().normalize().toString().replace('\\', '/'); }
}
