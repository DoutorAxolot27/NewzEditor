package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.k;
import static com.emgn.newzeditor.Idioma.n;
import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.Main;
import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Consumer;

/** Janela "Exportar MP4": escolhe o arquivo, mostra o progresso e oferece abrir o vídeo. */
final class ExportDialog {
    private ExportDialog() {}

    /** Qualidades da exportação (como no Clipchamp). maxHeight 0 = tamanho do original. */
    record Quality(String key, int maxHeight, boolean audioOnly, String name, String hint) {}

    static java.util.List<Quality> qualities() {
        return java.util.List.of(
                new Quality("original", 0, false, t("Original"), t("Do tamanho do vídeo do projeto")),
                new Quality("1080", 1080, false, "1080p", t("Qualidade superior")),
                new Quality("720", 720, false, "720p", t("Arquivo menor, exportação mais rápida")),
                new Quality("480", 480, false, "480p", t("Para rascunhos")),
                new Quality("teste", 720, false, t("Teste rápido"), t("720p e 30 fps: só para conferir, sai bem mais rápido")),
                new Quality("audio", 0, true, t("Somente áudio"), t("Só o som do projeto, em .m4a")));
    }

    static final String PREF_QUALITY = "exportQualidade";
    /** Codificar na placa de vídeo NVIDIA quando existir (padrão: sim). */
    static final String PREF_GPU = "exportPlaca";
    static final String PREF_LEVEL = "exportNivelar";

