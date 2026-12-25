package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.Idioma;
import com.emgn.newzeditor.Main;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Configurações: idioma, aparência, perguntas que o editor lembra, atalhos e pasta dos projetos.
 * Tudo fica nas preferências do Windows (mesmo nó do editor).
 */
final class SettingsPanel {
    private final EditorApp app;
    private final VBox root = new VBox(16);
    final ComboBox<Idioma.Lang> language = new ComboBox<>();
    final Label languageNote = new Label();
    private final ComboBox<Theme.Style> style = new ComboBox<>();
    private final ComboBox<Theme.Accent> accent = new ComboBox<>();
    private ComboBox<String> look, mode;
    /** As caixas estão só mostrando o que já vale (trocar de tema muda as quatro): não é o usuário escolhendo. */
    private boolean syncing;

    SettingsPanel(EditorApp app) {
        this.app = app;
        root.setPadding(new Insets(12));
        build();
    }

    Node node() {
        ScrollPane sp = new ScrollPane(root);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("rolagem-config");
        return sp;
    }

    private void pick(Runnable change) {
        if (syncing) return;
        change.run();
        app.applyTheme();
        syncTheme();
    }

    /** As caixas da Aparência mostram o tema em uso (ele também muda pelo botão Temas e pelo atalho). */
    void syncTheme() {
        syncing = true;
        look.getSelectionModel().select(app.theme.look().ordinal());
        mode.getSelectionModel().select(app.theme.dark() ? 0 : 1);
        style.getSelectionModel().select(app.theme.style());
        accent.getSelectionModel().select(app.theme.accent());
        syncing = false;
    }

