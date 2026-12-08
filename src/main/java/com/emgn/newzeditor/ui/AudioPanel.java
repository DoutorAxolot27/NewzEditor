package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.model.Project;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Painel "Áudio" do trecho escolhido (ícone na barra da direita, como no Clipchamp):
 * volume de 0 a 200 % numa régua e um botão de mudo. Cada mudança vira um passo do desfazer.
 */
final class AudioPanel {
    private final EditorApp app;
    private final VBox root = new VBox(14);
    private final Label clipChip = new Label();
    private final Label empty = new Label(t("Escolha um trecho na timeline para ajustar o áudio dele."));
    private final VBox body = new VBox(10);
    final Slider volume = new Slider(0, 200, 100);
    private final Label volumeText = new Label("100%");
    final Button mute = new Button();
    private final Label previewNote = new Label();
    /** Volume final (faixa × trecho), quando a faixa também tem volume. */
    private final Label totalNote = new Label();
    /** Fade do som (v7): de 0 a 10 s (ou a duração do trecho), em segundos na régua. */
    final Slider fadeIn = new Slider(0, 10, 0), fadeOut = new Slider(0, 10, 0);
    private final Label fadeInText = new Label("0 s"), fadeOutText = new Label("0 s");
    private final VBox fadeBox = new VBox(8);
    private String clipId;
    private boolean filling;
    /** Volume antes do mudo, para o botão desfazer o mudo. */
    private double beforeMute = 100;

    AudioPanel(EditorApp app) {
        this.app = app;
        Label title = new Label(t("ÁUDIO"));
        title.getStyleClass().add("titulo-secao");
        clipChip.getStyleClass().add("chip-trecho");
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        HBox head = new HBox(8, title, clipChip, space);
        head.setAlignment(Pos.CENTER_LEFT);

        Label volLabel = new Label(t("Volume"));
        volLabel.getStyleClass().add("titulo-grupo");
        Region s2 = new Region();
        HBox.setHgrow(s2, Priority.ALWAYS);
        volumeText.getStyleClass().add("valor");
        HBox volHead = new HBox(8, volLabel, s2, volumeText);
        volHead.setAlignment(Pos.CENTER_LEFT);

        mute.setGraphic(Icons.icon(Icons.VOLUME));
        mute.getStyleClass().add("icone");
        mute.setFocusTraversable(false);
        mute.setOnAction(e -> toggleMute());
        volume.setMajorTickUnit(100);
        volume.setMinorTickCount(1);
        volume.setFocusTraversable(false);
        HBox.setHgrow(volume, Priority.ALWAYS);
        volume.setMaxWidth(Double.MAX_VALUE);
        HBox volRow = new HBox(8, mute, volume);
        volRow.setAlignment(Pos.CENTER_LEFT);
        // enquanto arrasta só mostra o número; ao soltar (ou clicar na régua) grava um passo do desfazer
        volume.valueProperty().addListener((o, a, b) -> {
            volumeText.setText(Math.round(b.doubleValue()) + "%");
            if (filling) return;
            if (volume.isValueChanging()) { if (clipId != null) app.previewClipVolume(clipId, b.doubleValue()); } // ouve na hora enquanto arrasta
            else apply();
        });
        volume.valueChangingProperty().addListener((o, a, b) -> { if (!b && !filling) apply(); });

        totalNote.setWrapText(true);
        totalNote.getStyleClass().add("dica");
        previewNote.setWrapText(true);
        previewNote.getStyleClass().add("dica");
        empty.setWrapText(true);
        empty.getStyleClass().add("dica");
        Label fadeTitle = new Label(t("Fade do som"));
        fadeTitle.getStyleClass().add("titulo-grupo");
        Label fadeHint = new Label(t("O som sobe do zero no começo do trecho e desce até o zero no fim."));
        fadeHint.setWrapText(true);
        fadeHint.getStyleClass().add("dica");
        fadeBox.getChildren().addAll(fadeTitle, fadeRow(t("Entrada"), fadeIn, fadeInText), fadeRow(t("Saída"), fadeOut, fadeOutText), fadeHint);
        body.getChildren().addAll(volHead, volRow, totalNote, previewNote);
        body.getChildren().add(fadeBox);
        VBox group = new VBox(body);
        group.getStyleClass().add("grupo-config");
        root.getChildren().addAll(head, empty, group);
        root.setPadding(new Insets(12));
    }

