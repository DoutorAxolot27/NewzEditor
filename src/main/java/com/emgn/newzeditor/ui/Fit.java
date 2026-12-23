package com.emgn.newzeditor.ui;

import javafx.beans.InvalidationListener;
import javafx.css.PseudoClass;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Screen;
import javafx.stage.Stage;

/**
 * Caber em qualquer tela: num notebook de 1366x768 com o Windows em 125 %, sobram uns 1090x570 para o editor inteiro. Painel
 * que não cabe rola, a barra de ícones fica só com os desenhos, e nenhuma janela abre maior que a tela.
 */
final class Fit {
    private Fit() {}

    /** Painel da direita que não cabe na altura: rola. */
    static ScrollPane scroll(Node content) {
        ScrollPane s = new ScrollPane(content);
        s.setFitToWidth(true);
        s.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        s.getStyleClass().add("rolagem-painel");
        s.setMinHeight(0);
        return s;
    }

    /** O mesmo para um painel com lista: havendo altura, a lista cresce até o fim; faltando, o painel rola. */
    static ScrollPane scrollFill(Region content) {
        content.setMinHeight(Region.USE_PREF_SIZE);
        ScrollPane s = scroll(content);
        s.setFitToHeight(true);
        return s;
    }

    /** Janela com menos que isto de largura: as barras de ícones ficam só com os desenhos. */
    static final double NARROW = 1100;
    static final PseudoClass COMPACT = PseudoClass.getPseudoClass("compacto");

    /**
     * Barra de ícones. Se a altura não dá para todos os botões (ou a janela é estreita), somem os nomes (a dica continua
     * dizendo o que é cada um); se nem assim couber, a roda do mouse rola a barra.
     */
    static ScrollPane rail(VBox rail) {
        ScrollPane s = new ScrollPane(rail);
        s.setFitToWidth(true);
        s.setFitToHeight(true);
        s.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        s.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        s.setMinHeight(0);
        s.getStyleClass().add("rolagem-trilho");
        double[] full = {0};
        boolean[] compact = {false};
        InvalidationListener fit = o -> {
            double h = s.getHeight(), w = s.getScene() == null ? NARROW : s.getScene().getWidth();
            if (h <= 0) return;
            if (!compact[0]) full[0] = rail.prefHeight(-1);
            boolean want = h < full[0] - 0.5 || (w > 0 && w < NARROW);
            if (want == compact[0]) return;
            compact[0] = want;
            // fora do cálculo de tamanhos em andamento
            javafx.application.Platform.runLater(() -> {
                for (Node label : rail.lookupAll(".trilho-texto")) { label.setVisible(!compact[0]); label.setManaged(!compact[0]); }
                rail.pseudoClassStateChanged(COMPACT, compact[0]);
                s.pseudoClassStateChanged(COMPACT, compact[0]);
            });
        };
        s.heightProperty().addListener(fit);
        s.sceneProperty().addListener((o, a, b) -> {
            if (a != null) a.widthProperty().removeListener(fit);
            if (b != null) b.widthProperty().addListener(fit);
        });
        return s;
    }

    /** Some (e não ocupa lugar) ou volta. */
    static java.util.function.Consumer<Boolean> hide(Node... nodes) {
        return yes -> { for (Node n : nodes) { n.setVisible(!yes); n.setManaged(!yes); } };
    }

    /** Só o desenho, sem o nome. */
    static java.util.function.Consumer<Boolean> iconOnly(javafx.scene.control.Labeled b) {
        return yes -> b.setContentDisplay(yes ? javafx.scene.control.ContentDisplay.GRAPHIC_ONLY : javafx.scene.control.ContentDisplay.LEFT);
    }

    /** Largura que esta linha precisa com o que está à mostra; {@code elastic} (o título) conta só {@code elasticMin}. */
    static double needed(javafx.scene.layout.HBox bar, Node elastic, double elasticMin) {
        double w = bar.getInsets().getLeft() + bar.getInsets().getRight();
        int n = 0;
        for (Node c : bar.getChildren()) if (c.isManaged()) { n++; w += c == elastic ? elasticMin : Math.max(c.minWidth(-1), c.prefWidth(-1)); }
        return w + Math.max(0, n - 1) * bar.getSpacing();
    }

