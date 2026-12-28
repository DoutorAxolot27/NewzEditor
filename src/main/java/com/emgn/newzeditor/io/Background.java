package com.emgn.newzeditor.io;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Trabalho de fundo que não pode atrapalhar quem está tocando o vídeo: o ffmpeg das cópias leves, das miniaturas e do som
 * roda em prioridade baixa (o Windows só dá a ele o que sobra). Sem isto, num computador sem placa NVIDIA a cópia leve
 * usava o processador inteiro e a prévia não mostrava um quadro sequer.
 */
public final class Background {
    private Background() {}

    /** Som, onda e miniaturas sendo feitos agora: a cópia leve, que demora minutos, espera por eles. */
    private static final AtomicInteger QUICK = new AtomicInteger();

    /** Todo ffmpeg que lê ou grava arquivos do projeto aberto: ao voltar ao início eles são fechados (senão a pasta fica presa). */
    private static final Set<Process> OPEN = ConcurrentHashMap.newKeySet();

    /** Sobe a cada {@link #stopAll}, e quantos estão abrindo agora: um que abria bem nessa hora também é fechado. */
    private static final AtomicInteger ROUND = new AtomicInteger(), STARTING = new AtomicInteger();

    /** Abre o programa e fica de olho nele. */
    static Process open(ProcessBuilder b) throws IOException { return open(b, () -> false); }

    /** @param stop o projeto fechou: não abre (ou fecha logo, se foi enquanto abria) */
    static Process open(ProcessBuilder b, java.util.function.BooleanSupplier stop) throws IOException {
        STARTING.incrementAndGet();
        try {
            int round = ROUND.get();
            if (stop.getAsBoolean()) throw new java.io.InterruptedIOException("interrompido");
            Process p = b.start();
            OPEN.add(p);
            p.onExit().thenRun(() -> OPEN.remove(p));
            if (round != ROUND.get() || stop.getAsBoolean()) kill(p);
            return p;
        } finally {
            STARTING.decrementAndGet();
        }
    }

    private static void kill(Process p) {
        STOPPED.add(p);
        p.destroyForcibly();
    }

    /** Os que o editor fechou no meio: o que eles leram até ali não é o arquivo inteiro. */
    private static final Set<Process> STOPPED = java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>()));

    static boolean stopped(Process p) { return STOPPED.contains(p); }

    /** Fecha todos e espera o Windows soltar os arquivos (no máximo {@code maxMs}). */
    public static void stopAll(long maxMs) {
        ROUND.incrementAndGet();
        List.copyOf(OPEN).forEach(Background::kill);
        long until = System.nanoTime() + maxMs * 1_000_000L;
        try {
            while (STARTING.get() > 0 && System.nanoTime() < until) Thread.sleep(5);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        for (Process p : List.copyOf(OPEN)) {
            if (!stopped(p)) continue; // abriu depois: é de outra coisa
            try {
                if (!p.waitFor(Math.max(1, (until - System.nanoTime()) / 1_000_000), TimeUnit.MILLISECONDS)) return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    static int openForTest() { return OPEN.size(); }

    /** Abre o programa e o põe em prioridade baixa. */
    static Process start(ProcessBuilder b) throws IOException { return start(b, () -> false); }

    static Process start(ProcessBuilder b, java.util.function.BooleanSupplier stop) throws IOException {
        Process p = open(b, stop);
        calm(p);
        return p;
    }

    /** Sem andar por este tempo, o ffmpeg travou (arquivo com defeito, placa de vídeo): fecha, para a fila seguir. */
    static final long STALL_MS = 60_000;

    /**
     * Roda um ffmpeg que grava arquivos, de olho nele: se o disco chega a {@code keep} bytes livres, para antes de enchê-lo;
     * se ele deixa de andar por {@code stallMs}, fecha. Devolve true se terminou bem.
     * @param stop o projeto fechou: nem começa
     */
    static boolean run(List<String> cmd, Path writesIn, long keep, long stallMs, java.util.function.BooleanSupplier stop) throws IOException, InterruptedException {
        java.util.ArrayList<String> full = new java.util.ArrayList<>(cmd);
        full.addAll(1, List.of("-nostats", "-progress", "pipe:1"));
        Process p = start(new ProcessBuilder(full).redirectError(ProcessBuilder.Redirect.DISCARD), stop);
        java.util.concurrent.atomic.AtomicLong moved = new java.util.concurrent.atomic.AtomicLong(System.nanoTime());
        Thread reader = new Thread(() -> {
            String time = "", size = "";
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String l; (l = r.readLine()) != null; ) {
                    if (l.startsWith("out_time_us=") && !l.equals(time)) { time = l; moved.set(System.nanoTime()); }
                    if (l.startsWith("total_size=") && !l.equals(size)) { size = l; moved.set(System.nanoTime()); }
                }
            } catch (IOException ignored) { }
        }, "newz-ffmpeg-andamento");
        reader.setDaemon(true);
        reader.start();
        try {
            while (!p.waitFor(400, TimeUnit.MILLISECONDS)) {
                long free = DiskSpace.free(writesIn);
                if (free >= 0 && free < keep) throw new DiskSpace.FullException(writesIn, 0, free);
                if (System.nanoTime() - moved.get() > stallMs * 1_000_000L) return false;
            }
            return p.exitValue() == 0;
        } finally {
            if (p.isAlive()) { p.destroyForcibly(); p.waitFor(5, TimeUnit.SECONDS); } // para, e solta o arquivo pela metade
        }
    }

    /** Põe o programa em prioridade baixa (quem muda é o ajudante do editor; sem ele, fica como está). */
    static void calm(Process p) {
        Path helper = PcVolume.helper();
        if (helper == null || !Files.isRegularFile(helper)) return;
        try {
            new ProcessBuilder(helper.toString(), "calma", String.valueOf(p.pid()))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException ignored) { /* antivírus ou outro sistema: só perde a gentileza */ }
    }

    static void quickStarted() { QUICK.incrementAndGet(); }
    static void quickDone() { QUICK.decrementAndGet(); }

    /** Espera o som e as miniaturas ficarem prontos (no máximo {@code maxMs}), para o disco não ser disputado por quatro. */
    static void awaitQuick(long maxMs) throws InterruptedException {
        Thread.sleep(300); // quem abriu o projeto pede tudo quase ao mesmo tempo: deixa os rápidos entrarem na fila
        for (long t0 = System.nanoTime(); QUICK.get() > 0 && System.nanoTime() - t0 < maxMs * 1_000_000L; ) Thread.sleep(100);
    }
}
