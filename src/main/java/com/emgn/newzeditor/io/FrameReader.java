package com.emgn.newzeditor.io;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lê os quadros de um vídeo a partir de um ponto, com o ffmpeg, um pouco à frente de quem mostra (ideia do Concat):
 * o ffmpeg decodifica em BGRA e manda pelo cano; uma fila curta guarda os próximos quadros. Quem mostra pega o
 * quadro da hora pelo relógio do som; quadro atrasado é pulado, nunca espera. Com a cópia leve da prévia (todo
 * quadro é quadro-chave) começar de qualquer ponto é imediato.
 */
public final class FrameReader implements AutoCloseable {

    /** Um quadro: instante no arquivo (ms) e os pixels BGRA. */
    public record Frame(long srcMs, byte[] bgra) {}

    /** Quadros por segundo da prévia. */
    public static final double FPS = 30;
    /** Quadros guardados à frente (~0,4 s). */
    static final int AHEAD = 12;
    private static final Pattern SIZE = Pattern.compile("Video: rawvideo.*?, (\\d{2,5})x(\\d{2,5})");

    public final Path file;
    public final long startMs;
    public final boolean image;
    /** De quanto em quanto tempo do arquivo vem um quadro (ms). */
    public final double stepMs;
    private final ArrayBlockingQueue<Frame> queue = new ArrayBlockingQueue<>(AHEAD);
    /** Quadros já mostrados ou pulados: a memória deles volta para os próximos (cada um tem alguns MB, 30 por segundo). */
    private final ArrayBlockingQueue<byte[]> spare = new ArrayBlockingQueue<>(4);
    private final CountDownLatch sized = new CountDownLatch(1);
    private volatile int width, height;
    private volatile boolean closed, ended;
    private volatile Process proc;
    private Frame head;
    private final long openedNanos = System.nanoTime();
    private volatile long firstFrameNanos;

    /**
     * @param speed velocidade do trecho: acima de 1 lê menos quadros do arquivo (continua 30 por segundo na tela)
     * @param maxWidth largura máxima dos quadros (a prévia é pequena; menos bytes no cano)
     */
    public FrameReader(Path file, long startMs, double speed, boolean image, int maxWidth) {
        this(file, startMs, speed, image, maxWidth, "");
    }

    /** Filtros de cor aplicados nos quadros (começam com vírgula; "" = sem cor). */
    public final String filters;

    /** @param filters filtros de cor do ffmpeg depois do tamanho (de {@link Exporter#previewColorFilters}) */
    public FrameReader(Path file, long startMs, double speed, boolean image, int maxWidth, String filters) {
        this(file, startMs, speed, image, maxWidth, filters, 0, MediaPaths.isGif(file.toString()));
    }

    /**
     * O GIF inteiro repetindo do começo, já cortado a partir de {@code startMs}: usado igual na prévia e no MP4 (a volta
     * tem sempre um número inteiro de quadros). Termina com vírgula.
     */
    public static String gifLoop(String fps, String startSecs) {
        return "fps=" + fps + ",loop=loop=-1:size=32767:start=0,setpts=N/(" + fps + ")/TB,trim=start=" + startSecs + ",setpts=PTS-STARTPTS,";
    }

