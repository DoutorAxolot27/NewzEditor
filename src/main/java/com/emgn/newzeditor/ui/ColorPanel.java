package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.model.Project;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.ObjDoubleConsumer;
import java.util.function.ToDoubleFunction;

/**
 * Painel "Ajustar cores". Em cima, em que ele mexe: no trecho escolhido (ou em todos os escolhidos) ou no <b>vídeo todo</b>
 * (v15), que vale para todos os trechos da principal sem cor própria. No trecho, as réguas mostram a cor que aparece nele, e
 * mexer numa cria a cor própria dele a partir da do vídeo. Enquanto arrasta, a prévia muda na hora; ao soltar vira um passo só
 * do desfazer. Com vários itens escolhidos, cada régua muda só o ajuste dela em todos, e o que está diferente aparece com ≠.
 */
final class ColorPanel {
    private final EditorApp app;
    private final VBox root = new VBox(14);
    private final Label clipChip = new Label();
    private final VBox group = new VBox(10);
    /** Em que o painel mexe. */
    final ToggleButton oneClip = new ToggleButton(t("Este trecho")), wholeVideo = new ToggleButton(t("Vídeo todo"));
    final Slider exposure = slider(-100), contrast = slider(-100), saturation = slider(-100), temperature = slider(-100), transparency = slider(0);
    /** Filtros (v10). */
    final Slider blur = slider(0), sepia = slider(0), hue = slider(-180, 180);
    /** Cores mais completas (v15). */
    final Slider vibrance = slider(-100), shadows = slider(-100), highlights = slider(-100), tint = slider(-100), sharpness = slider(0), vignette = slider(0);
    final CheckBox inherit = new CheckBox(t("Usar a cor do vídeo todo"));
    final Button reset = new Button(t("Redefinir tudo")), spread = new Button(t("Usar esta cor no vídeo todo")), all = new Button();
    final Button copy = new Button(t("Copiar")), paste = new Button(t("Colar")), without = new Button(t("Ver sem a cor")), save = new Button(t("Salvar esta cor…"));
    final FlowPane saved = new FlowPane(6, 6);
    private final Label different = Adjust.notice(), scope = hint();
    /** O que é de cada trecho e não do vídeo todo (transparência e desfoque). */
    private final List<Node> clipOnly = new ArrayList<>();
    /** Uma régua: o valor na tela e o campo dela no ajuste. */
    private record Knob(Slider slider, Label value, ToDoubleFunction<Project.ColorAdjust> get) {}
    private final List<Knob> knobs = new ArrayList<>();
    private String clipId;
    /** O trecho mostrado da última vez: escolher outro volta para "Este trecho" (ninguém muda o vídeo todo sem querer). */
    private String lastId;
    private boolean filling;

