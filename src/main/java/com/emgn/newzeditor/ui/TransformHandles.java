package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.model.BlurRegion;
import com.emgn.newzeditor.model.Project;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Line;
import javafx.scene.shape.Polygon;
import javafx.scene.shape.Rectangle;

import java.util.EnumMap;
import java.util.Map;

/**
 * Alças na prévia para mexer na imagem do trecho escolhido (como no Clipchamp): arrastar por dentro move,
 * os cantos mudam o tamanho, os lados achatam ou esticam (sem cortar) e a bolinha de cima gira (Shift: de 15 em 15 graus;
 * perto de 0/90/180 gruda). A barrinha perto da imagem troca o que os cantos fazem: tamanho, distorcer ou perspectiva.
 * Enquanto arrasta só muda a prévia; ao soltar, vira um passo do desfazer.
 */
final class TransformHandles {
    final Pane pane = new Pane();
    private final EditorApp app;
    private final Polygon box = new Polygon();
    private final Circle[] corners = new Circle[4];
    /** Alça no meio de cada lado: 0 = em cima, 1 = direita, 2 = embaixo, 3 = esquerda. */
    private final Rectangle[] sides = new Rectangle[4];
    /** Barrinha perto da imagem: aparece com o mouse em cima da prévia e o vídeo parado. */
    private final HBox bar = new HBox(2);
    private final Map<CornerMode, ToggleButton> barModes = new EnumMap<>(CornerMode.class);
    private final Button undistort = new Button();
    private Node area;
    /** Só para o autoteste: sem mouse, a barrinha aparece mesmo assim. */
    boolean barAlways;
    private final Circle rotator = new Circle(7);
    private final Line stem = new Line();
    private String clipId;
    /** Imagem que as alças acompanham: quando ela muda de lugar ou de tamanho (janela, prévia, layout), as alças vão junto. */
    private Node watched;
    private boolean refreshPending;
    private final javafx.beans.InvalidationListener follow = o -> {
        if (refreshPending) return;
        refreshPending = true;
        javafx.application.Platform.runLater(() -> { refreshPending = false; refresh(); });
    };

    private void watch(Node n) {
        if (n == watched) return;
        if (watched != null) {
            watched.localToSceneTransformProperty().removeListener(follow);
            watched.layoutBoundsProperty().removeListener(follow);
        }
        watched = n;
        if (n != null) {
            n.localToSceneTransformProperty().addListener(follow);
            n.layoutBoundsProperty().addListener(follow);
        }
    }
    /** Começo do arrasto: a transformação, o ponto e o meio da imagem (em coordenadas da prévia). */
    private Project.Transform start;
    private Point2D press, center;
    private boolean dragging;

    private enum Mode { MOVE, SCALE, ROTATE, CORNER, SIDE }

    /** O que os cantos fazem (painel Posição): tamanho, perspectiva (o lado oposto anda junto, ao contrário) ou livre. Ctrl = livre. */
    enum CornerMode { SIZE, PERSPECTIVE, FREE }

    private CornerMode cornerMode = CornerMode.SIZE;
    /** Canto que está sendo arrastado (0 = em cima à esquerda, sentido do relógio). */
    private int corner;
    private boolean free;

    void setCornerMode(CornerMode m) {
        cornerMode = m;
        barModes.forEach((k, b) -> b.setSelected(k == m));
        app.positionPanel.showCornerMode(m);
        for (Circle c : corners) c.setCursor(m == CornerMode.SIZE ? null : Cursor.CROSSHAIR);
        for (int i = 0; i < 4 && m == CornerMode.SIZE; i++) corners[i].setCursor(i % 2 == 0 ? Cursor.NW_RESIZE : Cursor.NE_RESIZE);
    }

    CornerMode cornerMode() { return cornerMode; }

