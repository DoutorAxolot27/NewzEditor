package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** "Abaixar quando alguém fala" (v15): acha a fala, e a música desce igual na prévia e no MP4. */
class SpeechDuckTest {
    @TempDir Path dir;

    /** Voz de mentira: tom de 110 a 170 Hz que sobe e desce, com harmônicos, em sílabas (4 por segundo), só nestes instantes; por baixo, um chiado baixo. */
    private static final String VOICE = "(between(t,2,4)+between(t,8,9.5))*(0.35+0.65*pow(sin(PI*4*t),2))*(0.22*sin((2*PI*140*t+20*sin(2*PI*1.5*t)))+0.16*sin(2*(2*PI*140*t+20*sin(2*PI*1.5*t)))+0.12*sin(3*(2*PI*140*t+20*sin(2*PI*1.5*t)))+0.08*sin(5*(2*PI*140*t+20*sin(2*PI*1.5*t))))+0.004*(random(0)-0.5)";

    private void ff(String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y"));
        cmd.addAll(List.of(args));
        assertEquals(0, new ProcessBuilder(cmd).directory(dir.toFile()).inheritIO().start().waitFor(), String.join(" ", args));
    }

    private void video(String name, String sound, int secs) throws Exception {
        ff("-f", "lavfi", "-i", "color=0x204060:s=320x180:r=30:d=" + secs, "-f", "lavfi", "-i", "aevalsrc=" + sound.replace(",", "\\,") + ":s=48000:d=" + secs, "-c:v", "libx264", "-preset", "ultrafast", "-c:a", "aac", "-b:a", "192k", name);
    }

    private static String spans(List<long[]> l) { return l.stream().map(s -> s[0] + "-" + s[1]).toList().toString(); }

    @Test
    void achaAFalaENaoOBarulho() throws Exception {
        video("fala.mp4", VOICE, 12);
        List<long[]> s = SpeechDuck.spans(dir.resolve("fala.mp4"), dir, false);
        assertEquals(2, s.size(), spans(s));
        long[][] want = {{2000, 4000}, {8000, 9500}};
        for (int i = 0; i < 2; i++) {
            assertEquals(want[i][0], s.get(i)[0], 200, spans(s));
            assertEquals(want[i][1], s.get(i)[1], 260, spans(s));
        }
        assertEquals(spans(s), spans(SpeechDuck.cached(dir.resolve("fala.mp4"), dir)), "fica guardado");
        // vento e batidas: som forte sem tom
        video("vento.mp4", "(0.05+0.4*between(mod(t,3),1,1.3))*(random(0)-0.5)", 12);
        assertEquals("[]", spans(SpeechDuck.spans(dir.resolve("vento.mp4"), dir, false)), "chiado e batida não são fala");
        // piano: notas com tom, paradas
        video("piano.mp4", "0.1*exp(-1.2*mod(t,2))*(sin(2*PI*262*t)+sin(2*PI*330*t)+sin(2*PI*392*t))+0.1*exp(-3*mod(t,0.5))*sin(2*PI*(220+110*mod(floor(t*2),3))*t)+0.01*(random(0)-0.5)", 12);
        assertEquals("[]", spans(SpeechDuck.spans(dir.resolve("piano.mp4"), dir, false)), "nota de piano não é fala");
        // efeito sonoro curto com tom (buzina)
        ff("-f", "lavfi", "-i", "sine=f=300:d=1", "buzina.wav");
        assertEquals("[]", spans(SpeechDuck.spans(dir.resolve("buzina.wav"), dir, false)), "efeito curto não é fala");
    }

    /** A altura (RMS) do que está acima de 4 kHz, onde só a música deste teste soa, a cada 50 ms. */
    private double[] music(ShortBuffer s, int rate) {
        double[] out = new double[s.limit() / 2 / (rate / 20)];
        double y1 = 0, y2 = 0, x1 = 0, x2 = 0; // passa-altas de 2ª ordem, duas vezes, em 4 kHz
        double w = 2 * Math.PI * 4000 / rate, a = Math.sin(w) / Math.sqrt(2), c = Math.cos(w), a0 = 1 + a;
        double[] v = new double[s.limit() / 2];
        for (int i = 0; i < v.length; i++) v[i] = s.get(i * 2);
        for (int pass = 0; pass < 3; pass++) {
            y1 = y2 = x1 = x2 = 0;
            for (int i = 0; i < v.length; i++) {
                double x = v[i], y = ((1 + c) / 2 * x - (1 + c) * x1 + (1 + c) / 2 * x2 + 2 * c * y1 - (1 - a) * y2) / a0;
                x2 = x1; x1 = x; y2 = y1; y1 = y; v[i] = y;
            }
        }
        int n = rate / 20;
        for (int k = 0; k < out.length; k++) { double e = 0; for (int i = k * n; i < (k + 1) * n; i++) e += v[i] * v[i]; out[k] = Math.sqrt(e / n); }
        return out;
    }

