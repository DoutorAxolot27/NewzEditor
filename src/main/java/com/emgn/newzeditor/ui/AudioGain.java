package com.emgn.newzeditor.ui;

import javafx.scene.media.AudioEqualizer;
import javafx.scene.media.EqualizerBand;
import javafx.scene.media.MediaPlayer;

/**
 * Volume de 0 a 200 % (ou mais) no player do JavaFX, que sozinho para em 100 %: acima disso o volume fica no máximo
 * e todas as faixas do equalizador sobem o que falta (até +12 dB = 4×). Sem isso, aumentar o som não mudava a prévia.
 */
final class AudioGain {
    private AudioGain() { }

    /** Dá o volume v (1 = 100 %) ao player; só mexe no que mudou (é chamado a cada quadro). */
    static void apply(MediaPlayer mp, double v) {
        if (mp == null) return;
        double vol = Math.max(0, Math.min(1, v));
        if (Math.abs(mp.getVolume() - vol) > 0.001) mp.setVolume(vol);
        double db = v > 1 ? Math.min(12, 20 * Math.log10(v)) : 0;
        AudioEqualizer eq = mp.getAudioEqualizer();
        if (eq == null) return;
        if (db <= 0.05) { if (eq.isEnabled()) eq.setEnabled(false); return; }
        for (EqualizerBand b : eq.getBands()) if (Math.abs(b.getGain() - db) > 0.05) b.setGain(db);
        if (!eq.isEnabled()) eq.setEnabled(true);
    }
}
