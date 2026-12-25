package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.n;
import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.model.Project;
import javafx.collections.MapChangeListener;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

import java.util.Arrays;
import java.util.List;
import java.util.function.DoubleFunction;

/**
 * O que as réguas dos painéis do trecho têm em comum: o botão ↺, que volta só aquele ajuste, e o ≠, que aparece quando os
 * itens escolhidos têm valores diferentes no mesmo ajuste (15 num trecho e 20 no outro). Mexer num ajuste com ≠ deixa todos iguais.
 */
final class Adjust {
    static final PseudoClass DIFFERENT = PseudoClass.getPseudoClass("diferente");
    /** Na régua: {menor, maior} dos escolhidos; a {@link FillSliderSkin} pinta o pedaço entre eles. */
    static final String RANGE = "newz-diferente";

    private Adjust() {}

    /** O item que o painel mostra: o clicado, ou o primeiro em que o painel mexe (o clicado pode estar numa faixa travada). */
    static Project.Clip shown(Project.Clip c, List<Project.Clip> on) { return on.contains(c) || on.isEmpty() ? c : on.get(0); }

    /** Um valor só: "15". Vários diferentes: "≠ 15 e 20" ou, com três ou mais, "≠ 15 a 40". null = são iguais (na tela). */
    static String different(double[] values, DoubleFunction<String> fmt) {
        double[] v = Arrays.stream(values).sorted().toArray();
        List<String> texts = Arrays.stream(v).mapToObj(fmt).distinct().toList();
        if (texts.size() < 2) return null;
        String low = texts.get(0), high = texts.get(texts.size() - 1);
        return texts.size() == 2 ? t("≠ {0} e {1}", low, high) : t("≠ {0} a {1}", low, high);
    }

    /** Põe o valor na etiqueta e marca (ou desmarca) o ≠ nela e na régua; devolve se são diferentes. */
    static boolean show(Label value, Slider s, double[] values, DoubleFunction<String> fmt) {
        String different = different(values, fmt);
        if (different == null) { same(value, s); value.setText(fmt.apply(s.getValue())); return false; }
        value.setText(different);
        value.pseudoClassStateChanged(DIFFERENT, true);
        value.setTooltip(new Tooltip(t("Os itens escolhidos têm valores diferentes aqui. Mexer deixa todos iguais.")));
        s.pseudoClassStateChanged(DIFFERENT, true);
        s.getProperties().put(RANGE, new double[]{Arrays.stream(values).min().orElse(0), Arrays.stream(values).max().orElse(0)});
        return true;
    }

    /** Ficaram iguais (ou só há um): tira o ≠. */
    static void same(Label value, Slider s) {
        value.pseudoClassStateChanged(DIFFERENT, false);
        value.setTooltip(null);
        s.pseudoClassStateChanged(DIFFERENT, false);
        s.getProperties().remove(RANGE);
    }

    static boolean isDifferent(Slider s) { return s.getProperties().containsKey(RANGE); }

    /** Aviso do topo do painel, que explica o ≠. */
    static Label notice() {
        Label l = new Label();
        l.setWrapText(true);
        l.setMinHeight(Region.USE_PREF_SIZE);
        l.getStyleClass().add("aviso-diferente");
        see(l, false);
        return l;
    }

    static void notice(Label l, boolean on, int many) {
        if (on) l.setText(n(many, "≠ marca o que está diferente entre os itens escolhidos.", "≠ marca o que está diferente entre os {0} itens escolhidos. Se mexer nele, os {0} ficam iguais."));
        see(l, on);
    }

    /** Botão ↺ de um ajuste só. */
    static Button reset(String tip, Runnable r) {
        Button b = new Button();
        Node icon = Icons.icon(Icons.REPLAY);
        icon.setScaleX(0.62);
        icon.setScaleY(0.62);
        b.setGraphic(icon);
        b.getStyleClass().addAll("icone", "botao-zerar");
        b.setTooltip(new Tooltip(tip));
        b.setAccessibleText(tip);
        b.setFocusTraversable(false);
        b.setOnAction(e -> r.run());
        return b;
    }

    /** ↺ de uma régua: só aparece quando ela saiu do normal (o lugar dele fica guardado, para nada pular). */
    static Button reset(Slider s, double normal, String shown, Runnable r) {
        Button b = reset(t("Voltar só este ajuste para {0}", shown), r);
        Runnable look = () -> b.setVisible(isDifferent(s) || Math.abs(s.getValue() - normal) > 1e-3);
        s.valueProperty().addListener((o, x, y) -> look.run());
        s.getProperties().addListener((MapChangeListener<Object, Object>) c -> look.run());
        look.run();
        s.getProperties().put("newz-zerar", b);
        return b;
    }

    /** O mesmo, com o normal que muda (no painel Cores, o ↺ volta para a cor do vídeo todo, se ele tem uma). Depois de mudar o normal: {@link #look}. */
    static Button reset(Slider s, java.util.function.DoubleSupplier normal, DoubleFunction<String> fmt, Runnable r) {
        Button b = reset("", r);
        Runnable look = () -> {
            double to = normal.getAsDouble();
            b.setVisible(isDifferent(s) || Math.abs(s.getValue() - to) > 1e-3);
            String tip = t("Voltar só este ajuste para {0}", fmt.apply(to));
            b.getTooltip().setText(tip);
            b.setAccessibleText(tip);
        };
        s.valueProperty().addListener((o, x, y) -> look.run());
        s.getProperties().addListener((MapChangeListener<Object, Object>) c -> look.run());
        s.getProperties().put("newz-zerar", b);
        s.setUserData(look);
        look.run();
        return b;
    }

    /** Confere de novo se o ↺ desta régua aparece. */
    static void look(Slider s) { if (s.getUserData() instanceof Runnable r) r.run(); }

    /** O ↺ desta régua (para o autoteste). */
    static Button resetOf(Slider s) { return (Button) s.getProperties().get("newz-zerar"); }

    /** Cabeçalho de uma régua: nome à esquerda; valor e ↺ à direita. */
    static HBox head(String name, Label value, Button reset) {
        Label l = new Label(name);
        l.getStyleClass().add("titulo-grupo");
        l.setMinWidth(0);
        value.getStyleClass().add("valor");
        value.setMinWidth(Region.USE_PREF_SIZE);
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox h = new HBox(4, l, gap, value, reset);
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    static void see(Node n, boolean on) { n.setVisible(on); n.setManaged(on); }
}
