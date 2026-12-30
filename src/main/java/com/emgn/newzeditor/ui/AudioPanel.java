package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.io.MediaPaths;
import com.emgn.newzeditor.model.Decibels;
import com.emgn.newzeditor.model.Project;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Painel "Áudio" do trecho escolhido (ícone na barra da direita): volume em decibéis, com o 0 (som original) no meio da
 * régua, botão de mudo e os efeitos de voz com a força deles (o fade fica na aba Fade). Cada mudança vira um passo do desfazer.
 */
final class AudioPanel {
    private final EditorApp app;
    /** Abaixar sozinho quando alguém fala (v15). */
    final CheckBox duck = new CheckBox(t("Abaixar quando alguém fala"));
    final Slider duckBy = new Slider(3, 30, Project.Clip.DEFAULT_DUCK);
    private final Label duckText = new Label();
    private final VBox duckGroup = new VBox(10);
    private VBox duckBox;
    private final VBox root = new VBox(14);
    private final Label clipChip = new Label();
    private final Label empty = new Label(t("Escolha um trecho na timeline para ajustar o áudio dele."));
    private final VBox volumeGroup = new VBox(10), voiceGroup = new VBox(10);
    /** Volume em dB; a ponta da esquerda é o mudo. */
    final Slider volume = new Slider(Decibels.MIN, Decibels.MAX, 0);
    final TextField number = new TextField();
    final Button mute = new Button();
    /** Volume final (faixa × trecho), quando a faixa também tem volume. */
    private final Label totalNote = new Label();
    private final Label different = Adjust.notice();
    /** Com volumes ou efeitos diferentes nos escolhidos: "≠ −8 dB e 0 dB", "≠ Robô e Sem efeito". */
    private final Label volumeDiffers = new Label(), effectDiffers = new Label();
    private final Button volumeReset, voiceReset;
    final Button reset = new Button(t("Redefinir som"));
    /** Efeito → botão; "" = sem efeito. */
    final Map<String, ToggleButton> effects = new LinkedHashMap<>();
    final Slider amount = new Slider(0, 100, Project.VoiceFx.DEFAULT_AMOUNT);
    private final Label amountText = new Label();
    private final VBox amountBox;
    private String clipId;
    private boolean filling;
    /** Volume antes do mudo, para o botão desfazer o mudo. */
    private double beforeMute = 1;

