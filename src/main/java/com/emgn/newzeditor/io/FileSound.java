package com.emgn.newzeditor.io;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * O som de um arquivo solto (prévia da biblioteca, antes de ir para a timeline), a partir de um instante. Quem lê é o
 * ffmpeg: toca tudo o que o editor aceita, sem preparar nada antes. O relógio é o da placa de som; arquivo sem som ou
 * computador sem placa andam pelo relógio do computador.
 */
public final class FileSound implements AutoCloseable {
    private static final AudioFormat FORMAT = new AudioFormat(AudioEngine.RATE, 16, 2, true, false);
    /** Autoteste quieto: toca silêncio. */
    private static final boolean SILENT = System.getenv("NEWZ_AUTOTESTE_QUIETO") != null;

    private final long startMs;
    private volatile Process proc;
    private volatile SourceDataLine line;
    private volatile boolean closed, ended, noSound;
    private volatile long wallNanos;

    public FileSound(Path file, long startMs) {
        this.startMs = Math.max(0, startMs);
        Thread t = new Thread(() -> run(file), "newz-previa-som");
        t.setDaemon(true);
        t.start();
    }

    private void run(Path file) {
        try {
            Process p = Background.open(new ProcessBuilder(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin",
                    "-ss", String.format(Locale.ROOT, "%.3f", startMs / 1000.0), "-i", file.toString(), "-map", "0:a:0", "-vn",
                    "-ac", "2", "-ar", String.valueOf(AudioEngine.RATE), "-f", "s16le", "-")).redirectError(ProcessBuilder.Redirect.DISCARD));
            proc = p;
            if (closed) { p.destroyForcibly(); return; }
            byte[] buf = new byte[9600]; // 50 ms
            try (InputStream in = p.getInputStream()) {
                for (int n; !closed && (n = in.readNBytes(buf, 0, buf.length)) > 0; ) {
                    if (line == null) {
                        SourceDataLine l = open();
                        if (l == null) { noSound(); return; }
                        line = l;
                        if (closed) return;
                    }
                    if (SILENT) java.util.Arrays.fill(buf, 0, n, (byte) 0);
                    line.write(buf, 0, n - n % 4);
                }
            }
            if (line == null) { noSound(); return; } // arquivo sem som
            if (!closed) line.drain();
            ended = true;
        } catch (IOException | RuntimeException e) {
            if (line == null) noSound(); else ended = true;
        } finally {
            Process p = proc;
            if (p != null) p.destroyForcibly();
            SourceDataLine l = line;
            if (closed && l != null) l.close();
        }
    }

    private static SourceDataLine open() {
        try {
            SourceDataLine l = AudioSystem.getSourceDataLine(FORMAT);
            l.open(FORMAT, AudioEngine.RATE / 10 * 4);
            l.start();
            return l;
        } catch (Exception | LinkageError e) {
            return null;
        }
    }

    private void noSound() { wallNanos = System.nanoTime(); noSound = true; }

    /** Não tem som (ou placa): quem diz quando acabou é a duração do arquivo. */
    public boolean noSoundTrack() { return noSound; }
    /** O som chegou ao fim. */
    public boolean ended() { return ended; }

    /** Onde está agora (ms do arquivo). */
    public long positionMs() {
        if (noSound) return startMs + (System.nanoTime() - wallNanos) / 1_000_000;
        SourceDataLine l = line;
        return l == null || !l.isOpen() ? startMs : startMs + l.getLongFramePosition() * 1000 / AudioEngine.RATE;
    }

    @Override
    public void close() {
        closed = true;
        SourceDataLine l = line;
        if (l != null) { l.stop(); l.flush(); l.close(); }
        Process p = proc;
        if (p != null) p.destroyForcibly();
    }
}
