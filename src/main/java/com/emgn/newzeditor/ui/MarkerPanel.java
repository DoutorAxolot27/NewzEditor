package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.Main;
import com.emgn.newzeditor.model.Project;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.List;

/**
 * Painel "Marcadores" (v5): pedidos deixados em pontos do vídeo para o Claude (ou o GPT) fazer.
 * Cada marcador tem um número (a bandeirinha na régua), o instante, o pedido e, depois de feito,
 * a resposta de quem fez. O Claude lê os pendentes no JSON, faz e marca "feito".
 */
final class MarkerPanel {
    static final String SHORTCUT = "Novo marcador no cursor";

    private final EditorApp app;
    private final VBox root = new VBox(12);
    final ListView<String> list = new ListView<>();
    private final Label empty = new Label();
    private final VBox form = new VBox(8);
    final TextArea note = new TextArea();
    private final Label when = new Label();
    final CheckBox range = new CheckBox(t("Vale por um trecho de"));
    final TextField seconds = new TextField();
    final CheckBox done = new CheckBox(t("Feito"));
    /** Desligado = anotação só sua (v10 "personal"); ligado = a IA faz o que está escrito. */
    final CheckBox forAi = new CheckBox(t("Pedido para a IA"));
    private final Label reply = new Label();
    final Button add = new Button(t("Marcador aqui"), Icons.icon(Icons.ADD));
    private String current;
    private boolean filling, tipsDone;

