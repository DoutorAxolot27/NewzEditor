package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.Main;
import com.emgn.newzeditor.model.BlurRegion;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.Tooltip;
import javafx.scene.image.ImageView;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.DoubleFunction;

/**
 * Painel "Zoom" (v15) do vídeo ou imagem escolhido: a imagem se aproxima, fica e volta. Os tempos são do arquivo original, então
 * o zoom continua no mesmo pedaço do vídeo quando o corte muda. No quadrinho, o retângulo é o que aparece na tela: arraste para
 * escolher onde, puxe um canto para o tamanho.
 */
final class ZoomPanel {
    /** Quanto dura um zoom novo, em ms da timeline, e o menor que o painel deixa fazer. */
    static final long NEW_MS = 2000, MIN_MS = 100;

    private final EditorApp app;
    private final VBox root = new VBox(14);
    private final Label clipChip = new Label();
    private final Label empty = new Label(t("Escolha um vídeo ou imagem na timeline para pôr zoom nele."));
    private final VBox group = new VBox(10), one = new VBox(10);
    final Button add = new Button(t("Pôr zoom na agulha"), Icons.icon(Icons.ZOOM)), remove = new Button(t("Tirar este zoom"));
    final Button startHere = new Button(t("Começa na agulha")), endHere = new Button(t("Termina na agulha"));
    final FlowPane list = new FlowPane(6, 6);
    final Slider scale = slider(1.05, 5), in = slider(0, 3), out = slider(0, 3), length = slider(0.1, 10);
    private final Label none = new Label(t("Este item ainda não tem zoom. Leve a agulha até a parte importante e clique no botão."));
    private final Mini mini = new Mini();
    private String clipId;
    /** O zoom mostrado (posição na lista do trecho). */
    private int selected = -1;
    private boolean filling;

    ZoomPanel(EditorApp app) {
        this.app = app;
        Label title = new Label(t("ZOOM"));
        title.getStyleClass().add("titulo-secao");
        clipChip.getStyleClass().add("chip-trecho");
        HBox head = new HBox(8, title, clipChip);
        head.setAlignment(Pos.CENTER_LEFT);
        for (Label l : List.of(empty, none)) { l.setWrapText(true); l.setMinHeight(Region.USE_PREF_SIZE); l.getStyleClass().add("dica"); }
        add.getStyleClass().add("primario");
        add.setMaxWidth(Double.MAX_VALUE);
        add.setFocusTraversable(false);
        add.setOnAction(e -> addAtCursor());
        for (Button b : List.of(remove, startHere, endHere)) { b.getStyleClass().add("secundario"); b.setFocusTraversable(false); }
        remove.setMaxWidth(Double.MAX_VALUE);
        remove.setOnAction(e -> removeSelected());
        startHere.setOnAction(e -> edge(true));
        endHere.setOnAction(e -> edge(false));
        FlowPane ways = new FlowPane(6, 6,
                way(t("Aos poucos"), t("Aproxima e volta suave"), z -> { z.inMs = null; z.outMs = null; }),
                way(t("De uma vez"), t("Corta direto para perto, sem movimento"), z -> { z.inMs = 0L; z.outMs = 0L; }),
                way(t("Chegando devagar"), t("Vai se aproximando do começo ao fim do zoom"), z -> { z.inMs = Math.max(MIN_MS, Math.round(lengthOf(clip(), z))); z.outMs = 0L; }));
        Label tip = new Label(t("O retângulo é o que aparece na tela: arraste para escolher onde e puxe um canto para mudar o tamanho."));
        tip.setWrapText(true);
        tip.setMinHeight(Region.USE_PREF_SIZE);
        tip.getStyleClass().add("dica");
        one.getChildren().addAll(mini, tip,
                row(t("Tamanho"), scale, Project.Zoom.DEFAULT_SCALE, ZoomPanel::times, (z, v) -> z.scale = Math.round(v * 100) / 100.0),
                ways,
                row(t("Leva para entrar"), in, Project.Zoom.DEFAULT_RAMP_MS / 1000.0, ZoomPanel::secs, (z, v) -> z.inMs = ramp(v)),
                row(t("Leva para sair"), out, Project.Zoom.DEFAULT_RAMP_MS / 1000.0, ZoomPanel::secs, (z, v) -> z.outMs = ramp(v)),
                row(t("Dura"), length, NEW_MS / 1000.0, ZoomPanel::secs, this::setLength),
                new FlowPane(6, 6, startHere, endHere), remove);
        group.getChildren().addAll(add, list, none, one);
        group.getStyleClass().add("grupo-config");
        root.getChildren().addAll(head, empty, group);
        root.setPadding(new Insets(12));
    }

