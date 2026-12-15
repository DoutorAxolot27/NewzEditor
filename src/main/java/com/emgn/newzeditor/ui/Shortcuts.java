package com.emgn.newzeditor.ui;

import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.CustomMenuItem;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.prefs.Preferences;

import static com.emgn.newzeditor.Idioma.t;

/**
 * Todas as teclas de atalho num lugar só: a mesma lista faz o teclado funcionar,
 * mostra a tecla nos menus e nas dicas dos botões e monta a tela de atalhos (F1),
 * onde dá para trocar cada tecla. As trocas ficam guardadas (Preferences, nó "atalhos").
 */
final class Shortcuts {

    static final class Item {
        final String group, label;
        final List<String> defaults;
        /** Funciona mesmo com o cursor numa caixa de texto (só vale para teclas com Ctrl/Alt ou F1–F12). */
        final boolean whileTyping;
        final BooleanSupplier enabled;
        final Runnable action;
        final List<KeyCombination> combos = new ArrayList<>();
        /** Como a tecla aparece para você (ex.: "Ctrl+S"); muda sozinho quando você troca a tecla. */
        final StringProperty keys = new SimpleStringProperty("");

        Item(String group, String label, List<String> defaults, boolean whileTyping, BooleanSupplier enabled, Runnable action) {
            this.group = group; this.label = label;
            // nome "oficial" de cada tecla (ex.: "Shortcut+Shift+Z" vira "Shift+Shortcut+Z"), para comparar com o que está em uso
            List<String> norm = new ArrayList<>();
            for (String d : defaults) norm.add(KeyCombination.valueOf(d).getName());
            this.defaults = List.copyOf(norm);
            this.whileTyping = whileTyping; this.enabled = enabled; this.action = action;
        }

        String keys() { return keys.get(); }
        List<KeyCombination> combos() { return combos; }
        String label() { return label; }
        boolean customized() { return !names(combos).equals(defaults); }
    }

    private final List<Item> items = new ArrayList<>();
    private final Preferences prefs;
    /** Atalho esperando a nova tecla (na tela F1), ou null. */
    private Item capturing;
    private Runnable onChanged = () -> {};
    private String lastMessage = "";
    /** Atalhos que, numa caixa de texto grande, ficam com a caixa (desfazer e refazer a digitação). */
    private final java.util.Set<String> textFirst = new java.util.HashSet<>(java.util.List.of("Desfazer", "Refazer"));
    /** Marca numa caixa de texto grande: o Ctrl+Z dela desfaz o projeto (o que ela digita já vira passo do desfazer). */
    static final String PROJECT_UNDO = "newz.desfazProjeto";

    Shortcuts(Preferences prefs) { this.prefs = prefs; }

    void setOnChanged(Runnable r) { onChanged = r; }
    String lastMessage() { return lastMessage; }

    Item add(String group, String label, boolean whileTyping, BooleanSupplier enabled, Runnable action, String... defaults) {
        Item it = new Item(group, label, List.of(defaults), whileTyping, enabled, action);
        String saved = prefs == null ? null : prefs.get(label, null);
        apply(it, saved == null ? it.defaults : split(saved));
        items.add(it);
        return it;
    }

    List<Item> items() { return items; }

    Item find(String label) {
        for (Item it : items) if (it.label.equals(label)) return it;
        throw new IllegalArgumentException("atalho não existe: " + label);
    }

    // ---------------------------------------------------------------- trocar teclas

    /** Troca as teclas de um atalho. Se outra ação usava a mesma tecla, ela perde essa tecla. Devolve a mensagem. */
    String setKeys(Item it, List<String> names) {
        List<String> taken = new ArrayList<>();
        for (String n : names) {
            KeyCombination c = KeyCombination.valueOf(n);
            for (Item other : items) {
                if (other == it) continue;
                if (other.combos.removeIf(x -> sameKey(x, c))) {
                    apply(other, names(other.combos)); // atualiza o texto da tecla
                    store(other);
                    taken.add(other.label);
                }
            }
        }
        apply(it, names);
        store(it);
        lastMessage = t(it.label) + ": " + (it.keys().isEmpty() ? t("sem tecla") : it.keys())
                + (taken.isEmpty() ? "" : t(" (tirei essa tecla de: {0})", String.join(", ", taken.stream().map(x -> t(x)).toList())));
        onChanged.run();
        return lastMessage;
    }