    private void build() {
        root.getChildren().clear();
        Label title = new Label(t("CONFIGURAÇÕES"));
        title.getStyleClass().add("titulo-secao");
        root.getChildren().add(title);

        // ---- idioma
        language.getItems().setAll(Idioma.LANGS);
        language.setCellFactory(l -> cell(Idioma.Lang::name));
        language.setButtonCell(cell(Idioma.Lang::name));
        language.getSelectionModel().select(find(Idioma.saved()));
        language.setMaxWidth(Double.MAX_VALUE);
        languageNote.setWrapText(true);
        languageNote.getStyleClass().add("dica");
        Button reopen = new Button(t("Reabrir agora"));
        reopen.getStyleClass().add("secundario");
        reopen.setOnAction(e -> reopen());
        HBox reopenRow = new HBox(8, languageNote, reopen);
        reopenRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(languageNote, Priority.ALWAYS);
        Runnable showNote = () -> {
            boolean pending = !Idioma.saved().equals(Idioma.code());
            reopenRow.setVisible(pending);
            reopenRow.setManaged(pending);
            languageNote.setText(t("O idioma muda quando o editor abrir de novo."));
        };
        language.valueProperty().addListener((o, a, b) -> {
            if (b == null) return;
            Idioma.save(b.code());
            showNote.run();
            app.setStatus(t("Idioma: {0} (vale ao abrir o editor de novo)", b.name()));
        });
        showNote.run();
        root.getChildren().add(group(t("Idioma"), language, reopenRow));

        // ---- aparência
        style.getItems().setAll(Theme.STYLES);
        style.setCellFactory(l -> cell(s -> t(s.name())));
        style.setButtonCell(cell(s -> t(s.name())));
        style.setMaxWidth(Double.MAX_VALUE);
        style.valueProperty().addListener((o, a, b) -> pick(() -> app.theme.setStyle(b)));
        accent.getItems().setAll(Theme.ACCENTS);
        accent.setCellFactory(l -> cell(x -> t(x.name())));
        accent.setButtonCell(cell(x -> t(x.name())));
        accent.setMaxWidth(Double.MAX_VALUE);
        accent.valueProperty().addListener((o, a, b) -> pick(() -> app.theme.setAccent(b)));
        mode = choice(List.of(t("Escuro"), t("Claro")), app.theme.dark() ? 0 : 1, i -> pick(() -> app.theme.setDark(i == 0)));
        look = choice(List.of(t("Original"), t("Película"), t("Clássico (como era antes)")), app.theme.look().ordinal(), i -> pick(() -> app.theme.setLook(Theme.Look.values()[i])));
        look.setId("config-visual");
        syncTheme();
        root.getChildren().add(group(t("Aparência"),
                row(t("Tema"), look), row(t("Modo"), mode), row(t("Estilo"), style), row(t("Cor de destaque"), accent)));

        // ---- perguntas que o editor lembra
        ComboBox<String> audios = remembered("separarAudios", List.of("", "sim", "nao"),
                List.of(t("Perguntar"), t("Separar sempre"), t("Nunca separar")));
        ComboBox<String> importing = remembered("modoImportar", List.of("", "COPY", "KEEP"),
                List.of(t("Perguntar"), t("Copiar para o projeto"), t("Usar de onde está")));
        Label importHint = new Label(t("Vale para arquivos de fora da pasta do projeto. O original nunca é alterado."));
        importHint.setWrapText(true);
        importHint.getStyleClass().add("dica");
        root.getChildren().add(group(t("Ao importar"),
                row(t("Vídeo com vários áudios"), audios), row(t("Arquivo de outra pasta"), importing), importHint, app.audioFollowsBox()));

        // ---- pasta dos vídeos exportados (vazia = exportado/ dentro de cada projeto)
        Label exportPath = new Label();
        exportPath.setId("config-pasta-exportados");
        exportPath.setWrapText(true);
        Runnable showExport = () -> {
            java.nio.file.Path f = com.emgn.newzeditor.io.Exporter.exportFolderPref();
            exportPath.setText(f == null ? t("Padrão: a última pasta em que você salvou um vídeo (na primeira vez, a pasta Vídeos)") : f.toString());
        };
        showExport.run();
        Button pick = new Button(t("Escolher pasta…"));
        pick.setOnAction(e -> {
            javafx.stage.DirectoryChooser dc = new javafx.stage.DirectoryChooser();
            dc.setTitle(t("Pasta dos vídeos exportados"));
            java.nio.file.Path cur = com.emgn.newzeditor.io.Exporter.exportFolderPref();
            dc.setInitialDirectory(com.emgn.newzeditor.io.StartFolder.pick(cur == null ? "" : cur.toString(), null, com.emgn.newzeditor.io.StartFolder.videos()).toFile());
            java.io.File f = dc.showDialog(app.stage);
            if (f == null) return;
            EditorApp.PREFS.put(com.emgn.newzeditor.io.Exporter.PREF_FOLDER, f.getAbsolutePath());
            showExport.run();
        });
        Button byProject = new Button(t("Padrão"));
        byProject.setOnAction(e -> { EditorApp.PREFS.remove(com.emgn.newzeditor.io.Exporter.PREF_FOLDER); showExport.run(); });
        Label exportHint = new Label(t("Só o vídeo pronto vai para esta pasta; o teste rápido fica em exportado/, na pasta do projeto. Os arquivos de trabalho também ficam no projeto e são apagados no fim."));
        exportHint.setWrapText(true);
        exportHint.getStyleClass().add("dica");
        root.getChildren().add(group(t("Pasta dos vídeos exportados"), exportPath, new HBox(6, pick, byProject), exportHint));

        // ---- desempenho (PC fraco ou forte)
        String[] perfCodes = {"auto", "leve", "normal", "maximo"};
        java.util.function.Function<com.emgn.newzeditor.io.PerfProfile, String> perfName = p -> switch (p) {
            case LEVE -> t("Leve");
            case NORMAL -> t("Normal");
            case MAXIMO -> t("Máximo");
        };
        int perfNow = java.util.Arrays.asList(perfCodes).indexOf(com.emgn.newzeditor.io.PerfProfile.choice());
        Label perfInfo = new Label();
        perfInfo.setWrapText(true);
        perfInfo.getStyleClass().add("dica");
        Runnable showPerf = () -> {
            com.emgn.newzeditor.io.PerfProfile p = com.emgn.newzeditor.io.PerfProfile.current();
            perfInfo.setText(t("Este computador: {0} núcleos e {1} GB de memória. Usando: {2}.",
                    com.emgn.newzeditor.io.PerfProfile.cores(), Math.round(com.emgn.newzeditor.io.PerfProfile.ramGb()), perfName.apply(p)));
        };
        showPerf.run();
        ComboBox<String> perf = choice(List.of(t("Automático ({0})", perfName.apply(com.emgn.newzeditor.io.PerfProfile.detect())), t("Leve (PC fraco)"), t("Normal"), t("Máximo (PC forte)")),
                Math.max(0, perfNow), i -> { com.emgn.newzeditor.io.PerfProfile.setChoice(perfCodes[i]); showPerf.run(); });
        Label perfHint = new Label(t("Leve: menos trabalho ao mesmo tempo e prévia menor, para não travar. Máximo: usa mais o processador e a memória. As miniaturas mudam ao abrir o editor de novo."));
        perfHint.setWrapText(true);
        perfHint.getStyleClass().add("dica");
        root.getChildren().add(group(t("Desempenho"), perf, perfInfo, perfHint));

        // ---- música do computador enquanto o vídeo toca
        javafx.scene.control.CheckBox lower = new javafx.scene.control.CheckBox(t("Abaixar a música do PC ao dar play"));
        lower.setSelected(EditorApp.PREFS.getBoolean(com.emgn.newzeditor.io.PcVolume.PREF_ON, true));
        Label lowerValue = new Label();
        lowerValue.getStyleClass().add("valor");
        javafx.scene.control.Slider level = new javafx.scene.control.Slider(0, 100, EditorApp.PREFS.getInt(com.emgn.newzeditor.io.PcVolume.PREF_LEVEL, com.emgn.newzeditor.io.PcVolume.DEFAULT_LEVEL));
        HBox.setHgrow(level, Priority.ALWAYS);
        Runnable showLevel = () -> lowerValue.setText(Math.round(level.getValue()) + "%");
        showLevel.run();
        level.valueProperty().addListener((o, a, b) -> {
            showLevel.run();
            EditorApp.PREFS.putInt(com.emgn.newzeditor.io.PcVolume.PREF_LEVEL, (int) Math.round(b.doubleValue()));
            app.updatePcVolume(); // tocando, já dá para ouvir como fica
        });
        level.disableProperty().bind(lower.selectedProperty().not());
        lower.setOnAction(e -> { EditorApp.PREFS.putBoolean(com.emgn.newzeditor.io.PcVolume.PREF_ON, lower.isSelected()); app.updatePcVolume(); });
        HBox levelRow = new HBox(8, level, lowerValue);
        levelRow.setAlignment(Pos.CENTER_LEFT);
        Label lowerHint = new Label(t("Com o vídeo tocando, os outros programas (Spotify, navegador…) ficam com este tanto do volume que tinham. Pausou, volta ao normal. O som do vídeo não muda."));
        lowerHint.setWrapText(true);
        lowerHint.getStyleClass().add("dica");
        root.getChildren().add(group(t("Música do computador"), lower, levelRow, lowerHint));

        // ---- ver o Claude editando ao vivo
        javafx.scene.control.CheckBox live = new javafx.scene.control.CheckBox(t("Ver a IA editando ao vivo"));
        live.setSelected(EditorApp.PREFS.getBoolean("aoVivo", true));
        live.setOnAction(e -> { EditorApp.PREFS.putBoolean("aoVivo", live.isSelected()); app.updateLiveBanner(); });
        Label liveHint = new Label(t("Quando a IA muda o projeto: o que mudou pisca na timeline, a agulha vai até lá e a prévia mostra o que ela está fazendo."));
        liveHint.setWrapText(true);
        liveHint.getStyleClass().add("dica");
        root.getChildren().add(group(t("IA"), live, liveHint));

        // ---- atalhos e pastas
        Button keys = new Button(t("Ver e trocar atalhos do teclado"));
        keys.setOnAction(e -> app.toggleHelp());
        keys.setMaxWidth(Double.MAX_VALUE);
        Label folder = new Label(t("Novos projetos ficam em {0}", app.projectsFolder()));
        folder.setWrapText(true);
        folder.getStyleClass().add("dica");
        root.getChildren().add(group(t("Teclado e pastas"), keys, folder));

        root.getChildren().add(credit());
    }