    TransformHandles(EditorApp app) {
        this.app = app;
        pane.setPickOnBounds(false);
        pane.getProperties().put("alcas", true);
        Color accent = Color.web("#8b7cf6");
        box.setFill(Color.TRANSPARENT); // transparente mas "pegável": arrastar por dentro move
        box.setStroke(accent);
        box.setStrokeWidth(2);
        box.setCursor(Cursor.MOVE);
        stem.setStroke(accent);
        stem.setStrokeWidth(2);
        stem.setMouseTransparent(true);
        rotator.setFill(Color.WHITE);
        rotator.setStroke(accent);
        rotator.setStrokeWidth(2);
        rotator.setCursor(Cursor.HAND);
        pane.getChildren().addAll(box, stem, rotator);
        for (int i = 0; i < 4; i++) {
            Circle c = new Circle(6, Color.WHITE);
            c.setStroke(accent);
            c.setStrokeWidth(2);
            c.setCursor(i % 2 == 0 ? Cursor.NW_RESIZE : Cursor.NE_RESIZE);
            corners[i] = c;
            pane.getChildren().add(c);
            hook(c, Mode.CORNER, i);
        }
        for (int i = 0; i < 4; i++) {
            Rectangle r = new Rectangle(20, 8, Color.WHITE);
            r.setArcWidth(8);
            r.setArcHeight(8);
            r.setStroke(accent);
            r.setStrokeWidth(2);
            sides[i] = r;
            pane.getChildren().add(r);
            hook(r, Mode.SIDE, i);
        }
        buildBar();
        hook(box, Mode.MOVE, -1);
        hook(rotator, Mode.ROTATE, -1);
        show(false);
    }

    private void buildBar() {
        bar.getStyleClass().addAll("segmentos", "barra-foto");
        addMode(CornerMode.SIZE, t("Tamanho"), t("Puxar um canto da foto muda o tamanho dela"));
        addMode(CornerMode.FREE, t("Distorcer"), t("Puxar um canto da foto leva só ele: a foto entorta"));
        addMode(CornerMode.PERSPECTIVE, t("Perspectiva"), t("Puxar um canto da foto deixa ela de lado ou deitada"));
        barModes.get(cornerMode).setSelected(true);
        undistort.setGraphic(Icons.icon(Icons.REPLAY));
        undistort.getStyleClass().add("icone");
        undistort.setTooltip(new Tooltip(t("Tirar distorção")));
        undistort.setFocusTraversable(false);
        undistort.setOnAction(e -> {
            Project.Clip c = app.project == null || clipId == null ? null : app.project.clip(clipId);
            if (c == null) return;
            Project.Transform tf = c.tf().copy();
            tf.corners = null;
            app.setClipTransform(clipId, tf);
        });
        bar.getChildren().add(undistort);
        bar.addEventHandler(MouseEvent.MOUSE_PRESSED, MouseEvent::consume); // o clique é da barrinha, não da foto embaixo dela
        pane.getChildren().add(bar);
    }

    private void addMode(CornerMode m, String name, String tip) {
        ToggleButton b = new ToggleButton(name);
        b.setTooltip(new Tooltip(tip));
        b.setFocusTraversable(false);
        b.setOnAction(e -> setCornerMode(m)); // clicar no que já está ligado não o apaga
        barModes.put(m, b);
        bar.getChildren().add(b);
    }

    /** Onde o mouse precisa estar para a barrinha aparecer (a prévia). */
    void setArea(Node n) {
        area = n;
        n.hoverProperty().addListener((o, a, b) -> refresh());
    }

    private void placeBar(Point2D[] p, boolean region, boolean distorted) {
        boolean on = !region && !dragging && area != null && (area.isHover() || barAlways) && !app.player.isPlaying();
        bar.setVisible(on);
        if (!on) return;
        Adjust.see(undistort, distorted);
        double low = Double.NEGATIVE_INFINITY, x0 = Double.POSITIVE_INFINITY, x1 = Double.NEGATIVE_INFINITY;
        for (Point2D q : p) { low = Math.max(low, q.getY()); x0 = Math.min(x0, q.getX()); x1 = Math.max(x1, q.getX()); }
        double w = bar.prefWidth(-1), h = bar.prefHeight(-1);
        // embaixo da foto; se não couber (foto do tamanho do quadro), por cima da borda de baixo dela
        bar.relocate(Math.round(clamp((x0 + x1) / 2 - w / 2, 6, Math.max(6, pane.getWidth() - w - 6))),
                Math.round(clamp(low + 14, 6, Math.max(6, pane.getHeight() - h - 14))));
    }