    /** Escolhe a qualidade, pergunta onde salvar e exporta o que está na prévia agora (mesmo sem salvar o projeto). */
    static void chooseAndExport(EditorApp app) {
        if (app.project == null) { app.setStatus(t("Abra um projeto primeiro")); return; }
        Stage st = new Stage();
        st.initOwner(app.stage);
        st.initModality(Modality.WINDOW_MODAL);
        st.setTitle(t("Exportar vídeo"));
        Label title = new Label(t("Exportar vídeo"));
        title.getStyleClass().add("marca");
        Label q = new Label(t("Qualidade"));
        q.getStyleClass().add("titulo-grupo");
        javafx.scene.control.ToggleGroup group = new javafx.scene.control.ToggleGroup();
        VBox options = new VBox(8);
        String saved = EditorApp.PREFS.get(PREF_QUALITY, "1080");
        for (Quality qu : qualities()) {
            javafx.scene.control.RadioButton rb = new javafx.scene.control.RadioButton(qu.name());
            rb.setToggleGroup(group);
            rb.setUserData(qu);
            rb.setId("qualidade-" + qu.key());
            if (qu.key().equals(saved)) rb.setSelected(true);
            Label hint = new Label(qu.hint());
            hint.getStyleClass().add("dica");
            hint.setWrapText(true);
            hint.setPadding(new Insets(0, 0, 0, 26));
            options.getChildren().add(new VBox(1, rb, hint));
        }
        if (group.getSelectedToggle() == null) group.getToggles().get(1).setSelected(true);
        javafx.scene.control.CheckBox gpuBox = new javafx.scene.control.CheckBox(t("Usar a placa de vídeo (NVIDIA) quando der"));
        gpuBox.setId("exportar-placa");
        gpuBox.setSelected(EditorApp.PREFS.getBoolean(PREF_GPU, true));
        Label gpuHint = new Label(t("Bem mais rápido. Sem placa NVIDIA, exporta do jeito normal."));
        gpuHint.getStyleClass().add("dica");
        gpuHint.setWrapText(true);
        gpuHint.setPadding(new Insets(0, 0, 0, 26));
        javafx.scene.control.CheckBox levelBox = new javafx.scene.control.CheckBox(t("Nivelar o som"));
        levelBox.setId("exportar-nivelar");
        levelBox.setSelected(EditorApp.PREFS.getBoolean(PREF_LEVEL, true));
        Label levelHint = new Label(t("Deixa o volume no padrão do YouTube (-16 LUFS) sem estourar nos picos."));
        levelHint.getStyleClass().add("dica");
        levelHint.setWrapText(true);
        levelHint.setPadding(new Insets(0, 0, 0, 26));
        // só um pedaço: vem com os itens escolhidos na timeline, ou com 10 s a partir da agulha
        long total = new Timeline(app.project).mainTotalMs();
        long[] now = app.selectedSpan();
        long at = Math.min(app.player.positionMs(), Math.max(0, total - 1000));
        if (now == null || now[0] >= total) now = new long[]{at, at + 10_000};
        javafx.scene.control.CheckBox partBox = new javafx.scene.control.CheckBox(t("Só um pedaço"));
        partBox.setId("exportar-pedaco");
        javafx.scene.control.TextField partFrom = new javafx.scene.control.TextField(Main.fmt(now[0])), partTo = new javafx.scene.control.TextField(Main.fmt(Math.min(total, now[1])));
        partFrom.setId("exportar-de");
        partTo.setId("exportar-ate");
        for (javafx.scene.control.TextField f : java.util.List.of(partFrom, partTo)) f.setPrefColumnCount(8);
        HBox partRow = new HBox(8, new Label(t("De")), partFrom, new Label(t("até")), partTo);
        partRow.setAlignment(Pos.CENTER_LEFT);
        partRow.setPadding(new Insets(0, 0, 0, 26));
        partRow.disableProperty().bind(partBox.selectedProperty().not());
        Label partHint = new Label();
        partHint.getStyleClass().add("dica");
        partHint.setWrapText(true);
        partHint.setPadding(new Insets(0, 0, 0, 26));
        Button go = new Button(t("Exportar"), Icons.icon(Icons.EXPORT));
        Runnable checkPart = () -> {
            long a = Exporter.parseTime(partFrom.getText()), b = Exporter.parseTime(partTo.getText());
            boolean ok = a >= 0 && b > a && a < total;
            partHint.setText(ok ? t("Minutos:segundos da timeline. Dura {0}.", Main.fmt(Math.min(b, total) - a)) : t("Escreva minutos:segundos, como 1:20 e 1:25.5. O vídeo tem {0}.", Main.fmt(total)));
            go.setDisable(partBox.isSelected() && !ok);
        };
        for (javafx.beans.Observable o : new javafx.beans.Observable[]{partFrom.textProperty(), partTo.textProperty(), partBox.selectedProperty()}) o.addListener(x -> checkPart.run());
        checkPart.run();
        go.getStyleClass().add("primario");
        go.setDefaultButton(true);
        Button cancel = new Button(t("Cancelar"));
        cancel.getStyleClass().add("secundario");
        cancel.setCancelButton(true);
        cancel.setOnAction(e -> st.close());
        go.setOnAction(e -> {
            Quality chosen = (Quality) group.getSelectedToggle().getUserData();
            EditorApp.PREFS.put(PREF_QUALITY, chosen.key());
            EditorApp.PREFS.putBoolean(PREF_GPU, gpuBox.isSelected());
            EditorApp.PREFS.putBoolean(PREF_LEVEL, levelBox.isSelected());
            st.close();
            askFileAndExport(app, chosen, partBox.isSelected() ? new long[]{Exporter.parseTime(partFrom.getText()), Math.min(total, Exporter.parseTime(partTo.getText()))} : null);
        });
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox buttons = new HBox(8, spacer, cancel, go);
        VBox root = new VBox(12, title, q, options, new VBox(1, gpuBox, gpuHint), new VBox(1, levelBox, levelHint), new VBox(4, partBox, partRow, partHint), buttons);
        root.setPadding(new Insets(18));
        root.setPrefWidth(380);
        app.exportStage = st;
        Fit.show(app, st, root);
        go.requestFocus();
    }

    /** Pergunta onde salvar (.mp4, ou .m4a para só áudio) e exporta. */
    static void askFileAndExport(EditorApp app, Quality quality) { askFileAndExport(app, quality, null); }