    private static Slider slider(double min, double max) {
        Slider s = new Slider(min, max, min);
        s.setFocusTraversable(false);
        s.setMaxWidth(Double.MAX_VALUE);
        s.setBlockIncrement(0.1);
        return s;
    }

    private static Long ramp(double secs) {
        long ms = Math.round(secs * 10) * 100;
        return ms == Project.Zoom.DEFAULT_RAMP_MS ? null : ms;
    }

    static String times(double v) { return String.format(java.util.Locale.getDefault(), "%.1fx", v); }
    private static String secs(double v) { return String.format(java.util.Locale.getDefault(), "%.1f s", v); }

    private interface Set { void on(Project.Zoom z, double v); }

    private Node row(String name, Slider s, double normal, DoubleFunction<String> text, Set set) {
        Label v = new Label();
        boolean[] moved = {false};
        s.valueProperty().addListener((o, a, b) -> {
            v.setText(text.apply(b.doubleValue()));
            if (filling || current() == null) return;
            if (s.isValueChanging()) { moved[0] = true; preview(z -> set.on(z, s.getValue())); } else change(z -> set.on(z, s.getValue()));
        });
        s.valueChangingProperty().addListener((o, a, b) -> {
            if (b) { moved[0] = false; return; }
            if (moved[0] && !filling && current() != null) change(z -> set.on(z, s.getValue()));
        });
        v.setText(text.apply(s.getValue()));
        return new VBox(4, Adjust.head(name, v, Adjust.reset(s, normal, text.apply(normal), () -> { if (current() != null) change(z -> set.on(z, normal)); })), s);
    }

    private Button way(String name, String tip, Consumer<Project.Zoom> set) {
        Button b = new Button(name);
        b.getStyleClass().add("secundario");
        b.setFocusTraversable(false);
        b.setTooltip(new Tooltip(tip));
        b.setOnAction(e -> { if (current() != null) change(set); });
        return b;
    }

    Node node() { return root; }

    private Project.Clip clip() { return clipId == null || app.project == null ? null : app.project.clip(clipId); }

    /** O zoom mostrado, ou null. */
    /** As dicas que mostram a tecla: só depois que os atalhos existem (os painéis são criados antes). */
    void keyTips() {
        add.setTooltip(app.keys.tip(t("Um zoom de 2 segundos a partir da agulha"), "Pôr zoom na agulha"));
    }

    Project.Zoom current() {
        Project.Clip c = clip();
        return c == null || !c.hasZooms() || selected < 0 || selected >= c.zooms.size() ? null : c.zooms.get(selected);
    }

    // ---------------------------------------------------------------- tempos (em ms da timeline, dentro do trecho)

    private static double lengthOf(Project.Clip c, Project.Zoom z) { return c.zoomEnd(z) - c.zoomStart(z); }

    private long startOf(Project.Clip c) { return new Timeline(app.project).clipStartMs(c.id); }

    /** Onde está a agulha dentro do trecho (pode ser fora dele). */
    private long cursorIn(Project.Clip c) { return app.player.positionMs() - startOf(c); }

    /** O zoom que passa por este ponto do trecho, ou -1. */
    private static int at(Project.Clip c, double in) {
        if (c.hasZooms()) for (int i = 0; i < c.zooms.size(); i++) if (in >= c.zoomStart(c.zooms.get(i)) && in < c.zoomEnd(c.zooms.get(i))) return i;
        return -1;
    }

    /** Ainda aparece no trecho (o corte não comeu ele todo)? */
    private static boolean visible(Project.Clip c, Project.Zoom z) { return c.zoomEnd(z) > 0 && c.zoomStart(z) < c.durationMs(); }