    /** Cor das alças: a de destaque no visual novo, o roxo de sempre no clássico. */
    void setTheme(Theme t) {
        Color a = t.modern() ? t.accentColor() : Color.web("#8b7cf6");
        box.setStroke(a);
        stem.setStroke(a);
        rotator.setStroke(a);
        for (Circle c : corners) c.setStroke(a);
        for (Rectangle r : sides) r.setStroke(a);
    }

    private void show(boolean on) {
        for (Node n : pane.getChildren()) n.setVisible(on);
    }

    /** Trecho escolhido agora (só vídeo e imagem têm alças). */
    void setClip(String id) {
        clipId = id;
        refresh();
    }

    String clipId() { return clipId; }

    /** Põe as alças em volta da imagem do trecho (a cada quadro da prévia e depois de cada mudança). */
    void refresh() {
        Node n = clipId == null ? null : app.visualNodeFor(clipId);
        watch(n);
        if (n == null || !n.isVisible()) { show(false); return; }
        Bounds b = n.getLayoutBounds();
        if (b.getWidth() < 1 || b.getHeight() < 1) { show(false); return; }
        // com perspectiva / 4 cantos, as alças ficam nos cantos distorcidos
        Project.Clip clip = app.project == null ? null : app.project.clip(clipId);
        Project.Transform tf = clip == null ? Project.Transform.NONE : clip.tf(); // durante o arrasto já é o novo
        Point2D[] p = new Point2D[4];
        // "Desfocar uma parte": as alças ficam em volta da janelinha, não da imagem inteira
        boolean region = BlurRegion.is(app.project, clip);
        double[] zoom = region ? app.zoomNow(clip) : null;
        for (int i = 0; i < 4; i++) {
            double[] at = {tf.cx(i), tf.cy(i)};
            if (region) at = windowCorner(tf, zoom, i);
            p[i] = local(n, b.getMinX() + at[0] * b.getWidth(), b.getMinY() + at[1] * b.getHeight());
        }
        if (p[0] == null || p[1] == null) { show(false); return; }
        box.getPoints().setAll(p[0].getX(), p[0].getY(), p[1].getX(), p[1].getY(), p[2].getX(), p[2].getY(), p[3].getX(), p[3].getY());
        for (int i = 0; i < 4; i++) { corners[i].setCenterX(p[i].getX()); corners[i].setCenterY(p[i].getY()); }
        for (int i = 0; i < 4; i++) {
            Point2D a = p[i], z = p[(i + 1) % 4], m = a.midpoint(z);
            Rectangle r = sides[i];
            r.setX(m.getX() - r.getWidth() / 2);
            r.setY(m.getY() - r.getHeight() / 2);
            double angle = Math.toDegrees(Math.atan2(z.getY() - a.getY(), z.getX() - a.getX()));
            r.setRotate(angle);
            r.setCursor(Math.abs(Math.sin(Math.toRadians(angle))) > 0.7 ? Cursor.H_RESIZE : Cursor.V_RESIZE);
        }
        // a bolinha de girar fica acima do meio da borda de cima (de cima da imagem, mesmo girada)
        Point2D top = p[0].midpoint(p[1]);
        Point2D mid = local(n, b.getMinX() + b.getWidth() / 2, b.getMinY() + b.getHeight() / 2);
        Point2D up = top.subtract(mid);
        double len = up.magnitude();
        Point2D dir = len < 1e-6 ? new Point2D(0, -1) : up.multiply(1 / len);
        // espelhado de cabeça para baixo, "cima" da imagem fica embaixo: a bolinha vai junto
        Point2D knob = top.add(dir.multiply(28));
        stem.setStartX(top.getX()); stem.setStartY(top.getY());
        stem.setEndX(knob.getX()); stem.setEndY(knob.getY());
        rotator.setCenterX(knob.getX()); rotator.setCenterY(knob.getY());
        show(true);
        rotator.setVisible(!region);
        stem.setVisible(!region);
        for (int i = 0; i < 4; i++) sides[i].setVisible(!region && p[i].distance(p[(i + 1) % 4]) > 60); // foto pequena: só os cantos
        placeBar(p, region, tf.hasCorners());
    }