    /** Uma régua de fade: nome, régua e valor; grava um passo do desfazer ao soltar. */
    private HBox fadeRow(String name, Slider s, Label value) {
        Label l = new Label(name);
        l.setMinWidth(64);
        value.getStyleClass().add("valor");
        value.setMinWidth(44);
        s.setFocusTraversable(false);
        s.setBlockIncrement(0.1);
        HBox.setHgrow(s, Priority.ALWAYS);
        s.setMaxWidth(Double.MAX_VALUE);
        s.valueProperty().addListener((o, a, b) -> {
            value.setText(secs(b.doubleValue()));
            if (!filling && !s.isValueChanging()) applyFades();
        });
        s.valueChangingProperty().addListener((o, a, b) -> { if (!b && !filling) applyFades(); });
        HBox row = new HBox(8, l, s, value);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private static String secs(double v) {
        return String.format(java.util.Locale.getDefault(), "%.1f s", v);
    }

    private void applyFades() {
        if (clipId == null) return;
        app.setClipFades(clipId, Math.round(fadeIn.getValue() * 1000), Math.round(fadeOut.getValue() * 1000));
    }

    Node node() { return root; }

    /** Mostra o trecho escolhido (ou o aviso, se nenhum). */
    void show(Project.Clip c) {
        clipId = c == null ? null : c.id;
        boolean has = c != null;
        empty.setVisible(!has); empty.setManaged(!has);
        Node group = root.getChildren().get(2);
        group.setVisible(has); group.setManaged(has);
        clipChip.setVisible(has);
        if (!has) return;
        clipChip.setText(c.id);
        filling = true;
        double pct = Math.round((c.volume == null ? 1 : c.volume) * 100);
        volume.setValue(pct);
        volumeText.setText(Math.round(pct) + "%");
        if (pct > 0) beforeMute = pct;
        Project.Track tr = app.project == null ? null : app.project.trackOf(c);
        previewNote.setText(t("A prévia toca até 100 %; o MP4 vale até 200 %."));
        double tv = tr == null || tr.volume == null ? 1 : tr.volume;
        boolean showTotal = tr != null && (tr.muted || Math.abs(tv - 1) > 0.0005);
        totalNote.setVisible(showTotal); totalNote.setManaged(showTotal);
        if (showTotal) totalNote.setText(tr.muted ? t("A faixa {0} está muda: este trecho não toca.", tr.id.toUpperCase(java.util.Locale.ROOT))
                : t("Com o volume da faixa {0} ({1}%), fica {2}% no total.", tr.id.toUpperCase(java.util.Locale.ROOT), Math.round(tv * 100), Math.round(tv * pct)));
        // fade: só trecho com som (imagem e texto não têm); a régua vai até 10 s ou a duração do trecho
        com.emgn.newzeditor.model.Project.Media media = app.project == null ? null : app.project.media(c.mediaId);
        boolean sound = !c.isText() && !(media != null && com.emgn.newzeditor.io.MediaPaths.isImage(media.path));
        fadeBox.setVisible(sound); fadeBox.setManaged(sound);
        double max = Math.max(0.1, Math.min(10, c.durationMs() / 1000.0));
        fadeIn.setMax(max); fadeOut.setMax(max);
        fadeIn.setValue(c.fadeIn() / 1000.0); fadeOut.setValue(c.fadeOut() / 1000.0);
        fadeInText.setText(secs(fadeIn.getValue())); fadeOutText.setText(secs(fadeOut.getValue()));
        mute.setGraphic(Icons.icon(pct == 0 ? Icons.MUTED : Icons.VOLUME));
        mute.setTooltip(new javafx.scene.control.Tooltip(pct == 0 ? t("Tirar o mudo") : t("Deixar mudo")));
        filling = false;
    }

    private void toggleMute() {
        if (clipId == null) return;
        double now = volume.getValue();
        if (now > 0) beforeMute = now;
        volume.setValue(now > 0 ? 0 : (beforeMute > 0 ? beforeMute : 100));
    }

    private void apply() {
        if (clipId == null) return;
        app.setClipVolume(clipId, Math.round(volume.getValue()));
    }
}