    AudioPanel(EditorApp app) {
        this.app = app;
        Label title = new Label(t("ÁUDIO"));
        title.getStyleClass().add("titulo-secao");
        clipChip.getStyleClass().add("chip-trecho");
        HBox head = new HBox(8, title, clipChip);
        head.setAlignment(Pos.CENTER_LEFT);

        number.setPrefColumnCount(5);
        number.setAlignment(Pos.CENTER);
        number.setTooltip(new Tooltip(t("Escreva o volume em decibéis: 0 é o som original")));
        number.setOnAction(e -> typed());
        number.focusedProperty().addListener((o, a, b) -> { if (!b) typed(); });
        Button less = small("−", t("1 dB mais baixo"), () -> step(-1)), more = small("+", t("1 dB mais alto"), () -> step(1));
        volumeReset = Adjust.reset(volume, 0, "0 dB", () -> set(1));
        HBox volHead = new HBox(6, group(t("Volume")), grow(), less, number, more, volumeReset);
        volHead.setAlignment(Pos.CENTER_LEFT);

        mute.setGraphic(Icons.icon(Icons.VOLUME));
        mute.getStyleClass().add("icone");
        mute.setFocusTraversable(false);
        mute.setOnAction(e -> toggleMute());
        volume.setMajorTickUnit(10);
        volume.setMinorTickCount(0);
        volume.setShowTickMarks(true);
        volume.setBlockIncrement(1);
        volume.setFocusTraversable(false);
        volume.setMaxWidth(Double.MAX_VALUE);
        HBox labels = new HBox(new Label(t("mudo")), grow(), new Label("0 dB"), grow(), new Label("+40"));
        labels.getStyleClass().add("dica");
        VBox ruler = new VBox(2, volume, labels);
        HBox.setHgrow(ruler, Priority.ALWAYS);
        HBox volRow = new HBox(8, mute, ruler);
        volRow.setAlignment(Pos.TOP_LEFT);
        boolean[] moved = {false};
        // enquanto arrasta, ouve na hora; ao soltar (ou clicar na régua) grava um passo do desfazer
        volume.valueProperty().addListener((o, a, b) -> {
            if (filling) return;
            Adjust.same(volumeDiffers, volume); // a partir daqui todos os escolhidos ficam iguais
            Adjust.see(volumeDiffers, false);
            number.setText(shown(fromSlider()));
            if (volume.isValueChanging()) { moved[0] = true; if (clipId != null) app.previewClipVolume(clipId, fromSlider()); }
            else set(fromSlider());
        });
        volume.valueChangingProperty().addListener((o, a, b) -> {
            if (b) { moved[0] = false; return; }
            if (moved[0] && !filling) set(fromSlider()); // só encostar, sem arrastar, não muda nada
        });
        volumeDiffers.getStyleClass().add("valor");
        effectDiffers.getStyleClass().add("valor");
        volumeGroup.getChildren().addAll(volHead, volumeDiffers, volRow, totalNote,
                note(t("A cada +10 dB o som parece dobrar; a cada −10 dB, cair pela metade. Alto não estoura: os picos são segurados.")));
        volumeGroup.getStyleClass().add("grupo-config");
        totalNote.setWrapText(true);
        totalNote.getStyleClass().add("dica");

        FlowPane buttons = new FlowPane(6, 6);
        addEffect(buttons, "");
        for (String e : Project.VoiceFx.EFFECTS) addEffect(buttons, e);
        boolean[] amountMoved = {false};
        amount.setFocusTraversable(false);
        amount.setMaxWidth(Double.MAX_VALUE);
        amount.valueProperty().addListener((o, a, b) -> {
            amountText.setText(percent(b.doubleValue()));
            if (filling) return;
            Adjust.same(amountText, amount);
            if (amount.isValueChanging()) amountMoved[0] = true; else applyAmount(amount.getValue());
        });
        amount.valueChangingProperty().addListener((o, a, b) -> {
            if (b) { amountMoved[0] = false; return; }
            if (amountMoved[0] && !filling) applyAmount(amount.getValue());
        });
        amountBox = new VBox(6, Adjust.head(t("Força"), amountText,
                Adjust.reset(amount, Project.VoiceFx.DEFAULT_AMOUNT, percent(Project.VoiceFx.DEFAULT_AMOUNT), () -> applyAmount(Project.VoiceFx.DEFAULT_AMOUNT))), amount);
        voiceReset = Adjust.reset(t("Tirar o efeito na voz"), () -> { if (clipId != null) app.setClipVoice(clipId, null); });
        HBox voiceHead = new HBox(6, group(t("Efeito na voz")), grow(), voiceReset);
        voiceHead.setAlignment(Pos.CENTER_LEFT);
        voiceGroup.getChildren().addAll(voiceHead, effectDiffers, buttons, amountBox);
        voiceGroup.getStyleClass().add("grupo-config");

        // abaixar sozinho nas falas (v15)
        duck.setFocusTraversable(false);
        duck.setWrapText(true);
        duck.setOnAction(e -> { if (clipId != null) app.setClipDuck(clipId, duck.isSelected() ? Double.valueOf(Project.Clip.DEFAULT_DUCK) : null); });
        duckBy.setFocusTraversable(false);
        duckBy.setMaxWidth(Double.MAX_VALUE);
        duckBy.setBlockIncrement(1);
        boolean[] duckMoved = {false};
        duckBy.valueProperty().addListener((o, a, b) -> {
            duckText.setText(less(b.doubleValue()));
            if (filling || clipId == null) return;
            Adjust.same(duckText, duckBy);
            if (duckBy.isValueChanging()) duckMoved[0] = true; else app.setClipDuck(clipId, (double) Math.round(duckBy.getValue()));
        });
        duckBy.valueChangingProperty().addListener((o, a, b) -> {
            if (b) { duckMoved[0] = false; return; }
            if (duckMoved[0] && !filling && clipId != null) app.setClipDuck(clipId, (double) Math.round(duckBy.getValue()));
        });
        duckBox = new VBox(6, Adjust.head(t("Quanto abaixa"), duckText, Adjust.reset(duckBy, Project.Clip.DEFAULT_DUCK, less(Project.Clip.DEFAULT_DUCK),
                () -> { if (clipId != null) app.setClipDuck(clipId, Project.Clip.DEFAULT_DUCK); })), duckBy);
        duckGroup.getChildren().addAll(duck, duckBox, note(t("A música desce sozinha quando alguém fala no vídeo ou na narração, e volta nas pausas.")));
        duckGroup.getStyleClass().add("grupo-config");

        empty.setWrapText(true);
        empty.getStyleClass().add("dica");
        reset.setGraphic(Icons.icon(Icons.REPLAY));
        reset.getStyleClass().add("secundario");
        reset.setMaxWidth(Double.MAX_VALUE);
        reset.setFocusTraversable(false);
        reset.setTooltip(new Tooltip(t("Volume original, sem abaixar sozinho e sem efeito na voz")));
        reset.setOnAction(e -> { if (clipId != null) app.resetClipSound(clipId); });
        root.getChildren().addAll(head, empty, different, volumeGroup, duckGroup, voiceGroup, reset);
        root.setPadding(new Insets(12));
    }

