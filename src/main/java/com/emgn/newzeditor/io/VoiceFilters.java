package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Project;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Efeitos no som do trecho (v14: {@link Project.VoiceFx}) em filtros do ffmpeg. A prévia e o MP4 usam a mesma linha de
 * filtros. Alguns efeitos dependem da altura do som (tirar chiado, estourar): a gravação é medida uma vez, entra no efeito
 * sempre no mesmo nível e sai no nível em que veio, então o volume do trecho continua valendo como antes.
 */
public final class VoiceFilters {
    private VoiceFilters() {}

    /** Muda quando a receita de algum efeito muda (nome do arquivo no cache da prévia). */
    static final int RECIPE = 1;
    /** O nível em que o som entra nos efeitos (LUFS). */
    static final double LEVEL = -18;

    /** A linha de filtros do efeito do trecho, começando com vírgula; vazio sem efeito. */
    static String of(Project.Clip c, Path file, Path cacheDir) {
        if (c.voice == null) return "";
        double lufs = loudness(file, cacheDir), up = Double.isNaN(lufs) ? 0 : Math.max(-20, Math.min(45, LEVEL - lufs));
        return ",volume=" + f(up) + "dB," + body(c.voice.effect, c.voice.amount() / 100) + ",volume=" + f(-up) + "dB";
    }

    /** O efeito em si, para um som em {@link #LEVEL}; {@code a} = força, de 0 a 1. Sai mais ou menos na mesma altura. */
    static String body(String effect, double a) {
        String limit = ",alimiter=limit=0.95:attack=5:release=50:level=0:latency=1";
        return switch (effect) {
            // tira o ronco e o chiado de fundo, clareia e deixa a fala por igual; o afftdn atrasa 25 ms: corta o começo
            case "clean" -> "apad=pad_dur=0.025,highpass=f=80,afftdn=nr=" + f(6 + 18 * a) + ":nf=-50:tn=1,atrim=start=0.025,asetpts=PTS-STARTPTS"
                    + ",equalizer=f=220:t=q:w=1:g=" + f(-1 - 2 * a) + ",equalizer=f=3500:t=q:w=0.9:g=" + f(1.5 + 3 * a)
                    + ",acompressor=threshold=0.08:ratio=" + f(1.5 + 2.5 * a) + ":attack=8:release=150:knee=4:makeup=" + f(1.1 + 0.6 * a) + limit;
            case "deep" -> tone(-(2 + 8 * a)) + limit;
            case "high" -> tone(2 + 10 * a) + limit;
            case "monster" -> tone(-(5 + 7 * a)) + ",equalizer=f=110:t=q:w=1:g=5,tremolo=f=28:d=" + f(0.15 + 0.35 * a)
                    + ",aecho=1:1:40|85:" + f(0.2 + 0.2 * a) + "|" + f(0.1 + 0.15 * a) + ",volume=" + f(-1) + "dB" + limit;
            // todas as frequências na mesma fase, 187 vezes por segundo: a voz vira um tom só, de robô (o filtro atrasa 16 ms: corta)
            case "robot" -> robot(0.4 + 0.6 * a) + limit;
            case "radio" -> pass(250 + 250 * a, 4300 - 1700 * a) + ",acompressor=threshold=0.05:ratio=6:attack=3:release=80:makeup=" + f(3.2)
                    + ",asoftclip=type=tanh" + ",volume=" + f(1 + 2 * a) + "dB" + limit;
            case "megaphone" -> pass(450, 3800) + ",equalizer=f=1600:t=q:w=1:g=6,volume=" + f(6 + 14 * a) + "dB,asoftclip=type=tanh,volume=" + f(-0.5 - 11 * a)
                    + "dB,aecho=1:1:70|140:" + f(0.15 + 0.15 * a) + "|" + f(0.08 + 0.1 * a) + limit;
            case "echo" -> {
                double d = 180 + 170 * a, k = 0.25 + 0.35 * a;
                yield "aecho=1:1:" + f(d) + "|" + f(2 * d) + "|" + f(3 * d) + ":" + f(k) + "|" + f(k * k) + "|" + f(k * k * k) + limit;
            }
            case "cave" -> {
                int[] taps = {29, 43, 61, 83, 113, 151, 199, 263, 347, 457, 601};
                StringBuilder t = new StringBuilder(), k = new StringBuilder();
                for (int x : taps) {
                    t.append(t.isEmpty() ? "" : "|").append(x);
                    k.append(k.isEmpty() ? "" : "|").append(f((0.12 + 0.33 * a) * Math.exp(-x / (150 + 350 * a))));
                }
                yield "aecho=1:1:" + t + ":" + k + ",volume=" + f(-0.5 - 2 * a) + "dB" + limit;
            }
            case "underwater" -> pass(0, 1100 - 750 * a) + ",vibrato=f=" + f(2 + 2 * a) + ":d=" + f(0.15 + 0.3 * a) + ",volume=" + f(a) + "dB" + limit;
            // o som de meme: empurra muito acima do limite e corta a ponta da onda
            case "blown" -> "volume=" + f(10 + 26 * a) + "dB,asoftclip=type=hard,equalizer=f=2500:t=q:w=0.8:g=" + f(4 * a) + ",volume=" + f(-6 - 8 * a) + "dB" + limit;
            default -> "anull";
        };
    }

