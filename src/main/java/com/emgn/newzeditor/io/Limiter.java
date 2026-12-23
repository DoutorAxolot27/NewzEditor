package com.emgn.newzeditor.io;

/**
 * Segura os picos do som na prévia: olha {@link #DELAY} amostras à frente e abaixa o ganho antes do pico chegar, em vez de
 * cortar a ponta da onda (que chia). Quem usa manda as amostras adiantadas em {@code DELAY}, então nada atrasa. É o mesmo
 * papel do {@code alimiter} do ffmpeg no MP4 (5 ms de ataque, 50 ms para soltar).
 */
final class Limiter {
    private static final int LOOK = AudioEngine.RATE / 200; // 5 ms
    /** Quantas amostras a saída vem depois da entrada. */
    static final int DELAY = LOOK - 1;
    private static final double RELEASE = 1 - Math.exp(-1.0 / (AudioEngine.RATE * 0.05));

    private final float ceiling;
    private final float[] l = new float[LOOK], r = new float[LOOK];
    /** O menor ganho pedido nas últimas LOOK amostras (fila crescente). */
    private final double[] minGain = new double[LOOK];
    private final long[] minAt = new long[LOOK];
    private int head, size;
    private final double[] smooth = new double[LOOK];
    private double sum, held;
    private long n;
    /** A amostra que saiu do último {@link #push}. */
    float left, right;

    Limiter(float ceiling) { this.ceiling = ceiling; reset(); }

    void reset() {
        java.util.Arrays.fill(l, 0);
        java.util.Arrays.fill(r, 0);
        java.util.Arrays.fill(smooth, 1);
        sum = LOOK;
        held = 1;
        head = size = 0;
        n = 0;
    }

    void push(float a, float b) {
        int at = (int) (n % LOOK);
        l[at] = a;
        r[at] = b;
        float peak = Math.max(Math.abs(a), Math.abs(b));
        double want = peak > ceiling ? ceiling / peak : 1;
        if (size > 0 && minAt[head] <= n - LOOK) { head = (head + 1) % LOOK; size--; }
        while (size > 0 && minGain[(head + size - 1) % LOOK] >= want) size--;
        int tail = (head + size++) % LOOK;
        minGain[tail] = want;
        minAt[tail] = n;
        double low = minGain[head];
        held = low < held ? low : held + (low - held) * RELEASE; // desce na hora, volta aos poucos
        sum += held - smooth[at];
        smooth[at] = held;
        n++;
        int out = (int) (n % LOOK); // a mais antiga guardada
        double g = Math.min(1, sum / LOOK);
        left = (float) (l[out] * g);
        right = (float) (r[out] * g);
    }
}