    /**
     * Barra que não cabe na largura: esconde nesta ordem, um passo de cada vez, até o resto caber inteiro; com espaço de
     * novo, tudo volta. Devolve a conta, para refazer quando algo além da largura mudar.
     */
    static Runnable collapse(Region bar, java.util.function.DoubleSupplier needed, java.util.List<java.util.function.Consumer<Boolean>> steps) {
        boolean[] waiting = {false};
        Runnable fit = () -> {
            waiting[0] = false;
            if (bar.getWidth() <= 0) return;
            for (var s : steps) s.accept(false);
            for (var s : steps) {
                if (needed.getAsDouble() <= bar.getWidth() + 0.5) break;
                s.accept(true);
            }
        };
        Runnable soon = () -> { if (!waiting[0]) { waiting[0] = true; javafx.application.Platform.runLater(fit); } }; // fora do cálculo de tamanhos
        bar.widthProperty().addListener(o -> soon.run());
        return soon;
    }

    /** A área livre da tela onde está este ponto (sem a barra de tarefas); ponto fora de tudo = tela principal. */
    static Rectangle2D area(double x, double y) {
        var hit = Double.isNaN(x) || Double.isNaN(y) ? java.util.List.<Screen>of() : Screen.getScreensForRectangle(x, y, 1, 1);
        return (hit.isEmpty() ? Screen.getPrimary() : hit.get(0)).getVisualBounds();
    }

    /**
     * Onde abre a janela do editor: o tamanho e o lugar guardados, sem passar da tela.
     *
     * @return x, y, largura e altura
     */
    static double[] place(double x, double y, double w, double h, Rectangle2D a) {
        w = Math.min(w, a.getWidth());
        h = Math.min(h, a.getHeight());
        if (Double.isNaN(x) || Double.isNaN(y)) { x = a.getMinX() + (a.getWidth() - w) / 2; y = a.getMinY() + (a.getHeight() - h) / 2; }
        return new double[]{Math.max(a.getMinX(), Math.min(x, a.getMaxX() - w)), Math.max(a.getMinY(), Math.min(y, a.getMaxY() - h)), w, h};
    }

    /** Conteúdo de uma janela menor (exportar, por exemplo): se não couber na tela, rola. */
    static ScrollPane window(Stage st, Region root) {
        ScrollPane s = new ScrollPane(root) {
            /** Com a largura de verdade: um texto que quebra em duas linhas conta as duas (senão a janela abria baixa e rolava à toa). */
            @Override protected double computePrefHeight(double width) {
                return Math.ceil(snappedTopInset() + root.prefHeight(root.getPrefWidth()) + snappedBottomInset());
            }
        };
        s.setFitToWidth(true);
        s.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        s.getStyleClass().addAll("rolagem-painel", "janela-menor");
        st.setOnShown(e -> {
            Rectangle2D a = area(st.getX() + st.getWidth() / 2, st.getY() + 10);
            if (st.getHeight() <= a.getHeight()) return;
            st.setHeight(a.getHeight());
            st.setY(a.getMinY());
        });
        return s;
    }

    /** Uma janela menor do editor, com o tema (fundo e letras) e o ícone dele. */
    static void show(EditorApp app, Stage st, Region root) {
        ScrollPane s = window(st, root);
        javafx.scene.Scene scene = new javafx.scene.Scene(s);
        scene.setFill(app.theme.background()); // antes do primeiro desenho a janela já é da cor do tema
        scene.getStylesheets().add(EditorApp.class.getResource("/newzeditor.css").toExternalForm());
        app.theme.apply(s);
        st.getIcons().setAll(app.stage.getIcons());
        st.setScene(scene);
        st.show();
    }
}