    /** part: {de, até} em ms da timeline, ou null = o vídeo todo. */
    static void askFileAndExport(EditorApp app, Quality quality, long[] part) {
        String ext = quality.audioOnly() ? ".m4a" : ".mp4";
        // a pasta das Configurações; sem ela, a última onde você salvou um vídeo, senão a pasta Vídeos
        Path chosen = Exporter.exportFolderPref();
        boolean draft = "teste".equals(quality.key()); // o teste não vai para a pasta dos vídeos prontos
        Path suggested = Exporter.suggestedOutput(app.file, chosen != null ? chosen : EditorApp.startFolder("ultimaPastaExportar", false).toPath(), draft, part);
        String name = suggested.getFileName().toString().replaceFirst("\\.mp4$", "") + ext;
        FileChooser fc = new FileChooser();
        fc.setTitle(quality.audioOnly() ? t("Exportar áudio") : t("Exportar MP4"));
        fc.getExtensionFilters().add(quality.audioOnly()
                ? new FileChooser.ExtensionFilter(t("Áudio M4A"), "*.m4a")
                : new FileChooser.ExtensionFilter(t("Vídeo MP4"), "*.mp4"));
        try { Files.createDirectories(suggested.getParent()); } catch (java.io.IOException | RuntimeException ignored) { } // ex.: disco Z: desligado
        Path initialDir = Files.isDirectory(suggested.getParent()) ? suggested.getParent() : com.emgn.newzeditor.io.StartFolder.videos(); // disco desligado
        fc.setInitialDirectory(initialDir.toFile());
        fc.setInitialFileName(name);
        File f = fc.showSaveDialog(app.stage);
        if (f == null) return;
        if (!draft) EditorApp.rememberFolder("ultimaPastaExportar", f);
        Path out = f.toPath();
        if (!out.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(ext)) out = out.resolveSibling(out.getFileName() + ext);
        Exporter.Settings settings = settingsFor(quality);
        String low = Exporter.lowSpaceWarning(out, Exporter.estimatedBytes(app.project, settings));
        if (low != null) {
            javafx.scene.control.Alert a = new javafx.scene.control.Alert(javafx.scene.control.Alert.AlertType.CONFIRMATION, low + "\n\n" + t("Exportar mesmo assim?"),
                    javafx.scene.control.ButtonType.YES, javafx.scene.control.ButtonType.NO);
            app.styleDialog(a);
            a.setTitle(t("Pouco espaço no disco"));
            a.setHeaderText(null);
            if (a.showAndWait().orElse(javafx.scene.control.ButtonType.NO) != javafx.scene.control.ButtonType.YES) return;
        }
        export(app, out, null, settings, part);
    }

    static Exporter.Settings settingsFor(Quality q) {
        Exporter.Settings s = withEncoderPref(Exporter.Settings.auto().quality(q.maxHeight(), q.audioOnly()));
        return "teste".equals(q.key()) ? s.draft() : s;
    }

    /** Placa de vídeo ou não, como ficou escolhido na janela de exportação. */
    static Exporter.Settings withEncoderPref(Exporter.Settings s) { return s.withEncoder(EditorApp.PREFS.getBoolean(PREF_GPU, true) ? "auto" : "cpu"); }

    /** Exporta mostrando o progresso. onFinished (pode ser null) recebe o erro, ou null se deu certo. */
    static void export(EditorApp app, Path out, Consumer<String> onFinished) { export(app, out, onFinished, withEncoderPref(Exporter.Settings.auto())); }

    static void export(EditorApp app, Path out, Consumer<String> onFinished, Exporter.Settings settings) { export(app, out, onFinished, settings, null); }