    /** O nome do efeito na tela ("" ou null = sem efeito). */
    static String effectName(String effect) {
        return switch (effect == null ? "" : effect) {
            case "" -> t("Sem efeito");
            case "clean" -> t("Voz limpa");
            case "deep" -> t("Grossa");
            case "high" -> t("Fina");
            case "monster" -> t("Monstro");
            case "robot" -> t("Robô");
            case "radio" -> t("Rádio");
            case "megaphone" -> t("Megafone");
            case "echo" -> t("Eco");
            case "cave" -> t("Caverna");
            case "underwater" -> t("Debaixo d'água");
            case "blown" -> t("Estourada");
            default -> effect;
        };
    }

    private void addEffect(FlowPane into, String effect) {
        ToggleButton b = new ToggleButton(effectName(effect));
        b.setFocusTraversable(false);
        if (effect.equals("clean")) b.setTooltip(new Tooltip(t("Tira o chiado e o ronco de fundo e deixa a fala mais clara e por igual")));
        b.setOnAction(e -> {
            Project.Clip c = clip();
            if (c == null) return;
            app.setClipVoice(clipId, effect.isEmpty() ? null : new Project.VoiceFx(effect, c.voice == null ? null : c.voice.amount));
            show(clip()); // clicar no que já estava ligado não o apaga
        });
        effects.put(effect, b);
        into.getChildren().add(b);
    }

    private void applyAmount(double percent) {
        Project.Clip c = clip();
        if (c != null && c.voice != null) app.setClipVoice(clipId, new Project.VoiceFx(c.voice.effect, (double) Math.round(percent)));
    }

    private static String percent(double v) { return Math.round(v) + "%"; }

    /** Este item pode abaixar sozinho: tem som e não é da principal (é ela que fala). */
    private boolean ducks(Project.Clip c) {
        Project.Media m = app.project.media(c.mediaId);
        Project.Track t = app.project.trackOf(c);
        return m != null && t != null && !t.main && !MediaPaths.anyLength(m.path);
    }

    private static String less(double db) { return "−" + Math.round(db) + " dB"; }

    private static String effectOf(Project.Clip c) { return c.voice == null ? "" : c.voice.effect; }

    private Project.Clip clip() { return app.project == null || clipId == null ? null : app.project.clip(clipId); }

    Node node() { return root; }

