package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.model.Project;
import javafx.animation.PauseTransition;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Slider;
import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.util.Duration;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Painel "Texto" do texto animado escolhido: conteúdo, fonte, tamanho, cores, posição e animações.
 * Tudo aparece na prévia na hora (enquanto digita ou arrasta); vira um passo do desfazer ao soltar,
 * ao sair da caixa ou depois de uma pausa na digitação.
 */
final class TextPanel {
    private final EditorApp app;
    private final VBox root = new VBox(12);
    private final Label clipChip = new Label();
    private final Label empty = new Label(t("Escolha um texto na timeline, ou clique em Texto (à esquerda) para criar um no cursor."));
    private final VBox body = new VBox(12);
    final TextArea content = new TextArea();
    final ComboBox<String> font = new ComboBox<>();
    final Slider size = new Slider(2, 30, TextRenderer.DEFAULT_SIZE);
    private final Label sizeText = new Label();
    final ColorPicker color = new ColorPicker(Color.WHITE);
    final CheckBox outlineOn = new CheckBox(t("Contorno"));
    final ColorPicker outline = new ColorPicker(Color.BLACK);
    final CheckBox bgOn = new CheckBox(t("Caixa atrás"));
    final ColorPicker bg = new ColorPicker(Color.color(0, 0, 0, 0.6));
    final ToggleButton bold = new ToggleButton("B"), italic = new ToggleButton("I");
    private final ToggleGroup alignGroup = new ToggleGroup();
    final ToggleButton left = new ToggleButton(t("Esquerda")), center = new ToggleButton(t("Centro")), right = new ToggleButton(t("Direita"));
    final Slider x = new Slider(0, 100, 50), y = new Slider(0, 100, 50);
    final ComboBox<String> animIn = new ComboBox<>(), animOut = new ComboBox<>();
    // colorido (v11)
    final CheckBox cycleOn = new CheckBox(t("Colorido (troca de cor sozinho)"));
    final ComboBox<String> cycleMode = new ComboBox<>();
    final ColorPicker cycle1 = new ColorPicker(Color.web("#ff3b3b")), cycle2 = new ColorPicker(Color.web("#3b8bff")), cycle3 = new ColorPicker(Color.web("#ffd93b"));
    final Slider cycleSpeed = new Slider(0.1, 3, Project.ColorCycle.DEFAULT_SPEED);
    private final Label cycleSpeedText = new Label();
    final CheckBox cyclePerLetter = new CheckBox(t("Por letra (uma onda de cor passa pelo texto)"));
    private final VBox cycleBox = new VBox(8);
    private final HBox cycleColors = new HBox(6);
    final Slider inMs = new Slider(100, 2000, 300), outMs = new Slider(100, 2000, 300);
    private final Label inText = new Label(), outText = new Label();
    private String clipId;
    private boolean filling;
    private boolean committing;
    /** Digitando: grava o passo do desfazer depois de uma pausa. */
    private final PauseTransition typing = new PauseTransition(Duration.millis(900));

    /** Tipos de animação, na ordem do menu (o primeiro é "nenhuma"). */
    static final List<String> TYPES = List.of("", "slide-up", "slide-down", "slide-left", "slide-right", "zoom", "pop", "typewriter");

    static String animName(String type) {
        return switch (type) {
            case "slide-up" -> t("Subir");
            case "slide-down" -> t("Descer");
            case "slide-left" -> t("Deslizar para a esquerda");
            case "slide-right" -> t("Deslizar para a direita");
            case "zoom" -> t("Zoom");
            case "pop" -> t("Pop");
            case "typewriter" -> t("Máquina de escrever");
            default -> t("Nenhuma");
        };
    }