    /** Muda o tom da voz (semitons) sem mudar o tempo. */
    private static String tone(double semitones) {
        double r = Math.pow(2, semitones / 12), tempo = 1 / r;
        StringBuilder sb = new StringBuilder("asetrate=" + Math.round(AudioEngine.RATE * r) + ",aresample=" + AudioEngine.RATE);
        while (tempo > 2) { sb.append(",atempo=2"); tempo /= 2; }
        return sb.append(",atempo=").append(f(tempo)).toString();
    }

    private static String robot(double k) {
        return "apad=pad_dur=0.016,afftfilt=real=re*" + f(1 - k) + "+" + f(k) + "*sqrt(re*re+im*im):imag=im*" + f(1 - k) + ":win_size=1024:overlap=0.75,atrim=start=0.016,asetpts=PTS-STARTPTS,volume=" + f(13 * k) + "dB";
    }

    /** Só passa o som entre os dois tons (Hz); 0 = sem limite embaixo. Duas vezes cada, para cortar de verdade. */
    private static String pass(double low, double high) {
        String h = "highpass=f=" + f(low) + ",", lo = "lowpass=f=" + f(high);
        return (low > 0 ? h + h : "") + lo + "," + lo;
    }

    /** Volume do trecho; acima do original, segura os picos em −1 dB para ficar alto sem estourar. */
    static String volume(double vol) {
        if (Math.abs(vol - 1) <= 0.0005) return "";
        return ",volume=" + String.format(Locale.ROOT, "%.5f", vol) + (vol > 1 ? ",alimiter=limit=" + CEILING + ":attack=5:release=50:level=0:latency=1" : "");
    }

    /** Onde os picos param num trecho com volume acima do original (−1 dB). */
    static final double CEILING = 0.891;

    private static String f(double d) { return d == Math.rint(d) ? String.valueOf((long) d) : String.format(Locale.ROOT, "%.4f", d); }

    // ---------------------------------------------------------------- medir

    private static final Map<String, Double> measured = new ConcurrentHashMap<>();

    /** Altura média da fala do arquivo inteiro, em LUFS (guardada no cache do projeto); NaN = silêncio ou não deu para medir. */
    static double loudness(Path file, Path cacheDir) {
        String key;
        try { key = MediaCache.key(file); } catch (IOException e) { return Double.NaN; }
        // uma medida por arquivo: a prévia, os pedaços da exportação e a medida do volume perguntam ao mesmo tempo
        Double v = measured.computeIfAbsent(key, k -> savedOrMeasured(file, cacheDir == null ? null : cacheDir.resolve("pcm").resolve(k + ".lufs")));
        return v == null ? Double.NaN : v;
    }

    /** null = a medida foi interrompida (o projeto fechou): não vale para a próxima. */
    private static Double savedOrMeasured(Path file, Path saved) {
        try {
            if (saved != null && Files.isRegularFile(saved)) return Double.parseDouble(Files.readString(saved).trim());
        } catch (IOException | NumberFormatException ignored) { /* pela metade ou estragada: mede de novo */ }
        double v = Double.NaN;
        try {
            v = measure(file);
            if (saved != null && !Double.isNaN(v)) { Files.createDirectories(saved.getParent()); Files.writeString(saved, String.valueOf(v)); }
        } catch (java.io.InterruptedIOException e) {
            return null;
        } catch (IOException ignored) { /* sem medir: o efeito vale no nível que vier */ }
        return v;
    }

    private static double measure(Path file) throws IOException {
        List<String> cmd = List.of(Exporter.ffmpeg(), "-hide_banner", "-nostdin", "-nostats",
                "-i", file.toString(), "-map", "0:a:0", "-vn", "-af", "ebur128=framelog=quiet", "-f", "null", "-");
        ProcessBuilder b = new ProcessBuilder(cmd).redirectErrorStream(true);
        Process p = Thread.currentThread().getName().equals(AudioEngine.DECODER) ? Background.open(b) : b.start(); // pedido pela prévia (o da exportação segue até o fim)
        String out = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        if (Background.stopped(p)) throw new java.io.InterruptedIOException();
        int at = out.lastIndexOf("Integrated loudness");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("I:\\s+(-?[\\d.]+) LUFS").matcher(at < 0 ? "" : out.substring(at));
        double v = m.find() ? Double.parseDouble(m.group(1)) : Double.NaN;
        return v > -69.9 ? v : Double.NaN; // -70 = nada passou do silêncio
    }
}