    /** Canto i da janelinha em fração da imagem na tela (com a perspectiva do original, se ele tiver). */
    private static double[] windowCorner(Project.Transform tf, double[] zoom, int i) {
        double[] c = PreviewFrame.zoomed(new double[]{tf.cropL(), tf.cropT(), tf.cropR(), tf.cropB()}, zoom);
        double[] at = {i == 0 || i == 3 ? c[0] : 1 - c[2], i < 2 ? c[1] : 1 - c[3]};
        double[] m = tf.hasCorners() ? Project.Transform.map(Project.Transform.homography(tf.corners), at[0], at[1]) : null;
        return m == null ? at : m;
    }

    private Point2D local(Node n, double x, double y) {
        Point2D s = n.localToScene(x, y);
        return s == null ? null : pane.sceneToLocal(s);
    }

    private Point2D centerNow() {
        Node n = app.visualNodeFor(clipId);
        if (n == null) return null;
        Bounds b = n.getLayoutBounds();
        return local(n, b.getMinX() + b.getWidth() / 2, b.getMinY() + b.getHeight() / 2);
    }

    private void hook(Node handle, Mode mode, int index) {
        handle.addEventHandler(MouseEvent.MOUSE_PRESSED, e -> {
            corner = index;
            last = null;
            free = e.isShortcutDown();
            if (clipId == null) return;
            Project.Clip c = app.project == null ? null : app.project.clip(clipId);
            if (c == null) return;
            start = app.regionStart(c);
            window = BlurRegion.is(app.project, c);
            press = pane.sceneToLocal(e.getSceneX(), e.getSceneY());
            center = centerNow();
            dragging = center != null;
            e.consume();
        });
        handle.addEventHandler(MouseEvent.MOUSE_DRAGGED, e -> {
            if (!dragging) return;
            Point2D p = pane.sceneToLocal(e.getSceneX(), e.getSceneY());
            free = e.isShortcutDown();
            Project.Transform t = drag(mode, p, e.isShiftDown());
            app.previewTransform(clipId, t);
            e.consume();
        });
        handle.addEventHandler(MouseEvent.MOUSE_RELEASED, e -> {
            if (!dragging) return;
            dragging = false;
            Point2D p = pane.sceneToLocal(e.getSceneX(), e.getSceneY());
            app.setClipTransform(clipId, p.distance(press) < 1 ? start : drag(mode, p, e.isShiftDown()));
            refresh(); // a barrinha volta
            e.consume();
        });
    }

    /** A transformação nova, do começo do arrasto até o ponto p. */
    Project.Transform drag(Mode mode, Point2D p, boolean shift) {
        Project.Transform t = start.copy();
        if (window) return dragWindow(t, mode, p);
        if (mode == Mode.SIDE) return dragSide(t, p);
        if (mode == Mode.CORNER) {
            CornerMode cm = free ? CornerMode.FREE : cornerMode;
            if (cm == CornerMode.SIZE) mode = Mode.SCALE;
            else return dragCorner(t, cm, p, shift);
        }
        double fw = app.frame.width(), fh = app.frame.height();
        switch (mode) {
            case MOVE -> {
                t.x = clamp(start.x + (p.getX() - press.getX()) / fw, Project.Transform.MIN_POS, Project.Transform.MAX_POS);
                t.y = clamp(start.y + (p.getY() - press.getY()) / fh, Project.Transform.MIN_POS, Project.Transform.MAX_POS);
                // gruda no meio do quadro (6 px)
                if (Math.abs(t.x - 0.5) * fw < 6) t.x = 0.5;
                if (Math.abs(t.y - 0.5) * fh < 6) t.y = 0.5;
            }
            case SCALE -> {
                double d0 = press.distance(center), d1 = p.distance(center);
                if (d0 > 1) t.scale = clamp(start.scale * d1 / d0, Project.Transform.MIN_SCALE, Project.Transform.MAX_SCALE);
                if (Math.abs(t.scale - 1) < 0.03) t.scale = 1; // gruda no "cabe inteira"
            }
            case ROTATE -> {
                double a0 = Math.toDegrees(Math.atan2(press.getY() - center.getY(), press.getX() - center.getX()));
                double a1 = Math.toDegrees(Math.atan2(p.getY() - center.getY(), p.getX() - center.getX()));
                double r = Project.Transform.norm(start.rotation + a1 - a0);
                if (shift) r = Math.round(r / 15) * 15.0;
                else for (double snap = -180; snap <= 180; snap += 90) if (Math.abs(r - snap) < 4) r = snap;
                t.rotation = Project.Transform.norm(Math.round(r * 10) / 10.0);
            }
        }
        return t;
    }

