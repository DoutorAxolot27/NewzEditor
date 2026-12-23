package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.k;
import static com.emgn.newzeditor.Idioma.n;
import static com.emgn.newzeditor.Idioma.t;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Consumer;

/**
 * Painel "Claude": mostra quando o Claude (no Claude Code) está editando este projeto.
 * O Claude grava, ao lado do projeto, o arquivo {@value #STATUS_FILE}:
 * {"estado": "editando" | "pronto", "mensagem": "o que está fazendo"}.
 * O editor lê esse arquivo uma vez por segundo; o histórico junta os avisos e o que mudou no projeto.
 */
final class ClaudePanel {
    static final String STATUS_FILE = ".newz-claude.json";
    /** "editando" sem novidade há mais que isso: provavelmente parou no meio. */
    static final Duration STALE = Duration.ofMinutes(15);
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final Circle dot = new Circle(6);
    private final Label state = new Label(t("A IA não está editando agora"));
    private final Label message = new Label("");
    private final Label when = new Label("");
    private final ObservableList<String> history = FXCollections.observableArrayList();
    private final VBox root;
    private Consumer<Boolean> onActive = a -> {};
    private Consumer<String> onNews = s -> {};

    private Path statusFile;
    private long lastStamp = -1;
    private String lastKey = "";
    private boolean active;
    private Instant lastUpdate;

    ClaudePanel(Runnable copyPrompt) {
        dot.getStyleClass().add("claude-ponto");
        state.getStyleClass().add("claude-estado");
        message.setWrapText(true);
        message.getStyleClass().add("claude-mensagem");
        when.getStyleClass().add("dica");
        HBox head = new HBox(8, dot, state);
        head.setAlignment(Pos.CENTER_LEFT);

        ListView<String> list = new ListView<>(history);
        list.setPlaceholder(new Label(t("Nada ainda")));
        VBox.setVgrow(list, Priority.ALWAYS);
        list.setPrefHeight(160); // cresce se o painel tiver altura

        Label how = new Label(t("Como usar: no seu assistente de IA que edita arquivos, aberto nesta pasta, peça por exemplo \"corta o começo do projeto guloso\". Quando ele começar a editar, a bolinha fica roxa e aparece aqui o que ele está fazendo. Quando ele salvar, o editor recarrega sozinho e o que mudou entra no histórico."));
        how.setWrapText(true);
        how.getStyleClass().add("dica");
        Button copy = new Button(t("Copiar pedido para outra IA (GPT)"));
        copy.getStyleClass().add("secundario");
        copy.setOnAction(e -> copyPrompt.run());

        Label title = new Label(t("CLAUDE"));
        title.getStyleClass().add("titulo-secao");
        Label histTitle = new Label(t("HISTÓRICO"));
        histTitle.getStyleClass().add("titulo-secao");
        root = new VBox(10, title, head, message, when, histTitle, list, how, copy);
        root.setPadding(new Insets(12));
        show();
    }

    Node node() { return root; }
    boolean active() { return active; }
    /** A última mensagem do Claude (o que ele disse que está fazendo). */
    String message() { return message.getText(); }
    List<String> history() { return history; }

    /** Avisa quando o Claude começa (true) ou termina (false) de editar. */
    void setOnActive(Consumer<Boolean> c) { onActive = c; }
    /** Texto curto para a barra de status quando chega um aviso novo. */
    void setOnNews(Consumer<String> c) { onNews = c; }

    /** Projeto aberto (null = nenhum). Lê o status que já estiver lá, sem pôr no histórico. */
    void setProject(Path projectFile) {
        statusFile = projectFile == null ? null : projectFile.getParent().resolve(STATUS_FILE);
        lastStamp = -1;
        lastKey = "";
        history.clear();
        boolean was = active;
        active = false;
        lastUpdate = null;
        message.setText("");
        poll(false);
        if (was != active) onActive.accept(active);
        show();
    }

    /** Chamado uma vez por segundo. */
    void poll() { poll(true); }

    private void poll(boolean record) {
        if (statusFile == null) return;
        try {
            if (!Files.isRegularFile(statusFile)) { refreshStale(); return; }
            long stamp = Files.getLastModifiedTime(statusFile).toMillis();
            if (stamp == lastStamp) { refreshStale(); return; }
            lastStamp = stamp;
            JsonObject o = JsonParser.parseString(Files.readString(statusFile, StandardCharsets.UTF_8)).getAsJsonObject();
            String st = o.has("estado") ? o.get("estado").getAsString() : "";
            String msg = o.has("mensagem") ? o.get("mensagem").getAsString() : "";
            lastUpdate = Instant.ofEpochMilli(stamp);
            boolean nowActive = st.equalsIgnoreCase("editando") && Duration.between(lastUpdate, Instant.now()).compareTo(STALE) < 0;
            message.setText(msg);
            String key = st + "|" + msg;
            if (record && !key.equals(lastKey)) {
                String hour = LocalTime.ofInstant(lastUpdate, ZoneId.systemDefault()).format(HOUR);
                history.add(0, hour + "  " + t(nowActive ? "IA: {0}" : "A IA terminou: {0}", msg));
                onNews.accept(t(nowActive ? "A IA está editando: {0}" : "A IA terminou: {0}", msg));
            }
            lastKey = key;
            if (nowActive != active) { active = nowActive; onActive.accept(active); }
            show();
        } catch (Exception e) {
            // arquivo sendo gravado agora ou com erro: tenta de novo no próximo segundo
            lastStamp = -1;
        }
    }

    /** "editando" que ficou velho vira "parado". */
    private void refreshStale() {
        if (active && lastUpdate != null && Duration.between(lastUpdate, Instant.now()).compareTo(STALE) >= 0) {
            active = false;
            onActive.accept(false);
        }
        show();
    }

    /** O arquivo do projeto mudou por fora: entra no histórico (com o que mudou). */
    void projectChanged(String who, List<String> diff) {
        String hour = LocalTime.now().format(HOUR);
        history.add(0, hour + "  " + t("Projeto salvo por {0}", who) + (diff.isEmpty() ? "" : ":"));
        for (int i = 0; i < diff.size(); i++) history.add(1 + i, "      • " + diff.get(i));
    }

    private void show() {
        dot.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("ativo"), active);
        if (active) state.setText(t("A IA está editando este projeto"));
        else if (lastUpdate != null && lastKey.startsWith("editando")) state.setText(t("A IA parou sem dizer que terminou"));
        else if (lastUpdate != null) state.setText(t("A IA terminou"));
        else state.setText(t("A IA não está editando agora"));
        if (lastUpdate == null) { when.setText(""); return; }
        long min = Duration.between(lastUpdate, Instant.now()).toMinutes();
        when.setText(min < 1 ? "agora há pouco" : min < 60 ? "há " + min + " min" : "às " + LocalTime.ofInstant(lastUpdate, ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm")));
    }
}
