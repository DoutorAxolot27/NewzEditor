package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.MenuBar;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.shape.SVGPath;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

import java.util.List;

/**
 * Janela sem a barra branca do Windows: a barra de cima do editor vira a barra da janela.
 * Arrastar a barra move a janela, clique duplo maximiza, as bordas redimensionam
 * e os botões minimizar / maximizar / fechar ficam no canto, na cor do tema.
 */
final class WindowChrome {
    private static final double EDGE = 6;

    private final Stage stage;
    private boolean maximized;
    private Rectangle2D restore;
    private final List<Button> maxButtons = new java.util.ArrayList<>();

    // arrasto da janela e redimensionamento
    private double pressX, pressY, startX, startY, startW, startH;
    private Cursor resize = Cursor.DEFAULT;
    private boolean moving;

    WindowChrome(Stage stage) {
        this.stage = stage;
        stage.initStyle(StageStyle.UNDECORATED);
    }

    boolean isMaximized() { return maximized; }

    /** Tamanho e posição de quando a janela não está maximizada (para lembrar ao fechar). */
    Rectangle2D normalBounds() {
        return maximized && restore != null ? restore : new Rectangle2D(stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight());
    }

    /** Bordas da cena redimensionam a janela (menos quando maximizada). */
    void install(Scene scene) {
        scene.addEventFilter(MouseEvent.MOUSE_MOVED, e -> {
            resize = maximized ? Cursor.DEFAULT : edgeCursor(scene, e.getSceneX(), e.getSceneY());
            if (resize != Cursor.DEFAULT) scene.setCursor(resize);
            else if (scene.getCursor() != null && isResizeCursor(scene.getCursor())) scene.setCursor(null);
        });
        scene.addEventFilter(MouseEvent.MOUSE_EXITED_TARGET, e -> {
            if (e.getTarget() == scene && resize != Cursor.DEFAULT && !e.isPrimaryButtonDown()) { resize = Cursor.DEFAULT; scene.setCursor(null); }
        });
        scene.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            // a borda é medida no clique (não vale a última posição do mouse, que pode ter saído da janela pela borda)
            resize = maximized || e.isSynthesized() ? Cursor.DEFAULT : edgeCursor(scene, e.getSceneX(), e.getSceneY());
            if (resize == Cursor.DEFAULT || e.getButton() != MouseButton.PRIMARY) { resize = Cursor.DEFAULT; return; }
            pressX = e.getScreenX(); pressY = e.getScreenY();
            startX = stage.getX(); startY = stage.getY(); startW = stage.getWidth(); startH = stage.getHeight();
            e.consume();
        });
        scene.addEventFilter(MouseEvent.MOUSE_DRAGGED, e -> {
            if (resize == Cursor.DEFAULT || moving) return;
            double dx = e.getScreenX() - pressX, dy = e.getScreenY() - pressY;
            double minW = stage.getMinWidth(), minH = stage.getMinHeight();
            boolean w = resize == Cursor.W_RESIZE || resize == Cursor.NW_RESIZE || resize == Cursor.SW_RESIZE;
            boolean east = resize == Cursor.E_RESIZE || resize == Cursor.NE_RESIZE || resize == Cursor.SE_RESIZE;
            boolean n = resize == Cursor.N_RESIZE || resize == Cursor.NW_RESIZE || resize == Cursor.NE_RESIZE;
            boolean s = resize == Cursor.S_RESIZE || resize == Cursor.SW_RESIZE || resize == Cursor.SE_RESIZE;
            if (east) stage.setWidth(Math.max(minW, startW + dx));
            if (s) stage.setHeight(Math.max(minH, startH + dy));
            if (w) { double nw = Math.max(minW, startW - dx); stage.setX(startX + startW - nw); stage.setWidth(nw); }
            if (n) { double nh = Math.max(minH, startH - dy); stage.setY(startY + startH - nh); stage.setHeight(nh); }
            e.consume();
        });
        scene.addEventFilter(MouseEvent.MOUSE_RELEASED, e -> {
            if (resize != Cursor.DEFAULT) { resize = Cursor.DEFAULT; scene.setCursor(null); e.consume(); }
        });
    }

    private static Cursor edgeCursor(Scene scene, double x, double y) {
        double w = scene.getWidth(), h = scene.getHeight();
        boolean l = x < EDGE, r = x > w - EDGE, t = y < EDGE, b = y > h - EDGE;
        if (t && l) return Cursor.NW_RESIZE;
        if (t && r) return Cursor.NE_RESIZE;
        if (b && l) return Cursor.SW_RESIZE;
        if (b && r) return Cursor.SE_RESIZE;
        if (l) return Cursor.W_RESIZE;
        if (r) return Cursor.E_RESIZE;
        if (t) return Cursor.N_RESIZE;
        if (b) return Cursor.S_RESIZE;
        return Cursor.DEFAULT;
    }

    private static boolean isResizeCursor(Cursor c) {
        return c == Cursor.NW_RESIZE || c == Cursor.NE_RESIZE || c == Cursor.SW_RESIZE || c == Cursor.SE_RESIZE
                || c == Cursor.W_RESIZE || c == Cursor.E_RESIZE || c == Cursor.N_RESIZE || c == Cursor.S_RESIZE;
    }

    /** A barra move a janela quando o clique é no vazio (não em botões, menus ou campos). Clique duplo maximiza. */
    void dragArea(Node bar) {
        bar.addEventHandler(MouseEvent.MOUSE_PRESSED, e -> {
            moving = false;
            if (e.getButton() != MouseButton.PRIMARY || resize != Cursor.DEFAULT || interactive(e)) return;
            moving = true;
            pressX = e.getScreenX(); pressY = e.getScreenY();
            startX = stage.getX(); startY = stage.getY();
        });
        bar.addEventHandler(MouseEvent.MOUSE_DRAGGED, e -> {
            if (!moving) return;
            if (maximized) {
                // arrastar a janela maximizada: volta ao tamanho normal debaixo do mouse, como no Windows
                double frac = (e.getScreenX() - stage.getX()) / Math.max(1, stage.getWidth());
                setMaximized(false);
                startX = e.getScreenX() - stage.getWidth() * frac;
                startY = e.getScreenY() - (pressY - startY);
                pressX = e.getScreenX(); pressY = e.getScreenY();
            }
            stage.setX(startX + e.getScreenX() - pressX);
            stage.setY(Math.max(visual().getMinY(), startY + e.getScreenY() - pressY));
        });
        bar.addEventHandler(MouseEvent.MOUSE_RELEASED, e -> {
            // soltar no topo da tela maximiza (como o Windows faz)
            if (moving && !maximized && e.getScreenY() <= visual().getMinY() + 2) setMaximized(true);
            moving = false;
        });
        bar.addEventHandler(MouseEvent.MOUSE_CLICKED, e -> {
            if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2 && !interactive(e)) setMaximized(!maximized);
        });
    }

    private static boolean interactive(MouseEvent e) {
        Node n = e.getPickResult().getIntersectedNode();
        while (n != null) {
            if (n instanceof ButtonBase || n instanceof MenuBar || n instanceof TextInputControl
                    || n instanceof javafx.scene.control.ComboBoxBase<?> || n instanceof javafx.scene.control.Slider) return true;
            n = n.getParent();
        }
        return false;
    }

    private Screen screen() {
        List<Screen> s = Screen.getScreensForRectangle(stage.getX() + stage.getWidth() / 2, stage.getY() + 10, 1, 1);
        return s.isEmpty() ? Screen.getPrimary() : s.get(0);
    }

    private Rectangle2D visual() { return screen().getVisualBounds(); }

    private static Rectangle2D workArea(Screen s) { return workArea(s.getBounds(), s.getVisualBounds(), s.getOutputScaleY()); }

    /**
     * Onde a janela maximizada fica. Com a barra de tarefas que se esconde sozinha, a área livre é a tela inteira, e uma
     * janela sem moldura desse tamanho é "tela cheia" para o Windows: ele segura as notificações e a barra não sobe com o
     * mouse embaixo. Deixar 2 pixels de fora embaixo resolve as duas coisas (é o que o Chrome e o Edge fazem).
     */
    static Rectangle2D workArea(Rectangle2D screen, Rectangle2D free, double scale) {
        if (free.getHeight() < screen.getHeight() || free.getWidth() < screen.getWidth()) return free;
        return new Rectangle2D(free.getMinX(), free.getMinY(), free.getWidth(), free.getHeight() - 2 / Math.max(1, scale));
    }

    /** Maximiza na área de trabalho (sem cobrir a barra de tarefas, também a que se esconde). */
    void setMaximized(boolean on) {
        if (on == maximized) return;
        if (on) {
            restore = new Rectangle2D(stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight());
            Rectangle2D v = workArea(screen());
            stage.setX(v.getMinX()); stage.setY(v.getMinY());
            stage.setWidth(v.getWidth()); stage.setHeight(v.getHeight());
        } else if (restore != null) {
            stage.setWidth(restore.getWidth()); stage.setHeight(restore.getHeight());
            stage.setX(restore.getMinX()); stage.setY(restore.getMinY());
        }
        maximized = on;
        for (Button b : maxButtons) b.setGraphic(glyph(on ? RESTORE : MAXIMIZE));
    }

    // ---------------------------------------------------------------- botões

    private static final String MINIMIZE = "M0 5 H10", MAXIMIZE = "M0.5 0.5 H9.5 V9.5 H0.5 Z",
            RESTORE = "M2.5 0.5 H9.5 V7.5 M0.5 2.5 H7.5 V9.5 H0.5 Z", CLOSE = "M0 0 L10 10 M10 0 L0 10";

    /** Minimizar, maximizar e fechar (um conjunto novo para cada barra). */
    Node controls(Runnable close) {
        Button min = button(MINIMIZE, t("Minimizar"), () -> stage.setIconified(true));
        Button max = button(maximized ? RESTORE : MAXIMIZE, t("Maximizar / restaurar"), () -> setMaximized(!maximized));
        maxButtons.add(max);
        Button x = button(CLOSE, t("Fechar"), close);
        x.getStyleClass().add("janela-fechar");
        HBox box = new HBox(0, min, max, x);
        box.setAlignment(Pos.CENTER);
        box.getStyleClass().add("janela-botoes");
        // colados no topo, como os do Windows (a barra pode ser mais alta que os botões)
        javafx.scene.layout.VBox top = new javafx.scene.layout.VBox(box);
        top.setAlignment(Pos.TOP_RIGHT);
        top.setMaxHeight(Double.MAX_VALUE);
        return top;
    }

    private static Button button(String path, String tip, Runnable action) {
        Button b = new Button();
        b.setGraphic(glyph(path));
        b.getStyleClass().add("janela-botao");
        b.setTooltip(new Tooltip(tip));
        b.setFocusTraversable(false);
        b.setOnAction(e -> action.run());
        return b;
    }

    private static Node glyph(String path) {
        SVGPath p = new SVGPath();
        p.setContent(path);
        p.getStyleClass().add("janela-icone");
        return p;
    }

    /** Para o autoteste: a barra tem os três botões. */
    static int buttonCount(Parent bar) {
        return (int) bar.lookupAll(".janela-botao").stream().count();
    }
}