    TextPanel(EditorApp app) {
        this.app = app;
        Label title = new Label(t("TEXTO"));
        title.getStyleClass().add("titulo-secao");
        clipChip.getStyleClass().add("chip-trecho");
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        HBox head = new HBox(8, title, clipChip, space);
        head.setAlignment(Pos.CENTER_LEFT);

        // conteúdo: aparece na prévia a cada letra
        content.setPrefRowCount(3);
        content.setWrapText(true);
        content.setPromptText(t("Escreva o texto (Enter quebra a linha)"));
        content.getProperties().put(Shortcuts.PROJECT_UNDO, true); // Ctrl+Z aqui desfaz o projeto (até tirar o texto criado)
        content.textProperty().addListener((o, a, b) -> {
            if (filling || b.isEmpty()) return;
            live(c -> c.text.content = b);
            typing.playFromStart();
        });
        typing.setOnFinished(e -> commit(t("texto")));
        content.focusedProperty().addListener((o, a, b) -> { if (!b) { typing.stop(); commit(t("texto")); } });

        // fonte e tamanho
        font.setItems(FXCollections.observableArrayList(Font.getFamilies().stream().filter(f -> !Theme.onlyForScreen(f)).toList()));
        font.setEditable(true);
        font.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(font, Priority.ALWAYS);
        font.setOnAction(e -> { if (!filling && font.getValue() != null && !font.getValue().isBlank()) change(t("fonte"), c -> c.text.font = font.getValue().trim()); });
        for (ToggleButton b : List.of(bold, italic)) { b.getStyleClass().add("botao-estilo"); b.setFocusTraversable(false); }
        bold.setStyle("-fx-font-weight: bold;");
        italic.setStyle("-fx-font-style: italic;");
        bold.setOnAction(e -> change(t("negrito"), c -> c.text.bold = bold.isSelected() ? Boolean.TRUE : null));
        italic.setOnAction(e -> change(t("itálico"), c -> c.text.italic = italic.isSelected() ? Boolean.TRUE : null));
        HBox fontRow = new HBox(6, font, bold, italic);
        fontRow.setAlignment(Pos.CENTER_LEFT);
        slider(size, sizeText, v -> String.format(Locale.ROOT, "%.0f%%", v), t("tamanho"), (c, v) -> c.text.sizePct = (double) Math.round(v * 10) / 10.0);

        // cores
        color.setOnAction(e -> change(t("cor"), c -> c.text.color = hex(color.getValue())));
        outlineOn.setOnAction(e -> change(t("contorno"), c -> c.text.outlineColor = outlineOn.isSelected() ? hex(outline.getValue()) : null));
        outline.setOnAction(e -> { if (outlineOn.isSelected()) change(t("contorno"), c -> c.text.outlineColor = hex(outline.getValue())); });
        bgOn.setOnAction(e -> change(t("caixa atrás"), c -> c.text.background = bgOn.isSelected() ? hex(bg.getValue()) : null));
        bg.setOnAction(e -> { if (bgOn.isSelected()) change(t("caixa atrás"), c -> c.text.background = hex(bg.getValue())); });
        for (ColorPicker p : List.of(color, outline, bg)) { p.getStyleClass().add("button"); p.setMaxWidth(120); }
        HBox colorRow = new HBox(8, new Label(t("Cor")), color);
        colorRow.setAlignment(Pos.CENTER_LEFT);
        HBox outlineRow = new HBox(8, outlineOn, outline);
        outlineRow.setAlignment(Pos.CENTER_LEFT);
        HBox bgRow = new HBox(8, bgOn, bg);
        bgRow.setAlignment(Pos.CENTER_LEFT);

        // alinhamento e posição
        for (ToggleButton b : List.of(left, center, right)) {
            b.setToggleGroup(alignGroup);
            b.setFocusTraversable(false);
            b.setOnAction(e -> {
                if (!b.isSelected()) { b.setSelected(true); return; } // sempre um escolhido
                String a = b == left ? "left" : b == right ? "right" : null;
                change(t("alinhamento"), c -> c.text.align = a);
            });
        }
        HBox alignRow = new HBox(4, left, center, right);
        Label xText = new Label(), yText = new Label();
        slider(x, xText, v -> Math.round(v) + "%", t("posição"), (c, v) -> c.text.x = pos(v));
        slider(y, yText, v -> Math.round(v) + "%", t("posição"), (c, v) -> c.text.y = pos(v));
        Button top = quick(t("Em cima"), 0.15), middle = quick(t("No meio"), 0.5), bottom = quick(t("Embaixo"), 0.82);
        HBox quickRow = new HBox(4, top, middle, bottom);

        // animações
        for (ComboBox<String> cb : List.of(animIn, animOut)) {
            cb.setItems(FXCollections.observableArrayList(TYPES.stream().map(TextPanel::animName).toList()));
            cb.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(cb, Priority.ALWAYS);
        }
        animIn.setOnAction(e -> { if (!filling) change(t("animação de entrada"), c -> c.animIn = anim(animIn, inMs)); });
        animOut.setOnAction(e -> { if (!filling) change(t("animação de saída"), c -> c.animOut = anim(animOut, outMs)); });
        slider(inMs, inText, v -> String.format(Locale.ROOT, "%.1f s", v / 1000), t("animação de entrada"), (c, v) -> c.animIn = anim(animIn, inMs));
        slider(outMs, outText, v -> String.format(Locale.ROOT, "%.1f s", v / 1000), t("animação de saída"), (c, v) -> c.animOut = anim(animOut, outMs));

        // colorido: o texto troca de cor sozinho enquanto está na tela
        cycleMode.setItems(FXCollections.observableArrayList(t("Arco-íris"), t("Entre 2 cores"), t("Entre 3 cores")));
        cycleMode.setMaxWidth(Double.MAX_VALUE);
        for (ColorPicker p : List.of(cycle1, cycle2, cycle3)) { p.getStyleClass().add("button"); p.setMaxWidth(90); p.setOnAction(e -> changeCycle()); }
        cycleColors.getChildren().addAll(cycle1, cycle2, cycle3);
        cycleOn.setOnAction(e -> changeCycle());
        cycleMode.setOnAction(e -> { if (!filling) changeCycle(); });
        cyclePerLetter.setOnAction(e -> changeCycle());
        cyclePerLetter.setWrapText(true);
        slider(cycleSpeed, cycleSpeedText, v -> String.format(Locale.ROOT, "%.1f", v) + t(" voltas/s"), t("colorido"), (c, v) -> c.text.colorCycle = cycle());
        cycleBox.getChildren().addAll(cycleMode, cycleColors, row(t("Velocidade"), cycleSpeedText, cycleSpeed, Project.ColorCycle.DEFAULT_SPEED), cycleSpeed, cyclePerLetter);

        body.getChildren().addAll(
                group(t("Texto"), content),
                group(t("Fonte"), fontRow, row(t("Tamanho"), sizeText, size, TextRenderer.DEFAULT_SIZE), size),
                group(t("Cores"), colorRow, outlineRow, bgRow),
                group(t("Colorido"), cycleOn, cycleBox),
                group(t("Posição"), alignRow, quickRow, row(t("Horizontal"), xText, x, 50), x, row(t("Vertical"), yText, y, 50), y),
                group(t("Animação"), row(t("Entrada"), inText, inMs, 300), animIn, inMs, row(t("Saída"), outText, outMs, 300), animOut, outMs));
        empty.setWrapText(true);
        empty.getStyleClass().add("dica");
        root.getChildren().addAll(head, empty, body);
        root.setPadding(new Insets(12));
    }

