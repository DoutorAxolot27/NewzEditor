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
 * volume de 0 a 200 % numa régua e um botão de mudo (o fade fica na aba Fade). Cada mudança vira um passo do desfazer.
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
        body.getChildren().addAll(volHead, volRow, totalNote, previewNote);
        VBox group = new VBox(body);
        group.getStyleClass().add("grupo-config");
        root.getChildren().addAll(head, empty, group);
        root.setPadding(new Insets(12));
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
        int many = app.volumeTargets(c.id).size();
        clipChip.setText(many > 1 ? com.emgn.newzeditor.Idioma.n(many, "1 item escolhido", "{0} itens escolhidos") : c.id);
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
