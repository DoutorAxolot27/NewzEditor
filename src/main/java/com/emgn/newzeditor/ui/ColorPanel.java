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
 * Painel "Ajustar cores" do trecho de vídeo ou imagem escolhido (como no Clipchamp): exposição, contraste,
 * saturação, temperatura e transparência, os filtros (v10: desfoque, amarelar, mudar a cor e botões prontos) e "Redefinir". Enquanto arrasta, a prévia muda na hora;
 * ao soltar vira um passo só do desfazer. Vale para a prévia e para o MP4.
 */
final class ColorPanel {
    private final EditorApp app;
    private final VBox root = new VBox(14);
    private final Label clipChip = new Label();
    private final Label empty = new Label(t("Escolha um trecho de vídeo ou imagem na timeline para ajustar as cores dele."));
    private final VBox group = new VBox(10);
    final Slider exposure = slider(-100), contrast = slider(-100), saturation = slider(-100), temperature = slider(-100), transparency = slider(0);
    /** Filtros (v10). */
    final Slider blur = slider(0), sepia = slider(0), hue = slider(-180, 180);
    final Button reset = new Button(t("Redefinir"));
    private String clipId;
    private boolean filling;

    ColorPanel(EditorApp app) {
        this.app = app;
        Label title = new Label(t("AJUSTAR CORES"));
        title.getStyleClass().add("titulo-secao");
        clipChip.getStyleClass().add("chip-trecho");
        HBox head = new HBox(8, title, clipChip);
        head.setAlignment(Pos.CENTER_LEFT);
        group.getChildren().addAll(
                row(t("Exposição"), exposure), row(t("Contraste"), contrast), row(t("Saturação"), saturation),
                row(t("Temperatura (esquentar / esfriar)"), temperature), row(t("Transparência"), transparency));
        Label filters = new Label(t("FILTROS"));
        filters.getStyleClass().add("titulo-secao");
        javafx.scene.layout.FlowPane presets = new javafx.scene.layout.FlowPane(6, 6,
                preset(t("Esquentar"), a -> a.temperature = 45),
                preset(t("Amarelar"), a -> { a.sepia = 70; a.temperature = 15; }),
                preset(t("Desfocar"), a -> a.blur = 40),
                preset(t("Preto e branco"), a -> a.saturation = -100),
                preset(t("Frio"), a -> a.temperature = -45));
        group.getChildren().addAll(filters, presets,
                row(t("Desfoque"), blur), row(t("Amarelar (foto antiga)"), sepia), row(t("Mudar a cor"), hue));
        reset.getStyleClass().add("secundario");
        reset.setMaxWidth(Double.MAX_VALUE);
        reset.setFocusTraversable(false);
        reset.setOnAction(e -> { if (clipId != null) app.setClipColor(clipId, null); });
        Label note = new Label(t("Vale para a prévia e para o MP4. Na faixa principal, a transparência escurece até o preto."));
        note.setWrapText(true);
        note.getStyleClass().add("dica");
        group.getChildren().addAll(reset, note);
        group.getStyleClass().add("grupo-config");
        empty.setWrapText(true);
        empty.getStyleClass().add("dica");
        root.getChildren().addAll(head, empty, group);
        root.setPadding(new Insets(12));
    }

    private static Slider slider(double min) { return slider(min, 100); }

    private static Slider slider(double min, double max) {
        Slider s = new Slider(min, max, 0);
        s.setFocusTraversable(false);
        s.setMaxWidth(Double.MAX_VALUE);
        return s;
    }

    private Node row(String name, Slider s) {
        Label l = new Label(name);
        l.getStyleClass().add("titulo-grupo");
        Label v = new Label("0");
        v.getStyleClass().add("valor");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox top = new HBox(8, l, sp, v);
        top.setAlignment(Pos.CENTER_LEFT);
        s.valueProperty().addListener((o, a, b) -> {
            v.setText(String.valueOf(Math.round(b.doubleValue())));
            if (filling || clipId == null) return;
            if (s.isValueChanging()) app.previewClipColor(clipId, current()); // muda a prévia na hora, sem gravar
            else app.setClipColor(clipId, current());
        });
        s.valueChangingProperty().addListener((o, a, b) -> { if (!b && !filling && clipId != null) app.setClipColor(clipId, current()); });
        // clique duplo no número volta ao 0
        v.setOnMouseClicked(e -> { if (e.getClickCount() == 2) s.setValue(0); });
        return new VBox(4, top, s);
    }

    /** Botão de filtro pronto: parte do ajuste atual e muda só o que o filtro mexe (um passo do desfazer). */
    private Button preset(String name, java.util.function.Consumer<Project.ColorAdjust> change) {
        Button b = new Button(name);
        b.getStyleClass().add("secundario");
        b.setFocusTraversable(false);
        b.setOnAction(e -> {
            if (clipId == null) return;
            Project.ColorAdjust a = current();
            if (a == null) a = new Project.ColorAdjust();
            change.accept(a);
            app.setClipColor(clipId, a.isNeutral() ? null : a);
        });
        return b;
    }

    /** O ajuste que está nas réguas agora (null = nenhum). */
    Project.ColorAdjust current() {
        Project.ColorAdjust c = new Project.ColorAdjust();
        c.exposure = Math.round(exposure.getValue());
        c.contrast = Math.round(contrast.getValue());
        c.saturation = Math.round(saturation.getValue());
        c.temperature = Math.round(temperature.getValue());
        c.transparency = Math.round(transparency.getValue());
        c.blur = Math.round(blur.getValue());
        c.sepia = Math.round(sepia.getValue());
        c.hue = Math.round(hue.getValue());
        return c.isNeutral() ? null : c;
    }

    Node node() { return root; }

    /** Mostra o trecho escolhido (só vídeo e imagem têm cores). */
    void show(Project.Clip c) {
        boolean has = c != null && app.project != null && app.project.kindOf(c) == Project.TrackKind.VIDEO;
        clipId = has ? c.id : null;
        empty.setVisible(!has); empty.setManaged(!has);
        group.setVisible(has); group.setManaged(has);
        clipChip.setVisible(has);
        if (!has) return;
        int many = app.targets(c.id, o -> true).size();
        clipChip.setText(many > 1 ? com.emgn.newzeditor.Idioma.n(many, "1 item escolhido", "{0} itens escolhidos") : c.id);
        filling = true;
        Project.ColorAdjust a = c.color == null ? new Project.ColorAdjust() : c.color;
        exposure.setValue(a.exposure);
        contrast.setValue(a.contrast);
        saturation.setValue(a.saturation);
        temperature.setValue(a.temperature);
        transparency.setValue(a.transparency);
        blur.setValue(a.blur);
        sepia.setValue(a.sepia);
        hue.setValue(a.hue);
        reset.setDisable(c.color == null || c.color.isNeutral());
        filling = false;
    }
}
