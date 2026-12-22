package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import javafx.css.PseudoClass;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.CustomMenuItem;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;

import java.util.EnumMap;
import java.util.Map;

/**
 * Botão "Temas" da barra de cima (editor e menu inicial): um desenho de cada tema, claro ou escuro, e as cores
 * (estilo e destaque) em submenus. O menu fica aberto enquanto você experimenta.
 */
final class ThemeMenu extends MenuButton {
    private static final PseudoClass ACTIVE = PseudoClass.getPseudoClass("ativo");
    private static final double W = 116, H = 68;

    private final EditorApp app;
    final Map<Theme.Look, Button> cards = new EnumMap<>(Theme.Look.class);
    final ToggleButton dark = new ToggleButton(t("Escuro")), light = new ToggleButton(t("Claro"));

    ThemeMenu(EditorApp app) {
        super(t("Temas"), Icons.icon(Icons.PALETTE));
        this.app = app;
        setId("botao-temas");
        setTooltip(new Tooltip(t("Trocar o desenho e as cores do editor")));

        HBox row = new HBox(8);
        for (Theme.Look l : Theme.Look.values()) {
            Button b = new Button(t(l.title), new Canvas(W, H));
            b.setContentDisplay(ContentDisplay.TOP);
            b.getStyleClass().add("cartao-tema");
            b.setOnAction(e -> { app.theme.setLook(l); changed(t("Tema: {0}", t(l.title))); });
            cards.put(l, b);
            row.getChildren().add(b);
        }
        dark.setOnAction(e -> { app.theme.setDark(true); changed(t("Modo escuro")); });
        light.setOnAction(e -> { app.theme.setDark(false); changed(t("Modo claro")); });
        HBox mode = new HBox(dark, light);
        mode.getStyleClass().add("segmentos");
        mode.setMaxWidth(USE_PREF_SIZE);
        CustomMenuItem top = new CustomMenuItem(new VBox(10, row, mode), false);
        top.getStyleClass().add("menu-fixo");

        Menu styles = new Menu(t("Estilo"));
        for (Theme.Style s : Theme.STYLES) {
            // amostra: fundo do estilo (no lado escuro) com a cor dele por cima
            StackPane chip = new StackPane(new Circle(5, Color.web(s.accent())));
            chip.setStyle("-fx-background-color: " + s.dark().superficie() + "; -fx-background-radius: 4; -fx-border-color: " + s.dark().borda() + "; -fx-border-radius: 4;");
            chip.setPrefSize(22, 16);
            MenuItem mi = new MenuItem(t(s.name()), chip);
            mi.setOnAction(e -> { app.theme.setStyle(s); changed(t("Estilo: {0}", t(s.name()))); });
            styles.getItems().add(mi);
        }
        Menu accents = new Menu(t("Cor de destaque"));
        for (Theme.Accent a : Theme.ACCENTS) {
            MenuItem mi = new MenuItem(t(a.name()), new Circle(7, Color.web(a.hex())));
            mi.setOnAction(e -> { app.theme.setAccent(a); changed(t("Cor de destaque: {0}", t(a.name()))); });
            accents.getItems().add(mi);
        }
        getItems().addAll(top, new SeparatorMenuItem(), styles, accents);
        setOnShowing(e -> refresh());
        setOnShown(e -> refresh()); // a janelinha do menu só existe agora: recebe as cores do tema
    }

    private void changed(String status) {
        app.applyTheme();
        refresh();
        app.setStatus(status);
    }

    /** Marca o que está em uso e desenha as amostras com as cores que cada tema está usando. */
    void refresh() {
        cards.forEach((l, b) -> {
            b.pseudoClassStateChanged(ACTIVE, l == app.theme.look());
            Theme.Style s = app.theme.styleOf(l);
            sample(((Canvas) b.getGraphic()).getGraphicsContext2D(), l, app.theme.dark() ? s.dark() : s.light(), Color.web(app.theme.accentOf(l).hex()));
        });
        dark.setSelected(app.theme.dark());
        light.setSelected(!app.theme.dark());
        var popup = getItems().get(0).getParentPopup();
        if (popup != null && popup.getScene() != null) app.theme.apply(popup.getScene().getRoot());
    }

    /** Miniatura do editor: biblioteca, prévia, ajustes e a timeline com a cara do tema. */
    private static void sample(GraphicsContext g, Theme.Look l, Theme.Palette p, Color accent) {
        boolean film = l == Theme.Look.PELICULA;
        double r = film ? 0 : l == Theme.Look.ORIGINAL ? 6 : 3;
        Color panel = Color.web(p.superficie());
        g.setFill(Color.web(p.fundo()));
        g.fillRect(0, 0, W, H);
        g.setFill(panel);
        g.fillRoundRect(4, 5, 22, 32, r, r);
        g.fillRoundRect(90, 5, 22, 32, r, r);
        g.setFill(Color.web("#0b0a09"));
        g.fillRoundRect(30, 5, 56, 32, r, r);
        g.setFill(Color.web("#6fa8c9"));
        g.fillRect(33, 8, 50, 16);
        g.setFill(Color.web("#5c9a45"));
        g.fillRect(33, 24, 50, 10);
        g.setFill(panel);
        if (film) {
            g.setFill(Color.web("#0b0a09"));
            g.fillRect(4, 44, 104, 20);
            g.setFill(Color.web(p.fundo()).interpolate(Color.web("#8f8877"), p.fundo().equals("#171614") ? 1 : 0));
            for (double x = 7; x < 104; x += 7) { g.fillRect(x, 45.5, 4, 2.5); g.fillRect(x, 60, 4, 2.5); }
            g.setFill(Color.web("#6fa8c9")); g.fillRect(4, 50, 38, 8);
            g.setFill(Color.web("#5c9a45")); g.fillRect(43, 50, 40, 8);
            g.setFill(Color.web("#9a6a3c")); g.fillRect(84, 50, 24, 8);
            g.setFill(Color.web("#d8432e")); g.fillRect(57, 42, 1.5, 24);
            g.setFill(accent); g.fillRect(52, 39, 12, 5);
        } else {
            g.setFill(panel.interpolate(accent, 0.7)); g.fillRoundRect(4, 45, 44, 11, r, r);
            g.setFill(panel.interpolate(accent, 0.45)); g.fillRoundRect(50, 45, 58, 11, r, r);
            g.setFill(panel.interpolate(Color.web("#5fa874"), 0.6)); g.fillRoundRect(4, 59, 104, 6, r, r);
            g.setFill(Color.web(p.texto())); g.fillRect(57, 41, 1.5, 25);
        }
    }
}
