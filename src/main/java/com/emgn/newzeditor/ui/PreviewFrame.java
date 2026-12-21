package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.model.Project;
import javafx.beans.property.ReadOnlyDoubleProperty;
import javafx.beans.property.ReadOnlyDoubleWrapper;
import javafx.scene.Node;
import javafx.scene.layout.Region;
import javafx.scene.image.ImageView;
import javafx.scene.shape.Rectangle;

/**
 * O quadro do vídeo na prévia: o tamanho da imagem do vídeo principal (ou 16:9 dentro da prévia, sem vídeo), no
 * meio da área da prévia. Vídeos e imagens por cima cabem nele, e a posição/tamanho/giro (v8) é contada nele,
 * como no MP4. O que sai do quadro é cortado (o MP4 também corta).
 */
final class PreviewFrame {
    private final Region host;
    private final ImageView main;
    private final ReadOnlyDoubleWrapper w = new ReadOnlyDoubleWrapper(1), h = new ReadOnlyDoubleWrapper(1);

    PreviewFrame(Region host, ImageView main) {
        this.host = host;
        this.main = main;
        Runnable r = this::update;
        main.layoutBoundsProperty().addListener((o, a, b) -> r.run());
        main.visibleProperty().addListener((o, a, b) -> r.run());
        host.widthProperty().addListener((o, a, b) -> r.run());
        host.heightProperty().addListener((o, a, b) -> r.run());
    }

    ReadOnlyDoubleProperty widthProperty() { return w.getReadOnlyProperty(); }
    ReadOnlyDoubleProperty heightProperty() { return h.getReadOnlyProperty(); }
    double width() { return w.get(); }
    double height() { return h.get(); }

    private void update() {
        double fw = main.isVisible() ? main.getLayoutBounds().getWidth() : 0;
        double fh = main.isVisible() ? main.getLayoutBounds().getHeight() : 0;
        if (fw < 2 || fh < 2) {
            double hw = host.getWidth(), hh = host.getHeight();
            fw = Math.min(hw, hh * 16 / 9.0);
            fh = fw * 9 / 16.0;
        }
        w.set(Math.max(1, fw));
        h.set(Math.max(1, fh));
    }

    /** Um recorte do tamanho do quadro, no meio da prévia (para um nó que ocupa a prévia inteira). */
    Rectangle newClip() {
        Rectangle r = new Rectangle();
        r.widthProperty().bind(w);
        r.heightProperty().bind(h);
        r.xProperty().bind(host.widthProperty().subtract(w).divide(2));
        r.yProperty().bind(host.heightProperty().subtract(h).divide(2));
        return r;
    }

    /**
     * Põe a posição, o tamanho, o giro e o espelho no nó (um vídeo ou imagem centrado na prévia, do tamanho que
     * cabe no quadro). A conta do JavaFX (escala, depois giro, em volta do meio do nó) é a mesma do MP4.
     */
    void apply(Node n, Project.Transform t) {
        if (t == null) t = Project.Transform.NONE;
        n.setTranslateX((t.x - 0.5) * width());
        n.setTranslateY((t.y - 0.5) * height());
        n.setScaleX(t.scale * (t.flipH ? -1 : 1));
        n.setScaleY(t.scale * (t.flipV ? -1 : 1));
        n.setRotate(t.rotation);
        ColorEffect.setCorners(n, t.hasCorners() ? t.corners : null);
        setCrop(n, t.hasCrop() ? t.crop : null);
    }

    private static final String CROP = "newz.crop", CROP_RECT = "newz.cropRect";

    /**
     * Recorte (v13): só a parte pedida da imagem aparece (esquerda, em cima, direita, embaixo, em fração dela); o resto
     * fica transparente (na principal, o fundo preto). A parte que fica não sai do lugar. Mesma conta do MP4
     * ({@code Exporter.transformFilters}).
     */
    static void setCrop(Node n, double[] c) {
        if (c == null) {
            if (n.getProperties().remove(CROP) != null) n.setClip(null);
            return;
        }
        n.getProperties().put(CROP, c.clone());
        Rectangle r = n.getProperties().get(CROP_RECT) instanceof Rectangle x ? x : null;
        if (r == null) {
            Rectangle made = new Rectangle();
            r = made;
            n.getProperties().put(CROP_RECT, made);
            n.layoutBoundsProperty().addListener((o, a, b) -> fitCrop(n, made));
        }
        fitCrop(n, r);
        if (n.getClip() != r) n.setClip(r);
    }

    private static void fitCrop(Node n, Rectangle r) {
        if (!(n.getProperties().get(CROP) instanceof double[] q)) return;
        javafx.geometry.Bounds b = n.getLayoutBounds();
        r.setX(b.getMinX() + q[0] * b.getWidth());
        r.setY(b.getMinY() + q[1] * b.getHeight());
        r.setWidth(Math.max(0, b.getWidth() * (1 - q[0] - q[2])));
        r.setHeight(Math.max(0, b.getHeight() * (1 - q[1] - q[3])));
    }
}