    ColorPanel(EditorApp app) {
        this.app = app;
        Label title = section(t("AJUSTAR CORES"));
        clipChip.getStyleClass().add("chip-trecho");
        HBox head = new HBox(8, title, clipChip);
        head.setAlignment(Pos.CENTER_LEFT);
        ToggleGroup scopes = new ToggleGroup();
        for (ToggleButton b : List.of(oneClip, wholeVideo)) {
            b.setToggleGroup(scopes);
            b.setFocusTraversable(false);
            b.setMaxWidth(Double.MAX_VALUE);
            b.setMinWidth(0);
            HBox.setHgrow(b, javafx.scene.layout.Priority.ALWAYS);
            b.setOnAction(e -> { b.setSelected(true); refresh(); });
        }
        oneClip.setTooltip(new Tooltip(t("As cores só do trecho escolhido (ou de todos os escolhidos)")));
        wholeVideo.setTooltip(new Tooltip(t("Uma cor só para o vídeo inteiro: vale para todos os trechos que não têm cor própria")));
        HBox which = new HBox(2, oneClip, wholeVideo);
        which.getStyleClass().add("segmentos");

        inherit.setFocusTraversable(false);
        inherit.setWrapText(true);
        inherit.setOnAction(e -> { if (clipId != null) app.inheritVideoColor(clipId, inherit.isSelected()); });
        for (Button b : List.of(copy, paste, without, save, spread, all, reset)) { b.getStyleClass().add("secundario"); b.setFocusTraversable(false); }
        copy.setGraphic(Icons.icon(Icons.COPY));
        copy.setOnAction(e -> app.copyColor(shown()));
        paste.setOnAction(e -> app.pasteColor(target()));
        without.setTooltip(new Tooltip(t("Segure para ver a imagem sem nenhuma cor; solte para voltar")));
        without.setOnMousePressed(e -> app.hideColors(true));
        without.setOnMouseReleased(e -> app.hideColors(false));
        FlowPane tools = new FlowPane(6, 6, copy, paste, without);
        for (Button b : List.of(spread, all, reset)) { b.setMaxWidth(Double.MAX_VALUE); b.setWrapText(true); }
        all.setOnAction(e -> app.dropOwnColors());

        save.setTooltip(new Tooltip(t("Guardar com um nome, para usar em qualquer vídeo com um clique")));
        save.setOnAction(e -> app.saveColor(shown()));
        FlowPane presets = new FlowPane(6, 6,
                preset(t("Esquentar"), a -> a.temperature = 45),
                preset(t("Amarelar"), a -> { a.sepia = 70; a.temperature = 15; }),
                only(preset(t("Desfocar"), a -> a.blur = 40)),
                preset(t("Preto e branco"), a -> a.saturation = -100),
                preset(t("Frio"), a -> a.temperature = -45));
        group.getChildren().addAll(which, different, scope, inherit, all, tools,
                section(t("MINHAS CORES")), saved,
                section(t("LUZ")),
                row(t("Exposição"), exposure, a -> a.exposure, (a, v) -> a.exposure = v),
                row(t("Contraste"), contrast, a -> a.contrast, (a, v) -> a.contrast = v),
                row(t("Sombras (só o escuro)"), shadows, a -> a.shadows, (a, v) -> a.shadows = v),
                row(t("Realces (só o claro)"), highlights, a -> a.highlights, (a, v) -> a.highlights = v),
                section(t("COR")),
                row(t("Saturação"), saturation, a -> a.saturation, (a, v) -> a.saturation = v),
                row(t("Vibração (só o apagado)"), vibrance, a -> a.vibrance, (a, v) -> a.vibrance = v),
                row(t("Temperatura (esquentar / esfriar)"), temperature, a -> a.temperature, (a, v) -> a.temperature = v),
                row(t("Matiz (verde / magenta)"), tint, a -> a.tint, (a, v) -> a.tint = v),
                section(t("ACABAMENTO")),
                row(t("Nitidez"), sharpness, a -> a.sharpness, (a, v) -> a.sharpness = v),
                row(t("Vinheta (cantos escuros)"), vignette, a -> a.vignette, (a, v) -> a.vignette = v),
                only(row(t("Transparência"), transparency, a -> a.transparency, (a, v) -> a.transparency = v)),
                section(t("FILTROS")), presets,
                only(row(t("Desfoque"), blur, a -> a.blur, (a, v) -> a.blur = v)),
                row(t("Amarelar (foto antiga)"), sepia, a -> a.sepia, (a, v) -> a.sepia = v),
                row(t("Mudar a cor"), hue, a -> a.hue, (a, v) -> a.hue = v));
        spread.setTooltip(new Tooltip(t("A cor deste trecho vira a do vídeo todo; os trechos com a mesma cor passam a seguir a do vídeo")));
        spread.setOnAction(e -> { if (clipId != null) app.clipColorToVideo(clipId); });
        reset.setGraphic(Icons.icon(Icons.REPLAY));
        reset.setOnAction(e -> { if (whole()) app.setVideoColor(null); else if (clipId != null) app.setClipColor(clipId, null); });
        Label note = hint();
        note.setText(t("Vale para a prévia e para o MP4. Na faixa principal, a transparência escurece até o preto."));
        group.getChildren().addAll(spread, reset, only(note));
        group.getStyleClass().add("grupo-config");
        root.getChildren().addAll(head, group);
        root.setPadding(new Insets(12));
        refreshSaved();
    }

    private static Label section(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("titulo-secao");
        return l;
    }

    private static Label hint() {
        Label l = new Label();
        l.setWrapText(true);
        l.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        l.getStyleClass().add("dica");
        return l;
    }

    private <N extends Node> N only(N n) { clipOnly.add(n); return n; }

    private static Slider slider(double min) { return slider(min, 100); }

    private static Slider slider(double min, double max) {
        Slider s = new Slider(min, max, 0);
        s.setFocusTraversable(false);
        s.setMaxWidth(Double.MAX_VALUE);
        return s;
    }

    /** Mexendo no vídeo todo (e não num trecho)? */
    /** As dicas que mostram a tecla: só depois que os atalhos existem (os painéis são criados antes). */
    void keyTips() {
        copy.setTooltip(app.keys.tip(t("Copiar só a cor"), "Copiar a cor"));
        paste.setTooltip(app.keys.tip(t("Colar só a cor (nos itens escolhidos ou no vídeo todo)"), "Colar a cor"));
    }