    private Project project(String clips) {
        List<Problem> pr = new ArrayList<>();
        Project p = ProjectFile.parse("""
            {"format":"newzeditor-project","formatVersion":15,"timeUnit":"ms",
             "media":[{"id":"m1","path":"fala.mp4"},{"id":"m2","path":"musica.wav"}],
             "tracks":[{"id":"a1","kind":"any","clips":[%s]},
                       {"id":"v1","kind":"video","main":true,"clips":[{"id":"c1","mediaId":"m1","sourceInMs":500,"sourceOutMs":6500},{"id":"c2","mediaId":"m1","sourceInMs":6500,"sourceOutMs":11500,"speed":2}]}],
             "captions":[]}""".formatted(clips), pr);
        assertTrue(pr.isEmpty(), pr.toString());
        return p;
    }

    @Test
    void aMusicaDesceIgualNaPreviaENoMp4() throws Exception {
        video("fala.mp4", VOICE, 12);
        ff("-f", "lavfi", "-i", "sine=f=9000:d=20:r=48000,volume=0.5,aformat=channel_layouts=stereo", "musica.wav");
        Project p = project("{\"id\":\"s1\",\"mediaId\":\"m2\",\"timelineStartMs\":300,\"sourceInMs\":0,\"sourceOutMs\":8000,\"duck\":14,\"fadeInMs\":500}");
        Path out = dir.resolve("saida.mp4");
        new Exporter(p, dir, new Exporter.Settings(320, 180, 30, 28, "ultrafast", 0, false, "cpu", false)).withLevelSound(false).export(out, MediaProbe.ffprobe(), x -> { });
        ff("-i", out.toString(), "-ac", "2", "-ar", "48000", "-f", "s16le", "saida.pcm");
        ShortBuffer mp4 = ByteBuffer.wrap(Files.readAllBytes(dir.resolve("saida.pcm"))).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        double[] file = music(mp4, 48000), preview;
        Map<String, SpeechDuck.Envelope> curves = SpeechDuck.envelopes(SpeechDuck.plan(p, dir), f -> SpeechDuck.cached(f, dir.resolve(ProjectStore.CACHE_DIR)));
        SpeechDuck.Envelope curve = curves.get("s1");
        assertNotNull(curve, "achou a fala");
        try (AudioEngine e = new AudioEngine()) {
            e.setProject(p, dir, Set.of());
            for (int i = 0; i < 200 && (e.pendingCount() > 0 || e.listening()); i++) Thread.sleep(50);
            preview = music(ShortBuffer.wrap(e.render(0, 8500)), 48000);
        }
        double full = file[(int) (1100 / 50)];
        int low = 0, up = 0;
        for (int k = 20; k < 164; k++) {
            double ms = k * 50 + 25, want = 20 * Math.log10(p.clip("s1").fadeGain((long) ms - 300) * curve.gain(ms - 300));
            double a = 20 * Math.log10(file[k] / full), b = 20 * Math.log10(preview[k] / full);
            assertEquals(want, a, 0.8, "MP4 em " + ms + " ms");
            assertEquals(a, b, 0.8, "prévia x MP4 em " + ms + " ms");
            if (want < -13.9) low++;
            if (want > -0.1) up++;
        }
        // na timeline: fala de 1,5 a 3,5 s; a 2ª, no dobro da velocidade, de 6,75 a 7,5 s
        assertEquals(-14, 20 * Math.log10(curve.gain(1500 - 300)), 0.01, "já está baixa quando a fala começa");
        assertEquals(0, 20 * Math.log10(curve.gain(5200 - 300)), 0.01, "e volta na pausa");
        assertTrue(low > 40 && up > 40, "conferidos os dois: " + low + " baixos e " + up + " normais");
    }

    @Test
    void semAlguemFalandoNadaMuda() throws Exception {
        video("fala.mp4", VOICE, 12);
        ff("-f", "lavfi", "-i", "sine=f=9000:d=20:r=48000", "musica.wav");
        Project p = project("{\"id\":\"s1\",\"mediaId\":\"m2\",\"timelineStartMs\":0,\"sourceInMs\":0,\"sourceOutMs\":8000,\"duck\":14}");
        p.main.muted = true;
        assertTrue(SpeechDuck.envelopes(SpeechDuck.plan(p, dir), f -> { try { return SpeechDuck.spans(f, dir, false); } catch (java.io.IOException e) { throw new RuntimeException(e); } }).isEmpty(), "a principal muda não conta como fala");
    }
}