    /** A janelinha de "Desfocar uma parte": arrastar leva só ela (a imagem borrada fica em cima do original); o canto muda o tamanho. */
    private boolean window;

    private Project.Transform dragWindow(Project.Transform t, Mode mode, Point2D p) {
        Point2D f0 = fraction(press), f1 = fraction(p);
        if (f0 == null || f1 == null) return t;
        double[] a = {f0.getX(), f0.getY()}, b = {f1.getX(), f1.getY()};
        if (t.hasCorners()) {
            double[] hm = Project.Transform.homography(t.corners);
            a = Project.Transform.unmap(hm, a[0], a[1]);
            b = Project.Transform.unmap(hm, b[0], b[1]);
            if (a == null || b == null) return t;
        }
        double[] zoom = app.zoomNow(app.project.clip(clipId));
        double k = zoom == null ? 1 : zoom[0]; // com a imagem aproximada, o mouse anda menos nela
        double dx = (b[0] - a[0]) / k, dy = (b[1] - a[1]) / k;
        t.crop = mode == Mode.MOVE ? BlurRegion.move(start.crop, dx, dy) : BlurRegion.resize(start.crop, corner, dx, dy);
        return t;
    }

    /**
     * Arrasto de um canto na perspectiva ou livre. A conta é feita em fração da imagem (o tamanho, o giro e o
     * espelho não mudam durante o arrasto). Se a distorção ficaria impossível (cantos cruzando), fica a última boa.
     */
    private Project.Transform dragCorner(Project.Transform t, CornerMode cm, Point2D p, boolean shift) {
        Point2D f0 = fraction(press), f1 = fraction(p);
        if (f0 == null || f1 == null) return t;
        double dx = f1.getX() - f0.getX(), dy = f1.getY() - f0.getY();
        double[] c = new double[8];
        for (int i = 0; i < 4; i++) { c[2 * i] = start.cx(i); c[2 * i + 1] = start.cy(i); }
        int i = corner;
        if (cm == CornerMode.FREE) {
            c[2 * i] += dx;
            c[2 * i + 1] += dy;
        } else if (Math.abs(dy) >= Math.abs(dx)) {
            // vertical: este canto e o do mesmo lado (esquerdo ou direito) se aproximam ou se afastam = "de lado"
            int partner = 3 - i; // 0 <-> 3, 1 <-> 2
            c[2 * i + 1] += dy;
            c[2 * partner + 1] -= dy;
        } else {
            // horizontal: este canto e o da mesma borda (de cima ou de baixo) = "deitado para trás"
            int partner = i ^ 1; // 0 <-> 1, 2 <-> 3
            c[2 * i] += dx;
            c[2 * partner] -= dx;
        }
        return distorted(t, c);
    }

    /** A foto nunca fica mais fina que isto (fração do tamanho dela). */
    private static final double MIN_SIDE = 0.05;

    /** Arrasto de um lado: os dois cantos dele andam juntos e a foto achata ou estica inteira (nada é cortado). */
    private Project.Transform dragSide(Project.Transform t, Point2D p) {
        Point2D f0 = fraction(press), f1 = fraction(p);
        if (f0 == null || f1 == null) return t;
        boolean upDown = corner % 2 == 0;
        int axis = upDown ? 1 : 0;
        double d = upDown ? f1.getY() - f0.getY() : f1.getX() - f0.getX();
        double[] c = new double[8];
        for (int i = 0; i < 4; i++) { c[2 * i] = start.cx(i); c[2 * i + 1] = start.cy(i); }
        int[] mine = {corner, (corner + 1) % 4};
        boolean before = corner == 0 || corner == 3; // em cima e à esquerda: o lado oposto tem números maiores
        for (int k : mine) {
            double here = c[2 * k + axis], other = c[2 * (upDown ? 3 - k : k ^ 1) + axis];
            d = before ? Math.min(d, other - MIN_SIDE - here) : Math.max(d, other + MIN_SIDE - here);
            d = clamp(d, Project.Transform.MIN_CORNER - here, Project.Transform.MAX_CORNER - here);
        }
        for (int k : mine) c[2 * k + axis] += d;
        return distorted(t, c);
    }