    void reset(Item it) { setKeys(it, it.defaults); }

    void resetAll() {
        for (Item it : items) { apply(it, it.defaults); store(it); }
        lastMessage = t("Todas as teclas voltaram ao padrão");
        onChanged.run();
    }

    private void apply(Item it, List<String> names) {
        it.combos.clear();
        for (String n : names) {
            try { it.combos.add(KeyCombination.valueOf(n)); } catch (RuntimeException ignored) { /* nome inválido salvo: ignora */ }
        }
        List<String> shown = new ArrayList<>();
        for (KeyCombination c : it.combos) shown.add(display(c));
        it.keys.set(String.join(t(" ou "), shown));
    }

    private void store(Item it) {
        if (prefs == null) return;
        if (it.customized()) prefs.put(it.label, String.join("|", names(it.combos)));
        else prefs.remove(it.label);
    }

    private static List<String> split(String saved) {
        List<String> out = new ArrayList<>();
        for (String s : saved.split("\\|")) if (!s.isBlank()) out.add(s);
        return out;
    }

    static List<String> names(List<KeyCombination> combos) {
        List<String> out = new ArrayList<>();
        for (KeyCombination c : combos) out.add(c.getName());
        return out;
    }

    static boolean sameKey(KeyCombination a, KeyCombination b) {
        return KeyCombination.valueOf(a.getName()).getName().equals(KeyCombination.valueOf(b.getName()).getName());
    }

    /** Tecla do jeito que aparece na tela: "Ctrl+Shift+Z", "Espaço", "←". */
    static String display(KeyCombination c) {
        if (!(c instanceof KeyCodeCombination k)) return c.getName();
        StringBuilder sb = new StringBuilder();
        if (k.getShortcut() == KeyCombination.ModifierValue.DOWN || k.getControl() == KeyCombination.ModifierValue.DOWN) sb.append("Ctrl+");
        if (k.getShift() == KeyCombination.ModifierValue.DOWN) sb.append("Shift+");
        if (k.getAlt() == KeyCombination.ModifierValue.DOWN) sb.append("Alt+");
        if (k.getMeta() == KeyCombination.ModifierValue.DOWN) sb.append("Win+");
        sb.append(switch (k.getCode()) {
            case SPACE -> t("Espaço");
            case LEFT -> "←";
            case RIGHT -> "→";
            case UP -> "↑";
            case DOWN -> "↓";
            case PAGE_UP -> "PgUp";
            case PAGE_DOWN -> "PgDn";
            case ENTER -> "Enter";
            case EQUALS -> "=";
            case MINUS -> "−";
            case ADD -> "+ (num)";
            case SUBTRACT -> "− (num)";
            default -> k.getCode().getName();
        });
        return sb.toString();
    }

    /** Monta a combinação a partir da tecla apertada (Ctrl vira "Shortcut", como no resto do app). */
    static KeyCodeCombination fromEvent(KeyEvent e) {
        KeyCombination.ModifierValue up = KeyCombination.ModifierValue.UP, down = KeyCombination.ModifierValue.DOWN;
        return new KeyCodeCombination(e.getCode(), e.isShiftDown() ? down : up, up,
                e.isAltDown() ? down : up, up, e.isShortcutDown() || e.isControlDown() ? down : up);
    }

    private static boolean isModifier(KeyCode k) {
        return k == KeyCode.SHIFT || k == KeyCode.CONTROL || k == KeyCode.ALT || k == KeyCode.META
                || k == KeyCode.WINDOWS || k == KeyCode.COMMAND || k == KeyCode.ALT_GRAPH || k == KeyCode.UNDEFINED;
    }

    /** Teclas que podem funcionar com o cursor numa caixa de texto: com Ctrl/Alt ou F1–F12. */
    private static boolean safeWhileTyping(KeyCombination c) {
        if (!(c instanceof KeyCodeCombination k)) return false;
        return k.getShortcut() == KeyCombination.ModifierValue.DOWN || k.getControl() == KeyCombination.ModifierValue.DOWN
                || k.getAlt() == KeyCombination.ModifierValue.DOWN || k.getCode().isFunctionKey();
    }

