package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.model.BlurRegion;
import com.emgn.newzeditor.model.Project;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Line;
import javafx.scene.shape.Polygon;

/**
 * Alças na prévia para mexer na imagem do trecho escolhido (como no Clipchamp): arrastar por dentro move,
 * os cantos mudam o tamanho e a bolinha de cima gira (Shift: de 15 em 15 graus; perto de 0/90/180 gruda).
 * Enquanto arrasta só muda a prévia; ao soltar, vira um passo do desfazer.
 */
final class TransformHandles {
    final Pane pane = new Pane();
    private final EditorApp app;
    private final Polygon box = new Polygon();
    private final Circle[] corners = new Circle[4];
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

    private enum Mode { MOVE, SCALE, ROTATE, CORNER }

    /** O que os cantos fazem (painel Posição): tamanho, perspectiva (o lado oposto anda junto, ao contrário) ou livre. Ctrl = livre. */
    enum CornerMode { SIZE, PERSPECTIVE, FREE }

    private CornerMode cornerMode = CornerMode.SIZE;
    /** Canto que está sendo arrastado (0 = em cima à esquerda, sentido do relógio). */
    private int corner;
    private boolean free;

    void setCornerMode(CornerMode m) {
        cornerMode = m;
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
        hook(box, Mode.MOVE, -1);
        hook(rotator, Mode.ROTATE, -1);
        show(false);
    }

    /** Cor das alças: a de destaque no visual novo, o roxo de sempre no clássico. */
    void setTheme(Theme t) {
        Color a = t.modern() ? t.accentColor() : Color.web("#8b7cf6");
        box.setStroke(a);
        stem.setStroke(a);
        rotator.setStroke(a);
        for (Circle c : corners) c.setStroke(a);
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
        for (int i = 0; i < 4; i++) {
            double[] at = {tf.cx(i), tf.cy(i)};
            if (region) at = windowCorner(tf, i);
            p[i] = local(n, b.getMinX() + at[0] * b.getWidth(), b.getMinY() + at[1] * b.getHeight());
        }
        if (p[0] == null || p[1] == null) { show(false); return; }
        box.getPoints().setAll(p[0].getX(), p[0].getY(), p[1].getX(), p[1].getY(), p[2].getX(), p[2].getY(), p[3].getX(), p[3].getY());
        for (int i = 0; i < 4; i++) { corners[i].setCenterX(p[i].getX()); corners[i].setCenterY(p[i].getY()); }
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
    }

    /** Canto i da janelinha em fração da imagem na tela (com a perspectiva do original, se ele tiver). */
    private static double[] windowCorner(Project.Transform tf, int i) {
        double[] at = {i == 0 || i == 3 ? tf.cropL() : 1 - tf.cropR(), i < 2 ? tf.cropT() : 1 - tf.cropB()};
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
            e.consume();
        });
    }

    /** A transformação nova, do começo do arrasto até o ponto p. */
    Project.Transform drag(Mode mode, Point2D p, boolean shift) {
        Project.Transform t = start.copy();
        if (window) return dragWindow(t, mode, p);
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
        double dx = b[0] - a[0], dy = b[1] - a[1];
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
        for (int k = 0; k < 8; k++) {
            c[k] = clamp(c[k], Project.Transform.MIN_CORNER, Project.Transform.MAX_CORNER);
            if (Math.abs(c[k] - Project.Transform.SQUARE[k]) < 0.01) c[k] = Project.Transform.SQUARE[k]; // gruda no lugar normal
            c[k] = Math.round(c[k] * 10000) / 10000.0;
        }
        if (!Project.Transform.cornersOk(c)) return last != null ? last : t;
        t.corners = c;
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
        if (mode.startsWith("CORNER")) { corner = mode.charAt(6) - '0'; return drag(Mode.CORNER, to, false); }
        return drag(Mode.valueOf(mode), to, false);
    }

    /** Só para o autoteste: o meio da imagem e um canto, em coordenadas da prévia. */
    Point2D centerForTest() { return centerNow(); }
    Point2D cornerForTest(int i) { return new Point2D(corners[i].getCenterX(), corners[i].getCenterY()); }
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
