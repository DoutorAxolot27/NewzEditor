package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.n;
import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.Main;
import com.emgn.newzeditor.io.Models;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.io.IOException;
import java.util.List;

/**
 * Seção "MODELOS" da biblioteca (M5): blocos guardados em modelos/, iguais em todos os projetos.
 * Clique duplo põe o modelo no cursor; também dá para arrastar para a timeline.
 */
final class ModelBrowser {
    /** Prefixo do texto arrastado (seguido da pasta do modelo). */
    static final String DRAG_MODEL = "newz-modelo:";

    final Models models;
    final ListView<Models.Model> list = new ListView<>();
    private final EditorApp app;
    private final VBox box;

    ModelBrowser(Models models, EditorApp app) {
        this.models = models;
        this.app = app;
        list.setFocusTraversable(false);
        list.setCellFactory(lv -> new Cell());
        list.setPlaceholder(placeholder());
        list.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2) {
                Models.Model m = selected();
                if (m != null) app.insertModel(m, app.cursorMs());
            }
        });
        list.setContextMenu(menu());
        list.setPrefHeight(150);

        Label title = new Label(t("MODELOS"));
        title.getStyleClass().add("titulo-secao");
        Button save = EditorApp.iconButton(Icons.ADD, t("Salvar os itens escolhidos na timeline como modelo"), app::saveAsModel);
        Button refresh = EditorApp.iconButton(Icons.REPLAY, t("Atualizar os modelos"), this::refresh);
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        title.setVisible(false); // o nome fica na aba "Modelos" da biblioteca
        title.setManaged(false);
        HBox head = new HBox(4, space, refresh, save);
        head.setAlignment(Pos.CENTER_LEFT);
        VBox.setVgrow(list, Priority.ALWAYS);
        box = new VBox(6, head, list);
        refresh();
    }

    Node node() { return box; }

    private static Label placeholder() {
        Label l = new Label(t("Nenhum modelo. Escolha itens na timeline e clique em + (ou Editar > Salvar como modelo)."));
        l.setWrapText(true);
        l.getStyleClass().add("dica");
        return l;
    }

    /** Lê a pasta de novo (o Claude também pode criar modelos), mantendo o escolhido. */
    void refresh() {
        Models.Model sel = selected();
        List<Models.Model> all = models.list().stream().filter(m -> EditorApp.matches(m.name(), filter)).toList();
        list.setItems(FXCollections.observableArrayList(all));
        if (sel != null)
            for (int i = 0; i < all.size(); i++) if (all.get(i).file().equals(sel.file())) list.getSelectionModel().select(i);
    }

    private String filter = "";

    /** Pesquisa da biblioteca: mostra só os modelos com esse texto no nome. */
    void filter(String text) { filter = text == null ? "" : text; refresh(); }

    Models.Model selected() { return list.getSelectionModel().getSelectedItem(); }

    /** Modelo pela pasta (o que vai no arrasto). */
    Models.Model byDir(String dir) {
        for (Models.Model m : list.getItems()) if (m.dir().toString().equals(dir)) return m;
        return null;
    }

    private ContextMenu menu() {
        MenuItem put = new MenuItem(t("Pôr no cursor"));
        put.setOnAction(e -> { Models.Model m = selected(); if (m != null) app.insertModel(m, app.cursorMs()); });
        MenuItem show = new MenuItem(t("Mostrar no Explorador"));
        show.setOnAction(e -> {
            Models.Model m = selected();
            if (m == null) return;
            try { new ProcessBuilder("explorer.exe", m.dir().toString()).start(); } catch (IOException ignored) { }
        });
        MenuItem del = new MenuItem(t("Apagar o modelo"));
        del.setOnAction(e -> {
            Models.Model m = selected();
            if (m == null) return;
            if (!AutoTest.running && !app.ask(t("Apagar o modelo {0}?", m.name()),
                    t("A pasta do modelo e as cópias das mídias dele vão embora de vez. Os projetos que já usaram o modelo não mudam.")))
                return;
            try {
                models.delete(m);
                app.setStatus(t("Modelo {0} apagado", m.name()));
            } catch (IOException ex) {
                app.setStatus(t("Não consegui apagar o modelo: {0}", ex.getMessage()));
            }
            refresh();
        });
        ContextMenu cm = new ContextMenu(put, new SeparatorMenuItem(), show, del);
        cm.setOnShowing(e -> {
            boolean has = selected() != null;
            put.setDisable(!has);
            show.setDisable(!has);
            del.setDisable(!has);
        });
        return cm;
    }

    private final class Cell extends ListCell<Models.Model> {
        @Override protected void updateItem(Models.Model m, boolean empty) {
            super.updateItem(m, empty);
            setText(null);
            if (empty || m == null) { setGraphic(null); setTooltip(null); setOnDragDetected(null); return; }
            StackPane icon = new StackPane(Icons.icon(Icons.LAYERS));
            icon.getStyleClass().add("miniatura-midia");
            icon.setMinSize(40, 32);
            icon.setPrefSize(40, 32);
            icon.setMaxSize(40, 32);
            Label name = new Label(m.name());
            name.getStyleClass().add("nome-midia");
            Label info = new Label(n(m.items(), "1 item", "{0} itens") + " · " + Main.fmt(m.durationMs()).replaceFirst("[.][0-9]+$", ""));
            info.getStyleClass().add("dica");
            VBox text = new VBox(2, name, info);
            text.setMinWidth(0);
            HBox row = new HBox(8, icon, text);
            row.setAlignment(Pos.CENTER_LEFT);
            setGraphic(row);
            setTooltip(new Tooltip(m.name() + "\n" + t("Clique duplo: põe no cursor · Arraste para a timeline")));
            String dir = m.dir().toString();
            setOnDragDetected(e -> {
                javafx.scene.input.Dragboard db = startDragAndDrop(javafx.scene.input.TransferMode.COPY);
                javafx.scene.input.ClipboardContent cc = new javafx.scene.input.ClipboardContent();
                cc.putString(DRAG_MODEL + dir);
                db.setContent(cc);
                javafx.scene.SnapshotParameters sp = new javafx.scene.SnapshotParameters();
                sp.setFill(javafx.scene.paint.Color.TRANSPARENT);
                db.setDragView(row.snapshot(sp, null));
                e.consume();
            });
        }
    }
}
