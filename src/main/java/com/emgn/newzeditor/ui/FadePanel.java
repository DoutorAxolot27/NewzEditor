package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.io.MediaPaths;
import com.emgn.newzeditor.model.Project;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Painel "Fade" do item escolhido (como no Clipchamp): entrada e saída, em segundos, para qualquer item da
 * timeline. Vídeo: a imagem vem do preto (ou do que está embaixo) e o som sobe do zero; imagem e texto: aparecem
 * e somem aos poucos; som: sobe e desce. Grava {@code fadeInMs}/{@code fadeOutMs} (v7) ao soltar a régua.
 */
final class FadePanel {
    private final EditorApp app;
    private final VBox root = new VBox(14);
    private final Label clipChip = new Label();
    private final Label empty = new Label(t("Escolha um item na timeline para pôr fade nele."));
    private final VBox group = new VBox(10);
    /** De 0 a 10 s (ou a duração do item), em segundos na régua. */
    final Slider fadeIn = new Slider(0, 10, 0), fadeOut = new Slider(0, 10, 0);
    private final Label fadeInText = new Label("0 s"), fadeOutText = new Label("0 s");
    private final Label hint = new Label();
    private String clipId;
    private boolean filling;

    FadePanel(EditorApp app) {
        this.app = app;
        Label title = new Label(t("FADE"));
        title.getStyleClass().add("titulo-secao");
        clipChip.getStyleClass().add("chip-trecho");
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        HBox head = new HBox(8, title, clipChip, space);
        head.setAlignment(Pos.CENTER_LEFT);

        empty.setWrapText(true);
        empty.getStyleClass().add("dica");
        hint.setWrapText(true);
        hint.getStyleClass().add("dica");
        Label inTitle = new Label(t("Fade de entrada"));
        inTitle.getStyleClass().add("titulo-grupo");
        Label outTitle = new Label(t("Fade de saída"));
        outTitle.getStyleClass().add("titulo-grupo");
        group.getChildren().addAll(inTitle, row(fadeIn, fadeInText), outTitle, row(fadeOut, fadeOutText), hint);
        group.getStyleClass().add("grupo-config");
        root.getChildren().addAll(head, empty, group);
        root.setPadding(new Insets(12));
    }

    /** Régua e valor; grava um passo do desfazer ao soltar. */
    private HBox row(Slider s, Label value) {
        value.getStyleClass().add("valor");
        value.setMinWidth(44);
        s.setFocusTraversable(false);
        s.setBlockIncrement(0.1);
        HBox.setHgrow(s, Priority.ALWAYS);
        s.setMaxWidth(Double.MAX_VALUE);
        s.valueProperty().addListener((o, a, b) -> {
            value.setText(secs(b.doubleValue()));
            if (!filling && !s.isValueChanging()) apply();
        });
        s.valueChangingProperty().addListener((o, a, b) -> { if (!b && !filling) apply(); });
        HBox row = new HBox(8, s, value);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private static String secs(double v) {
        return String.format(java.util.Locale.getDefault(), "%.1f s", v);
    }

    private void apply() {
        if (clipId == null) return;
        app.setClipFades(clipId, Math.round(fadeIn.getValue() * 1000), Math.round(fadeOut.getValue() * 1000));
    }

    Node node() { return root; }

    /** O que o fade faz neste item (texto da dica). */
    private String hintFor(Project.Clip c) {
        if (c.isText()) return t("O texto aparece aos poucos no começo e some aos poucos no fim.");
        Project.Media m = app.project == null ? null : app.project.media(c.mediaId);
        boolean main = app.project != null && app.project.trackOf(c) != null && app.project.trackOf(c).main;
        if (m != null && MediaPaths.anyLength(m.path))
            return main ? t("A imagem vem do preto no começo e volta ao preto no fim.") : t("A imagem aparece aos poucos no começo e some aos poucos no fim.");
        if (app.project != null && app.project.kindOf(c) == Project.TrackKind.AUDIO)
            return t("O som sobe do zero no começo e desce até o zero no fim.");
        return main ? t("A imagem vem do preto e o som sobe do zero no começo; no fim, os dois somem.")
                : t("O vídeo aparece aos poucos e o som sobe do zero no começo; no fim, os dois somem.");
    }

    /** Mostra o item escolhido (ou o aviso, se nenhum). */
    void show(Project.Clip c) {
        clipId = c == null ? null : c.id;
        boolean has = c != null;
        empty.setVisible(!has); empty.setManaged(!has);
        group.setVisible(has); group.setManaged(has);
        clipChip.setVisible(has);
        if (!has) return;
        int many = app.targets(c.id, o -> true).size();
        clipChip.setText(many > 1 ? com.emgn.newzeditor.Idioma.n(many, "1 item escolhido", "{0} itens escolhidos") : c.id);
        filling = true;
        double max = Math.max(0.1, Math.min(10, c.durationMs() / 1000.0));
        fadeIn.setMax(max); fadeOut.setMax(max);
        fadeIn.setValue(c.fadeIn() / 1000.0); fadeOut.setValue(c.fadeOut() / 1000.0);
        fadeInText.setText(secs(fadeIn.getValue())); fadeOutText.setText(secs(fadeOut.getValue()));
        hint.setText(hintFor(c));
        filling = false;
    }
}
