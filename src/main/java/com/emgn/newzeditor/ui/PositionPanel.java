package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.model.BlurRegion;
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
    /** Recorte (v13): quanto sai de cada lado, em % da imagem. */
    final Slider cropL = new Slider(0, 98, 0), cropT = new Slider(0, 98, 0), cropR = new Slider(0, 98, 0), cropB = new Slider(0, 98, 0);
    final Button blurPart = new Button();
    /** "Desfocar uma parte": réguas da janelinha (meio e tamanho em % da imagem) e a força do desfoque. */
    private final VBox regionBox = new VBox(10);
    final Slider winX = new Slider(0, 100, 50), winY = new Slider(0, 100, 50), winW = new Slider(3, 100, 40), winH = new Slider(3, 100, 40), strength = new Slider(5, 100, 60);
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
                {cornerFree, t("Distorcer"), TransformHandles.CornerMode.FREE}};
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
        HBox cornerModes = new HBox(4, cornerSize, cornerFree, cornerPerspective);
        cornerModes.getStyleClass().add("segmentos");
        cornerModes.setMaxWidth(Region.USE_PREF_SIZE);
        VBox cornersBox = new VBox(6, cornersTitle, cornerModes, straighten,
                hint(t("Distorcer: cada canto vai para onde você soltar (ou segure Ctrl). Perspectiva: puxe um canto para cima ou para baixo e a imagem fica de lado; para os lados, fica deitada. Puxar o meio de um lado achata ou estica a imagem, sem cortar.")));

        Label cropTitle = new Label(t("Recortar"));
        cropTitle.getStyleClass().add("titulo-grupo");
        blurPart.setText(t("Desfocar uma parte"));
        blurPart.setGraphic(Icons.icon(Icons.COPY));
        blurPart.getStyleClass().add("secundario");
        blurPart.setFocusTraversable(false);
        blurPart.setOnAction(e -> { if (clipId != null) app.blurPart(clipId); });
        VBox cropBox = new VBox(6, cropTitle,
                row(t("Esquerda"), cropL, 0, v -> Math.round(v) + "%", (tf, v) -> crop(tf, 0, v)),
                row(t("Em cima"), cropT, 0, v -> Math.round(v) + "%", (tf, v) -> crop(tf, 1, v)),
                row(t("Direita"), cropR, 0, v -> Math.round(v) + "%", (tf, v) -> crop(tf, 2, v)),
                row(t("Embaixo"), cropB, 0, v -> Math.round(v) + "%", (tf, v) -> crop(tf, 3, v)),
                blurPart,
                hint(t("O que é cortado fica transparente (na faixa principal, preto) e a parte que fica não sai do lugar. Desfocar uma parte: põe uma caixa que borra o que está embaixo; arraste na prévia para cima do que quer esconder.")));
        group.getChildren().addAll(
                row(t("Tamanho"), size, 100, v -> Math.round(v) + "%", (tf, v) -> tf.scale = v / 100),
                row(t("Horizontal"), posX, 50, v -> Math.round(v) + "%", (tf, v) -> tf.x = v / 100),
                row(t("Vertical"), posY, 50, v -> Math.round(v) + "%", (tf, v) -> tf.y = v / 100),
                row(t("Giro"), rotation, 0, v -> Math.round(v) + "°", (tf, v) -> tf.rotation = v),
                buttons, cornersBox, cropBox, hint(t("Horizontal e vertical: 50% = no meio do quadro. Na prévia: arraste a imagem para mover, um canto para o tamanho, o meio de um lado para achatar ou esticar e a bolinha de cima para girar (Shift: de 15 em 15°).")));
        group.getStyleClass().add("grupo-config");
        Label regionTitle = new Label(t("Parte desfocada"));
        regionTitle.getStyleClass().add("titulo-grupo");
        regionBox.getChildren().addAll(regionTitle,
                hint(t("Na prévia, arraste a caixa para cima do que quer esconder e puxe os cantos para mudar o tamanho. Ela borra o que está embaixo e acompanha o vídeo original. Na timeline, o desfoque é a faixa azul: puxe as bordas dela para durar mais ou menos, até por cima dos cortes.")),
                row(t("Horizontal"), winX, 50, v -> Math.round(v) + "%", (tf, v) -> window(tf, 0, v)),
                row(t("Vertical"), winY, 50, v -> Math.round(v) + "%", (tf, v) -> window(tf, 1, v)),
                row(t("Largura"), winW, 40, v -> Math.round(v) + "%", (tf, v) -> window(tf, 2, v)),
                row(t("Altura"), winH, 40, v -> Math.round(v) + "%", (tf, v) -> window(tf, 3, v)),
                strengthRow());
        root.getChildren().addAll(head, empty, regionBox, group);
        root.setPadding(new Insets(12));
    }

    /** O modo dos cantos mudou na barrinha da prévia. */
    void showCornerMode(TransformHandles.CornerMode m) {
        (m == TransformHandles.CornerMode.SIZE ? cornerSize : m == TransformHandles.CornerMode.PERSPECTIVE ? cornerPerspective : cornerFree).setSelected(true);
    }

    /** Muda um lado do recorte, sem deixar sobrar menos de 2 % da imagem; tudo zero tira o recorte. */
    private static void crop(Project.Transform tf, int side, double percent) {
        double[] c = tf.hasCrop() ? tf.crop.clone() : new double[4];
        double v = Math.max(0, Math.min(Project.Transform.MAX_CROP, percent / 100));
        double other = c[side < 2 ? side + 2 : side - 2];
        c[side] = Math.max(0, Math.min(v, 1 - Project.Transform.MIN_KEEP - other));
        tf.crop = c[0] + c[1] + c[2] + c[3] < 1e-6 ? null : c;
    }

    /** Muda o meio (0 e 1) ou o tamanho (2 e 3) da janelinha. */
    private static void window(Project.Transform tf, int what, double percent) {
        double[] w = BlurRegion.window(tf);
        w[what] = percent / 100;
        tf.crop = BlurRegion.crop(w[0], w[1], w[2], w[3]);
    }

    private VBox strengthRow() {
        Label value = new Label();
        HBox top = Adjust.head(t("Força do desfoque"), value, Adjust.reset(strength, 60, "60", () -> {
            Project.Clip c = clip();
            if (c != null) app.changeColorOf(c, a -> a.blur = 60);
        }));
        strength.setFocusTraversable(false);
        strength.setMaxWidth(Double.MAX_VALUE);
        Runnable apply = () -> {
            Project.Clip c = clip();
            if (filling || c == null || c.color == null) return;
            // só esta janelinha, mesmo com outros itens escolhidos
            java.util.function.Consumer<Project.ColorAdjust> change = a -> a.blur = Math.round(strength.getValue());
            if (strength.isValueChanging()) app.previewColor(app.wholeBlur(c), change); else app.changeColorOf(c, change);
        };
        strength.valueProperty().addListener((o, a, b) -> { value.setText(String.valueOf(Math.round(b.doubleValue()))); apply.run(); });
        strength.valueChangingProperty().addListener((o, a, b) -> { if (!b) apply.run(); });
        value.setText(String.valueOf(Math.round(strength.getValue())));
        return new VBox(4, top, strength);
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

    /** Nome, régua, valor e ↺ (volta para {@code normal}); enquanto arrasta só muda a prévia, ao soltar grava um passo do desfazer. */
    private VBox row(String name, Slider s, double normal, Function<Double, String> fmt, BiConsumer<Project.Transform, Double> set) {
        Label value = new Label(fmt.apply(s.getValue()));
        HBox top = Adjust.head(name, value, Adjust.reset(s, normal, fmt.apply(normal), () -> {
            Project.Clip c = clip();
            if (c == null) return;
            Project.Transform tf = app.regionStart(c);
            set.accept(tf, normal);
            app.setClipTransform(c.id, tf);
        }));
        s.setFocusTraversable(false);
        s.setMaxWidth(Double.MAX_VALUE);
        s.valueProperty().addListener((o, a, b) -> {
            value.setText(fmt.apply(b.doubleValue()));
            if (filling) return;
            Project.Clip c = clip();
            if (c == null) return;
            Project.Transform tf = app.regionStart(c);
            set.accept(tf, b.doubleValue());
            if (s.isValueChanging()) app.previewTransform(c.id, tf);
            else app.setClipTransform(c.id, tf);
        });
        s.valueChangingProperty().addListener((o, a, b) -> {
            if (b || filling) return;
            Project.Clip c = clip();
            if (c == null) return;
            Project.Transform tf = app.regionStart(c);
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
        boolean region = has && BlurRegion.is(app.project, c);
        group.setVisible(has && !region); group.setManaged(has && !region);
        regionBox.setVisible(region); regionBox.setManaged(region);
        clipChip.setVisible(has);
        if (!has) return;
        app.nameChip(clipChip, c, 1);
        filling = true;
        Project.Transform tf = c.tf();
        size.setValue(tf.scale * 100);
        posX.setValue(tf.x * 100);
        posY.setValue(tf.y * 100);
        rotation.setValue(tf.rotation);
        flipH.pseudoClassStateChanged(EditorApp.ATIVO, tf.flipH);
        flipV.pseudoClassStateChanged(EditorApp.ATIVO, tf.flipV);
        straighten.setDisable(!tf.hasCorners());
        cropL.setValue(tf.hasCrop() ? tf.crop[0] * 100 : 0);
        cropT.setValue(tf.hasCrop() ? tf.crop[1] * 100 : 0);
        cropR.setValue(tf.hasCrop() ? tf.crop[2] * 100 : 0);
        cropB.setValue(tf.hasCrop() ? tf.crop[3] * 100 : 0);
        if (region) {
            double[] w = BlurRegion.window(app.regionStart(c));
            winX.setValue(w[0] * 100);
            winY.setValue(w[1] * 100);
            winW.setValue(w[2] * 100);
            winH.setValue(w[3] * 100);
            strength.setValue(c.color.blur);
        }
        filling = false;
    }
}
