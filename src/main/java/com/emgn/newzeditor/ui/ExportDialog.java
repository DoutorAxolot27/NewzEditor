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
import javafx.scene.Scene;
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

    /** Pergunta onde salvar e exporta o que está na prévia agora (mesmo sem salvar o projeto). */
    static void chooseAndExport(EditorApp app) {
        if (app.project == null) { app.setStatus(t("Abra um projeto primeiro")); return; }
        Path suggested = Exporter.suggestedOutput(app.file);
        FileChooser fc = new FileChooser();
        fc.setTitle(t("Exportar MP4"));
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter(t("Vídeo MP4"), "*.mp4"));
        Path initialDir = Files.isDirectory(suggested.getParent()) ? suggested.getParent() : app.file.getParent();
        fc.setInitialDirectory(initialDir.toFile());
        fc.setInitialFileName(suggested.getFileName().toString());
        File f = fc.showSaveDialog(app.stage);
        if (f == null) return;
        Path out = f.toPath();
        if (!out.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mp4")) out = out.resolveSibling(out.getFileName() + ".mp4");
        export(app, out, null);
    }

    /** Exporta mostrando o progresso. onFinished (pode ser null) recebe o erro, ou null se deu certo. */
    static void export(EditorApp app, Path out, Consumer<String> onFinished) {
        Project snapshot = ProjectFile.copy(app.project);
        Exporter exporter = new Exporter(snapshot, app.file.getParent(), Exporter.Settings.auto()).withTextFrames(new TextFramesFx());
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
        Scene scene = new Scene(root);
        scene.getStylesheets().add(EditorApp.class.getResource("/newzeditor.css").toExternalForm());
        app.theme.apply(root);
        st.setScene(scene);
        st.setOnCloseRequest(e -> exporter.cancel());
        st.show();
        app.exportStage = st;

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
                } else {
                    title.setText(finalErr.startsWith("Exportação cancelada") ? t("Cancelado") : t("Não deu para exportar"));
                    pct.setText("");
                    error.setText(finalErr);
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
