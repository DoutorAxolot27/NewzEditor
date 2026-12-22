package com.emgn.newzeditor.io;

import java.util.Locale;
import java.util.prefs.Preferences;

/**
 * Quanto o editor pode pedir do computador. "Automático" escolhe pelo número de núcleos e pela memória;
 * o usuário pode forçar outro nas Configurações. Cada parte do editor pergunta aqui (miniaturas, prévia, timeline).
 */
public enum PerfProfile {
    /** PC fraco: menos trabalho de fundo, prévia menor, timeline redesenhada menos vezes. */
    LEVE,
    NORMAL,
    /** PC forte: mais coisas ao mesmo tempo e prévia maior. */
    MAXIMO;

    public static final String PREF = "desempenho";
    private static final Preferences PREFS = Preferences.userRoot().node("com/emgn/newzeditor/ui");
    private static volatile PerfProfile forced;

    /** "auto", "leve", "normal" ou "maximo". */
    public static String choice() {
        try { return PREFS.get(PREF, "auto"); } catch (RuntimeException e) { return "auto"; }
    }

    public static void setChoice(String c) {
        PREFS.put(PREF, c);
        cached = null;
    }

    /** Para os testes: força um perfil (null volta ao normal). */
    public static void forceForTest(PerfProfile p) { forced = p; cached = null; }

    private static volatile PerfProfile cached;

    public static PerfProfile current() {
        if (forced != null) return forced;
        PerfProfile c = cached;
        if (c != null) return c;
        String env = System.getenv("NEWZ_DESEMPENHO");
        String ch = env != null ? env : choice();
        c = switch (ch.toLowerCase(Locale.ROOT)) {
            case "leve" -> LEVE;
            case "normal" -> NORMAL;
            case "maximo" -> MAXIMO;
            default -> detect();
        };
        cached = c;
        return c;
    }

    /** Núcleos (threads) do processador. */
    public static int cores() { return Runtime.getRuntime().availableProcessors(); }

    /** Memória do computador em GB (0 se não der para saber). */
    public static double ramGb() {
        java.lang.management.OperatingSystemMXBean b = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
        if (b instanceof com.sun.management.OperatingSystemMXBean s) return s.getTotalMemorySize() / (1024.0 * 1024 * 1024);
        return 0;
    }

    /** Pelo computador: até 4 núcleos ou menos de 7 GB = leve; 8+ núcleos e 12+ GB = máximo; o resto, normal. */
    public static PerfProfile detect() { return detect(cores(), ramGb()); }

    static PerfProfile detect(int cores, double ram) {
        if (cores <= 4 || (ram > 0 && ram < 7)) return LEVE;
        if (cores >= 8 && (ram == 0 || ram >= 12)) return MAXIMO;
        return NORMAL;
    }

    /** Altura da Prévia do vídeo inteiro. */
    public int previewHeight() { return this == LEVE ? 540 : this == MAXIMO ? 1080 : 720; }

    /** Pedaços da Prévia feitos ao mesmo tempo. */
    public int previewWorkers() { return this == MAXIMO ? 2 : 1; }

    /** Pedaços do MP4 feitos ao mesmo tempo com a placa de vídeo. */
    public int exportWorkers() { return this == LEVE ? 1 : 2; }

    /** Threads do ffmpeg num trabalho de fundo (prévia, miniaturas): sobra processador para a janela. */
    public int backgroundThreads() {
        int c = cores();
        return switch (this) {
            case LEVE -> Math.max(1, c / 2);
            case NORMAL -> Math.max(2, c * 3 / 4);
            case MAXIMO -> Math.max(2, c / previewWorkers());
        };
    }

    /** Miniaturas exatas geradas ao mesmo tempo. */
    public int thumbWorkers() { return this == LEVE ? 1 : this == MAXIMO ? 3 : 2; }

    /** Vezes por segundo que a timeline acompanha a agulha tocando. */
    public int timelineFps() { return this == LEVE ? 20 : this == MAXIMO ? 60 : 30; }

    /** Miniaturas guardadas na memória da timeline. */
    public int thumbCache() { return this == LEVE ? 120 : this == MAXIMO ? 600 : 300; }
}
