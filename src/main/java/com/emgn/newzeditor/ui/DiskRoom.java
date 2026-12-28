package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.io.DiskSpace;
import com.emgn.newzeditor.io.WorkFiles;
import com.emgn.newzeditor.io.WorkFolder;
import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongConsumer;

/**
 * Espaço no disco, do lado da janela: um aviso só (mesmo que vinte coisas não caibam ao mesmo tempo), com o disco, quanto
 * falta e o botão que resolve; depois de liberar, o que não coube é feito de novo sozinho. E a limpeza que roda sem ninguém pedir.
 */
final class DiskRoom {
    private record Waiting(String what, long need, Runnable again) {}

    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "newz-espaco");
        t.setDaemon(true);
        return t;
    });

    private final EditorApp app;
    private final List<Waiting> waiting = new ArrayList<>();
    /** Discos já avisados pelo trabalho de fundo: ele tenta de novo sozinho e não repete o aviso. */
    private final Set<String> told = new HashSet<>();
    private boolean asking;
    private Alert alert;
    private Path where;
    private long freeable;
    /** Quantas janelas de aviso já apareceram (autoteste). */
    int shownForTest;

    DiskRoom(EditorApp app) { this.app = app; }

    /** O que você pediu não coube. {@code what} = "copiar x.mp4"; {@code again} faz de novo depois de liberar. */
    void failed(DiskSpace.FullException e, String what, Runnable again) {
        Platform.runLater(() -> add(e.where, new Waiting(what, e.need, again)));
    }

    /** O trabalho de fundo (som, ondas, miniaturas, cópia leve) não coube: avisa uma vez por disco. */
    void background(DiskSpace.FullException e) {
        Platform.runLater(() -> {
            if (app.file == null || !told.add(DiskSpace.diskName(e.where))) return;
            add(e.where, new Waiting(t("preparar a prévia (som, ondas e miniaturas)"), e.need, null));
        });
    }

    private void add(Path disk, Waiting w) {
        if (waiting.stream().noneMatch(x -> x.what.equals(w.what))) waiting.add(w);
        if (asking) { if (alert != null) alert.setContentText(text()); return; } // a mesma janela conta mais este
        asking = true;
        where = disk;
        Path open = app.openDir;
        WORK.execute(() -> {
            long can = WorkFiles.freeable(WorkFiles.list(app.projectDirs()), open, disk);
            Platform.runLater(() -> { freeable = can; show(); });
        });
    }

    private long missing() {
        long need = waiting.stream().mapToLong(Waiting::need).sum();
        return new DiskSpace.FullException(where, need, Math.max(0, DiskSpace.free(where))).missing();
    }

    private String text() {
        StringBuilder sb = new StringBuilder(t("Falta liberar uns {0} para:", DiskSpace.size(missing())));
        for (int i = 0; i < waiting.size() && i < 6; i++) sb.append("\n• ").append(waiting.get(i).what);
        if (waiting.size() > 6) sb.append("\n").append(t("… e mais {0}", waiting.size() - 6));
        sb.append("\n\n").append(t("Livres agora: {0}.", DiskSpace.size(Math.max(0, DiskSpace.free(where))))).append(" ");
        sb.append(freeable > 0
                ? t("\"Liberar espaço\" apaga {0} de arquivos de trabalho dos outros projetos. O editor refaz eles quando você abrir cada um; vídeos, músicas e projetos não são tocados.", DiskSpace.size(freeable))
                : t("Não há arquivos de trabalho de outros projetos para apagar neste disco. Apague alguma coisa dele ou escolha outro disco nas Configurações, em \"Onde ficam os arquivos\"."));
        return sb.toString();
    }

    private void show() {
        Alert a = alert = new Alert(Alert.AlertType.WARNING);
        a.setTitle(t("Disco cheio"));
        a.setHeaderText(t("Falta espaço no disco {0}", DiskSpace.diskName(where)));
        a.setContentText(text());
        ButtonType go = new ButtonType(freeable > 0 ? t("Liberar espaço") : t("Tentar de novo"), ButtonBar.ButtonData.OK_DONE);
        ButtonType settings = new ButtonType(t("Configurações"), ButtonBar.ButtonData.LEFT);
        ButtonType no = new ButtonType(t("Agora não"), ButtonBar.ButtonData.CANCEL_CLOSE);
        a.getButtonTypes().setAll(go, settings, no);
        app.styleDialog(a);
        a.getDialogPane().getStyleClass().add("disco-cheio");
        a.setOnHidden(e -> {
            ButtonType r = a.getResult();
            List<Waiting> list = List.copyOf(waiting);
            waiting.clear();
            alert = null;
            asking = false;
            if (r == settings) app.settingsDialog();
            if (r != go) return;
            app.setStatus(t("Liberando espaço…"));
            free(where, freed -> {
                app.setStatus(t("{0} liberados no disco {1}", DiskSpace.size(freed), DiskSpace.diskName(where)));
                for (Waiting w : list) if (w.again != null) w.again.run();
            });
        });
        shownForTest++;
        a.show(); // sem parar quem chamou: outras coisas que não couberem entram nesta mesma janela
    }

    /** Apaga os arquivos de trabalho dos outros projetos ({@code disk} null = em todos os discos) e refaz o que tinha faltado. */
    void free(Path disk, LongConsumer done) {
        WORK.execute(() -> {
            long freed = WorkFiles.clearOthers(app.projectDirs(), () -> app.openDir, disk);
            Platform.runLater(() -> { roomAgain(); done.accept(freed); });
        });
    }

    /** Tem espaço de novo: o que o trabalho de fundo não conseguiu é pedido outra vez, já. */
    void roomAgain() {
        told.clear();
        app.retryWork();
    }

    /** Quanto ocupam os arquivos de trabalho: {todos, os que "Liberar espaço" apaga}. */
    void measure(java.util.function.BiConsumer<Long, Long> done) {
        WORK.execute(() -> {
            List<WorkFiles.Use> all = WorkFiles.list(app.projectDirs());
            long sum = all.stream().mapToLong(WorkFiles.Use::bytes).sum(), can = WorkFiles.freeable(all, app.openDir, null);
            Platform.runLater(() -> done.accept(sum, can));
        });
    }

    private long tidiedNs;

    /** A limpeza sozinha, com a tela já quieta (no máximo uma por hora). O autoteste nunca limpa nada do usuário. */
    void tidySoon() {
        if (AutoTest.running || tidiedNs != 0 && System.nanoTime() - tidiedNs < 3_600_000_000_000L) return;
        tidiedNs = System.nanoTime();
        javafx.animation.PauseTransition p = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(20));
        p.setOnFinished(e -> tidyNow());
        p.play();
    }

    void tidyNow() {
        WORK.execute(() -> {
            long freed = WorkFiles.tidy(app.projectDirs(), () -> app.openDir, WorkFiles.limit(), System.currentTimeMillis());
            if (freed > 50_000_000) Platform.runLater(() -> {
                app.log(t("Limpeza: {0} de arquivos de trabalho antigos (o editor refaz se precisar)", DiskSpace.size(freed)), List.of());
                app.setStatus(t("Limpeza: {0} de arquivos de trabalho antigos (o editor refaz se precisar)", DiskSpace.size(freed)));
            });
        });
    }

    /** O disco escolhido para os arquivos de trabalho não está ligado. */
    void warnIfWorkDiskOff() {
        Path root = WorkFolder.chosen();
        if (root != null && !java.nio.file.Files.isDirectory(root))
            app.setStatus(t("A pasta dos arquivos de trabalho ({0}) não está acessível: usando a do projeto", root));
    }
}
