package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * "Abaixar quando alguém fala" (v15, {@code duck}): a música desce sozinha nas falas dos outros itens e volta nas pausas.
 * <p>
 * Onde há fala é achado no arquivo original, uma vez só: a cada {@value #HOP_MS} ms, som na faixa da voz bem acima do fundo
 * daquele arquivo, com tom (as cordas vocais vibram; vento, batida e chiado não têm tom) e com o tom se mexendo (na fala ele
 * sobe e desce o tempo todo; numa nota de piano fica parado). O resultado fica em
 * {@code .newz-cache/fala/}. A prévia ({@link AudioEngine}) e o MP4 ({@link Exporter}) usam a mesma {@link Envelope}.
 */
public final class SpeechDuck {
    private SpeechDuck() {}

    static final int HOP_MS = 40;
    private static final int RATE = 8000, HOP = RATE * HOP_MS / 1000;
    /** Tons procurados: de 70 a 400 Hz. */
    private static final int LAG_MIN = RATE / 400, LAG_MAX = RATE / 70;
    /** Desce em ATTACK antes da fala (já está baixa quando ela começa), espera HOLD depois dela e volta em RELEASE. */
    static final long ATTACK_MS = 200, HOLD_MS = 300, RELEASE_MS = 700;
    /** Pausa menor que isto não faz a música subir e descer de novo. */
    static final long PAUSE_MS = ATTACK_MS + HOLD_MS + RELEASE_MS + 100;
    /** Arquivo de som mais curto que isto é efeito sonoro, não fala. */
    static final long EFFECT_MS = 3000;
    /** Muda quando a receita muda: a conta é feita de novo. */
    private static final String RECIPE = "-v2.txt";

    /** Quem pode estar falando: um item com som que não abaixa. */
    record Talker(Path file, long sourceInMs, long sourceOutMs, double speed, long startMs) {}

    /** Quem abaixa: onde fica na timeline e quantos dB. */
    record Ducker(String id, long startMs, long durationMs, double db) {}

    /** O que é preciso para as curvas de um projeto, copiado dele (a conta é feita fora da janela). */
    record Plan(List<Talker> talkers, List<Ducker> duckers) {}

    static Plan plan(Project p, Path dir) {
        List<Ducker> down = new ArrayList<>();
        for (Project.Track t : p.extraTracks()) for (Project.Clip c : t.clips)
            if (c.duck != null && c.duck > 0 && c.timelineStartMs != null && !t.muted) down.add(new Ducker(c.id, c.timelineStartMs, c.durationMs(), c.duck));
        List<Talker> talk = new ArrayList<>();
        if (!down.isEmpty()) {
            Timeline tl = new Timeline(p);
            for (Project.Track t : p.tracks) {
                if (t.muted || t.volume != null && t.volume <= 0.0005) continue;
                for (Project.Clip c : t.clips) {
                    Project.Media m = c.isText() || c.tooFastForSound() || c.duck != null || c.volume != null && c.volume <= 0.0005 ? null : p.media(c.mediaId);
                    if (m == null || MediaPaths.anyLength(m.path)) continue;
                    talk.add(new Talker(MediaPaths.resolve(dir, m.path).toAbsolutePath(), c.sourceInMs, c.sourceOutMs, c.speed(), t.main ? tl.clipStartMs(c.id) : c.timelineStartMs));
                }
            }
        }
        return new Plan(talk, down);
    }

    /** A curva de cada item que abaixa. spans: onde há fala em cada arquivo (em ms dele); null = ainda não se sabe. */
    static Map<String, Envelope> envelopes(Plan plan, Function<Path, List<long[]>> spans) {
        if (plan.duckers.isEmpty()) return Map.of();
        List<long[]> all = new ArrayList<>();
        for (Talker k : plan.talkers) {
            List<long[]> of = spans.apply(k.file);
            if (of == null) continue;
            for (long[] s : of) {
                long a = Math.max(s[0], k.sourceInMs), b = Math.min(s[1], k.sourceOutMs);
                if (b > a) all.add(new long[]{k.startMs + Math.round((a - k.sourceInMs) / k.speed), k.startMs + Math.round((b - k.sourceInMs) / k.speed)});
            }
        }
        List<long[]> talk = merge(all, PAUSE_MS);
        Map<String, Envelope> out = new HashMap<>();
        for (Ducker d : plan.duckers) {
            List<long[]> near = new ArrayList<>();
            for (long[] s : talk)
                if (s[1] + HOLD_MS + RELEASE_MS > d.startMs && s[0] - ATTACK_MS < d.startMs + d.durationMs) near.add(new long[]{s[0] - d.startMs, s[1] + HOLD_MS - d.startMs});
            if (!near.isEmpty()) out.put(d.id, new Envelope(d.db, near.toArray(new long[0][])));
        }
        return out;
    }

    private static List<long[]> merge(List<long[]> all, long gap) {
        all.sort(Comparator.comparingLong(s -> s[0]));
        List<long[]> out = new ArrayList<>();
        for (long[] s : all) {
            long[] last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last != null && s[0] - last[1] < gap) last[1] = Math.max(last[1], s[1]); else out.add(s.clone());
        }
        return out;
    }

    /** Quanto o item abaixa em cada instante dele. low: {começo, fim} de cada vez em que ele fica todo abaixado, em ms do item. */
    public record Envelope(double db, long[][] low) {
        /** Quantos dB a menos neste instante (0 a db). */
        public double cutAt(double ms) {
            int lo = 0, hi = low.length - 1;
            while (lo < hi) { int mid = (lo + hi) >>> 1; if (low[mid][1] + RELEASE_MS < ms) lo = mid + 1; else hi = mid; }
            double[] s = {low[lo][0], low[lo][1]};
            return db * (clip01((ms - s[0] + ATTACK_MS) / ATTACK_MS) - clip01((ms - s[1]) / RELEASE_MS));
        }

        public double gain(double ms) { double cut = cutAt(ms); return cut <= 0 ? 1 : Math.pow(10, -cut / 20); }

        /** A mesma conta em filtros do ffmpeg: o volume muda a cada 5 ms (sem degrau que se ouça). */
        String filter() {
            StringBuilder e = new StringBuilder();
            for (long[] s : low) {
                if (e.length() > 0) e.append('+');
                e.append("clip((t-").append(sec(s[0] - ATTACK_MS)).append(")/").append(sec(ATTACK_MS)).append(",0,1)-clip((t-").append(sec(s[1])).append(")/").append(sec(RELEASE_MS)).append(",0,1)");
            }
            return ",asetnsamples=n=240:p=0,volume=eval=frame:volume='pow(10,-" + String.format(Locale.ROOT, "%.3f", db / 20) + "*(" + e + "))',asetnsamples=n=1024:p=0";
        }

        private static String sec(long ms) { return ms < 0 ? "(" + String.format(Locale.ROOT, "%.3f", ms / 1000.0) + ")" : String.format(Locale.ROOT, "%.3f", ms / 1000.0); }
        private static double clip01(double v) { return Math.max(0, Math.min(1, v)); }
    }

    // ---------------------------------------------------------------- achar a fala num arquivo

    private static Path cacheOf(Path media, Path cacheDir) throws IOException { return cacheDir.resolve("fala").resolve(MediaCache.key(media) + RECIPE); }

    /** Onde há fala no arquivo, se já foi procurado; senão null. */
    static List<long[]> cached(Path media, Path cacheDir) {
        try {
            Path f = cacheOf(media, cacheDir);
            if (!Files.isRegularFile(f)) return null;
            List<long[]> out = new ArrayList<>();
            for (String l : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                String[] p = l.trim().split(" ");
                if (p.length == 2) out.add(new long[]{Long.parseLong(p[0]), Long.parseLong(p[1])});
            }
            return out;
        } catch (IOException | NumberFormatException e) {
            return null;
        }
    }

    /** Procura a fala no arquivo (ou lê o que já foi achado). quiet: em prioridade baixa, para não atrapalhar a prévia. */
    static List<long[]> spans(Path media, Path cacheDir, boolean quiet) throws IOException {
        List<long[]> done = cached(media, cacheDir);
        if (done != null) return done;
        ProcessBuilder b = new ProcessBuilder(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-i", media.toString(), "-map", "0:a:0", "-vn",
                "-af", "highpass=f=120,lowpass=f=3400", "-ac", "1", "-ar", String.valueOf(RATE), "-f", "s16le", "-").redirectError(ProcessBuilder.Redirect.DISCARD);
        Process pr = quiet ? Background.start(b) : b.start();
        Finder f = new Finder();
        try (InputStream in = pr.getInputStream()) {
            byte[] buf = new byte[HOP * 2 * 50];
            for (int n; (n = in.readNBytes(buf, 0, buf.length)) > 0; ) f.push(buf, n / 2);
            boolean ok = pr.waitFor() == 0;
            if (Background.stopped(pr)) throw new IOException("interrompido"); // só leu um pedaço
            if (!ok && f.count == 0) return List.of(); // sem som
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrompido");
        } finally {
            pr.destroy();
        }
        List<long[]> out = Project.isAudioPath(media.toString()) && f.count * (long) HOP_MS < EFFECT_MS ? List.of() : f.spans();
        StringBuilder s = new StringBuilder();
        for (long[] x : out) s.append(x[0]).append(' ').append(x[1]).append('\n');
        Path to = cacheOf(media, cacheDir), part = to.resolveSibling(to.getFileName() + "." + Thread.currentThread().getId() + ".part");
        try {
            Files.createDirectories(to.getParent());
            Files.writeString(part, s, StandardCharsets.UTF_8);
            Files.move(part, to, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) { // disco cheio: o que foi achado vale agora, só não fica guardado
            try { Files.deleteIfExists(part); } catch (IOException ignored) { }
        }
        return out;
    }

    /** Lê o som a 8 kHz e guarda, a cada passo, a altura (dB) e o quanto ele tem de tom (0 a 1). */
    static final class Finder {
        private final float[] window = new float[HOP * 2 + LAG_MAX];
        private int filled;
        private float[] level = new float[4096], tone = new float[4096], pitch = new float[4096];
        private double lagNow;
        int count;

        void push(byte[] pcm, int samples) {
            for (int i = 0; i < samples; i++) {
                window[filled++] = (short) ((pcm[i * 2] & 0xff) | pcm[i * 2 + 1] << 8) / 32768f;
                if (filled < window.length) continue;
                step();
                System.arraycopy(window, HOP, window, 0, window.length - HOP);
                filled = window.length - HOP;
            }
        }

        private void step() {
            if (count == level.length) { level = Arrays.copyOf(level, count * 2); tone = Arrays.copyOf(tone, count * 2); pitch = Arrays.copyOf(pitch, count * 2); }
            double e = 1e-12;
            int n = HOP;
            for (int i = 0; i < n; i++) e += window[i] * window[i];
            level[count] = (float) (10 * Math.log10(e / n));
            tone[count] = level[count] < -55 ? 0 : (float) tone(e);
            pitch[count] = tone[count] > 0 ? (float) lagNow : 0;
            count++;
        }

        /** O quanto o som se repete no tempo de um tom de voz (autocorrelação normalizada). */
        private double tone(double e0) {
            double best = 0;
            int at = LAG_MIN;
            for (int lag = LAG_MIN; lag <= LAG_MAX; lag += lag > 60 ? 2 : 1) {
                double v = like(lag, e0);
                if (v > best) { best = v; at = lag; }
            }
            // o ponto exato entre duas amostras (parábola): sem isto uma nota parada pareceria tremer
            double a = like(at - 1, e0), b = like(at, e0), c = like(Math.min(LAG_MAX, at + 1), e0), d = a - 2 * b + c;
            lagNow = at + (d < -1e-9 ? Math.max(-1, Math.min(1, (a - c) / (2 * d))) : 0);
            return best;
        }

        private double like(int lag, double e0) {
            double dot = 0, e1 = 1e-12;
            for (int i = 0; i < HOP; i++) { float b = window[i + lag]; dot += window[i] * b; e1 += b * b; }
            return dot / Math.sqrt(e0 * e1);
        }

        /**
         * O tom vem subindo (ou descendo) há dois passos? A voz desliza assim quase metade do tempo; uma nota fica parada, pula
         * de uma vez para outra ou só treme (medido em vozes e em músicas de vários estilos: 39 a 48 % contra 0 a 16 %).
         */
        private boolean slides(int i) {
            if (i < 2 || pitch[i] <= 0 || pitch[i - 1] <= 0 || pitch[i - 2] <= 0) return false;
            double a = Math.log(pitch[i] / pitch[i - 1]), b = Math.log(pitch[i - 1] / pitch[i - 2]);
            return a * b > 0 && Math.min(Math.abs(a), Math.abs(b)) > 0.004 && Math.max(Math.abs(a), Math.abs(b)) < 0.16;
        }

        /** Parte dos passos com tom em que ele desliza, contando NEAR passos (0,6 s) para cada lado. */
        private static final double SURE = 0.28, MAYBE = 0.1;
        private static final int NEAR = 15;
        private static final long JOIN_MS = 600;

        /** Os pedaços com fala, em ms do arquivo. */
        List<long[]> spans() {
            if (count == 0) return List.of();
            float[] sorted = Arrays.copyOf(level, count);
            Arrays.sort(sorted);
            double floor = Math.max(-60, sorted[(int) (count * 0.15)]), loud = sorted[(int) (count * 0.95)];
            double min = Math.max(-50, floor + Math.max(6, 0.35 * (loud - floor)));
            // quanto o tom desliza em volta de cada passo: SURE diz que há voz, e em volta dela basta MAYBE
            boolean[] voice = new boolean[count], sure = new boolean[count];
            for (int i = 0; i < count; i++) {
                if (level[i] <= min || tone[i] <= 0.5) continue;
                int near = 0, sliding = 0;
                for (int k = Math.max(0, i - NEAR); k <= Math.min(count - 1, i + NEAR); k++)
                    if (level[k] > min && tone[k] > 0.5) { near++; if (slides(k)) sliding++; }
                voice[i] = sliding >= MAYBE * near;
                sure[i] = near >= 5 && sliding >= 3 && sliding >= SURE * near;
            }
            List<long[]> found = new ArrayList<>();
            for (int i = 0; i < count; i++) if (voice[i]) found.add(new long[]{i * (long) HOP_MS, (i + 1L) * HOP_MS});
            List<long[]> out = new ArrayList<>();
            for (long[] s : merge(found, JOIN_MS)) {
                int n = 0;
                for (long i = s[0] / HOP_MS; i < s[1] / HOP_MS; i++) if (sure[(int) i]) n++;
                if (n >= 4) out.add(new long[]{Math.max(0, s[0] - 80), s[1] + 120}); // consoante no começo e no fim não tem tom
            }
            return merge(out, 1);
        }
    }
}