    private Project.Transform distorted(Project.Transform t, double[] c) {
        for (int k = 0; k < 8; k++) {
            c[k] = clamp(c[k], Project.Transform.MIN_CORNER, Project.Transform.MAX_CORNER);
            if (Math.abs(c[k] - Project.Transform.SQUARE[k]) < 0.01) c[k] = Project.Transform.SQUARE[k]; // gruda no lugar normal
            c[k] = Math.round(c[k] * 10000) / 10000.0;
        }
        if (!Project.Transform.cornersOk(c)) return last != null ? last : t;
        t.corners = java.util.Arrays.equals(c, Project.Transform.SQUARE) ? null : c;
        last = t;
        return t;
    }

    private Project.Transform last;

    /** Ponto da prévia em fração da imagem (antes do tamanho, do giro e do espelho). */
    private Point2D fraction(Point2D inPane) {
        Node n = app.visualNodeFor(clipId);
        if (n == null) return null;
        Bounds b = n.getLayoutBounds();
        Point2D l = n.sceneToLocal(pane.localToScene(inPane));
        return l == null ? null : new Point2D((l.getX() - b.getMinX()) / b.getWidth(), (l.getY() - b.getMinY()) / b.getHeight());
    }

    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }

    /** Só para o autoteste: arrasta como o mouse (MOVE = por dentro, SCALE = canto, ROTATE = bolinha). */
    Project.Transform dragForTest(String mode, Point2D from, Point2D to) {
        Project.Clip c = app.project.clip(clipId);
        start = app.regionStart(c);
        window = BlurRegion.is(app.project, c);
        press = from;
        center = centerNow();
        last = null;
        free = false;
        if (mode.equals("SCALE")) // como no mouse: o canto que foi pego
            for (int i = 0; i < 4; i++) if (cornerForTest(i).distance(from) < cornerForTest(corner).distance(from)) corner = i;
        if (mode.startsWith("SIDE")) { corner = mode.charAt(4) - '0'; return drag(Mode.SIDE, to, false); }
        if (mode.startsWith("CORNER")) { corner = mode.charAt(6) - '0'; return drag(Mode.CORNER, to, false); }
        return drag(Mode.valueOf(mode), to, false);
    }

    /** Só para o autoteste: o meio da imagem e um canto, em coordenadas da prévia. */
    Point2D centerForTest() { return centerNow(); }
    Point2D cornerForTest(int i) { return new Point2D(corners[i].getCenterX(), corners[i].getCenterY()); }
    Point2D sideForTest(int i) { return new Point2D(sides[i].getX() + sides[i].getWidth() / 2, sides[i].getY() + sides[i].getHeight() / 2); }
    HBox barForTest() { return bar; }
    ToggleButton barModeForTest(CornerMode m) { return barModes.get(m); }
    Button undistortForTest() { return undistort; }
    Point2D rotatorForTest() { return new Point2D(rotator.getCenterX(), rotator.getCenterY()); }
    boolean shownForTest() { return box.isVisible(); }
    boolean rotatorShownForTest() { return rotator.isVisible(); }

    /** Distância (px) entre os cantos das alças e os cantos da imagem de verdade (0 = em cima dela). */
    double offsetForTest() {
        Node n = clipId == null ? null : app.visualNodeFor(clipId);
        if (n == null) return -1;
        Bounds b = n.getLayoutBounds();
        Point2D a = local(n, b.getMinX(), b.getMinY()), z = local(n, b.getMaxX(), b.getMaxY());
        if (a == null || z == null) return -1;
        return Math.max(a.distance(cornerForTest(0)), z.distance(cornerForTest(2)));
    }
}