    static final String CREATOR = "https://emgngroup.com/newz-creator/", STUDIO_APP = "https://github.com/DoutorAxolot27/NewzStudio-App",
            EMGN = "https://emgngroup.com/";

    /** O crédito, discreto, no fim da aba: de onde o editor vem, com os endereços. */
    private Node credit() {
        Label name = new Label("NewzEditor · EMGN Studio / Gota Studio");
        name.getStyleClass().add("dica");
        Label text = new Label(t("Faz parte do Newz Creator, do EMGN Studio, junto com o NewzStudio. A EMGN também é a casa da APSO Studio."));
        text.setWrapText(true);
        text.getStyleClass().add("dica");
        javafx.scene.layout.FlowPane links = new javafx.scene.layout.FlowPane(12, 0, link("Newz Creator", CREATOR), link("NewzStudio", STUDIO_APP), link("EMGN", EMGN));
        return new VBox(4, name, text, links);
    }

    private javafx.scene.control.Hyperlink link(String text, String url) {
        javafx.scene.control.Hyperlink h = new javafx.scene.control.Hyperlink(text);
        h.getStyleClass().add("credito");
        h.setFocusTraversable(false);
        h.setTooltip(new javafx.scene.control.Tooltip(url));
        h.setOnAction(e -> { h.setVisited(false); app.getHostServices().showDocument(url); });
        return h;
    }

