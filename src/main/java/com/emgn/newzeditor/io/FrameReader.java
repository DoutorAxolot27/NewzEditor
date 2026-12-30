package com.emgn.newzeditor.io;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.InputStreamReader;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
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
 * o ffmpeg decodifica em BGRA e manda por uma conexão interna; uma fila curta guarda os próximos quadros. Quem mostra pega o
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
    private volatile CountDownLatch sized = new CountDownLatch(1);
    private volatile int width, height;
    private volatile boolean closed, ended;
    private volatile Process proc;
    private Frame head;
    private final long openedNanos = System.nanoTime();
    private volatile long firstFrameNanos;

    /**
     * @param speed velocidade do trecho: acima de 1 lê menos quadros do arquivo (continua 30 por segundo na tela)
     * @param maxWidth largura máxima dos quadros (a prévia é pequena; menos bytes para passar)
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
        Thread t = new Thread(() -> run(maxWidth, s, frames, loop), "newz-quadros");
        t.setDaemon(true);
        t.start();
    }

    /**
     * A partir desta velocidade só os quadros-chave são lidos (a cópia leve tem um a cada 0,5 s, e aqui os quadros mostrados
     * já ficam mais longe um do outro do que isso). Lendo todos, a cópia não passa de uns 35× e o original de uns 9×: a
     * imagem ficava cada vez mais para trás.
     */
    static final double KEYS_FROM = 15, KEYS_FROM_LIGHT = 8;

    static boolean keysOnly(double speed) { return speed >= (PerfProfile.current() == PerfProfile.LEVE ? KEYS_FROM_LIGHT : KEYS_FROM); }

    /** Vídeos que não abriram do jeito rápido (a placa de vídeo não soube ler, por exemplo): estes vão sempre pelo jeito comum. */
    private static final java.util.Set<String> SLOW_ONLY = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Estes arquivos dizem no cabeçalho tudo o que têm dentro. */
    static boolean fullHeader(Path f) {
        String n = f.getFileName().toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".mp4") || n.endsWith(".mov") || n.endsWith(".m4v") || n.endsWith(".mkv") || n.endsWith(".webm");
    }

    /**
     * Jeito rápido de abrir: sem ele, o ffmpeg analisa os 5 primeiros MB do arquivo toda vez, e cada clique na timeline e cada
     * corte esperavam 1 s a mais. Num computador fraco, o original é lido pela placa de vídeo, qualquer que seja: gasta
     * um terço do processador (a cópia leve é pequena, não precisa).
     */
    private static List<String> quickInput(Path f, VideoTraits traits) {
        List<String> a = new ArrayList<>();
        if (fullHeader(f)) a.addAll(List.of("-probesize", "1M"));
        if (PerfProfile.current() == PerfProfile.LEVE && !VideoTraits.copy(f) && traits.decoder() == null && !traits.alpha()) a.addAll(List.of("-hwaccel", "auto"));
        return a;
    }

    private List<String> command(int maxWidth, double speed, int frames, boolean loop, boolean quick) {
        VideoTraits traits = image || loop ? VideoTraits.NONE : VideoTraits.forPreview(file);
        long lead = traits.lead(startMs);
        List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-hide_banner", "-nostdin", "-loglevel", "info"));
        if (quick && !image && !loop) cmd.addAll(quickInput(file, traits));
        if (!image && !loop) cmd.addAll(List.of("-ss", String.format(Locale.ROOT, "%.3f", (startMs - lead) / 1000.0)));
        cmd.addAll(List.of("-threads", String.valueOf(threadsFor(file))));
        boolean keys = !image && !loop && frames == 0 && keysOnly(speed);
        // começa no quadro-chave de antes do ponto (sem noaccurate_seek seria o de depois, e no fim do arquivo não há outro)
        if (keys) cmd.addAll(List.of("-noaccurate_seek", "-discard:v", "nokey", "-skip_frame", "nokey"));
        cmd.addAll(traits.input());
        cmd.addAll(List.of("-i", file.toString(), "-map", "0:v:0", "-an", "-sn", "-dn"));
        String fps = String.format(Locale.ROOT, "%.6f", FPS / speed);
        // acelerado, o último quadro lido fica: perto do fim do arquivo sobra menos do que o espaço entre dois mostrados
        String fast = speed <= 1 ? "" : String.format(Locale.ROOT, "tpad=stop_mode=clone:stop_duration=%.3f,", 2 * stepMs / 1000);
        String before = loop ? gifLoop(String.format(Locale.ROOT, "%.0f", FPS), String.format(Locale.ROOT, "%.3f", startMs / 1000.0))
                : VideoTraits.packed(file) ? VideoTraits.UNPACK : traits.fill(lead);
        cmd.addAll(List.of("-vf", before + (image ? "scale='min(" + maxWidth + ",iw)':-2" : fast + "fps=" + fps + (keys ? ":start_time=0" : "") + ",scale='min(" + maxWidth + ",iw)':-2") + this.filters));
        if (image || frames > 0) cmd.addAll(List.of("-frames:v", String.valueOf(image ? 1 : frames)));
        cmd.addAll(List.of("-f", "rawvideo", "-pix_fmt", "bgra"));
        return cmd;
    }

    /** A cópia leve toca com 2; o original em 1080p60 precisa de mais para não atrasar. */
    static int threadsFor(Path file) {
        return VideoTraits.copy(file) || PerfProfile.current() == PerfProfile.LEVE ? 2 : 4;
    }

    /**
     * Por onde os quadros chegam. O cano que o Java abre com outro programa no Windows tem só 4 KB: um quadro de 1280x720
     * (3,7 MB) levava 35 ms para passar, mais do que os 33 ms que ele fica na tela, e a prévia vivia no limite. Por uma
     * conexão interna do computador (127.0.0.1, que não sai dele) leva 4 ms. Se algo bloquear, volta para o cano.
     */
    private static volatile boolean pipeOnly;
    private static final int SOCKET_BUFFER = 4 << 20;
    private volatile boolean refused;

    /** Só para teste: obriga a usar o cano (como se a conexão interna estivesse bloqueada). */
    static void pipeOnlyForTest(boolean on) { pipeOnly = on; }

    private static ServerSocket listen() {
        if (pipeOnly) return null;
        try {
            ServerSocket s = new ServerSocket();
            s.setReceiveBufferSize(SOCKET_BUFFER);
            s.setSoTimeout(100);
            s.bind(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), 0), 1);
            return s;
        } catch (IOException e) {
            pipeOnly = true;
            return null;
        }
    }

    /** Espera o ffmpeg ligar (ele liga antes de começar a ler o vídeo). null = ele fechou sem ligar. */
    private Socket accept(ServerSocket s, Process p) throws IOException {
        while (!closed) {
            boolean alive = p.isAlive();
            try {
                return s.accept();
            } catch (SocketTimeoutException e) {
                if (!alive) return null;
            }
        }
        return null;
    }

    private void run(int maxWidth, double speed, int frames, boolean loop) {
        try {
            boolean quick = !SLOW_ONLY.contains(file.toString());
            List<String> base = command(maxWidth, speed, frames, loop, quick);
            boolean ok = read(base);
            if (!ok && refused && !closed) { // conexão interna bloqueada: daqui em diante, pelo cano
                pipeOnly = true;
                again();
                ok = read(base);
            }
            List<String> plain;
            if (firstFrameNanos == 0 && quick && !closed && !(plain = command(maxWidth, speed, frames, loop, false)).equals(base)) {
                again();
                read(plain);
                if (firstFrameNanos != 0) SLOW_ONLY.add(file.toString()); // o jeito rápido é que não serve para este
            }
        } finally {
            ended = true;
        }
    }

    /** Antes de tentar de novo: o tamanho dos quadros vem da tentativa nova. */
    private void again() {
        refused = false;
        width = height = 0;
        sized = new CountDownLatch(1);
    }

    /** Lê até o fim. false = o ffmpeg nem conseguiu ligar. */
    private boolean read(List<String> base) {
        if (closed) return true; // já desistiram dele: nem abre o ffmpeg
        try (ServerSocket server = listen()) {
            List<String> cmd = new ArrayList<>(base);
            cmd.add(server == null ? "-" : "tcp://127.0.0.1:" + server.getLocalPort() + "?send_buffer_size=" + SOCKET_BUFFER);
            Process p = Background.open(new ProcessBuilder(cmd));
            proc = p;
            if (closed) { p.destroyForcibly(); return true; }
            CountDownLatch known = sized;
            Thread err = new Thread(() -> readErr(p, known), "newz-quadros-log");
            err.setDaemon(true);
            err.start();
            Socket socket = server == null ? null : accept(server, p);
            if (server != null && socket == null) { err.join(1000); return false; }
            try (DataInputStream in = new DataInputStream(socket == null ? new java.io.BufferedInputStream(p.getInputStream(), 1 << 20) : socket.getInputStream())) {
            if (!known.await(15, TimeUnit.SECONDS) || width == 0) return true;
            int n = width * height * 4;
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
            }
        } catch (Exception ignored) {
        } finally {
            Process p = proc;
            if (p != null) p.destroyForcibly();
        }
        return true;
    }

    private void readErr(Process p, CountDownLatch known) {
        boolean output = false;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.contains("tcp://127.0.0.1") && !line.startsWith("Output #0")) refused = true; // "Connection to tcp://… failed"
                if (line.startsWith("Output #0")) output = true;
                if (output && width == 0) {
                    Matcher m = SIZE.matcher(line);
                    if (m.find()) {
                        width = Integer.parseInt(m.group(1));
                        height = Integer.parseInt(m.group(2));
                        known.countDown();
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            known.countDown();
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
            if (first != null && first.srcMs - srcMs < 400 * stepMs * FPS / 1000) head = queue.poll(); // 0,4 s na tela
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
