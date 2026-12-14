package com.emgn.newzeditor.model;

/**
 * Contas do "Ajustar cores" (v4), as mesmas para a prévia e para o MP4.
 * Os valores do projeto vão de -100 a 100 (transparência de 0 a 100); aqui viram os números de cada efeito.
 */
public final class ColorMath {
    private ColorMath() {}

    /** Exposição: de -0,5 (escurece até a metade) a +0,5 (clareia metade do caminho até o branco). */
    public static double brightness(Project.ColorAdjust c) { return clamp(c.exposure, -100, 100) / 200.0; }

    /** Contraste: multiplica a distância do cinza do meio, de 0,5× a 1,5×. */
    public static double contrast(Project.ColorAdjust c) { return 1 + clamp(c.contrast, -100, 100) / 200.0; }

    /** Saturação: 0 = preto e branco, 1 = igual, 2 = cores em dobro. */
    public static double saturation(Project.ColorAdjust c) { return 1 + clamp(c.saturation, -100, 100) / 100.0; }

    /** Temperatura: multiplica vermelho, verde e azul (quente tira azul; frio tira vermelho). */
    public static double[] temperature(Project.ColorAdjust c) {
        double k = clamp(c.temperature, -100, 100) / 100.0 * 0.3;
        return k >= 0 ? new double[]{1, 1 - k * 0.35, 1 - k} : new double[]{1 + k, 1 + k * 0.15, 1};
    }

    /** Girar a cor (v10): de -180 a 180 graus na roda de cores. */
    public static double hueDegrees(Project.ColorAdjust c) { return clamp(c.hue, -180, 180); }

    /** Amarelar (v10): 0 = nada, 1 = foto antiga inteira (mistura com o tom sépia). */
    public static double sepia(Project.ColorAdjust c) { return clamp(c.sepia, 0, 100) / 100.0; }

    /** Cor do tom sépia: o brilho do ponto (luma BT.601) vezes esta cor, puxada para o amarelo. */
    public static final double[] SEPIA_TINT = {1.10, 0.93, 0.66};

    /** Matriz do amarelar (linha = canal de saída), já misturada com a cor original pela força. */
    public static double[][] sepiaMatrix(Project.ColorAdjust c) {
        double t = sepia(c);
        double[] y = {0.299, 0.587, 0.114};
        double[][] m = new double[3][3];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) m[i][j] = (i == j ? 1 - t : 0) + t * SEPIA_TINT[i] * y[j];
        return m;
    }

    /** Desfoque (v10): tamanho do borrão (sigma) em fração da altura da imagem; 100 = 2 % da altura. */
    public static double blurSigma(Project.ColorAdjust c) { return clamp(c.blur, 0, 100) / 100.0 * 0.02; }

    /** Opacidade: 1 = inteiro, 0 = some. */
    public static double opacity(Project.ColorAdjust c) { return 1 - clamp(c.transparency, 0, 100) / 100.0; }

    /** Cor de um ponto (0 a 1) depois do ajuste, sem a transparência. Serve de régua para os testes e para a prévia. */
    public static double[] apply(Project.ColorAdjust c, double r, double g, double b) {
        double[] rgb = {r, g, b};
        double s = saturation(c);
        if (s != 1) { // como o ffmpeg (hue=s): mexe só na cor, mantendo o brilho (luma BT.601)
            double y = 0.299 * r + 0.587 * g + 0.114 * b;
            for (int i = 0; i < 3; i++) rgb[i] = y + (rgb[i] - y) * s;
        }
        double br = brightness(c), k = contrast(c);
        double[] m = temperature(c);
        for (int i = 0; i < 3; i++) {
            double v = clamp01(rgb[i]);
            v = br >= 0 ? v + (1 - v) * br : v * (1 + br);
            v = (v - 0.5) * k + 0.5;
            rgb[i] = clamp01(clamp01(v) * m[i]);
        }
        double t = sepia(c);
        if (t > 0) { // amarelar, depois das outras cores (o giro de cor e o desfoque não entram nesta régua)
            double[][] sm = sepiaMatrix(c);
            double[] o = new double[3];
            for (int i = 0; i < 3; i++) o[i] = clamp01(sm[i][0] * rgb[0] + sm[i][1] * rgb[1] + sm[i][2] * rgb[2]);
            rgb = o;
        }
        return rgb;
    }

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }

    private static double clamp(double v, double lo, double hi) { return Double.isNaN(v) ? 0 : Math.max(lo, Math.min(hi, v)); }
}