    static void export(EditorApp app, Path out, Consumer<String> onFinished, Exporter.Settings settings, long[] part) {
        Project snapshot = part == null ? ProjectFile.copy(app.project) : Exporter.section(app.project, part[0], part[1]);
        Path projectFile = app.file; // o usuário pode abrir outro projeto antes de acabar
        Exporter exporter = new Exporter(snapshot, app.file.getParent(), settings).withTextFrames(new TextFramesFx())
                .withLevelSound(EditorApp.PREFS.getBoolean(PREF_LEVEL, true));
        long totalMs = new Timeline(snapshot).mainTotalMs();

        Stage st = new Stage();
        st.initOwner(app.stage);
        st.initModality(Modality.WINDOW_MODAL);
        st.setTitle(t("Exportar MP4"));
        Label title = new Label(t("Exportando a montagem ({0})", Main.fmt(totalMs)));
        title.getStyleClass().add("marca");
        Label where = new Label(out.toAbsolutePath().toString());
        where.getStyleClass().add("dica");
        where.setWrapText(true);
        ProgressBar bar = new ProgressBar(0);
        bar.setMaxWidth(Double.MAX_VALUE);
        Label pct = new Label(t("0%"));
        pct.getStyleClass().add("dica");
        TextArea error = new TextArea();
        error.setEditable(false);
        error.setWrapText(true);
        error.setPrefRowCount(6);
        error.setVisible(false);
        error.setManaged(false);

        Button cancel = new Button(t("Cancelar"));
        cancel.getStyleClass().add("secundario");
        cancel.setOnAction(e -> { exporter.cancel(); cancel.setDisable(true); pct.setText(t("Cancelando…")); });
        Button openVideo = new Button(t("Abrir vídeo"), Icons.icon(Icons.PLAY));
        openVideo.getStyleClass().add("primario");
        Button openFolder = new Button(t("Mostrar na pasta"));
        openFolder.getStyleClass().add("secundario");
        Button close = new Button(t("Fechar"));
        close.getStyleClass().add("secundario");
        close.setOnAction(e -> st.close());
        for (Button b : new Button[]{openVideo, openFolder, close}) { b.setVisible(false); b.setManaged(false); }
        openVideo.setOnAction(e -> app.getHostServices().showDocument(out.toUri().toString()));
        openFolder.setOnAction(e -> showInFolder(app, out));

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox buttons = new HBox(8, pct, spacer, cancel, close, openFolder, openVideo);
        buttons.setAlignment(Pos.CENTER_LEFT);
        VBox root = new VBox(10, title, where, bar, error, buttons);
        root.setPadding(new Insets(18));
        root.setPrefWidth(520);
        st.setOnCloseRequest(e -> exporter.cancel());
        Fit.show(app, st, root);
        app.exportStage = st;

        exporter.onWait(() -> Platform.runLater(() -> pct.setText(t("Esperando outra exportação acabar…"))));
        long t0 = System.nanoTime();
        Thread worker = new Thread(() -> {
            String err = null;
            try {
                exporter.export(out, app.probe, f -> Platform.runLater(() -> {
                    bar.setProgress(f);
                    pct.setText((int) (f * 100) + "%");
                }));
            } catch (IOException | RuntimeException e) {
                err = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            String finalErr = err;
            boolean full = err != null && com.emgn.newzeditor.io.DiskSpace.isFull(new IOException(err));
            double secs = (System.nanoTime() - t0) / 1e9;
            Platform.runLater(() -> {
                cancel.setVisible(false);
                cancel.setManaged(false);
                show(close);
                if (finalErr == null) {
                    bar.setProgress(1);
                    title.setText(t("Pronto!"));
                    pct.setText(String.format(Locale.ROOT, "%.1f s", secs));
                    show(openFolder);
                    show(openVideo);
                    openVideo.requestFocus();
                    app.log(t("Exportado: {0}", out.getFileName()), java.util.List.of(out.toAbsolutePath().toString()));
                    app.setStatus(t("MP4 exportado em {0} s", String.format(Locale.ROOT, "%.1f", secs)));
                    if (!settings.audioOnly() && !settings.isDraft() && part == null) app.markExported(projectFile); // teste e pedaço não são o vídeo pronto
                } else {
                    title.setText(finalErr.startsWith("Exportação cancelada") ? t("Cancelado") : t("Não deu para exportar"));
                    pct.setText("");
                    error.setText(finalErr);
                    if (full) {
                        Button free = new Button(t("Liberar espaço"));
                        free.getStyleClass().add("primario");
                        free.setTooltip(new javafx.scene.control.Tooltip(t("Apaga os arquivos de trabalho dos outros projetos neste disco; o editor refaz eles quando precisar")));
                        free.setOnAction(e -> {
                            free.setDisable(true);
                            app.room.free(out, freed -> pct.setText(t("{0} liberados: exporte de novo", com.emgn.newzeditor.io.DiskSpace.size(freed))));
                        });
                        buttons.getChildren().add(free);
                    }
                    error.setVisible(true);
                    error.setManaged(true);
                    st.sizeToScene();
                }
                if (onFinished != null) onFinished.accept(finalErr);
            });
        }, "newz-export");
        worker.setDaemon(true);
        worker.start();
    }

    private static void show(Button b) { b.setVisible(true); b.setManaged(true); }

    private static void showInFolder(EditorApp app, Path file) {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
            try {
                new ProcessBuilder("explorer.exe", "/select,", file.toAbsolutePath().toString()).start();
                return;
            } catch (IOException ignored) { /* cai no genérico */ }
        }
        app.getHostServices().showDocument(file.toAbsolutePath().getParent().toUri().toString());
    }
}