    boolean capturing() { return capturing != null; }

    void startCapture(Item it) { capturing = it; onChanged.run(); }

    void cancelCapture() { capturing = null; onChanged.run(); }

    // ---------------------------------------------------------------- teclado

    /** Executa o atalho da tecla, se houver. Devolve true se usou a tecla. */
    boolean handle(KeyEvent e, Node focus) {
        if (capturing != null) {
            e.consume();
            if (isModifier(e.getCode())) return true;
            Item it = capturing;
            capturing = null;
            if (e.getCode() == KeyCode.ESCAPE) { lastMessage = t("Troca cancelada"); onChanged.run(); return true; }
            setKeys(it, List.of(fromEvent(e).getName()));
            return true;
        }
        boolean typing = focus instanceof TextInputControl;
        boolean inList = focus instanceof ListView || focus instanceof ComboBox;
        KeyCode k = e.getCode();
        boolean listKey = k == KeyCode.UP || k == KeyCode.DOWN || k == KeyCode.HOME || k == KeyCode.END
                || k == KeyCode.PAGE_UP || k == KeyCode.PAGE_DOWN;
        for (Item it : items) {
            for (KeyCombination c : it.combos) {
                if (!c.match(e)) continue;
                if (typing && !(it.whileTyping && safeWhileTyping(c))) return false;
                // texto grande (legenda, JSON): Ctrl+Z desfaz a digitação; nas caixas de uma linha e na caixa do painel Texto
                // (que já grava cada digitação como um passo do projeto) desfaz o projeto: assim toda ação tem volta
                if (focus instanceof javafx.scene.control.TextArea ta && textFirst.contains(it.label) && !Boolean.TRUE.equals(ta.getProperties().get(PROJECT_UNDO))) return false;
                if (inList && listKey && !e.isAltDown()) return false; // ↑ ↓ andam na lista
                if (!it.enabled.getAsBoolean()) return false;
                it.action.run();
                e.consume();
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- menus e dicas

    /** Item de menu com o nome à esquerda e a tecla à direita (acompanha a troca de tecla). */
    CustomMenuItem menuItem(String label) {
        Item it = find(label);
        CustomMenuItem mi = menuItem(t(it.label), "", it.action);
        ((Label) ((HBox) mi.getContent()).getChildren().get(2)).textProperty().bind(it.keys);
        mi.setOnMenuValidation(e -> mi.setDisable(!it.enabled.getAsBoolean()));
        return mi;
    }

    static CustomMenuItem menuItem(String text, String keys, Runnable action) {
        Label name = new Label(text);
        Label key = new Label(keys);
        key.getStyleClass().add("tecla-menu");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox row = new HBox(24, name, spacer, key);
        row.setMinWidth(250);
        row.setAlignment(Pos.CENTER_LEFT);
        CustomMenuItem mi = new CustomMenuItem(row, true);
        mi.setOnAction(e -> action.run());
        return mi;
    }

    /** Dica de botão com a tecla atual do atalho: "Salvar (Ctrl+S)". */
    Tooltip tip(String text, String... labels) {
        Tooltip t = new Tooltip();
        Runnable update = () -> {
            List<String> ks = new ArrayList<>();
            for (String l : labels) { String k = find(l).keys(); if (!k.isEmpty()) ks.add(k); }
            t.setText(ks.isEmpty() ? text : text + " (" + String.join(", ", ks) + ")");
        };
        for (String l : labels) find(l).keys.addListener((o, a, b) -> update.run());
        update.run();
        return t;
    }

    // ---------------------------------------------------------------- tela F1

    /** Tela de atalhos: cartão por cima da janela. Clique numa tecla para trocar. Esc, F1 ou clique fora fecham. */
    /** Opções que aparecem no alto da tela F1 (ligar / desligar), montadas pela janela. */
    java.util.function.Supplier<Node> options;

    Node helpOverlay(Runnable close) {
        VBox card = new VBox(18);
        card.getStyleClass().add("cartao-atalhos");
        card.setPadding(new Insets(24, 28, 22, 28));
        card.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        card.setOnMouseClicked(e -> e.consume());
        Runnable[] fill = new Runnable[1];
        fill[0] = () -> card.getChildren().setAll(helpContent());
        fill[0].run();
        Runnable before = onChanged;
        onChanged = () -> { before.run(); fill[0].run(); };

        ScrollPane sp = new ScrollPane(card);
        sp.setFitToWidth(false);
        sp.getStyleClass().add("rolagem-atalhos");
        sp.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        StackPane back = new StackPane(sp);
        back.getStyleClass().add("fundo-atalhos");
        back.setOnMouseClicked(e -> { capturing = null; onChanged = before; close.run(); });
        back.parentProperty().addListener((o, a, b) -> { if (b == null) { capturing = null; onChanged = before; } });
        return back;
    }

    private List<Node> helpContent() {
        Map<String, List<Item>> groups = new LinkedHashMap<>();
        for (Item it : items) groups.computeIfAbsent(it.group, g -> new ArrayList<>()).add(it);

        FlowPane cols = new FlowPane(36, 22);
        cols.setPrefWrapLength(1000);
        for (Map.Entry<String, List<Item>> g : groups.entrySet()) {
            GridPane grid = new GridPane();
            grid.setHgap(10);
            grid.setVgap(6);
            int row = 0;
            for (Item it : g.getValue()) {
                Button key = new Button(it == capturing ? t("aperte a tecla…") : it.keys().isEmpty() ? t("sem tecla") : it.keys());
                key.getStyleClass().add("tecla");
                if (it == capturing) key.getStyleClass().add("tecla-esperando");
                if (it.keys().isEmpty() && it != capturing) key.getStyleClass().add("tecla-vazia");
                key.setFocusTraversable(false);
                key.setTooltip(new Tooltip(t("Clique e aperte a nova tecla (Esc cancela)")));
                key.setOnAction(e -> startCapture(it));
                Label name = new Label(t(it.label));
                HBox extra = new HBox(2);
                if (it.customized()) {
                    Button undo = smallButton(t("↺ padrão"), t("Voltar ao padrão: {0}", defaultsText(it)), () -> reset(it));
                    undo.setStyle("-fx-opacity: 1;");
                    extra.getChildren().add(undo);
                }
                if (!it.combos.isEmpty()) extra.getChildren().add(smallButton("✕", t("Ficar sem tecla"), () -> setKeys(it, List.of())));
                grid.addRow(row++, key, name, extra);
            }
            Label title = new Label(t(g.getKey()).toUpperCase(java.util.Locale.ROOT));
            title.getStyleClass().add("titulo-secao");
            VBox col = new VBox(10, title, grid);
            col.setMinWidth(300);
            cols.getChildren().add(col);
        }
        Label head = new Label(t("Atalhos do teclado"));
        head.getStyleClass().add("titulo-inicio");
        Label how = new Label(t("Clique numa tecla e aperte a nova para trocar. Se outra ação usava essa tecla, ela fica sem."));
        how.getStyleClass().add("dica");
        VBox top = new VBox(4, head, how);
        if (options != null) top.getChildren().add(options.get());
        Label msg = new Label(lastMessage);
        msg.getStyleClass().add("dica");
        Button resetAll = new Button(t("Voltar todas ao padrão"));
        resetAll.setFocusTraversable(false);
        resetAll.setOnAction(e -> resetAll());
        resetAll.setDisable(items.stream().noneMatch(Item::customized));
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Label foot = new Label(t("Esc ou F1 fecham. Com o cursor numa caixa de texto, só os atalhos com Ctrl funcionam."));
        foot.getStyleClass().add("dica");
        HBox bottom = new HBox(10, foot, spacer, msg, resetAll);
        bottom.setAlignment(Pos.CENTER_LEFT);
        return List.of(top, cols, bottom);
    }

    private static String defaultsText(Item it) {
        if (it.defaults.isEmpty()) return t("sem tecla");
        List<String> out = new ArrayList<>();
        for (String d : it.defaults) out.add(display(KeyCombination.valueOf(d)));
        return String.join(t(" ou "), out);
    }

    private static Button smallButton(String text, String tip, Runnable r) {
        Button b = new Button(text);
        b.getStyleClass().add("botao-mini");
        b.setFocusTraversable(false);
        b.setTooltip(new Tooltip(tip));
        b.setOnAction(e -> r.run());
        return b;
    }
}
