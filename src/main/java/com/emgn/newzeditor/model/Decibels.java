package com.emgn.newzeditor.model;

import com.emgn.newzeditor.Idioma;

import java.util.Locale;

/**
 * Volume em decibéis: 0 é o som original, cada +10 dB parece o dobro da altura e cada −10 dB, a metade. No arquivo o volume
 * continua sendo o número que multiplica o som (1 = original): em % ele ficava espremido (de −40 a −20 dB, onde mora a música
 * de fundo, era só do 1 % ao 10 %).
 */
public final class Decibels {
    /** A régua do painel Áudio vai de −40 a +40 (o zero fica no meio). */
    public static final double MIN = -40, MAX = 40;
    /** O maior volume de um trecho (+40 dB). */
    public static final double MAX_VOLUME = 100;

    private Decibels() {}

    /** dB → o número do arquivo, com 5 casas. */
    public static double toVolume(double db) { return Math.round(Math.pow(10, Math.min(MAX, db) / 20) * 1e5) / 1e5; }

    /** O número do arquivo → dB, com uma casa (mudo = menos infinito; sem o campo = 0). */
    public static double of(Double volume) {
        if (volume == null) return 0;
        if (volume <= 0) return Double.NEGATIVE_INFINITY;
        double db = Math.round(200 * Math.log10(volume)) / 10.0;
        return db == 0 ? 0 : db; // sem "−0"
    }

    /** "+12 dB", "−7,5 dB", "0 dB" ou "mudo". */
    public static String label(Double volume) {
        double db = of(volume);
        return Double.isInfinite(db) ? Idioma.t("mudo") : text(db) + " dB";
    }

    /** O número com sinal: "+12", "−7,5", "0". */
    public static String text(double db) {
        String n = db == Math.rint(db) ? String.valueOf((long) Math.abs(db)) : String.format(Locale.getDefault(), "%.1f", Math.abs(db));
        return db > 0 ? "+" + n : db < 0 ? "−" + n : "0";
    }

    /** O que a pessoa escreveu ("12", "+12 dB", "-7,5", "mudo") → o número do arquivo; null = não deu para entender. */
    public static Double parse(String s) {
        String v = s == null ? "" : s.trim().toLowerCase(Locale.ROOT).replace("db", "").replace('−', '-').replace(',', '.').replace(" ", "");
        if (v.equals(Idioma.t("mudo").toLowerCase(Locale.ROOT)) || v.equals("mudo")) return 0.0;
        try {
            double db = Double.parseDouble(v);
            return db >= -100 && db <= MAX ? Double.valueOf(toVolume(db)) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
