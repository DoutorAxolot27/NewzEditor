package com.emgn.newzeditor.io;

import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.font.FontRenderContext;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/** As fontes instaladas no computador, para avisar antes de o vídeo sair com outra letra. */
public final class Fonts {
    private Fonts() {}

    /** Letra usada quando o texto não diz nenhuma, ou quando a dele não está instalada. */
    public static final String DEFAULT = "Segoe UI";

    private static final class Holder {
        static final Set<String> NAMES = read();
        private static Set<String> read() {
            Set<String> s = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            try {
                GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
                s.addAll(java.util.List.of(ge.getAvailableFontFamilyNames()));
                s.addAll(java.util.List.of(ge.getAvailableFontFamilyNames(Locale.ENGLISH)));
            } catch (RuntimeException | Error e) {
                // sem a lista: ninguém é avisado à toa
            }
            return s;
        }
    }

    /** Lê a lista em segundo plano (leva quase 1 s) para a janela não esperar por ela. */
    public static void warmUp() {
        Thread t = new Thread(() -> Holder.NAMES.size(), "newz-fontes");
        t.setDaemon(true);
        t.start();
    }

    /** A letra pedida não está neste computador? (null, vazia, a padrão ou a "System" do JavaFX: não falta) */
    public static boolean missing(String family) {
        if (family == null || family.isBlank() || family.equalsIgnoreCase(DEFAULT) || family.equalsIgnoreCase("System")) return false;
        return !Holder.NAMES.isEmpty() && !Holder.NAMES.contains(family.trim());
    }

    private static final FontRenderContext FRC = new FontRenderContext(null, true, true);

    /** Largura da linha mais comprida, com letras de {@code size} (conta aproximada, sem abrir a janela). */
    public static double width(String content, String family, boolean bold, boolean italic, double size) {
        Font f = new Font(family == null || family.isBlank() || missing(family) ? DEFAULT : family, (bold ? Font.BOLD : 0) | (italic ? Font.ITALIC : 0), 100);
        double w = 0;
        for (String l : content.split("\n", -1)) w = Math.max(w, f.getStringBounds(l, FRC).getWidth());
        return w * size / 100;
    }
}
