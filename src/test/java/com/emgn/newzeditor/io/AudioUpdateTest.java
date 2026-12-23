package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Decibels;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Volume em decibéis até +40, limitador e efeitos de voz (v14): a prévia e o MP4 saem com o mesmo som. */
class AudioUpdateTest {
    @TempDir Path tmp;

    @Test
    void decibeisVaoEVoltam() {
        assertEquals(1, Decibels.toVolume(0));
        assertEquals(2, Decibels.toVolume(6.02), 0.001);
        assertEquals(100, Decibels.toVolume(40));
        assertEquals(100, Decibels.toVolume(99), "não passa do máximo");
        for (double db = -40; db <= 40; db += 0.5) assertEquals(db, Decibels.of(Decibels.toVolume(db)), 1e-9, "ida e volta de " + db);
        assertEquals("0 dB", Decibels.label(null));
        assertEquals("+12 dB", Decibels.label(Decibels.toVolume(12)));
        assertEquals("mudo", Decibels.label(0.0));
        assertEquals(Decibels.toVolume(-7.5), Decibels.parse(" -7,5 dB "));
        assertEquals(Decibels.toVolume(12), Decibels.parse("+12"));
        assertEquals(0.0, Decibels.parse("mudo"));
        for (String s : new String[]{"", "abc", "41", "NaN", null}) assertNull(Decibels.parse(s), "não aceita " + s);
    }

    @Test
    void limitadorSeguraOPicoSemAtrasarNemMexerNoBaixo() {
        Limiter lim = new Limiter(29000);
        int n = AudioEngine.RATE;
        float[] in = new float[n];
        java.util.Random r = new java.util.Random(7);
        for (int i = 0; i < n; i++) in[i] = (float) (Math.sin(i * 0.05) * 8000 * (i > 15000 && i < 30000 ? 20 : 1) + r.nextGaussian() * 50);
        double biggest = 0;
        for (int i = 0; i < n; i++) {
            lim.push(in[i], -in[i]);
            int at = i - Limiter.DELAY;
            if (at < 0) continue;
            biggest = Math.max(biggest, Math.abs(lim.left));
            assertEquals(lim.left, -lim.right, 0.001);
            if (at < 14000) assertEquals(in[at], lim.left, 0.5, "som baixo passa igual, na mesma amostra");
        }
        assertTrue(biggest <= 29030, "não passa do teto: " + biggest);
        assertTrue(biggest > 27000, "e fica alto: " + biggest);
    }

    @Test
    void formatoV14() throws Exception {
        Path dir = project();
        Path file = dir.resolve("projeto.newz.json");
        Project p = ProjectFile.read(file, MediaProbe.ffprobe()).project();
        p.clips.get(0).volume = 100.0;
        p.clips.get(0).voice = new Project.VoiceFx("robot", 80.0);
        Files.writeString(file, ProjectFile.toJson(p));
        String json = Files.readString(file);
        assertTrue(json.contains("\"formatVersion\": 14") && json.contains("\"effect\": \"robot\""), json);
        ProjectFile.Loaded back = ProjectFile.read(file, MediaProbe.ffprobe());
        assertFalse(back.hasErrors(), back.problems().toString());
        assertEquals(p.clips.get(0).voice, back.project().clips.get(0).voice);

        assertTrue(errors(json.replace("\"formatVersion\": 14", "\"formatVersion\": 13")).stream().anyMatch(m -> m.contains("volume precisa ficar entre 0")), "+40 dB só na v14");
        assertFalse(errors(json.replace("\"formatVersion\": 14", "\"formatVersion\": 13").replace("\"volume\": 100.0", "\"volume\": 2.0")).isEmpty(), "efeito só na v14");
        for (String[] bad : new String[][]{{"\"robot\"", "\"nada\""}, {"\"amount\": 80.0", "\"amount\": 101"}, {"\"volume\": 100.0", "\"volume\": 101"}, {"\"amount\"", "\"forca\""}}) {
            assertTrue(json.contains(bad[0]), bad[0]);
            Files.writeString(file, json.replace(bad[0], bad[1]));
            assertTrue(ProjectFile.read(file, MediaProbe.ffprobe()).hasErrors(), bad[1]);
        }
    }

    private static List<String> errors(String json) {
        List<Problem> out = new ArrayList<>();
        ProjectFile.parse(json, out);
        return out.stream().filter(Problem::isError).map(Problem::message).toList();
    }

