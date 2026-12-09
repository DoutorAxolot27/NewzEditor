package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.t;

import javafx.scene.control.Button;
import javafx.scene.control.Tooltip;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;

import java.nio.file.Path;

/**
 * Ouvir um som da biblioteca antes de pôr na timeline (aba Música): um player só para a janela toda;
 * tocar outro para o anterior, e clicar de novo no mesmo para.
 */
final class SoundPreview {
    private SoundPreview() {}

    private static MediaPlayer player;
    private static Path playing;
    private static final java.util.List<Runnable> listeners = new java.util.ArrayList<>();

    /** Arquivo tocando agora (null = nenhum). */
    static Path playing() { return playing; }

    /** Toca o arquivo (ou para, se já era ele). */
    static void toggle(Path f) {
        boolean same = f != null && f.equals(playing);
        stop();
        if (same || f == null) return;
        try {
            MediaPlayer mp = new MediaPlayer(new Media(f.toUri().toString()));
            mp.setOnEndOfMedia(SoundPreview::stop);
            mp.setOnError(SoundPreview::stop);
            mp.play();
            player = mp;
            playing = f;
        } catch (RuntimeException e) {
            player = null;
            playing = null; // formato que o JavaFX não toca: fica quieto
        }
        changed();
    }

    static void stop() {
        if (player != null) { player.stop(); player.dispose(); }
        boolean was = playing != null;
        player = null;
        playing = null;
        if (was) changed();
    }

    private static void changed() { for (Runnable r : java.util.List.copyOf(listeners)) r.run(); }

    /** Avisa quando começa ou para de tocar (para as listas trocarem ▶ por ■). */
    static void onChange(Runnable r) { listeners.add(r); }

    /** Botão ▶/■ de um arquivo de som. */
    static Button button(Path f) {
        boolean on = f != null && f.equals(playing);
        Button b = new Button(null, Icons.icon(on ? Icons.STOP : Icons.PLAY));
        b.getStyleClass().addAll("icone", "ouvir");
        b.setFocusTraversable(false);
        b.setTooltip(new Tooltip(on ? t("Parar") : t("Ouvir antes de pôr")));
        b.setOnAction(e -> { toggle(f); e.consume(); });
        return b;
    }
}