    /**
     * @param frames quantos quadros ler (0 = até o fim; na imagem é sempre 1)
     * @param loop GIF: repete sem fim
     */
    private FrameReader(Path file, long startMs, double speed, boolean image, int maxWidth, String filters, int frames, boolean loop) {
        this.filters = filters == null ? "" : filters;
        this.file = file;
        this.startMs = image ? 0 : Math.max(0, startMs);
        this.image = image;
        double s = Math.max(1, speed);
        this.stepMs = 1000.0 * s / FPS;
        List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-hide_banner", "-nostdin", "-loglevel", "info"));
        if (!image && !loop) cmd.addAll(List.of("-ss", String.format(Locale.ROOT, "%.3f", this.startMs / 1000.0)));
        cmd.addAll(List.of("-threads", String.valueOf(threadsFor(file)), "-i", file.toString(), "-map", "0:v:0", "-an", "-sn", "-dn"));
        String fps = String.format(Locale.ROOT, "%.4f", FPS / s);
        String before = loop ? gifLoop(String.format(Locale.ROOT, "%.0f", FPS), String.format(Locale.ROOT, "%.3f", this.startMs / 1000.0)) : "";
        cmd.addAll(List.of("-vf", before + (image ? "scale='min(" + maxWidth + ",iw)':-2" : "scale='min(" + maxWidth + ",iw)':-2,fps=" + fps) + this.filters));
        if (image || frames > 0) cmd.addAll(List.of("-frames:v", String.valueOf(image ? 1 : frames)));
        cmd.addAll(List.of("-f", "rawvideo", "-pix_fmt", "bgra", "-"));
        Thread t = new Thread(() -> run(cmd), "newz-quadros");
        t.setDaemon(true);
        t.start();
    }

    /** A cópia leve (todo quadro é quadro-chave) toca com 2; o original em 1080p60 precisa de mais para não atrasar. */
    static int threadsFor(Path file) {
        boolean copy = file.getParent() != null && file.getParent().endsWith(Path.of(".newz-cache", "previa"));
        return copy || PerfProfile.current() == PerfProfile.LEVE ? 2 : 4;
    }