    private static Idioma.Lang find(String code) {
        for (Idioma.Lang l : Idioma.LANGS) if (l.code().equals(code)) return l;
        return Idioma.LANGS.get(0);
    }

    private static <T> ListCell<T> cell(Function<T, String> text) {
        return new ListCell<>() {
            @Override protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : text.apply(item));
            }
        };
    }

    private static ComboBox<String> choice(List<String> labels, int selected, java.util.function.IntConsumer onPick) {
        ComboBox<String> c = new ComboBox<>();
        c.getItems().setAll(labels);
        c.getSelectionModel().select(selected);
        c.setMaxWidth(Double.MAX_VALUE);
        c.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> { if (b.intValue() >= 0) onPick.accept(b.intValue()); });
        return c;
    }

    /** Escolha guardada numa preferência ("" = perguntar sempre). */
    private ComboBox<String> remembered(String pref, List<String> values, List<String> labels) {
        int sel = Math.max(0, values.indexOf(EditorApp.PREFS.get(pref, "")));
        return choice(labels, sel, i -> {
            if (values.get(i).isEmpty()) EditorApp.PREFS.remove(pref);
            else EditorApp.PREFS.put(pref, values.get(i));
        });
    }

    private static Node row(String label, Node control) {
        // nome em cima e a caixa com a largura toda (o painel é estreito e os textos mudam de tamanho com o idioma)
        Label l = new Label(label);
        l.setWrapText(true);
        l.getStyleClass().add("dica");
        if (control instanceof Region r) r.setMaxWidth(Double.MAX_VALUE);
        return new VBox(3, l, control);
    }

    private static Node group(String title, Node... content) {
        Label t = new Label(title);
        t.getStyleClass().add("titulo-grupo");
        VBox box = new VBox(8, t);
        box.getChildren().addAll(content);
        box.getStyleClass().add("grupo-config");
        return box;
    }

    /** O mesmo java, com as mesmas opções (JavaFX incluído) e o mesmo classpath, rodando Main com estes argumentos. */
    static List<String> javaCommand(List<String> args) {
        List<String> cmd = new ArrayList<>();
        // no NewzEditor.exe as opções do Java estão no .cfg: só os argumentos do editor vão no comando
        String exe = System.getProperty("jpackage.app-path");
        if (exe != null && !exe.isBlank()) {
            cmd.add(exe);
            cmd.addAll(args);
            return cmd;
        }
        cmd.add(ProcessHandle.current().info().command().orElse("java"));
        cmd.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
        String cp = System.getProperty("java.class.path");
        if (cp != null && !cp.isBlank()) { cmd.add("-cp"); cmd.add(cp); }
        cmd.add(Main.class.getName());
        cmd.addAll(args);
        return cmd;
    }

    /** Fecha e abre o editor de novo (com o mesmo projeto), para o idioma novo valer. */
    void reopen() {
        if (!app.confirmDiscard(t("Reabrir o editor?"))) return;
        try {
            Path f = app.file;
            List<String> cmd = javaCommand(f == null ? List.of() : List.of(f.toAbsolutePath().toString()));
            new ProcessBuilder(cmd).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            javafx.application.Platform.exit();
            System.exit(0);
        } catch (Exception e) {
            app.setStatus(t("Não consegui reabrir sozinho: feche e abra o editor ({0})", e.getMessage()));
        }
    }
}
