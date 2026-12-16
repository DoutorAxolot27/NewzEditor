package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.Main;
import com.emgn.newzeditor.io.MediaPaths;
import com.emgn.newzeditor.model.Project;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Painel "Velocidade" do trecho de vídeo ou som escolhido (v6, como no Clipchamp): de 0,25× (4 vezes mais lento)
 * a 4× (4 vezes mais rápido). A régua anda em passos iguais para lento e rápido (escala de potência de 2);
 * os botões dão os valores mais usados. Ao soltar vira um passo só do desfazer. Vale para a prévia e para o MP4.
 */
final class SpeedPanel {
    static final double[] PRESETS = {0.25, 0.5, 0.75, 1, 1.25, 1.5, 2, 3, 4};

    private final EditorApp app;
    private final VBox root = new VBox(14);
    private final Label clipChip = new Label();
    private final Label empty = new Label(t("Escolha um trecho de vídeo ou de som na timeline para mudar a velocidade dele."));
    private final VBox group = new VBox(10);
    /** Régua em log2: -2 = 0,25×, 0 = 1×, 2 = 4×. */
    final Slider slider = new Slider(-2, 2, 0);
    private final Label value = new Label("1×");
    private final Label length = new Label();
    private final FlowPane presets = new FlowPane(6, 6);
    private String clipId;
    private boolean filling;

    SpeedPanel(EditorApp app) {
        this.app = app;
        Label title = new Label(t("VELOCIDADE"));
        title.getStyleClass().add("titulo-secao");
        clipChip.getStyleClass().add("chip-trecho");
        HBox head = new HBox(8, title, clipChip);
        head.setAlignment(Pos.CENTER_LEFT);

        Label name = new Label(t("Velocidade"));
        name.getStyleClass().add("titulo-grupo");
        value.getStyleClass().add("valor");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox top = new HBox(8, name, sp, value);
        top.setAlignment(Pos.CENTER_LEFT);
        slider.setFocusTraversable(false);
        slider.setMaxWidth(Double.MAX_VALUE);
        slider.setMajorTickUnit(1);
        slider.setShowTickMarks(true);
        slider.valueProperty().addListener((o, a, b) -> {
            double s = fromSlider(b.doubleValue());
            value.setText(TimelineView.speedLabel(s));
            showLength(s);
            if (!filling && clipId != null && !slider.isValueChanging()) app.setClipSpeed(clipId, s);
        });
        slider.valueChangingProperty().addListener((o, a, b) -> {
            if (!b && !filling && clipId != null) app.setClipSpeed(clipId, fromSlider(slider.getValue()));
        });
        // clique duplo no número volta ao normal
        value.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && clipId != null) app.setClipSpeed(clipId, 1); });
        HBox labels = new HBox(new Label(t("lento")), grow(), new Label("1×"), grow(), new Label(t("rápido")));
        labels.getStyleClass().add("dica");

        for (double p : PRESETS) {
            Button b = new Button(TimelineView.speedLabel(p));
            b.getStyleClass().add("secundario");
            b.setFocusTraversable(false);
            b.setOnAction(e -> { if (clipId != null) app.setClipSpeed(clipId, p); });
            presets.getChildren().add(b);
        }
        length.getStyleClass().add("dica");
        length.setWrapText(true);
        Label note = new Label(t("O som acompanha sem mudar o tom. Vale para a prévia e para o MP4. O áudio separado do vídeo muda junto."));
        note.setWrapText(true);
        note.getStyleClass().add("dica");
        group.getChildren().addAll(new VBox(4, top, slider, labels), presets, length, note);
        group.getStyleClass().add("grupo-config");
        empty.setWrapText(true);
        empty.getStyleClass().add("dica");
        root.getChildren().addAll(head, empty, group);
        root.setPadding(new Insets(12));
    }

    private static Region grow() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    /** Da régua para a velocidade, arredondada em 0,05 (e grudando nos valores dos botões). */
    static double fromSlider(double v) {
        double s = Math.pow(2, v);
        for (double p : PRESETS) if (Math.abs(s - p) < 0.03) return p;
        return Math.max(Project.Clip.MIN_SPEED, Math.min(Project.Clip.MAX_SPEED, Math.round(s * 20) / 20.0));
    }

    static double toSlider(double s) { return Math.log(s) / Math.log(2); }

    private void showLength(double s) {
        Project.Clip c = clipId == null || app.project == null ? null : app.project.clip(clipId);
        if (c == null) { length.setText(""); return; }
        length.setText(t("Na timeline: {0} (no original: {1})", Main.fmt(Math.round(c.sourceSpanMs() / s)), Main.fmt(c.sourceSpanMs())));
    }

    Node node() { return root; }

    /** Pode mudar a velocidade deste trecho? (vídeo e som; texto e imagem não). */
    static boolean accepts(Project p, Project.Clip c) {
        if (c == null || p == null || c.isText() || c.mediaId == null) return false;
        Project.Media m = p.media(c.mediaId);
        return m != null && !MediaPaths.isImage(m.path);
    }

    void show(Project.Clip c) {
        boolean has = accepts(app.project, c);
        clipId = has ? c.id : null;
        empty.setVisible(!has); empty.setManaged(!has);
        group.setVisible(has); group.setManaged(has);
        clipChip.setVisible(has);
        if (!has) return;
        int many = app.targets(c.id, o -> true).size();
        clipChip.setText(many > 1 ? com.emgn.newzeditor.Idioma.n(many, "1 item escolhido", "{0} itens escolhidos") : c.id);
        filling = true;
        slider.setValue(toSlider(c.speed()));
        value.setText(TimelineView.speedLabel(c.speed()));
        showLength(c.speed());
        filling = false;
    }
}