    private ScrollPane scroll;

    Node node() {
        if (scroll == null) {
            scroll = new ScrollPane(root);
            scroll.setFitToWidth(true);
            scroll.getStyleClass().add("sem-borda");
        }
        return scroll;
    }

    String clipId() { return clipId; }

    /** Põe o cursor na caixa do texto, com tudo escolhido (para já digitar por cima). */
    void focusContent() {
        content.requestFocus();
        content.selectAll();
    }

    /** Mostra o texto escolhido (ou o aviso, se o trecho não é texto). */
    void show(Project.Clip c) {
        Project.Clip cur = c != null && c.isText() ? c : null;
        if (committing && cur != null && cur.id.equals(clipId)) return;
        if (clipId != null && (cur == null || !cur.id.equals(clipId))) { typing.stop(); commit(t("texto")); }
        clipId = cur == null ? null : cur.id;
        boolean has = cur != null;
        empty.setVisible(!has); empty.setManaged(!has);
        body.setVisible(has); body.setManaged(has);
        clipChip.setVisible(has);
        if (!has) return;
        app.nameChip(clipChip, cur, 1);
        Project.Text tx = cur.text;
        filling = true;
        if (!content.getText().equals(tx.content)) content.setText(tx.content);
        font.setValue(tx.font == null ? TextRenderer.DEFAULT_FONT : tx.font);
        size.setValue(tx.sizePct == null ? TextRenderer.DEFAULT_SIZE : tx.sizePct);
        color.setValue(TextRenderer.color(tx.color, Color.WHITE));
        outlineOn.setSelected(tx.outlineColor != null);
        if (tx.outlineColor != null) outline.setValue(TextRenderer.color(tx.outlineColor, Color.BLACK));
        bgOn.setSelected(tx.background != null);
        if (tx.background != null) bg.setValue(TextRenderer.color(tx.background, Color.color(0, 0, 0, 0.6)));
        Project.ColorCycle cc = tx.colorCycle;
        cycleOn.setSelected(cc != null);
        int nColors = cc == null || cc.isRainbow() || cc.colors == null ? 0 : cc.colors.size();
        cycleMode.getSelectionModel().select(nColors == 3 ? 2 : nColors == 2 ? 1 : 0);
        if (nColors >= 2) { cycle1.setValue(TextRenderer.color(cc.colors.get(0), Color.RED)); cycle2.setValue(TextRenderer.color(cc.colors.get(1), Color.BLUE)); }
        if (nColors == 3) cycle3.setValue(TextRenderer.color(cc.colors.get(2), Color.YELLOW));
        cycleSpeed.setValue(cc == null ? Project.ColorCycle.DEFAULT_SPEED : cc.speedOrDefault());
        cyclePerLetter.setSelected(cc != null && Boolean.TRUE.equals(cc.perLetter));
        showCycleOptions();
        bold.setSelected(Boolean.TRUE.equals(tx.bold));
        italic.setSelected(Boolean.TRUE.equals(tx.italic));
        alignGroup.selectToggle("left".equals(tx.align) ? left : "right".equals(tx.align) ? right : center);
        x.setValue((tx.x == null ? 0.5 : tx.x) * 100);
        y.setValue((tx.y == null ? 0.5 : tx.y) * 100);
        animIn.getSelectionModel().select(TYPES.indexOf(cur.animIn == null ? "" : cur.animIn.type));
        animOut.getSelectionModel().select(TYPES.indexOf(cur.animOut == null ? "" : cur.animOut.type));
        if (cur.animIn != null) inMs.setValue(cur.animIn.durationMs);
        if (cur.animOut != null) outMs.setValue(cur.animOut.durationMs);
        inMs.setDisable(cur.animIn == null);
        outMs.setDisable(cur.animOut == null);
        filling = false;
    }