    /** Zoom novo de 2 s a partir da agulha (até o fim do trecho ou o próximo zoom). */
    void addAtCursor() {
        Project.Clip c = clip();
        if (c == null) return;
        long in = cursorIn(c);
        if (in < 0 || in >= c.durationMs()) in = 0; // agulha fora do trecho: no começo dele
        int here = at(c, in);
        if (here >= 0) { pick(here); app.setStatus(t("Já tem um zoom aqui: é este do painel")); return; }
        Project.Zoom z = new Project.Zoom();
        z.fromMs = c.sourceInMs + c.toSource(in);
        z.toMs = Math.min(c.sourceOutMs, z.fromMs + c.toSource(NEW_MS));
        List<Project.Zoom> all = copy(c);
        int i = 0;
        while (i < all.size() && all.get(i).fromMs < z.fromMs) i++;
        if (i < all.size()) z.toMs = Math.min(z.toMs, all.get(i).fromMs);
        if (c.toTimeline(z.toMs - z.fromMs) < MIN_MS) { app.setStatus(t("Não cabe um zoom aqui: leve a agulha um pouco para antes")); return; }
        all.add(i, z);
        selected = i;
        app.setZooms(c.id, all, t("pôs zoom em {0}", c.id), t("Zoom posto: no quadrinho, arraste para a parte importante"));
        see();
    }

    void removeSelected() {
        Project.Clip c = clip();
        if (current() == null) return;
        List<Project.Zoom> all = copy(c);
        all.remove(selected);
        selected = Math.min(selected, all.size() - 1);
        app.setZooms(c.id, all, t("tirou um zoom de {0}", c.id), t("Zoom tirado"));
    }

    private static List<Project.Zoom> copy(Project.Clip c) {
        List<Project.Zoom> l = new ArrayList<>();
        if (c.hasZooms()) for (Project.Zoom z : c.zooms) l.add(z.copy());
        return l;
    }

    /** O começo (ou o fim) vai para a agulha, sem passar por cima do zoom vizinho. */
    private void edge(boolean start) {
        Project.Clip c = clip();
        Project.Zoom z = current();
        if (z == null) return;
        long in = cursorIn(c);
        if (in < 0 || in > c.durationMs()) { app.setStatus(t("A agulha está fora deste trecho")); return; }
        long at = c.sourceInMs + c.toSource(in), least = Math.max(1, c.toSource(MIN_MS));
        if (start ? at > z.toMs - least : at < z.fromMs + least) { app.setStatus(start ? t("O zoom precisa começar antes de acabar") : t("O zoom precisa acabar depois de começar")); return; }
        change(o -> { if (start) o.fromMs = Math.max(at, floor(c)); else o.toMs = Math.min(at, roof(c)); });
    }

    /** Onde acaba o zoom de antes e onde começa o de depois. */
    private long floor(Project.Clip c) { return selected > 0 ? c.zooms.get(selected - 1).toMs : 0; }
    private long roof(Project.Clip c) { return selected + 1 < c.zooms.size() ? c.zooms.get(selected + 1).fromMs : Long.MAX_VALUE; }

    private void setLength(Project.Zoom z, double secs) {
        Project.Clip c = clip();
        z.toMs = Math.min(roof(c), z.fromMs + Math.max(1, c.toSource(Math.round(secs * 10) * 100)));
    }

    // ---------------------------------------------------------------- mudar

    private List<Project.Zoom> changed(Consumer<Project.Zoom> change) {
        List<Project.Zoom> all = copy(clip());
        change.accept(all.get(selected));
        return all;
    }

    private void preview(Consumer<Project.Zoom> change) {
        see();
        app.previewZooms(clipId, changed(change));
        mini.place();
    }

    private void change(Consumer<Project.Zoom> change) {
        app.setZooms(clipId, changed(change), t("ajustou o zoom de {0}", clipId), t("Zoom ajustado"));
        see();
    }

    /** Se a agulha não está na parte já aproximada deste zoom, vai para ela: dá para ver o que está mudando. */
    private void see() {
        Project.Clip c = clip();
        Project.Zoom z = current();
        if (z == null || app.player.isPlaying()) return;
        double a = Math.max(0, c.zoomStart(z)), b = Math.min(c.durationMs(), c.zoomEnd(z)), in = cursorIn(c);
        double[] r = z.ramps(c.zoomEnd(z) - c.zoomStart(z));
        double full0 = Math.max(a, c.zoomStart(z) + r[0]), full1 = Math.min(b, c.zoomEnd(z) - r[1]);
        if (in >= full0 && in <= Math.max(full0, full1) && in < b) return;
        app.seekTo(startOf(c) + Math.round(Math.max(a, Math.min(b - 1, full0 >= b ? b - app.frameMs() : Math.max(full0, Math.min(full1, full0 + 20))))));
    }

