package com.emgn.newzeditor.ui;

import javafx.application.Platform;

import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.Timer;
import java.util.TimerTask;

/**
 * Avisa quando o arquivo de projeto muda no disco (ex.: o Claude editou o JSON).
 * Espera 300 ms sem novas mudanças antes de avisar, para não ler um arquivo pela metade.
 */
public final class ProjectWatcher implements AutoCloseable {
    private final WatchService service;
    private final Thread thread;
    private final Timer debounce = new Timer("newz-watch-debounce", true);
    private TimerTask pending;

    public ProjectWatcher(Path file, Runnable onChangedFx) throws IOException {
        Path dir = file.toAbsolutePath().getParent();
        String name = file.getFileName().toString();
        service = FileSystems.getDefault().newWatchService();
        dir.register(service, StandardWatchEventKinds.ENTRY_MODIFY, StandardWatchEventKinds.ENTRY_CREATE);
        thread = new Thread(() -> {
            try {
                while (true) {
                    WatchKey key = service.take();
                    boolean hit = false;
                    for (WatchEvent<?> ev : key.pollEvents()) {
                        Object ctx = ev.context();
                        if (ctx instanceof Path p && p.getFileName().toString().equals(name)) hit = true;
                    }
                    key.reset();
                    if (hit) schedule(onChangedFx);
                }
            } catch (InterruptedException | ClosedWatchServiceException ignored) {
                // encerrado
            }
        }, "newz-watch");
        thread.setDaemon(true);
        thread.start();
    }

    private boolean closed;

    private synchronized void schedule(Runnable onChangedFx) {
        if (closed) return; // o arquivo mudou no instante em que o projeto fechava
        if (pending != null) pending.cancel();
        pending = new TimerTask() {
            @Override public void run() { Platform.runLater(onChangedFx); }
        };
        debounce.schedule(pending, 300);
    }

    @Override
    public void close() {
        synchronized (this) { closed = true; debounce.cancel(); }
        try { service.close(); } catch (IOException ignored) { }
        thread.interrupt();
    }
}
