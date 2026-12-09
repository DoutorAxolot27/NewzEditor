package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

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

import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Painel "Posição" do vídeo ou imagem escolhido (v8): tamanho, lugar no quadro, giro, girar 90°, espelhar,
 * virar de cabeça para baixo e voltar ao normal. Na prévia, as alças fazem o mesmo arrastando.
 */
final class PositionPanel {
    private final EditorApp app;
    private final VBox root = new VBox(14);
    private final Label clipChip = new Label();
    private final Label empty = new Label(t("Escolha um vídeo ou uma imagem na timeline para mexer na posição e no tamanho. Na prévia, arraste a imagem, os cantos (tamanho) e a bolinha de cima (girar)."));
    private final VBox group = new VBox(10);
    final Slider size = new Slider(5, 400, 100), posX = new Slider(-50, 150, 50), posY = new Slider(-50, 150, 50), rotation = new Slider(-180, 180, 0);
    final Button rotate90 = new Button(), flipH = new Button(), flipV = new Button(), center = new Button(), reset = new Button();
    /** O que os cantos da prévia fazem: tamanho, perspectiva ("deixar de lado") ou livre (cada canto para onde quiser). */
    final javafx.scene.control.ToggleButton cornerSize = new javafx.scene.control.ToggleButton(), cornerPerspective = new javafx.scene.control.ToggleButton(),
            cornerFree = new javafx.scene.control.ToggleButton();
    final Button straighten = new Button();
    private String clipId;
    private boolean filling;

    PositionPanel(EditorApp app) {
        this.app = app;
        Label title = new Label(t("POSIÇÃO"));
        title.getStyleClass().add("titulo-secao");
        clipChip.getStyleClass().add("chip-trecho");
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        HBox head = new HBox(8, title, clipChip, space);
        head.setAlignment(Pos.CENTER_LEFT);
        empty.setWrapText(true);
        empty.getStyleClass().add("dica");

        setup(rotate90, Icons.ROTATE, t("Girar 90°"), tf -> { tf.rotation = Project.Transform.norm(tf.rotation + 90); return tf; });
        setup(flipH, Icons.FLIP_H, t("Espelhar"), tf -> { tf.flipH = !tf.flipH; return tf; });
        setup(flipV, Icons.FLIP_V, t("De cabeça para baixo"), tf -> { tf.flipV = !tf.flipV; return tf; });
        setup(center, Icons.CENTER, t("Centralizar"), tf -> { tf.x = 0.5; tf.y = 0.5; return tf; });
        setup(reset, Icons.REPLAY, t("Restaurar"), tf -> new Project.Transform());
        FlowPane buttons = new FlowPane(6, 6, rotate90, flipH, flipV, center, reset);

        javafx.scene.control.ToggleGroup cg = new javafx.scene.control.ToggleGroup();
        Object[][] modes = {{cornerSize, t("Tamanho"), TransformHandles.CornerMode.SIZE}, {cornerPerspective, t("Perspectiva"), TransformHandles.CornerMode.PERSPECTIVE},
                {cornerFree, t("Livre"), TransformHandles.CornerMode.FREE}};
        for (Object[] m : modes) {
            javafx.scene.control.ToggleButton b = (javafx.scene.control.ToggleButton) m[0];
            b.setText((String) m[1]);
            b.setToggleGroup(cg);
            b.setUserData(m[2]);
            b.setFocusTraversable(false);
            b.getStyleClass().add("secundario");
        }
        cornerSize.setSelected(true);
        cg.selectedToggleProperty().addListener((o, a, b) -> {
            if (b == null) { a.setSelected(true); return; } // sempre um escolhido
            app.handles.setCornerMode((TransformHandles.CornerMode) b.getUserData());
        });
        setup(straighten, Icons.REPLAY, t("Tirar distorção"), tf -> { tf.corners = null; return tf; });
        Label cornersTitle = new Label(t("Cantos da imagem na prévia"));
        cornersTitle.getStyleClass().add("titulo-grupo");
        HBox cornerModes = new HBox(4, cornerSize, cornerPerspective, cornerFree);
        VBox cornersBox = new VBox(6, cornersTitle, cornerModes, straighten,
                hint(t("Perspectiva: puxe um canto para cima ou para baixo e a imagem fica de lado; para os lados, fica deitada. Livre: cada canto vai para onde você soltar (ou segure Ctrl).")));

        group.getChildren().addAll(
                row(t("Tamanho"), size, v -> Math.round(v) + "%", (tf, v) -> tf.scale = v / 100),
                row(t("Horizontal"), posX, v -> Math.round(v) + "%", (tf, v) -> tf.x = v / 100),
                row(t("Vertical"), posY, v -> Math.round(v) + "%", (tf, v) -> tf.y = v / 100),
                row(t("Giro"), rotation, v -> Math.round(v) + "°", (tf, v) -> tf.rotation = v),
                buttons, cornersBox, hint(t("Horizontal e vertical: 50% = no meio do quadro. Na prévia: arraste a imagem para mover, um canto para o tamanho e a bolinha de cima para girar (Shift: de 15 em 15°).")));
        group.getStyleClass().add("grupo-config");
        root.getChildren().addAll(head, empty, group);
        root.setPadding(new Insets(12));
    }