    void pick(int i) {
        selected = i;
        show(clip());
        see();
    }

    // ---------------------------------------------------------------- mostrar

    /** Mostra o item escolhido. Na janelinha de "Desfocar uma parte", o zoom é o do vídeo que ela borra. */
    void show(Project.Clip c) {
        if (c != null && app.project != null) { Project.Clip s = BlurRegion.sourceOf(app.project, c); if (s != null) c = s; }
        boolean has = PositionPanel.accepts(app.project, c);
        if (!has || !c.id.equals(clipId)) selected = has ? Math.max(at(c, app.project.trackOf(c) == null ? 0 : cursorIn(c)), 0) : -1;
        clipId = has ? c.id : null;
        Adjust.see(empty, !has);
        Adjust.see(group, has);
        Adjust.see(clipChip, has);
        if (!has) return;
        app.nameChip(clipChip, c, 1);
        list.getChildren().clear();
        int n = 0;
        if (c.hasZooms()) {
            selected = Math.max(0, Math.min(selected, c.zooms.size() - 1));
            if (!visible(c, c.zooms.get(selected))) for (int i = 0; i < c.zooms.size(); i++) if (visible(c, c.zooms.get(i))) { selected = i; break; }
            long start = startOf(c);
            for (int i = 0; i < c.zooms.size(); i++) {
                Project.Zoom z = c.zooms.get(i);
                if (!visible(c, z)) continue;
                n++;
                int k = i;
                Button b = new Button(Main.fmt(start + Math.max(0, Math.round(c.zoomStart(z)))) + "  " + times(z.scale));
                b.getStyleClass().add(i == selected ? "primario" : "secundario");
                b.setFocusTraversable(false);
                b.setTooltip(new Tooltip(t("Ir para este zoom")));
                b.setOnAction(e -> pick(k));
                list.getChildren().add(b);
            }
        }
        Project.Zoom z = n == 0 ? null : current();
        Adjust.see(list, n > 1);
        Adjust.see(none, z == null);
        Adjust.see(one, z != null);
        if (z == null) return;
        filling = true;
        scale.setMax(Math.max(5, z.scale));
        scale.setValue(z.scale);
        double len = lengthOf(c, z) / 1000;
        in.setMax(Math.max(3, z.in() / 1000.0));
        out.setMax(Math.max(3, z.out() / 1000.0));
        in.setValue(z.in() / 1000.0);
        out.setValue(z.out() / 1000.0);
        length.setMax(Math.max(10, len));
        length.setValue(len);
        filling = false;
        mini.place();
    }

    /** A agulha andou: o quadrinho mostra a imagem de agora. */
    void position() { if (clipId != null && root.getScene() != null && one.isVisible()) mini.source(); }

    /** Arrasta o retângulo do quadrinho até esse ponto da imagem (0 a 1), como o mouse (autoteste). */
    void dragForTest(double x, double y) { mini.dragTo(x, y); mini.drop(); }

    /** O quadro inteiro, com o retângulo do que aparece na tela no fim da aproximação. */
    private final class Mini extends Pane {
        private final ImageView image = new ImageView();
        private final Rectangle window = new Rectangle();
        private final Rectangle[] shade = {new Rectangle(), new Rectangle(), new Rectangle(), new Rectangle()};
        private final Circle[] corners = {new Circle(6), new Circle(6), new Circle(6), new Circle(6)};
        private ImageView from;
        private double grabX, grabY;
        private Consumer<Project.Zoom> pending;

