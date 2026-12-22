package com.emgn.newzeditor.ui;

import javafx.scene.Node;
import javafx.scene.control.Slider;
import javafx.scene.control.skin.SliderSkin;
import javafx.scene.layout.Region;

/**
 * Régua do visual novo: a parte já andada do trilho fica na cor de destaque (o JavaFX não tem isso no CSS). Nas réguas
 * que vão do negativo ao positivo (cores, velocidade, giro), a cor sai do zero. Quem escolhe esta pele é o newzeditor.css.
 */
public class FillSliderSkin extends SliderSkin {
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
    }

    private Node find(String styleClass) {
        return getChildren().stream().filter(n -> n.getStyleClass().contains(styleClass)).findFirst().orElseThrow();
    }

    @Override protected void layoutChildren(double x, double y, double w, double h) {
        super.layoutChildren(x, y, w, h);
        place();
    }

    private void place() {
        Slider s = getSkinnable();
        if (s == null) return;
        double left = track.getLayoutX(), wide = track.getLayoutBounds().getWidth(), high = track.getLayoutBounds().getHeight();
        double at = thumb.getLayoutX() + thumb.getLayoutBounds().getWidth() / 2;
        double from = s.getMin() < 0 && Math.abs(s.getMin() + s.getMax()) < 1e-6 ? left + wide / 2 : left;
        fill.resizeRelocate(Math.min(from, at), track.getLayoutY(), Math.abs(at - from), high);
    }
}
