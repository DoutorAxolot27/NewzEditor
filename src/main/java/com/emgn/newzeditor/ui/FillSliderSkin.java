package com.emgn.newzeditor.ui;

import javafx.scene.Node;
import javafx.scene.control.Slider;
import javafx.scene.control.skin.SliderSkin;
import javafx.scene.layout.Region;

/**
 * Régua do visual novo: a parte já andada do trilho fica na cor de destaque (o JavaFX não tem isso no CSS). Nas réguas
 * que vão do negativo ao positivo (cores, velocidade, giro), a cor sai do zero. Quem escolhe esta pele é o newzeditor.css.
 * Com valores diferentes nos itens escolhidos ({@link Adjust#RANGE}), a cor vai do menor ao maior deles.
 */
public class FillSliderSkin extends SliderSkin {
    /** Na régua que não é igual dos dois lados do zero (velocidade): a cor também sai do zero. */
    static final String FROM_ZERO = "newz-do-zero";
    private final Region fill = new Region();
    private final Node track, thumb;

    public FillSliderSkin(Slider s) {
        super(s);
        track = find("track");
        thumb = find("thumb");
        fill.getStyleClass().add("preenchido");
        fill.setManaged(false);
        fill.setMouseTransparent(true);
        getChildren().add(getChildren().indexOf(thumb), fill);
        thumb.layoutXProperty().addListener((o, a, b) -> place());
        thumb.layoutBoundsProperty().addListener((o, a, b) -> place());
        track.layoutBoundsProperty().addListener((o, a, b) -> place());
        s.getProperties().addListener((javafx.collections.MapChangeListener<Object, Object>) c -> place());
    }

    private Node find(String styleClass) {
        return getChildren().stream().filter(n -> n.getStyleClass().contains(styleClass)).findFirst().orElseThrow();
    }

    @Override protected void layoutChildren(double x, double y, double w, double h) {
        super.layoutChildren(x, y, w, h);
        place();
    }

    private static double share(Slider s, double v) {
        return Math.max(0, Math.min(1, (v - s.getMin()) / Math.max(1e-9, s.getMax() - s.getMin())));
    }

    private void place() {
        Slider s = getSkinnable();
        if (s == null) return;
        double left = track.getLayoutX(), wide = track.getLayoutBounds().getWidth(), high = track.getLayoutBounds().getHeight();
        double at = thumb.getLayoutX() + thumb.getLayoutBounds().getWidth() / 2;
        if (s.getProperties().get(Adjust.RANGE) instanceof double[] r) {
            double half = thumb.getLayoutBounds().getWidth() / 2, start = snappedLeftInset() + half, long_ = s.getWidth() - snappedLeftInset() - snappedRightInset() - 2 * half;
            double a = start + long_ * share(s, r[0]), b = start + long_ * share(s, r[1]);
            fill.resizeRelocate(a, track.getLayoutY(), Math.max(3, b - a), high);
            return;
        }
        double from = left;
        if (s.getMin() < 0 && Math.abs(s.getMin() + s.getMax()) < 1e-6) from = left + wide / 2;
        else if (s.getProperties().containsKey(FROM_ZERO)) {
            double half = thumb.getLayoutBounds().getWidth() / 2;
            from = snappedLeftInset() + half + (s.getWidth() - snappedLeftInset() - snappedRightInset() - 2 * half) * share(s, 0);
        }
        fill.resizeRelocate(Math.min(from, at), track.getLayoutY(), Math.abs(at - from), high);
    }
}