    private void run(List<String> cmd) {
        try {
            Process p = new ProcessBuilder(cmd).start();
            proc = p;
            if (closed) { p.destroyForcibly(); return; }
            Thread err = new Thread(() -> readErr(p), "newz-quadros-log");
            err.setDaemon(true);
            err.start();
            if (!sized.await(15, TimeUnit.SECONDS) || width == 0) { ended = true; return; }
            int n = width * height * 4;
            DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(p.getInputStream(), 1 << 20));
            for (long k = 0; !closed; k++) {
                byte[] buf = spare.poll();
                if (buf == null) buf = new byte[n];
                try {
                    in.readFully(buf);
                } catch (EOFException e) {
                    break;
                }
                if (firstFrameNanos == 0) firstFrameNanos = System.nanoTime();
                long ms = startMs + Math.round(k * stepMs);
                while (!closed && !queue.offer(new Frame(ms, buf), 100, TimeUnit.MILLISECONDS)) { /* espera quem mostra */ }
            }
        } catch (Exception ignored) {
        } finally {
            ended = true;
            Process p = proc;
            if (p != null) p.destroyForcibly();
        }
    }

    private void readErr(Process p) {
        boolean output = false;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.startsWith("Output #0")) output = true;
                if (output && width == 0) {
                    Matcher m = SIZE.matcher(line);
                    if (m.find()) {
                        width = Integer.parseInt(m.group(1));
                        height = Integer.parseInt(m.group(2));
                        sized.countDown();
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            sized.countDown();
        }
    }

    public int width() { return width; }
    public int height() { return height; }
    /** O ffmpeg terminou (fim do arquivo ou erro) e a fila acabou. */
    public boolean finished() { return ended && queue.isEmpty(); }
    /** Já chegou pelo menos um quadro. */
    public boolean started() { return head != null || !queue.isEmpty(); }
    /** Quanto tempo o primeiro quadro levou para chegar (ms; -1 se ainda não chegou). */
    public long firstFrameDelayMs() { return firstFrameNanos == 0 ? -1 : (firstFrameNanos - openedNanos) / 1_000_000; }
    /** Instante do último quadro pronto na fila (ou do mostrado), em ms do arquivo; -1 sem nenhum. */
    public long readyUntilMs() {
        Frame last = null;
        for (Frame f : queue) last = f;
        if (last != null) return last.srcMs;
        return head == null ? -1 : head.srcMs;
    }

    /**
     * O quadro para o instante {@code srcMs} do arquivo: joga fora os que já passaram e devolve o mais novo cujo
     * tempo chegou (null se ainda não chegou nenhum). Nunca espera.
     */
    public Frame frameAt(long srcMs) {
        if (image) {
            Frame f = queue.poll();
            if (f != null) head = f;
            return head;
        }
        for (Frame next; (next = queue.peek()) != null && next.srcMs <= srcMs + stepMs / 2; ) {
            if (head != null) spare.offer(head.bgra); // já foi para a tela (o player copia) ou foi pulado
            head = queue.poll();
        }
        if (head == null) {
            // ainda antes do primeiro quadro (ex.: a agulha voltou um pouco): mostra o primeiro que tiver
            Frame first = queue.peek();
            if (first != null && first.srcMs - srcMs < 400) head = queue.poll();
        }
        return head;
    }

    /** Um quadro parado, nítido. */
    public record Still(int width, int height, byte[] bgra) {}

    /**
     * O quadro deste instante direto do arquivo original, para o visor parado (a cópia leve é só para tocar e procurar:
     * é menor e comprimida). Espera o ffmpeg; chame fora da janela. null = não deu ou {@code stop} virou true.
     */
    public static Still still(Path original, long srcMs, int maxWidth, String filters, java.util.function.BooleanSupplier stop) {
        try (FrameReader r = new FrameReader(original, srcMs, 1, false, maxWidth, filters, 1, MediaPaths.isGif(original.toString()))) {
            long t0 = System.nanoTime();
            while (!stop.getAsBoolean() && System.nanoTime() - t0 < 8_000_000_000L) {
                Frame f = r.queue.poll(40, TimeUnit.MILLISECONDS);
                if (f != null) return new Still(r.width, r.height, f.bgra);
                if (r.finished()) return null;
            }
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** Os quadros de um GIF (30 por segundo; os iguais seguidos são o mesmo vetor) ou o único de uma imagem. */
    public record Loop(int width, int height, List<byte[]> frames) {
        /** O quadro do instante {@code srcMs}, voltando ao começo quando acaba. */
        public int indexAt(long srcMs) { return (int) (Math.floor(Math.max(0, srcMs) * FPS / 1000 + 1e-6) % frames.size()); }
    }

    /** Lê todos os quadros de um GIF (ou o único de uma imagem) para a memória; grande demais, lê menor. null = não deu. */
    public static Loop loop(Path file, int maxWidth, long maxBytes) {
        List<byte[]> out = new ArrayList<>();
        long bytes = 0;
        int w, h;
        try (FrameReader r = new FrameReader(file, 0, 1, false, maxWidth, ",format=bgra", 0, false)) {
            byte[] last = null;
            long t0 = System.nanoTime();
            while (System.nanoTime() - t0 < 60_000_000_000L) {
                Frame f = r.queue.poll(40, TimeUnit.MILLISECONDS);
                if (f == null) { if (r.finished()) break; else continue; }
                if (last == null || !java.util.Arrays.equals(last, f.bgra)) {
                    last = f.bgra;
                    bytes += last.length;
                    if (bytes > maxBytes) {
                        if (r.width > 160) return loop(file, r.width / 2, maxBytes);
                        break;
                    }
                }
                out.add(last);
            }
            w = r.width;
            h = r.height;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        return out.isEmpty() ? null : new Loop(w, h, out);
    }

    private volatile boolean asleep;

    /** Prévia parada há um tempo: fecha o ffmpeg (uns 90 MB esperando à toa). O quadro da tela continua; para andar, abra outro leitor. */
    public void sleep() {
        if (asleep || image) return;
        asleep = true;
        close();
        spare.clear();
    }
    public boolean asleep() { return asleep; }

    @Override public void close() {
        closed = true;
        queue.clear();
        Process p = proc;
        if (p != null) p.destroyForcibly();
    }
}