    /** Um trecho de 2 s por efeito na principal, mais volume alto e baixo; a prévia e o MP4 têm de sair iguais. */
    @Test
    void previaIgualAoMp4() throws Exception {
        Path dir = project();
        Path file = dir.resolve("projeto.newz.json");
        Project p = ProjectFile.read(file, MediaProbe.ffprobe()).project();
        Project.Clip base = p.clips.get(0);
        p.clips.clear();
        List<String> names = new ArrayList<>(List.of("+30 dB", "-12 dB", "2x +20 dB"));
        names.addAll(Project.VoiceFx.EFFECTS);
        for (int i = 0; i < names.size(); i++) {
            Project.Clip c = new Project.Clip();
            c.id = "c" + (i + 1);
            c.mediaId = base.mediaId;
            c.sourceInMs = 500;
            c.sourceOutMs = i == 2 ? 4500 : 2500;
            c.volume = i == 0 ? Decibels.toVolume(30) : i == 1 ? Decibels.toVolume(-12) : i == 2 ? Decibels.toVolume(20) : (Double) Decibels.toVolume(12);
            if (i == 2) c.speed = 2.0;
            if (i > 2) c.voice = new Project.VoiceFx(names.get(i), null);
            p.clips.add(c);
        }
        Files.writeString(file, ProjectFile.toJson(p));
        Path mp4 = tmp.resolve("saida.mp4");
        new Exporter(p, dir, Exporter.Settings.auto().withEncoder("cpu")).export(mp4, MediaProbe.ffprobe(), x -> { });
        short[] exported = sound(mp4);
        short[] preview;
        try (AudioEngine audio = new AudioEngine()) {
            audio.setProject(p, dir, Set.of());
            for (int i = 0; i < 600 && audio.pendingCount() > 0; i++) Thread.sleep(50);
            assertEquals(0, audio.pendingCount(), "todos os sons prontos");
            preview = audio.render(0, names.size() * 2000L);
        }
        double plain = 0;
        StringBuilder report = new StringBuilder();
        List<String> wrong = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            int from = i * 2 * AudioEngine.RATE + 2400, to = (i + 1) * 2 * AudioEngine.RATE - 2400; // fora do fade de 10 ms do corte
            double a = level(preview, from, to), b = level(exported, from, to), peak = 0;
            for (int k = from * 2; k < to * 2; k++) peak = Math.max(peak, Math.abs(preview[k]));
            int lag = lag(preview, exported, from, to);
            report.append(String.format("%-12s prévia %6.1f dB  MP4 %6.1f dB  pico %5.1f%%  diferença no tempo %d ms%n", names.get(i), a, b, peak / 327.68, lag));
            if (Math.abs(a - b) > 1) wrong.add(names.get(i) + ": volume diferente");
            if (Math.abs(lag) > 3) wrong.add(names.get(i) + ": fora do tempo");
            if (peak > 32000 && i != 1) wrong.add(names.get(i) + ": estourou");
            if (a < -45) wrong.add(names.get(i) + ": sem som");
        }
        System.out.print(report);
        assertTrue(wrong.isEmpty(), wrong + "\n" + report);
    }

    /** Projeto de 5 s com uma "voz" de teste: sílabas de altura e tom variados. */
    private Path project() throws Exception {
        Path dir = Files.createDirectories(tmp.resolve("proj" + System.nanoTime()));
        Path midia = Files.createDirectories(dir.resolve("midia"));
        String voice = "0.06*(0.15+pow(abs(sin(2*PI*1.7*t+sin(t))),3))*(sin(2*PI*150*t+3*sin(2*PI*2*t))+0.6*sin(2*PI*620*t)+0.4*sin(2*PI*1900*t)+0.2*(random(0)-0.5))";
        Process pr = new ProcessBuilder("ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "color=c=blue:s=320x180:r=30:d=5", "-f", "lavfi", "-i",
                "aevalsrc='" + voice + "':s=48000:d=5", "-c:v", "libx264", "-preset", "ultrafast", "-c:a", "aac", "-b:a", "256k", "-ac", "2", midia.resolve("voz.mp4").toString())
                .redirectErrorStream(true).start();
        String log = new String(pr.getInputStream().readAllBytes());
        assertEquals(0, pr.waitFor(), log);
        Files.writeString(dir.resolve("projeto.newz.json"), """
                { "format": "newzeditor-project", "formatVersion": 14, "timeUnit": "ms",
                  "media": [ { "id": "m1", "path": "midia/voz.mp4" } ],
                  "tracks": [ { "id": "v1", "kind": "video", "main": true, "clips": [
                    { "id": "c1", "mediaId": "m1", "sourceInMs": 500, "sourceOutMs": 2500 } ] } ],
                  "captions": [] }
                """);
        return dir;
    }

    private static short[] sound(Path f) throws Exception {
        Process pr = new ProcessBuilder("ffmpeg", "-v", "error", "-i", f.toString(), "-vn", "-ac", "2", "-ar", "48000", "-f", "s16le", "-")
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        byte[] b = pr.getInputStream().readAllBytes();
        short[] s = new short[b.length / 2];
        ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(s);
        return s;
    }

    private static double level(short[] s, int from, int to) {
        double sum = 0;
        for (int i = from * 2; i < to * 2 && i < s.length; i++) sum += (double) s[i] * s[i];
        return 10 * Math.log10(sum / ((to - from) * 2.0) / (32768.0 * 32768) + 1e-12);
    }

    /** Quantos ms o MP4 está depois da prévia, pela altura do som a cada ms. */
    private static int lag(short[] a, short[] b, int from, int to) {
        double[] x = envelope(a, from, to), y = envelope(b, from, to);
        int best = 0;
        double top = Double.NEGATIVE_INFINITY;
        for (int l = -60; l <= 60; l++) {
            double c = 0;
            for (int i = 60; i < x.length - 60; i++) c += x[i] * y[i + l];
            if (c > top) { top = c; best = l; }
        }
        return best;
    }

    private static double[] envelope(short[] s, int from, int to) {
        double[] e = new double[(to - from) / 48];
        double mean = 0;
        for (int i = 0; i < e.length; i++) {
            for (int k = 0; k < 96; k++) { int at = (from + i * 48) * 2 + k; if (at < s.length) e[i] += Math.abs(s[at]); }
            mean += e[i] / e.length;
        }
        for (int i = 0; i < e.length; i++) e[i] -= mean;
        return e;
    }
}
