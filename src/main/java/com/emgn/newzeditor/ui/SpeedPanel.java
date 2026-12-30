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
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.List;

/**
 * Painel "Velocidade" do trecho de vídeo ou som escolhido (v6; até 100× na v16): de 0,25× (4 vezes mais lento) a 100×.
 * De 0,25× a 4× a régua anda em passos iguais para lento e rápido (escala de potência de 2) e ocupa dois terços dela; o
 * resto, até 100×, fica no último terço, para perto de 1× continuar fácil de acertar. Os botões dão os valores mais
 * usados. Ao soltar vira um passo só do desfazer. Vale para a prévia e para o MP4.
 */
final class SpeedPanel {
    static final double[] PRESETS = {0.25, 0.5, 0.75, 1, 1.25, 1.5, 2, 3, 4, 5, 10, 20, 50, 100};
    /** Valores escritos embaixo da régua, cada um no lugar dele. */
    private static final double[] MARKS = {0.25, 1, 4, 20, 100};

    private final EditorApp app;
    private final VBox root = new VBox(14);
    private final Label clipChip = new Label();
    private final Label empty = new Label(t("Escolha um trecho de vídeo ou de som na timeline para mudar a velocidade dele."));
    private final VBox group = new VBox(10);
    /** Régua: -2 = 0,25×, 0 = 1×, 2 = 4×, 3 = 20×, 4 = 100× ({@link #toSlider}). */
    final Slider slider = new Slider(-2, 4, 0);
    private final Label value = new Label("1×");
    private final Label length = new Label();
    /** Aparece acima de 10×: o trecho fica mudo. */
    final Label silent = new Label();
    private final Label different = Adjust.notice();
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

        Runnable normal = () -> { if (clipId != null) app.setClipSpeed(clipId, 1); };
        HBox top = Adjust.head(t("Velocidade"), value, Adjust.reset(slider, 0, "1×", normal));
        boolean[] moved = {false};
        slider.setFocusTraversable(false);
        slider.setMaxWidth(Double.MAX_VALUE);
        slider.setMajorTickUnit(1);
        slider.setShowTickMarks(true);
        slider.getProperties().put(FillSliderSkin.FROM_ZERO, true); // a cor sai do 1×, para os dois lados
        slider.valueProperty().addListener((o, a, b) -> {
            double s = fromSlider(b.doubleValue());
            value.setText(TimelineView.speedLabel(s));
            showLength(s);
            if (filling || clipId == null) return;
            Adjust.same(value, slider);
            if (slider.isValueChanging()) moved[0] = true; else app.setClipSpeed(clipId, s);
        });
        slider.valueChangingProperty().addListener((o, a, b) -> {
            if (b) { moved[0] = false; return; }
            if (moved[0] && !filling && clipId != null) app.setClipSpeed(clipId, fromSlider(slider.getValue()));
        });
        // clique duplo no número volta ao normal
        value.setOnMouseClicked(e -> { if (e.getClickCount() == 2) normal.run(); });
        Marks labels = new Marks();

