package com.emgn.newzeditor.ui;

import javafx.animation.AnimationTimer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * "Caixa-preta" das travadas: se a janela fica mais de 0,3 s sem desenhar, grava em {@code travadas.log}
 * (ao lado do editor, fora do git) o que a thread da tela estava fazendo, e quanto tempo durou.
 * Serve para achar a causa de uma travada que não dá para repetir de propósito.
 */
final class FreezeWatch {
    private static final long LIMIT_NS = 300_000_000L, STEP_NS = 1_000_000_000L;
    private volatile long lastPulse = System.nanoTime();
    private final Path log;

    FreezeWatch(Path log) { this.log = log; }

    void start() {
        new AnimationTimer() {
            @Override public void handle(long now) { lastPulse = System.nanoTime(); }
        }.start();
        Thread t = new Thread(this::watch, "caixa-preta");
        t.setDaemon(true);
        t.start();
    }

    private void watch() {
        boolean inStall = false;
        long stallStart = 0;
        StringBuilder samples = new StringBuilder();
        int sampleCount = 0;
        while (true) {
            try { Thread.sleep(100); } catch (InterruptedException e) { return; }
            long now = System.nanoTime(), gap = now - lastPulse;
            if (gap > LIMIT_NS) {
                if (!inStall) { inStall = true; stallStart = lastPulse; samples.setLength(0); sampleCount = 0; }
                // até 4 amostras por travada (no começo e a cada ~1 s): mostram onde a tela ficou presa
                if (sampleCount < 4 && (sampleCount == 0 || gap > LIMIT_NS + sampleCount * STEP_NS)) {
                    samples.append("  amostra em ").append(gap / 1_000_000).append(" ms:\n").append(fxStack());
                    sampleCount++;
                }
            } else if (inStall) {
                inStall = false;
                long ms = (lastPulse - stallStart) / 1_000_000;
                write("travou " + ms + " ms\n" + samples);
            }
        }
    }

    private static String fxStack() {
        for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
            if (!e.getKey().getName().equals("JavaFX Application Thread")) continue;
            StringBuilder sb = new StringBuilder();
            int n = 0;
            for (StackTraceElement s : e.getValue()) {
                sb.append("    ").append(s).append('\n');
                if (++n >= 40) { sb.append("    …\n"); break; }
            }
            return sb.toString();
        }
        return "    (thread da tela não encontrada)\n";
    }

    private void write(String text) {
        try {
            // passou de 1 MB: o antigo vira travadas.old.log e começa outro
            if (Files.exists(log) && Files.size(log) > 1_000_000)
                Files.move(log, log.resolveSibling("travadas.old.log"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            String when = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss"));
            Files.writeString(log, "== " + when + " · " + text + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) { }
    }
}