    // ------------------------------------------------------------ ajudantes

    /** Muda já na prévia (sem passo do desfazer). */
    private void live(Consumer<Project.Clip> f) {
        if (filling || clipId == null) return;
        app.previewText(clipId, f);
    }

    /** Muda e grava um passo do desfazer. */
    private void change(String what, Consumer<Project.Clip> f) {
        if (filling || clipId == null) return;
        flushTyping();
        app.previewText(clipId, f);
        commit(what);
    }

    /** O que foi digitado vira um passo à parte, antes de outra mudança. */
    private void flushTyping() {
        if (typing.getStatus() == javafx.animation.Animation.Status.RUNNING) { typing.stop(); commit(t("texto")); }
    }

    private void commit(String what) {
        if (clipId == null) return;
        committing = true; // o painel não se preenche de novo no meio de uma mudança (perderia o que foi escolhido)
        try { app.commitText(clipId, what); } finally { committing = false; }
    }

    /** Régua: muda na prévia enquanto arrasta; grava ao soltar (ou a cada clique/tecla). */
    private void slider(Slider s, Label value, java.util.function.DoubleFunction<String> fmt, String what,
                        java.util.function.ObjDoubleConsumer<Project.Clip> f) {
        s.setFocusTraversable(false);
        s.setMaxWidth(Double.MAX_VALUE);
        value.getStyleClass().add("valor");
        value.setText(fmt.apply(s.getValue()));
        s.valueProperty().addListener((o, a, b) -> {
            value.setText(fmt.apply(b.doubleValue()));
            if (filling) return;
            flushTyping();
            live(c -> f.accept(c, b.doubleValue()));
            if (!s.isValueChanging()) commit(what);
        });
        s.valueChangingProperty().addListener((o, a, b) -> { if (!b && !filling) commit(what); });
        toNormal.put(s, normal -> {
            filling = true;
            s.setValue(normal);
            filling = false;
            change(what, c -> f.accept(c, normal));
        });
    }