    boolean whole() { return wholeVideo.isSelected(); }

    private boolean ready() { return !filling && app.project != null && (whole() || clipId != null); }

    /** Onde o que foi escolhido entra: o trecho, ou null = o vídeo todo. */
    private String target() { return whole() ? null : clipId; }

    private void change(Consumer<Project.ColorAdjust> c) { if (whole()) app.changeVideoColor(c); else app.changeClipColor(clipId, c); }

    private Node row(String name, Slider s, ToDoubleFunction<Project.ColorAdjust> get, ObjDoubleConsumer<Project.ColorAdjust> set) {
        Label v = new Label("0");
        knobs.add(new Knob(s, v, get));
        java.util.function.DoubleSupplier normal = () -> {
            Project.Clip c = whole() || clipId == null || app.project == null ? null : app.project.clip(clipId);
            return c != null && app.project.takesVideoColor(c) ? get.applyAsDouble(app.project.color) : 0;
        };
        Runnable back = () -> { if (ready()) change(a -> set.accept(a, normal.getAsDouble())); };
        boolean[] moved = {false};
        s.valueProperty().addListener((o, a, b) -> {
            v.setText(text(b.doubleValue()));
            if (!ready()) return;
            Adjust.same(v, s); // a partir daqui todos os escolhidos ficam iguais
            Consumer<Project.ColorAdjust> change = c -> set.accept(c, Math.round(s.getValue()));
            if (!s.isValueChanging()) { change(change); return; }
            moved[0] = true; // muda a prévia na hora, sem gravar
            if (whole()) app.previewVideoColor(change); else app.previewClipColor(clipId, change);
        });
        s.valueChangingProperty().addListener((o, a, b) -> {
            if (b) { moved[0] = false; return; }
            // só encostar no botão da régua, sem arrastar, não muda nada
            if (moved[0] && ready()) change(c -> set.accept(c, Math.round(s.getValue())));
        });
        // clique duplo no número volta ao normal
        v.setOnMouseClicked(e -> { if (e.getClickCount() == 2) back.run(); });
        return new VBox(4, Adjust.head(name, v, Adjust.reset(s, normal, ColorPanel::text, back)), s);
    }

    private static String text(double v) { return String.valueOf(Math.round(v)); }

    /** Botão de filtro pronto: muda só o que o filtro mexe, em cada um dos escolhidos (um passo do desfazer). */
    private Button preset(String name, Consumer<Project.ColorAdjust> change) {
        Button b = new Button(name);
        b.getStyleClass().add("secundario");
        b.setFocusTraversable(false);
        b.setOnAction(e -> { if (ready()) change(change); });
        return b;
    }

    /** As cores guardadas com nome: um botão para cada, com o ✕ de apagar. */
    void refreshSaved() {
        saved.getChildren().clear();
        for (com.emgn.newzeditor.io.SavedColors.Saved s : app.savedColors.all()) {
            Button use = new Button(s.name()), drop = new Button("✕");
            use.setTooltip(new Tooltip(t("Usar esta cor") + "\n" + summary(s.color())));
            use.setOnAction(e -> { if (ready()) app.useColor(target(), s.color(), s.name()); });
            use.setMaxWidth(190);
            drop.setTooltip(new Tooltip(t("Apagar {0} das minhas cores (os vídeos que já usam não mudam)", s.name())));
            drop.setAccessibleText(drop.getTooltip().getText());
            drop.setOnAction(e -> app.forgetColor(s.name()));
            for (Button b : List.of(use, drop)) { b.getStyleClass().add("secundario"); b.setFocusTraversable(false); }
            drop.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
            HBox one = new HBox(1, use, drop);
            one.setAlignment(Pos.CENTER_LEFT);
            saved.getChildren().add(one);
        }
        saved.getChildren().add(save);
    }

    /** "Saturação 15, Contraste 10". */
    private String summary(Project.ColorAdjust c) {
        String[] names = {t("Exposição"), t("Contraste"), t("Sombras"), t("Realces"), t("Saturação"), t("Vibração"), t("Temperatura"), t("Matiz"), t("Nitidez"), t("Vinheta"), t("Amarelar"), t("Mudar a cor")};
        double[] v = {c.exposure, c.contrast, c.shadows, c.highlights, c.saturation, c.vibrance, c.temperature, c.tint, c.sharpness, c.vignette, c.sepia, c.hue};
        List<String> out = new ArrayList<>();
        for (int i = 0; i < v.length; i++) if (v[i] != 0) out.add(names[i] + " " + text(v[i]));
        return String.join(", ", out);
    }

