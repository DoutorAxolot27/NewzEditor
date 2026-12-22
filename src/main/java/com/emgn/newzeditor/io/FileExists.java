package com.emgn.newzeditor.io;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * "Esse arquivo existe?" sem parar a janela: a timeline e as faixas de cima perguntam isso para cada trecho a cada
 * desenho e a cada edição (centenas de idas ao disco; com um disco sumido, como o G:, cada uma demora). A primeira
 * resposta de um arquivo vem do disco; depois fica guardada e é reconferida por fora, de tempos em tempos. Quando
 * a resposta muda (o disco voltou, o arquivo sumiu), quem pediu é avisado para redesenhar.
 */
public final class FileExists {
    private FileExists() {}

    private record Seen(boolean ok, long checkedNanos) {}

    /** Reconfere um arquivo que existe a cada 10 s; um que não existe, a cada 3 s. */
    private static final long OK_NANOS = 10_000_000_000L, MISSING_NANOS = 3_000_000_000L;
    private static final Map<Path, Seen> SEEN = new ConcurrentHashMap<>();
    private static final Set<Path> CHECKING = ConcurrentHashMap.newKeySet();
    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static final ExecutorService DISK = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "newz-arquivo-existe");
        t.setDaemon(true);
        return t;
    });

    /** Avisado (fora da thread da janela) quando um arquivo aparece ou some. */
    public static void onChange(Runnable r) { LISTENERS.add(r); }

    public static boolean isFile(Path p) {
        if (p == null) return false;
        long now = System.nanoTime();
        Seen s = SEEN.get(p);
        if (s == null) {
            boolean ok = Files.isRegularFile(p);
            SEEN.put(p, new Seen(ok, now));
            return ok;
        }
        if (now - s.checkedNanos() > (s.ok() ? OK_NANOS : MISSING_NANOS) && CHECKING.add(p)) {
            DISK.execute(() -> {
                try {
                    boolean ok = Files.isRegularFile(p);
                    Seen old = SEEN.put(p, new Seen(ok, System.nanoTime()));
                    if (old != null && old.ok() != ok) for (Runnable r : LISTENERS) r.run();
                } finally {
                    CHECKING.remove(p);
                }
            });
        }
        return s.ok();
    }

    /** Esquece o que sabia (o usuário relocalizou ou importou um arquivo): a próxima pergunta vai ao disco. */
    public static void forget(Path p) { if (p != null) SEEN.remove(p); }
    public static void forgetAll() { SEEN.clear(); }
}