    MarkerPanel(EditorApp app) {
        this.app = app;
        Label title = new Label(t("MARCADORES"));
        title.getStyleClass().add("titulo-secao");
        add.getStyleClass().add("secundario");
        add.setFocusTraversable(false);
        add.setOnAction(e -> app.addMarkerAtCursor());
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox head = new HBox(8, title, sp, add);
        head.setAlignment(Pos.CENTER_LEFT);

        Label how = new Label(t("Marque pontos do vídeo com uma anotação para você (a tecla do marcador marca na hora). Para a IA fazer algo ali, ligue \"Pedido para a IA\" e peça no chat: \"faz os marcadores do projeto\". Ela faz, marca como feito e conta o que mudou."));
        how.setWrapText(true);
        how.getStyleClass().add("dica");
        empty.setWrapText(true);
        empty.getStyleClass().add("dica");

        list.setPrefHeight(220);
        list.setCellFactory(v -> new MarkerCell());
        list.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (filling) return;
            fillForm(b);
            if (b != null) {
                app.timelineView.selectMarker(b);
                Project.Marker m = app.project == null ? null : app.project.marker(b);
                if (m != null) app.seekTo(m.atMs);
            }
        });

        // formulário do marcador escolhido
        Label noteL = new Label(t("Anotação"));
        noteL.getStyleClass().add("titulo-grupo");
        note.setWrapText(true);
        note.setPrefRowCount(3);
        note.focusedProperty().addListener((o, was, now) -> { if (was && !now) applyNote(); });
        note.setOnKeyPressed(e -> { if (e.getCode() == KeyCode.ENTER && !e.isShiftDown()) { e.consume(); applyNote(); } });
        Button here = new Button(t("Mover para a agulha"));
        here.getStyleClass().add("secundario");
        here.setOnAction(e -> {
            if (current == null) return;
            long at = app.player.positionMs();
            app.changeMarker(current, t("instante {0}", Main.fmt(at)), m -> m.atMs = at);
        });
        Region sp2 = new Region();
        HBox.setHgrow(sp2, Priority.ALWAYS);
        HBox whenRow = new HBox(8, when, sp2, here);
        whenRow.setAlignment(Pos.CENTER_LEFT);
        seconds.setPrefColumnCount(4);
        seconds.setOnAction(e -> applyRange());
        seconds.focusedProperty().addListener((o, was, now) -> { if (was && !now) applyRange(); });
        range.setOnAction(e -> { if (range.isSelected() && seconds.getText().isBlank()) seconds.setText("3"); applyRange(); });
        HBox rangeRow = new HBox(6, range, seconds, new Label(t("segundos")));
        rangeRow.setAlignment(Pos.CENTER_LEFT);
        done.setOnAction(e -> {
            if (current == null || filling) return;
            boolean on = done.isSelected();
            app.changeMarker(current, on ? t("feito") : t("pendente"), m -> m.done = on);
        });
        forAi.setOnAction(e -> {
            if (current == null || filling) return;
            boolean ai = forAi.isSelected();
            app.changeMarker(current, ai ? t("pedido para a IA") : t("anotação sua"), m -> m.personal = !ai);
        });
        forAi.setTooltip(new javafx.scene.control.Tooltip(t("Ligado: quando você pedir no chat \"faz os marcadores\", a IA faz o que está escrito aqui. Desligado: é só uma anotação para você.")));
        reply.setWrapText(true);
        reply.getStyleClass().add("dica");
        Button delete = new Button(t("Apagar marcador"), Icons.icon(Icons.DELETE));
        delete.getStyleClass().add("secundario");
        delete.setOnAction(e -> { if (current != null) app.removeMarker(current); });
        form.getChildren().addAll(noteL, note, whenRow, rangeRow, forAi, done, reply, delete);
        form.getStyleClass().add("grupo-config");

        root.getChildren().addAll(head, how, empty, list, form);
        root.setPadding(new Insets(12));
        VBox.setVgrow(list, Priority.SOMETIMES);
    }

    Node node() { return root; }

    /** Projeto mudou (edição, recarga): refaz a lista mantendo o escolhido. */
    void refresh() {
        if (!tipsDone) {
            // os atalhos são cadastrados depois do painel: a dica com a tecla vem na primeira vez
            add.setTooltip(app.keys.tip(t("Novo marcador na agulha"), SHORTCUT));
            tipsDone = true;
        }
        Project p = app.project;
        List<String> ids = p == null ? List.of() : p.markers.stream().map(m -> m.id).toList();
        filling = true;
        list.setItems(FXCollections.observableArrayList(ids));
        if (current != null && ids.contains(current)) list.getSelectionModel().select(current);
        else current = null;
        filling = false;
        list.refresh();
        String key = keyText();
        empty.setText(key.isEmpty()
                ? t("Nenhum marcador ainda. Clique em \"Marcador aqui\" num ponto do vídeo.")
                : t("Nenhum marcador ainda. Aperte {0} (ou clique em \"Marcador aqui\") num ponto do vídeo.", key));
        empty.setVisible(ids.isEmpty());
        empty.setManaged(ids.isEmpty());
        list.setVisible(!ids.isEmpty());
        list.setManaged(!ids.isEmpty());
        fillForm(current);
    }

    private String keyText() {
        Shortcuts.Item it = app.keys == null ? null : app.keys.find(SHORTCUT);
        return it == null ? "" : it.keys();
    }

    void select(String id) {
        current = id;
        refresh();
        if (id != null) {
            list.getSelectionModel().select(id);
            list.scrollTo(id);
        }
    }

    String current() { return current; }

    private void fillForm(String id) {
        current = id;
        Project.Marker m = id == null || app.project == null ? null : app.project.marker(id);
        form.setVisible(m != null);
        form.setManaged(m != null);
        if (m == null) return;
        filling = true;
        if (!note.isFocused()) note.setText(m.note);
        when.setText(m.durationMs == null ? t("Em {0}", Main.fmt(m.atMs))
                : t("De {0} a {1}", Main.fmt(m.atMs), Main.fmt(m.atMs + m.durationMs)));
        range.setSelected(m.durationMs != null);
        seconds.setDisable(m.durationMs == null);
        if (!seconds.isFocused()) seconds.setText(m.durationMs == null ? "" : trimSeconds(m.durationMs));
        done.setSelected(m.done);
        forAi.setSelected(!m.personal);
        done.setVisible(!m.personal); done.setManaged(!m.personal);
        reply.setText(m.reply == null ? "" : t("Resposta: {0}", m.reply));
        reply.setVisible(m.reply != null);
        reply.setManaged(m.reply != null);
        filling = false;
    }

    private static String trimSeconds(long ms) {
        return ms % 1000 == 0 ? String.valueOf(ms / 1000) : String.valueOf(ms / 1000.0).replace('.', ',');
    }

    void applyNote() {
        if (current == null || filling || app.project == null) return;
        Project.Marker m = app.project.marker(current);
        String v = note.getText().trim();
        if (m == null || v.equals(m.note)) return;
        if (v.isEmpty()) { note.setText(m.note); app.setStatus(t("A anotação não pode ficar vazia (para tirar, use Apagar marcador)")); return; }
        app.changeMarker(current, t("pedido"), mk -> mk.note = v);
    }

    private void applyRange() {
        if (current == null || filling || app.project == null) return;
        Project.Marker m = app.project.marker(current);
        if (m == null) return;
        Long dur = null;
        if (range.isSelected()) {
            try {
                double s = Double.parseDouble(seconds.getText().trim().replace(',', '.'));
                if (s > 0) dur = Math.round(s * 1000);
            } catch (NumberFormatException ignored) { /* volta ao que era */ }
            if (dur == null) { fillForm(current); return; }
        }
        Long d = dur;
        if (java.util.Objects.equals(d, m.durationMs)) { fillForm(current); return; }
        app.changeMarker(current, d == null ? t("ponto") : t("trecho de {0} s", trimSeconds(d)), mk -> mk.durationMs = d);
    }

    /** Linha da lista: número na cor da bandeirinha, instante, pedido e (se feito) a resposta. */
    private final class MarkerCell extends ListCell<String> {
        @Override protected void updateItem(String id, boolean emptyCell) {
            super.updateItem(id, emptyCell);
            Project.Marker m = emptyCell || id == null || app.project == null ? null : app.project.marker(id);
            if (m == null) { setGraphic(null); setText(null); return; }
            int n = app.project.markers.indexOf(m) + 1;
            Label num = new Label(String.valueOf(n));
            num.getStyleClass().add("marcador-num");
            num.setStyle("-fx-background-color: " + TimelineView.markerHex(m) + ";");
            Label at = new Label(m.durationMs == null ? Main.fmt(m.atMs) : Main.fmt(m.atMs) + " → " + Main.fmt(m.atMs + m.durationMs));
            at.getStyleClass().add("dica");
            Label status = new Label(m.personal ? t("anotação") : m.done ? t("feito") : t("pendente"));
            status.getStyleClass().add("dica");
            Region sp = new Region();
            HBox.setHgrow(sp, Priority.ALWAYS);
            HBox top = new HBox(8, num, at, sp, status);
            top.setAlignment(Pos.CENTER_LEFT);
            Label text = new Label(m.note);
            text.setWrapText(true);
            text.setMaxWidth(260);
            VBox box = new VBox(3, top, text);
            if (m.reply != null) {
                Label r = new Label("✓ " + m.reply);
                r.setWrapText(true);
                r.setMaxWidth(260);
                r.getStyleClass().add("dica");
                box.getChildren().add(r);
            }
            setText(null);
            setGraphic(box);
        }
    }
}
