package com.emgn.newzeditor.io;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * Abaixa a música e os outros programas do computador enquanto o vídeo toca no editor, e devolve ao pausar. Quem mexe no
 * volume é o ajudante {@code SomDoPC.exe} (fonte em {@code ajudantes/SomDoPC.cs}): ele só abre no primeiro play e, se o
 * editor fechar do nada, percebe e devolve tudo sozinho. Sem ele (outro sistema), nada acontece.
 */
public final class PcVolume implements AutoCloseable {
    /** Preferências: ligado, e com quanto do volume os outros programas ficam (0 a 100). */
    public static final String PREF_ON = "abaixarPc", PREF_LEVEL = "abaixarPcNivel";
    public static final int DEFAULT_LEVEL = 20;

    private final Path exe;
    private final List<String> args;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "som-do-pc");
        t.setDaemon(true);
        return t;
    });
    private Process process;
    private BufferedWriter out;
    private int failures;
    private volatile String last = "volta";

    /** @param safety onde o ajudante guarda os volumes de antes enquanto algo está baixo */
    public PcVolume(Path exe, Path safety) { this(exe, safety, 0); }

    /** @param onlyPid só para teste: mexe só no som deste programa (0 = todos) */
    PcVolume(Path exe, Path safety, long onlyPid) {
        this.exe = exe;
        args = new ArrayList<>(List.of(String.valueOf(exe), String.valueOf(ProcessHandle.current().pid()), safety.toAbsolutePath().toString()));
        if (onlyPid != 0) args.add(String.valueOf(onlyPid));
        if (available() && Files.exists(safety)) send("volta"); // da outra vez algo ficou baixo: o ajudante devolve ao abrir
    }

    /** O ajudante vai junto com o programa, na mesma pasta do .jar dele. */
    public static Path helper() {
        String test = System.getProperty("newz.somDoPC");
        if (test != null) return Path.of(test);
        try {
            return Path.of(PcVolume.class.getProtectionDomain().getCodeSource().getLocation().toURI()).resolveSibling("SomDoPC.exe");
        } catch (Exception e) {
            return null;
        }
    }

    public boolean available() { return exe != null && Files.isRegularFile(exe); }

    /** O vídeo começou a tocar: os outros programas ficam com {@code percent}% do volume que tinham. */
    public void lower(int percent) { order("baixa " + Math.max(0, Math.min(100, percent))); }

    /** O vídeo parou: o volume de todos volta. */
    public void restore() { order("volta"); }

    /** A última ordem dada (para o autoteste). */
    public String lastOrder() { return last; }

    private void order(String s) {
        if (s.equals(last)) return;
        last = s;
        send(s);
    }

    private void send(String s) {
        if (!available()) return;
        try {
            worker.submit(() -> write(s));
        } catch (RejectedExecutionException ignored) { /* fechando */ }
    }

    private void write(String s) {
        for (int i = 0; i < 2 && failures < 3; i++) {
            try {
                if (process == null || !process.isAlive()) {
                    process = new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD).start();
                    out = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
                }
                out.write(s + "\n");
                out.flush();
                return;
            } catch (IOException e) {
                failures++;
                process = null;
            }
        }
    }

    /** Só para teste: a resposta do ajudante a "lista" ("volumes pid=0.20 ..."). */
    String volumesForTest() throws Exception {
        return worker.submit(() -> {
            write("lista");
            StringBuilder b = new StringBuilder();
            for (int c; (c = process.getInputStream().read()) >= 0 && c != '\n'; ) b.append((char) c);
            return b.toString().trim();
        }).get(10, TimeUnit.SECONDS);
    }

    /** Só para teste: fecha o ajudante à força (como pelo Gerenciador de Tarefas). */
    void killForTest() throws Exception { worker.submit(() -> process.destroyForcibly().waitFor()).get(5, TimeUnit.SECONDS); }

    /** Fecha a entrada do ajudante: ele devolve o volume de todos e termina. */
    @Override public void close() {
        if (worker.isShutdown()) return; // fechar de novo não faz nada
        send("volta");
        worker.submit(() -> { try { if (out != null) out.close(); } catch (IOException ignored) { } });
        worker.shutdown();
        try { worker.awaitTermination(1, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