    /** A cor que o painel mostra: a do vídeo todo ou a que aparece no trecho (sem ajuste = tudo no 0). */
    private Project.ColorAdjust shown() {
        if (app.project == null) return new Project.ColorAdjust();
        Project.Clip c = whole() || clipId == null ? null : app.project.clip(clipId);
        return c == null ? or0(app.project.color) : of(c);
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
        c.vibrance = Math.round(vibrance.getValue());
        c.shadows = Math.round(shadows.getValue());
        c.highlights = Math.round(highlights.getValue());
        c.tint = Math.round(tint.getValue());
        c.sharpness = Math.round(sharpness.getValue());
        c.vignette = Math.round(vignette.getValue());
        return c.isNeutral() ? null : c;
    }

    Node node() { return root; }

    /** Para o autoteste: o que está escrito no valor desta régua. */
    String valueForTest(Slider s) { return knobs.stream().filter(k -> k.slider == s).findFirst().orElseThrow().value.getText(); }

    private void refresh() { show(clipId == null || app.project == null ? null : app.project.clip(clipId)); }

    /** Mostra o trecho escolhido (só vídeo e imagem têm cores); sem nenhum, a cor do vídeo todo. */
    void show(Project.Clip c) {
        boolean has = c != null && app.project != null && app.project.kindOf(c) == Project.TrackKind.VIDEO;
        List<Project.Clip> on = has ? app.colorTargets(c.id) : List.of();
        if (has) c = Adjust.shown(c, on);
        clipId = has ? c.id : null;
        oneClip.setDisable(!has);
        if (!has) wholeVideo.setSelected(true);
        else if (!clipId.equals(lastId)) oneClip.setSelected(true);
        lastId = clipId;
        Adjust.see(group, app.project != null);
        boolean whole = whole();
        Adjust.see(clipChip, has && !whole);
        if (app.project == null) return;
        if (has) app.nameChip(clipChip, c, app.items(on));
        for (Node n : clipOnly) Adjust.see(n, !whole);
        Project p = app.project;
        filling = true;
        boolean any = false;
        Project.ColorAdjust now = shown();
        for (Knob k : knobs) {
            k.slider.setValue(k.get.applyAsDouble(now));
            double[] v = whole ? new double[]{k.get.applyAsDouble(now)} : on.stream().mapToDouble(o -> k.get.applyAsDouble(of(o))).toArray();
            any |= Adjust.show(k.value, k.slider, v, ColorPanel::text);
            Adjust.look(k.slider);
        }
        Adjust.notice(different, any, on.size());

        boolean colored = p.color != null && !p.color.isNeutral();
        List<Project.Clip> video = p.allClips().stream().filter(p::ofMainVideo).toList();
        long own = video.stream().filter(o -> ownColor(o)).count();
        List<Project.Clip> mine = on.stream().filter(p::ofMainVideo).toList();
        Adjust.see(inherit, !whole && colored && !mine.isEmpty());
        inherit.setSelected(!mine.isEmpty() && mine.stream().noneMatch(ColorPanel::ownColor));
        Adjust.see(scope, whole);
        scope.setText(own == 0 ? t("Vale para todos os trechos do vídeo, e para os zooms e desfoques feitos com cópia dele.")
                : com.emgn.newzeditor.Idioma.n(own, "Vale para o vídeo todo, menos 1 trecho que tem cor própria.", "Vale para o vídeo todo, menos {0} trechos que têm cor própria."));
        Adjust.see(all, whole && own > 0);
        all.setText(com.emgn.newzeditor.Idioma.n(own, "Usar a cor do vídeo nesse trecho também", "Usar a cor do vídeo nesses {0} trechos também"));
        Adjust.see(spread, !whole && has && p.ofMainVideo(c) && of(c).hasLook() && ownColor(c));
        paste.setDisable(app.copiedColor == null);
        save.setDisable(!now.hasLook());
        without.setDisable(!colored && p.allClips().stream().noneMatch(o -> o.color != null && o.color.hasLook()));
        reset.setDisable(whole ? !colored : on.stream().allMatch(o -> o.color == null && o.skipVideoColor == null));
        filling = false;
    }

    /** O trecho não segue a cor do vídeo todo (tem a dele, ou foi pedido sem cor)? */
    static boolean ownColor(Project.Clip o) { return o.skipVideoColor != null || o.color != null && o.color.hasLook(); }

    private static Project.ColorAdjust or0(Project.ColorAdjust c) { return c == null ? new Project.ColorAdjust() : c; }

    /** A cor que aparece no trecho (a dele ou a do vídeo todo). */
    private Project.ColorAdjust of(Project.Clip c) { return or0(app.project.colorOf(c)); }
}