    /** Mostra o trecho escolhido (ou o aviso, se nenhum). */
    void show(Project.Clip c) {
        clipId = c == null ? null : c.id;
        boolean has = c != null;
        see(empty, !has);
        see(volumeGroup, has);
        see(reset, has);
        see(duckGroup, has && app.project != null && ducks(c));
        clipChip.setVisible(has);
        Project.Media m = !has || app.project == null ? null : app.project.media(c.mediaId);
        see(voiceGroup, m != null && !MediaPaths.anyLength(m.path));
        if (!has) { see(different, false); return; }
        List<Project.Clip> on = app.volumeTargets(c.id);
        c = Adjust.shown(c, on);
        clipId = c.id;
        app.nameChip(clipChip, c, app.items(on));
        filling = true;
        double v = c.volume == null ? 1 : c.volume;
        volume.setValue(Math.max(Decibels.MIN, Decibels.of(v)));
        double[] volumes = on.stream().mapToDouble(o -> Math.max(Decibels.MIN - 1, Decibels.of(o.volume))).toArray();
        boolean volumeDiffer = Adjust.show(volumeDiffers, volume, volumes, db -> db < Decibels.MIN ? t("mudo") : Decibels.text(db) + " dB");
        see(volumeDiffers, volumeDiffer);
        number.setText(volumeDiffer ? "≠" : shown(v));
        number.pseudoClassStateChanged(Adjust.DIFFERENT, volumeDiffer);
        if (v > 0) beforeMute = v;
        Project.Track tr = app.project == null ? null : app.project.trackOf(c);
        double tv = tr == null || tr.volume == null ? 1 : tr.volume;
        see(totalNote, tr != null && (tr.muted || Math.abs(tv - 1) > 0.0005 || c.tooFastForSound()));
        if (totalNote.isVisible()) {
            String name = tr.id.toUpperCase(java.util.Locale.ROOT);
            totalNote.setText(c.tooFastForSound() ? t("A {0} este trecho fica sem som (só até {1} ele toca).", TimelineView.speedLabel(c.speed()), TimelineView.speedLabel(Project.Clip.MAX_SOUND_SPEED))
                    : tr.muted ? t("A faixa {0} está muda: este trecho não toca.", name)
                    : t("Com o volume da faixa {0} ({1}), fica {2} no total.", name, Decibels.label(tv), Decibels.label(tv * v)));
        }
        mute.setGraphic(Icons.icon(v == 0 ? Icons.MUTED : Icons.VOLUME));
        mute.setTooltip(new Tooltip(v == 0 ? t("Tirar o mudo") : t("Deixar mudo")));
        List<Project.Clip> down = on.stream().filter(this::ducks).toList();
        long ducked = down.stream().filter(o -> o.duck != null).count();
        duck.setIndeterminate(ducked > 0 && ducked < down.size());
        duck.setSelected(ducked > 0 && ducked == down.size());
        see(duckBox, c.duck != null && duck.isSelected());
        duckBy.setMax(Math.max(30, c.duck == null ? 0 : c.duck));
        duckBy.setValue(c.duck == null ? Project.Clip.DEFAULT_DUCK : c.duck);
        boolean duckDiffer = Adjust.show(duckText, duckBy, !duckBox.isVisible() ? new double[0] : down.stream().mapToDouble(o -> o.duck).toArray(), AudioPanel::less);
        String effect = effectOf(c);
        List<String> others = on.stream().map(AudioPanel::effectOf).distinct().toList();
        boolean effectDiffer = others.size() > 1;
        effects.forEach((k, b) -> b.setSelected(!effectDiffer && k.equals(effect)));
        effectDiffers.pseudoClassStateChanged(Adjust.DIFFERENT, effectDiffer);
        effectDiffers.setText(!effectDiffer ? "" : others.size() == 2 ? t("≠ {0} e {1}", effectName(others.get(0)), effectName(others.get(1)))
                : t("≠ {0} efeitos diferentes", others.size()));
        see(effectDiffers, effectDiffer);
        voiceReset.setVisible(effectDiffer || c.voice != null);
        see(amountBox, c.voice != null && !effectDiffer);
        amount.setValue(c.voice == null ? Project.VoiceFx.DEFAULT_AMOUNT : c.voice.amount());
        boolean amountDiffer = Adjust.show(amountText, amount, !amountBox.isVisible() ? new double[0] : on.stream().mapToDouble(o -> o.voice.amount()).toArray(), AudioPanel::percent);
        Adjust.notice(different, volumeDiffer || effectDiffer || amountDiffer || duckDiffer || duck.isIndeterminate(), on.size());
        reset.setDisable(on.stream().allMatch(o -> o.volume == null && o.voice == null && o.duck == null));
        filling = false;
    }

    /** O volume da régua: de 1 em 1 dB; encostada na esquerda = mudo. */
    private double fromSlider() {
        double db = Math.rint(volume.getValue());
        return db <= Decibels.MIN ? 0 : Decibels.toVolume(db);
    }

    private static String shown(double v) { return v <= 0 ? t("mudo") : Decibels.text(Decibels.of(v)) + " dB"; }

    private void set(double v) {
        if (clipId == null) return;
        app.setClipVolume(clipId, v);
        show(clip());
    }

    /** Cada escolhido sobe ou desce 1 dB a partir do volume dele. */
    private void step(int by) { if (clipId != null) app.stepClipVolume(clipId, by); }

    /** Escreveu no campo: aplica se der para entender; senão volta o que estava. */
    private void typed() {
        Project.Clip c = clip();
        if (c == null || filling || number.getText().equals("≠") || number.getText().equals(shown(c.volume == null ? 1 : c.volume)) && !Adjust.isDifferent(volume)) return;
        Double v = Decibels.parse(number.getText());
        if (v == null) { app.setStatus(t("Volume: use um número de −100 a +40 (dB)")); show(c); }
        else set(v);
    }

    private void toggleMute() {
        Project.Clip c = clip();
        if (c == null) return;
        double now = c.volume == null ? 1 : c.volume;
        set(now > 0 ? 0 : beforeMute);
    }

    private static Button small(String text, String tip, Runnable r) {
        Button b = new Button(text);
        b.getStyleClass().add("botao-volume");
        b.setMinWidth(Region.USE_PREF_SIZE);
        b.setTooltip(new Tooltip(tip));
        b.setFocusTraversable(false);
        b.setOnAction(e -> r.run());
        return b;
    }

    private static Label group(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("titulo-grupo");
        return l;
    }

    private static Label note(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.getStyleClass().add("dica");
        return l;
    }

    private static Region grow() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    private static void see(Node n, boolean on) { n.setVisible(on); n.setManaged(on); }
}