    /** O que o ↺ de cada régua faz. */
    private final java.util.Map<Slider, java.util.function.DoubleConsumer> toNormal = new java.util.HashMap<>();

    private Button quick(String name, double yv) {
        Button b = new Button(name);
        b.setFocusTraversable(false);
        b.setOnAction(e -> {
            filling = true;
            y.setValue(yv * 100);
            filling = false;
            change(t("posição"), c -> c.text.y = pos(yv * 100));
        });
        return b;
    }

    /** O colorido como está nos controles (null = desligado). */
    Project.ColorCycle cycle() {
        if (!cycleOn.isSelected()) return null;
        Project.ColorCycle cc = new Project.ColorCycle();
        int i = Math.max(0, cycleMode.getSelectionModel().getSelectedIndex());
        if (i == 0) cc.mode = Project.ColorCycle.RAINBOW;
        else {
            cc.mode = Project.ColorCycle.COLORS;
            cc.colors = new java.util.ArrayList<>(List.of(hex6(cycle1.getValue()), hex6(cycle2.getValue())));
            if (i == 2) cc.colors.add(hex6(cycle3.getValue()));
        }
        double sp = Math.round(cycleSpeed.getValue() * 10) / 10.0;
        cc.speed = Math.abs(sp - Project.ColorCycle.DEFAULT_SPEED) < 1e-9 ? null : sp;
        cc.perLetter = cyclePerLetter.isSelected() ? Boolean.TRUE : null;
        return cc;
    }

    private void changeCycle() {
        if (filling) return;
        showCycleOptions();
        Project.ColorCycle cc = cycle();
        change(t("colorido"), c -> c.text.colorCycle = cc);
    }

    /** As opções só aparecem com o colorido ligado; as cores, só no modo "entre cores". */
    private void showCycleOptions() {
        boolean on = cycleOn.isSelected();
        cycleBox.setVisible(on); cycleBox.setManaged(on);
        int i = Math.max(0, cycleMode.getSelectionModel().getSelectedIndex());
        cycleColors.setVisible(i > 0); cycleColors.setManaged(i > 0);
        cycle3.setVisible(i == 2); cycle3.setManaged(i == 2);
    }

    private static String hex6(Color c) {
        return String.format(Locale.ROOT, "#%02x%02x%02x", Math.round(c.getRed() * 255), Math.round(c.getGreen() * 255), Math.round(c.getBlue() * 255));
    }

    private static Double pos(double pct) {
        double v = Math.max(0, Math.min(1, Math.round(pct * 10) / 1000.0));
        return Math.abs(v - 0.5) < 1e-9 ? null : v;
    }

    private static Project.Anim anim(ComboBox<String> cb, Slider ms) {
        int i = cb.getSelectionModel().getSelectedIndex();
        ms.setDisable(i <= 0);
        if (i <= 0) return null;
        return TextRenderer.anim(TYPES.get(i), Math.round(ms.getValue() / 50) * 50);
    }

    /** #RRGGBB, ou #RRGGBBAA quando a cor tem transparência. */
    static String hex(Color c) {
        String s = String.format(Locale.ROOT, "#%02x%02x%02x", Math.round(c.getRed() * 255), Math.round(c.getGreen() * 255), Math.round(c.getBlue() * 255));
        long a = Math.round(c.getOpacity() * 255);
        return a >= 255 ? s : s + String.format(Locale.ROOT, "%02x", a);
    }

    /** Nome, valor e ↺ de uma régua (volta para {@code normal}). */
    private HBox row(String name, Label value, Slider s, double normal) {
        Label l = new Label(name);
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        double now = s.getValue();
        s.setValue(normal);
        String shown = value.getText(); // como a própria régua escreve o valor normal
        s.setValue(now);
        javafx.scene.control.Button back = Adjust.reset(s, normal, shown, () -> { if (clipId != null) toNormal.get(s).accept(normal); });
        back.disableProperty().bind(s.disabledProperty());
        HBox h = new HBox(4, l, gap, value, back);
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    private static VBox group(String name, Node... nodes) {
        Label l = new Label(name);
        l.getStyleClass().add("titulo-grupo");
        VBox v = new VBox(8, l);
        v.getChildren().addAll(nodes);
        v.getStyleClass().add("grupo-config");
        return v;
    }
}
