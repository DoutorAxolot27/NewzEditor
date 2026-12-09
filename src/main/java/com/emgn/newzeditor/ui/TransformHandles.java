package com.emgn.newzeditor.ui;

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
    /** Começo do arrasto: a transformação, o ponto e o meio da imagem (em coordenadas da prévia). */
    private Project.Transform start;
    private Point2D press, center;
    private boolean dragging;

    private enum Mode { MOVE, SCALE, ROTATE }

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
            hook(c, Mode.SCALE);
        }
        hook(box, Mode.MOVE);
        hook(rotator, Mode.ROTATE);
        show(false);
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
        if (n == null || !n.isVisible()) { show(false); return; }
        Bounds b = n.getLayoutBounds();
        if (b.getWidth() < 1 || b.getHeight() < 1) { show(false); return; }
        Point2D[] p = {
                local(n, b.getMinX(), b.getMinY()), local(n, b.getMaxX(), b.getMinY()),
                local(n, b.getMaxX(), b.getMaxY()), local(n, b.getMinX(), b.getMaxY())};
        if (p[0] == null) { show(false); return; }
        box.getPoints().setAll(p[0].getX(), p[0].getY(), p[1].getX(), p[1].getY(), p[2].getX(), p[2].getY(), p[3].getX(), p[3].getY());
        for (int i = 0; i < 4; i++) { corners[i].setCenterX(p[i].getX()); corners[i].setCenterY(p[i].getY()); }
        // a bolinha de girar fica acima do meio da borda de cima (de cima da imagem, mesmo girada)
        Point2D top = local(n, b.getMinX() + b.getWidth() / 2, b.getMinY());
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

    private void hook(Node handle, Mode mode) {
        handle.addEventHandler(MouseEvent.MOUSE_PRESSED, e -> {
            if (clipId == null) return;
            Project.Clip c = app.project == null ? null : app.project.clip(clipId);
            if (c == null) return;
            start = c.tf().copy();
            press = pane.sceneToLocal(e.getSceneX(), e.getSceneY());
            center = centerNow();
            dragging = center != null;
            e.consume();
        });
        handle.addEventHandler(MouseEvent.MOUSE_DRAGGED, e -> {
            if (!dragging) return;
            Point2D p = pane.sceneToLocal(e.getSceneX(), e.getSceneY());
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

    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }

    /** Só para o autoteste: arrasta como o mouse (MOVE = por dentro, SCALE = canto, ROTATE = bolinha). */
    Project.Transform dragForTest(String mode, Point2D from, Point2D to) {
        Project.Clip c = app.project.clip(clipId);
        start = c.tf().copy();
        press = from;
        center = centerNow();
        return drag(Mode.valueOf(mode), to, false);
    }

    /** Só para o autoteste: o meio da imagem e um canto, em coordenadas da prévia. */
    Point2D centerForTest() { return centerNow(); }
    Point2D cornerForTest(int i) { return new Point2D(corners[i].getCenterX(), corners[i].getCenterY()); }
    Point2D rotatorForTest() { return new Point2D(rotator.getCenterX(), rotator.getCenterY()); }
    boolean shownForTest() { return box.isVisible(); }
}