        Mini() {
            getStyleClass().add("zoom-mini");
            image.setPreserveRatio(false);
            image.setSmooth(true);
            getChildren().add(image);
            for (Rectangle r : shade) { r.getStyleClass().add("zoom-sombra"); r.setMouseTransparent(true); getChildren().add(r); }
            window.getStyleClass().add("zoom-janela");
            window.setCursor(Cursor.MOVE);
            getChildren().add(window);
            for (int i = 0; i < 4; i++) {
                Circle c = corners[i];
                c.getStyleClass().add("zoom-canto");
                c.setCursor(i % 2 == 0 ? Cursor.NW_RESIZE : Cursor.NE_RESIZE);
                getChildren().add(c);
                c.addEventHandler(MouseEvent.MOUSE_DRAGGED, e -> {
                    Project.Zoom z = current();
                    if (z == null) return;
                    // o canto anda e o meio fica: a metade do retângulo é a distância até o meio
                    javafx.geometry.Point2D p = sceneToLocal(e.getSceneX(), e.getSceneY());
                    double half = Math.max(Math.abs(p.getX() / getWidth() - z.x), Math.abs(p.getY() / getHeight() - z.y));
                    double s = Math.max(1.05, Math.min(Project.Zoom.MAX_SCALE, 0.5 / Math.max(0.01, half)));
                    live(o -> o.scale = Math.round(s * 100) / 100.0);
                    e.consume();
                });
                c.addEventHandler(MouseEvent.MOUSE_RELEASED, e -> { drop(); e.consume(); });
            }
            setOnMousePressed(e -> {
                double x = e.getX() / getWidth(), y = e.getY() / getHeight();
                boolean inside = window.contains(e.getX(), e.getY());
                grabX = inside ? x - centerX() : 0;
                grabY = inside ? y - centerY() : 0;
                if (!inside) dragTo(x, y);
            });
            setOnMouseDragged(e -> dragTo(e.getX() / getWidth() - grabX, e.getY() / getHeight() - grabY));
            setOnMouseReleased(e -> drop());
            setMinWidth(0);
            setMaxWidth(Double.MAX_VALUE);
            widthProperty().addListener(o -> place());
            heightProperty().addListener(o -> place());
        }

        private double centerX() { return (window.getX() + window.getWidth() / 2) / getWidth(); }
        private double centerY() { return (window.getY() + window.getHeight() / 2) / getHeight(); }

        void dragTo(double x, double y) {
            Project.Zoom z = current();
            if (z == null) return;
            double half = 0.5 / z.scale;
            double cx = Math.max(half, Math.min(1 - half, x)), cy = Math.max(half, Math.min(1 - half, y));
            live(o -> { o.x = Math.round(cx * 1000) / 1000.0; o.y = Math.round(cy * 1000) / 1000.0; });
        }

        private void live(Consumer<Project.Zoom> c) { pending = c; preview(c); }

        void drop() {
            if (pending == null) return;
            Consumer<Project.Zoom> c = pending;
            pending = null;
            change(c);
        }

        private double ratio() {
            javafx.scene.image.Image img = image.getImage();
            return img == null || img.getHeight() < 1 ? 9 / 16.0 : img.getHeight() / img.getWidth();
        }

        @Override public javafx.geometry.Orientation getContentBias() { return javafx.geometry.Orientation.HORIZONTAL; }
        @Override protected double computePrefWidth(double h) { return 240; }
        @Override protected double computePrefHeight(double w) { return Math.round(Math.min(320, (w <= 0 ? 240 : w) * ratio())); }
        @Override protected double computeMinHeight(double w) { return computePrefHeight(w); }

        /** A imagem inteira do trecho, a mesma da prévia (fora do trecho, fica a última). */
        void source() {
            ImageView v = clipId != null && app.visualNodeFor(clipId) instanceof ImageView i ? i : null;
            if (v == from && v != null) return;
            if (v == null) { if (from != null) image.imageProperty().unbind(); from = null; return; }
            from = v;
            image.imageProperty().bind(v.imageProperty());
            requestLayout();
        }

        void place() {
            source();
            double w = getWidth(), h = getHeight();
            image.setFitWidth(w);
            image.setFitHeight(h);
            Project.Zoom z = current();
            if (z == null || w < 1) return;
            double part = 1 / Math.max(1, z.scale), x = z.pivotX() * (1 - part) * w, y = z.pivotY() * (1 - part) * h, ww = part * w, hh = part * h;
            set(window, x, y, ww, hh);
            set(shade[0], 0, 0, w, y);
            set(shade[1], 0, y + hh, w, h - y - hh);
            set(shade[2], 0, y, x, hh);
            set(shade[3], x + ww, y, w - x - ww, hh);
            double[][] at = {{x, y}, {x + ww, y}, {x + ww, y + hh}, {x, y + hh}};
            for (int i = 0; i < 4; i++) { corners[i].setCenterX(at[i][0]); corners[i].setCenterY(at[i][1]); }
        }

        private void set(Rectangle r, double x, double y, double w, double h) { r.setX(x); r.setY(y); r.setWidth(Math.max(0, w)); r.setHeight(Math.max(0, h)); }
    }
}
