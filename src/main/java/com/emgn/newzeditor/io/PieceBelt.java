package com.emgn.newzeditor.io;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * A esteira da exportação: os pedaços do vídeo, feitos dois ao mesmo tempo, passam pela memória direto para o ffmpeg que
 * grava o MP4, na ordem. Nada deles vai para o disco. Quem está adiantado espera quando a memória combinada enche; o
 * pedaço da vez nunca espera por causa dos outros.
 */
final class PieceBelt {
    private static final int BLOCK = 256 * 1024;
    /** Blocos que o pedaço da vez pode ter na fila mesmo com a memória cheia dos outros. */
    private static final int OWN_BLOCKS = 8;

    private final long limit;
    private final List<ArrayDeque<byte[]>> queues = new ArrayList<>();
    private final boolean[] done, given, blocked;
    private long held, most;
    private int current;
    private boolean stopped;
    private volatile boolean starved;
    private IOException failure;

    PieceBelt(int pieces, long limit) {
        this.limit = limit;
        for (int i = 0; i < pieces; i++) queues.add(new ArrayDeque<>());
        done = new boolean[pieces];
        given = new boolean[pieces];
        blocked = new boolean[pieces];
    }

    /** Lê o pedaço k até o fim. Não diz que ele acabou: isso é {@link #finish}, depois de o ffmpeg dele sair sem erro. */
    void fill(int k, InputStream in) throws IOException {
        for (byte[] b; (b = in.readNBytes(BLOCK)).length > 0; ) put(k, b);
    }

    private synchronized void put(int k, byte[] b) throws IOException {
        ArrayDeque<byte[]> q = queues.get(k);
        while (!stopped && held + b.length > limit && !(k == current && q.size() < OWN_BLOCKS)) {
            blocked[k] = true;
            pause();
        }
        blocked[k] = false;
        if (stopped) throw reason();
        q.add(b);
        held += b.length;
        most = Math.max(most, held);
        notifyAll();
    }

    synchronized void finish(int k) { done[k] = true; notifyAll(); }

    /** O ffmpeg do pedaço k travou e vai recomeçar: joga fora o que ele fez. false = parte já foi para o vídeo final. */
    synchronized boolean restart(int k) {
        if (given[k] || stopped) return false;
        for (byte[] b : queues.get(k)) held -= b.length;
        queues.get(k).clear();
        notifyAll();
        return true;
    }

    /** Um pedaço falhou: quem estiver lendo ou escrevendo para, com este erro. */
    synchronized void fail(IOException e) {
        if (failure == null) failure = e;
        stop0();
    }

    synchronized void stop() { stop0(); }

    private void stop0() {
        stopped = true;
        for (ArrayDeque<byte[]> q : queues) q.clear();
        held = 0;
        notifyAll();
    }

    /** Entrega todos os pedaços, um atrás do outro. */
    void writeTo(OutputStream out) throws IOException {
        for (int k = 0; k < done.length; k++)
            for (byte[] b; (b = take(k)) != null; ) out.write(b);
    }

    private synchronized byte[] take(int k) throws IOException {
        if (current != k) { current = k; notifyAll(); }
        ArrayDeque<byte[]> q = queues.get(k);
        try {
            while (!stopped && q.isEmpty() && !done[k]) { starved = true; pause(); }
        } finally { starved = false; }
        if (stopped) throw reason();
        byte[] b = q.poll();
        if (b == null) return null;
        given[k] = true;
        held -= b.length;
        notifyAll();
        return b;
    }

    /** O ffmpeg do pedaço k está parado só porque a memória encheu (não é travamento). */
    synchronized boolean waiting(int k) { return blocked[k]; }

    /** O ffmpeg final está parado só porque o próximo pedaço ainda não chegou. */
    boolean starved() { return starved; }

    /** O máximo de memória que os pedaços ocuparam. */
    synchronized long most() { return most; }

    private IOException reason() { return failure != null ? failure : new Exporter.ExportException("Exportação cancelada."); }

    private void pause() throws IOException {
        try {
            wait(500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Exporter.ExportException("Exportação interrompida.");
        }
    }
}
