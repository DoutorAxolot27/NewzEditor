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
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.ObjDoubleConsumer;
import java.util.function.ToDoubleFunction;

/**
 * Painel "Ajustar cores" do trecho de vídeo ou imagem escolhido (como no Clipchamp): exposição, contraste,
 * saturação, temperatura e transparência, os filtros (v10: desfoque, amarelar, mudar a cor e botões prontos) e "Redefinir". Enquanto arrasta, a prévia muda na hora;
 * ao soltar vira um passo só do desfazer. Vale para a prévia e para o MP4. Com vários itens escolhidos, cada régua muda só o
 * ajuste dela em todos (os outros ajustes de cada um ficam como estão), e o que está diferente entre eles aparece com ≠.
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
    final Button reset = new Button(t("Redefinir tudo"));
    private final Label different = Adjust.notice();
    /** Uma régua: o valor na tela e o campo dela no ajuste. */
    private record Knob(Slider slider, Label value, ToDoubleFunction<Project.ColorAdjust> get) {}
    private final List<Knob> knobs = new ArrayList<>();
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
                different,
                row(t("Exposição"), exposure, a -> a.exposure, (a, v) -> a.exposure = v),
                row(t("Contraste"), contrast, a -> a.contrast, (a, v) -> a.contrast = v),
                row(t("Saturação"), saturation, a -> a.saturation, (a, v) -> a.saturation = v),
                row(t("Temperatura (esquentar / esfriar)"), temperature, a -> a.temperature, (a, v) -> a.temperature = v),
                row(t("Transparência"), transparency, a -> a.transparency, (a, v) -> a.transparency = v));
        Label filters = new Label(t("FILTROS"));
        filters.getStyleClass().add("titulo-secao");
        javafx.scene.layout.FlowPane presets = new javafx.scene.layout.FlowPane(6, 6,
                preset(t("Esquentar"), a -> a.temperature = 45),
                preset(t("Amarelar"), a -> { a.sepia = 70; a.temperature = 15; }),
                preset(t("Desfocar"), a -> a.blur = 40),
                preset(t("Preto e branco"), a -> a.saturation = -100),
                preset(t("Frio"), a -> a.temperature = -45));
        group.getChildren().addAll(filters, presets,
                row(t("Desfoque"), blur, a -> a.blur, (a, v) -> a.blur = v),
                row(t("Amarelar (foto antiga)"), sepia, a -> a.sepia, (a, v) -> a.sepia = v),
                row(t("Mudar a cor"), hue, a -> a.hue, (a, v) -> a.hue = v));
        reset.getStyleClass().add("secundario");
        reset.setMaxWidth(Double.MAX_VALUE);
        reset.setFocusTraversable(false);
        reset.setGraphic(Icons.icon(Icons.REPLAY));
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

    private Node row(String name, Slider s, ToDoubleFunction<Project.ColorAdjust> get, ObjDoubleConsumer<Project.ColorAdjust> set) {
        Label v = new Label("0");
        knobs.add(new Knob(s, v, get));
        Runnable zero = () -> { if (clipId != null) app.changeClipColor(clipId, a -> set.accept(a, 0)); };
        boolean[] moved = {false};
        s.valueProperty().addListener((o, a, b) -> {
            v.setText(text(b.doubleValue()));
            if (filling || clipId == null) return;
            Adjust.same(v, s); // a partir daqui todos os escolhidos ficam iguais
            Consumer<Project.ColorAdjust> change = c -> set.accept(c, Math.round(s.getValue()));
            if (s.isValueChanging()) { moved[0] = true; app.previewClipColor(clipId, change); } // muda a prévia na hora, sem gravar
            else app.changeClipColor(clipId, change);
        });
        s.valueChangingProperty().addListener((o, a, b) -> {
            if (b) { moved[0] = false; return; }
            // só encostar no botão da régua, sem arrastar, não muda nada
            if (moved[0] && !filling && clipId != null) app.changeClipColor(clipId, c -> set.accept(c, Math.round(s.getValue())));
        });
        // clique duplo no número volta ao 0
        v.setOnMouseClicked(e -> { if (e.getClickCount() == 2) zero.run(); });
        return new VBox(4, Adjust.head(name, v, Adjust.reset(s, 0, "0", zero)), s);
    }

    private static String text(double v) { return String.valueOf(Math.round(v)); }

    /** Botão de filtro pronto: muda só o que o filtro mexe, em cada um dos escolhidos (um passo do desfazer). */
    private Button preset(String name, Consumer<Project.ColorAdjust> change) {
        Button b = new Button(name);
        b.getStyleClass().add("secundario");
        b.setFocusTraversable(false);
        b.setOnAction(e -> { if (clipId != null) app.changeClipColor(clipId, change); });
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

    /** Para o autoteste: o que está escrito no valor desta régua. */
    String valueForTest(Slider s) { return knobs.stream().filter(k -> k.slider == s).findFirst().orElseThrow().value.getText(); }

    /** Mostra o trecho escolhido (só vídeo e imagem têm cores). */
    void show(Project.Clip c) {
        boolean has = c != null && app.project != null && app.project.kindOf(c) == Project.TrackKind.VIDEO;
        clipId = has ? c.id : null;
        empty.setVisible(!has); empty.setManaged(!has);
        group.setVisible(has); group.setManaged(has);
        clipChip.setVisible(has);
        if (!has) return;
        List<Project.Clip> on = app.colorTargets(c.id);
        c = Adjust.shown(c, on);
        clipId = c.id;
        app.nameChip(clipChip, c, on.size());
        filling = true;
        boolean any = false;
        for (Knob k : knobs) {
            k.slider.setValue(k.get.applyAsDouble(of(c)));
            any |= Adjust.show(k.value, k.slider, on.stream().mapToDouble(o -> k.get.applyAsDouble(of(o))).toArray(), ColorPanel::text);
        }
        Adjust.notice(different, any, on.size());
        reset.setDisable(on.stream().allMatch(o -> of(o).isNeutral()));
        filling = false;
    }

    private static Project.ColorAdjust of(Project.Clip c) { return c.color == null ? new Project.ColorAdjust() : c.color; }
}
