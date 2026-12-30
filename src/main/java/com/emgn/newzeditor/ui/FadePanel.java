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

import java.util.List;
import java.util.function.LongConsumer;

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
    private final Label different = Adjust.notice();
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
        group.getChildren().addAll(different, row(t("Fade de entrada"), fadeIn, fadeInText, ms -> app.changeClipFades(clipId, ms, null)),
                row(t("Fade de saída"), fadeOut, fadeOutText, ms -> app.changeClipFades(clipId, null, ms)), hint);
        group.getStyleClass().add("grupo-config");
        root.getChildren().addAll(head, empty, group);
        root.setPadding(new Insets(12));
    }

    /** Nome, valor, ↺ e régua; grava um passo do desfazer ao soltar, e só o fade dela. */
    private VBox row(String name, Slider s, Label value, LongConsumer apply) {
        s.setFocusTraversable(false);
        s.setBlockIncrement(0.1);
        boolean[] moved = {false};
        s.setMaxWidth(Double.MAX_VALUE);
        s.valueProperty().addListener((o, a, b) -> {
            value.setText(secs(b.doubleValue()));
            if (filling || clipId == null) return;
            Adjust.same(value, s);
            if (s.isValueChanging()) moved[0] = true; else apply.accept(ms(s));
        });
        s.valueChangingProperty().addListener((o, a, b) -> {
            if (b) { moved[0] = false; return; }
            if (moved[0] && !filling && clipId != null) apply.accept(ms(s));
        });
        return new VBox(4, Adjust.head(name, value, Adjust.reset(s, 0, secs(0), () -> { if (clipId != null) apply.accept(0); })), s);
    }

    private static String secs(double v) {
        return String.format(java.util.Locale.getDefault(), "%.1f s", v);
    }

    private static double longest(Project.Clip c) { return Math.max(0.1, Math.min(10, c.durationMs() / 1000.0)); }

    private static long ms(Slider s) { return Math.round(s.getValue() * 1000); }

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
        List<Project.Clip> on = app.targets(c.id, o -> true);
        c = Adjust.shown(c, on);
        clipId = c.id;
        app.nameChip(clipChip, c, app.items(on));
        filling = true;
        // o desfoque que passa por cima de cortes tem uma cópia por trecho: a entrada é a da primeira, e a saída, a da última
        List<Project.Clip> starts = on.stream().filter(o -> app.wholeBlur(o).get(0) == o).toList();
        List<Project.Clip> ends = on.stream().filter(o -> app.wholeBlur(o).get(app.wholeBlur(o).size() - 1) == o).toList();
        Project.Clip a = Adjust.shown(c, starts), b = Adjust.shown(c, ends);
        fadeIn.setMax(longest(a)); fadeOut.setMax(longest(b));
        fadeIn.setValue(a.fadeIn() / 1000.0); fadeOut.setValue(b.fadeOut() / 1000.0);
        boolean differ = Adjust.show(fadeInText, fadeIn, starts.stream().mapToDouble(o -> o.fadeIn() / 1000.0).toArray(), FadePanel::secs)
                | Adjust.show(fadeOutText, fadeOut, ends.stream().mapToDouble(o -> o.fadeOut() / 1000.0).toArray(), FadePanel::secs);
        Adjust.notice(different, differ, on.size());
        hint.setText(hintFor(c));
        filling = false;
    }
}