        for (double p : PRESETS) {
            Button b = new Button(TimelineView.speedLabel(p));
            b.getStyleClass().add("secundario");
            b.setFocusTraversable(false);
            b.setOnAction(e -> { if (clipId != null) app.setClipSpeed(clipId, p); });
            presets.getChildren().add(b);
        }
        length.getStyleClass().add("dica");
        length.setWrapText(true);
        silent.setText(t("Acima de {0} o trecho fica sem som.", TimelineView.speedLabel(Project.Clip.MAX_SOUND_SPEED)));
        silent.setWrapText(true);
        silent.setMinHeight(Region.USE_PREF_SIZE);
        silent.getStyleClass().add("aviso-diferente");
        Label note = new Label(t("O som acompanha sem mudar o tom. Vale para a prévia e para o MP4. O áudio separado do vídeo muda junto."));
        note.setWrapText(true);
        note.getStyleClass().add("dica");
        group.getChildren().addAll(different, new VBox(4, top, slider, labels), presets, silent, length, note);
        group.getStyleClass().add("grupo-config");
        empty.setWrapText(true);
        empty.getStyleClass().add("dica");
        root.getChildren().addAll(head, empty, group);
        root.setPadding(new Insets(12));
    }

    /** Os valores embaixo da régua, cada um no meio do seu lugar nela (o primeiro e o último encostam nas pontas). */
    private final class Marks extends Region {
        Marks() {
            for (double m : MARKS) {
                Label l = new Label(TimelineView.speedLabel(m));
                l.getStyleClass().add("dica");
                l.setMinWidth(Region.USE_PREF_SIZE);
                getChildren().add(l);
            }
        }

        @Override protected double computePrefHeight(double w) { return getChildren().get(0).prefHeight(-1); }
        @Override protected double computeMinHeight(double w) { return computePrefHeight(w); }
        @Override protected double computePrefWidth(double h) { return 120; }

        @Override protected void layoutChildren() {
            Node thumb = slider.lookup(".thumb");
            double half = thumb == null ? 8 : thumb.getLayoutBounds().getWidth() / 2, wide = getWidth() - 2 * half;
            for (int i = 0; i < MARKS.length; i++) {
                Node l = getChildren().get(i);
                double w = l.prefWidth(-1), at = half + wide * (toSlider(MARKS[i]) - slider.getMin()) / (slider.getMax() - slider.getMin());
                l.resizeRelocate(Math.max(0, Math.min(getWidth() - w, at - w / 2)), 0, w, l.prefHeight(-1));
            }
        }
    }

    /** Da régua para a velocidade, arredondada (em 0,05 até 4×, 0,5 até 10×, 1 até 30×, 5 dali em diante) e grudando nos valores dos botões. */
    static double fromSlider(double v) {
        double s = speedAt(v);
        for (double p : PRESETS) if (Math.abs(s - p) < Math.max(0.03, p > FAST ? p * 0.02 : 0)) return p;
        s = s < FAST ? Math.round(s * 20) / 20.0 : s < 10 ? Math.round(s * 2) / 2.0 : s < 30 ? Math.round(s) : Math.round(s / 5) * 5;
        return Math.max(Project.Clip.MIN_SPEED, Math.min(Project.Clip.MAX_SPEED, s));
    }

    /** Onde a régua muda de passo: até aqui, uma marca é o dobro; dali em diante, cinco vezes. */
    private static final double FAST = 4;

    private static double speedAt(double v) { return v <= 2 ? Math.pow(2, v) : FAST * Math.pow(5, v - 2); }

    /** Da régua para a velocidade, sem arredondar para os passos dela (o arquivo pode ter 1,33×). */
    private static double exact(double v) { return Math.round(speedAt(v) * 1000) / 1000.0; }

    static double toSlider(double s) { return s <= FAST ? Math.log(s) / Math.log(2) : 2 + Math.log(s / FAST) / Math.log(5); }

    private void showLength(double s) {
        Project.Clip c = clipId == null || app.project == null ? null : app.project.clip(clipId);
        boolean one = c != null && app.speedTargets(clipId).size() < 2; // com vários, cada um dura uma coisa
        Adjust.see(length, one);
        Adjust.see(silent, s > Project.Clip.MAX_SOUND_SPEED);
        if (!one) return;
        double most = app.speedLimit(c), real = Math.min(s, Math.max(most, c.speed()));
        length.setText(t("Na timeline: {0} (no original: {1})", Main.fmt(Math.round(c.sourceSpanMs() / real)), Main.fmt(c.sourceSpanMs()))
                + (s > real + 1e-9 ? "\n" + t("Este trecho é curto: vai até {0}.", TimelineView.speedLabel(real)) : ""));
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
        List<Project.Clip> on = app.speedTargets(c.id);
        c = Adjust.shown(c, on);
        clipId = c.id;
        app.nameChip(clipChip, c, app.items(on));
        filling = true;
        slider.setValue(toSlider(c.speed()));
        boolean differ = Adjust.show(value, slider, on.stream().mapToDouble(o -> toSlider(o.speed())).toArray(), v -> TimelineView.speedLabel(exact(v)));
        Adjust.notice(different, differ, on.size());
        showLength(c.speed());
        filling = false;
    }
}