    private static Label hint(String s) {
        Label l = new Label(s);
        l.setWrapText(true);
        l.getStyleClass().add("dica");
        return l;
    }

    private void setup(Button b, String icon, String text, Function<Project.Transform, Project.Transform> change) {
        b.setText(text);
        Node g = Icons.icon(icon);
        if (b == flipV) g.setRotate(90); // o ícone do espelhar, deitado
        b.setGraphic(g);
        b.getStyleClass().add("secundario");
        b.setFocusTraversable(false);
        b.setOnAction(e -> {
            Project.Clip c = clip();
            if (c != null) app.setClipTransform(c.id, change.apply(c.tf().copy()));
        });
    }

    /** Nome, régua e valor; enquanto arrasta só muda a prévia, ao soltar grava um passo do desfazer. */
    private VBox row(String name, Slider s, Function<Double, String> fmt, BiConsumer<Project.Transform, Double> set) {
        Label l = new Label(name);
        l.getStyleClass().add("titulo-grupo");
        Label value = new Label(fmt.apply(s.getValue()));
        value.getStyleClass().add("valor");
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox top = new HBox(8, l, gap, value);
        top.setAlignment(Pos.CENTER_LEFT);
        s.setFocusTraversable(false);
        s.setMaxWidth(Double.MAX_VALUE);
        s.valueProperty().addListener((o, a, b) -> {
            value.setText(fmt.apply(b.doubleValue()));
            if (filling) return;
            Project.Clip c = clip();
            if (c == null) return;
            Project.Transform tf = c.tf().copy();
            set.accept(tf, b.doubleValue());
            if (s.isValueChanging()) app.previewTransform(c.id, tf);
            else app.setClipTransform(c.id, tf);
        });
        s.valueChangingProperty().addListener((o, a, b) -> {
            if (b || filling) return;
            Project.Clip c = clip();
            if (c == null) return;
            Project.Transform tf = c.tf().copy();
            set.accept(tf, s.getValue());
            app.setClipTransform(c.id, tf);
        });
        return new VBox(4, top, s);
    }

    private Project.Clip clip() { return clipId == null || app.project == null ? null : app.project.clip(clipId); }

    Node node() { return root; }

    /** Só vídeo e imagem (som e texto não têm). */
    static boolean accepts(Project p, Project.Clip c) {
        if (p == null || c == null || c.isText()) return false;
        Project.Media m = p.media(c.mediaId);
        return m != null && !Project.isAudioPath(m.path);
    }

    /** Mostra o trecho escolhido (ou o aviso). */
    void show(Project.Clip c) {
        boolean has = accepts(app.project, c);
        clipId = has ? c.id : null;
        empty.setVisible(!has); empty.setManaged(!has);
        group.setVisible(has); group.setManaged(has);
        clipChip.setVisible(has);
        if (!has) return;
        clipChip.setText(c.id);
        filling = true;
        Project.Transform tf = c.tf();
        size.setValue(tf.scale * 100);
        posX.setValue(tf.x * 100);
        posY.setValue(tf.y * 100);
        rotation.setValue(tf.rotation);
        flipH.pseudoClassStateChanged(EditorApp.ATIVO, tf.flipH);
        flipV.pseudoClassStateChanged(EditorApp.ATIVO, tf.flipV);
        straighten.setDisable(!tf.hasCorners());
        filling = false;
    }
}
