package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import com.emgn.newzeditor.ui.TextFramesFx;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Vídeo comprido: os pedaços (dois ao mesmo tempo) passam pela memória para um ffmpeg só, que grava o MP4. Todo quadro no
 * lugar certo, música sem emenda, textos e imagens no instante deles, som nivelado e, na pasta de saída, nada além do
 * próprio vídeo, do começo ao fim. O projeto que não dá para dividir (blocos) tem as mesmas garantias.
 */
class ExportPiecesTest {
    static final double FPS = 30;
    static final int CLIPS = 70;
    @TempDir static Path tmp;
    static Path dir;
    static int[] key;

    @BeforeAll
    static void media() throws Exception {
        dir = tmp.resolve("p");
        Files.createDirectories(dir.resolve("midia"));
        // cada quadro tem o seu número no brilho (40 passos); o som é mudo, para sobrar só a música
        ff("-f", "lavfi", "-i", "color=black:s=320x180:r=30:d=20", "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo", "-t", "20",
                "-vf", "geq=lum='40+mod(N\\,40)*4':cb=128:cr=128,format=yuv420p", "-c:v", "libx264", "-crf", "8", "-g", "1", "-c:a", "aac", "-shortest",
                dir.resolve("midia/numeros.mp4").toString());
        ff("-f", "lavfi", "-i", "sine=frequency=300:duration=90:sample_rate=48000", "-ac", "2", dir.resolve("midia/musica.wav").toString());
        ff("-f", "lavfi", "-i", "color=c=red:s=60x60", "-frames:v", "1", dir.resolve("midia/vermelho.png").toString());
        key = brightness(dir.resolve("midia/numeros.mp4"));
    }

    static Project project() {
        Project p = new Project();
        p.output = new Project.Output();
        p.output.width = 320; p.output.height = 180; p.output.fps = FPS;
        p.media.add(media("m1", "midia/numeros.mp4", 20000L));
        p.media.add(media("m2", "midia/musica.wav", 90000L));
        p.media.add(media("m3", "midia/vermelho.png", null));
        for (int k = 0; k < CLIPS; k++) {
            Project.Clip c = new Project.Clip();
            c.id = "c" + (k + 1); c.mediaId = "m1";
            c.sourceInMs = 500 + (k * 1370L) % 17000; c.sourceOutMs = c.sourceInMs + 940 + (k % 3) * 7;
            p.clips.add(c);
        }
        Timeline tl = new Timeline(p);
        Project.Track music = track("t0"), over = track("t9");
        p.tracks.add(0, music);
        p.tracks.add(over);
        music.clips.add(clip("mu", "m2", 0, 0, Math.min(90000, tl.mainTotalMs())));
        // uma imagem por cima do corte em que o pedaço ia acabar (o 20º): o pedaço tem de esperar ela sair
        long seam = tl.clipEndMs(19);
        Project.Clip im = clip("im", "m3", seam - 500, 0, 1000);
        im.transform = new Project.Transform();
        im.transform.x = 0.1; im.transform.y = 0.2; im.transform.scale = 0.2;
        over.clips.add(im);
        return p;
    }

    static Project.Track track(String id) {
        Project.Track t = new Project.Track();
        t.id = id; t.kind = Project.TrackKind.ANY;
        return t;
    }
    static Project.Media media(String id, String path, Long ms) {
        Project.Media m = new Project.Media();
        m.id = id; m.path = path; m.durationMs = ms;
        return m;
    }
    static Project.Clip clip(String id, String media, long at, long in, long out) {
        Project.Clip c = new Project.Clip();
        c.id = id; c.mediaId = media; c.timelineStartMs = at; c.sourceInMs = in; c.sourceOutMs = out;
        return c;
    }

    @Test
    void emPedacos() throws Exception {
        Project p = project();
        List<ExportPieces.Piece> l = ExportPieces.plan(p, Exporter.PIECE_MIN_MS, Exporter.PIECE_MAX_MS, Exporter.PIECE_CLIPS);
        assertTrue(l.size() >= 3, "pedaços: " + l.size());
        assertEquals(20, l.get(0).last(), "a imagem por cima não é cortada na emenda");
        check(p, tmp.resolve("pedacos/v.mp4"));
    }

    @Test
    void emBlocosQuandoNaoDaParaDividir() throws Exception {
        Project p = project();
        // um item por cima do vídeo todo: nenhum corte livre
        Project.Track all = track("t8");
        Project.Clip c = clip("im2", "m3", 0, 0, new Timeline(p).mainTotalMs());
        c.transform = new Project.Transform();
        c.transform.x = 0.9; c.transform.y = 0.2; c.transform.scale = 0.1;
        all.clips.add(c);
        p.tracks.add(all);
        assertEquals(1, ExportPieces.plan(p, Exporter.PIECE_MIN_MS, Exporter.PIECE_MAX_MS, Exporter.PIECE_CLIPS).size());
        check(p, tmp.resolve("blocos/v.mp4"));
    }

    @Test
    void soOAudio() throws Exception {
        Project p = project();
        Path out = tmp.resolve("audio/v.m4a");
        assertEquals(java.util.Set.of("v.m4a", "v.m4a.parcial.m4a"), exportWatching(p, Exporter.Settings.auto().quality(0, true), out));
        long total = new Timeline(p).mainTotalMs();
        assertEquals(total, MediaProbe.ffprobe().durationMs(out).orElseThrow(), 60);
        assertEquals(Exporter.LEVEL_LUFS, Exporter.loudnessOf(out).inputI(), 0.7, "som nivelado");
        assertFalse(MediaInfo.probe(out).hasVideo());
    }

    /** Exporta com o som nivelado, olhando a pasta de saída o tempo todo. Devolve todo nome que apareceu nela. */
    private static java.util.Set<String> exportWatching(Project p, Exporter.Settings s, Path out) throws Exception {
        Files.createDirectories(out.getParent());
        java.util.Set<String> seen = java.util.concurrent.ConcurrentHashMap.newKeySet();
        java.util.concurrent.atomic.AtomicBoolean end = new java.util.concurrent.atomic.AtomicBoolean();
        Thread eye = new Thread(() -> {
            while (!end.get()) {
                look(out.getParent(), seen);
                try { Thread.sleep(5); } catch (InterruptedException e) { return; }
            }
        });
        eye.start();
        double[] last = {0};
        try {
            new Exporter(p, dir, s).withTextFrames(new TextFramesFx()).withLevelSound(true).export(out, MediaProbe.ffprobe(), f -> {
                synchronized (last) { assertTrue(f >= 0 && f <= 1, "barra em " + f); last[0] = f; }
            });
        } finally { end.set(true); eye.join(); }
        look(out.getParent(), seen);
        assertEquals(1.0, last[0], "a barra chega ao fim");
        try (Stream<Path> l = Files.list(dir.resolve(ProjectStore.CACHE_DIR))) {
            assertEquals(List.of(), l.filter(f -> f.getFileName().toString().startsWith(Exporter.WORK_PREFIX)).toList(), "sobrou pasta de trabalho no cache");
        }
        return seen;
    }

    private static void look(Path folder, java.util.Set<String> seen) {
        try (Stream<Path> l = Files.list(folder)) { l.forEach(f -> seen.add(f.getFileName().toString())); } catch (java.io.IOException | java.io.UncheckedIOException ignored) { }
    }

    @Test
    void cancelarParaTudoELimpa() throws Exception {
        Path out = tmp.resolve("cancelado/v.mp4");
        Exporter ex = new Exporter(project(), dir, Exporter.Settings.auto()).withTextFrames(new TextFramesFx());
        IOException[] e = new IOException[1];
        Thread t = new Thread(() -> { try { ex.export(out, MediaProbe.ffprobe(), f -> { if (f > 0.1) ex.cancel(); }); } catch (java.io.IOException x) { e[0] = new IOException(x.getMessage()); } });
        t.start();
        t.join(30_000);
        assertFalse(t.isAlive(), "não parou");
        assertNotNull(e[0]);
        assertEquals("Exportação cancelada.", e[0].getMessage());
        try (Stream<Path> s = Files.list(out.getParent())) { assertEquals(List.of(), s.toList(), "sobrou arquivo de trabalho"); }
    }

    static final class IOException extends Exception { IOException(String m) { super(m); } }

    /** Exporta e confere: total de quadros, cada quadro, a imagem por cima e a música sem buraco nem estalo. */
    private static void check(Project p, Path out) throws Exception {
        long total = new Timeline(p).mainTotalMs();
        assertEquals(java.util.Set.of("v.mp4", "v.mp4.parcial.mp4"), exportWatching(p, Exporter.Settings.auto(), out), "nada além do vídeo na pasta de saída");
        assertEquals(Exporter.LEVEL_LUFS, Exporter.loudnessOf(out).inputI(), 0.7, "som nivelado");
        int[] got = brightness(out);
        assertEquals(Math.round(total * FPS / 1000), got.length, 1, "total de quadros");
        Timeline tl = new Timeline(p);
        int checked = 0, worst = 0, late = 0;
        String where = "";
        for (int f = 0; f < got.length; f++) {
            double t = f * 1000 / FPS;
            int i = 0;
            while (i + 1 < p.clips.size() && tl.clipStartMs(i + 1) <= t) i++;
            double into = t - tl.clipStartMs(i);
            if (into < 40 || p.clips.get(i).durationMs() - into < 40) continue; // perto do corte: meio quadro de folga
            int want = (int) Math.round((p.clips.get(i).sourceInMs + into) * FPS / 1000.0) % 40, best = 0;
            for (int n = 1; n < 40; n++) if (Math.abs(key[n] - got[f]) < Math.abs(key[best] - got[f])) best = n;
            int off = Math.floorMod(best - want + 20, 40) - 20;
            if (Math.abs(off) > Math.abs(worst)) { worst = off; where = "quadro " + f + " (" + p.clips.get(i).id + ")"; }
            if (f > got.length - 200 && off != 0) late++;
            checked++;
        }
        assertTrue(checked > 1700, "quadros conferidos: " + checked);
        assertTrue(Math.abs(worst) <= 1, "imagem fora do lugar: " + worst + " quadros em " + where);

        // a imagem por cima (vermelha, em cima à esquerda) aparece só no tempo dela
        long seam = tl.clipEndMs(19);
        assertTrue(red(out, seam - 300) && red(out, seam + 300), "a imagem por cima sumiu");
        assertFalse(red(out, seam - 700) || red(out, seam + 700), "a imagem por cima ficou na hora errada");

        // música: um tom puro do começo ao fim; em cada janela de 5 ms o volume é o mesmo e a onda não salta
        byte[] pcm = ff("-i", out.toString(), "-vn", "-ac", "1", "-ar", "48000", "-f", "s16le", "-");
        ByteBuffer b = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        int n = pcm.length / 2;
        assertEquals(total * 48L, n, 48 * 60, "som do tamanho da montagem");
        int peak = 0, jump = 0, jumpAt = 0;
        for (int i = 48000; i < n - 9600; i++) {
            peak = Math.max(peak, Math.abs(b.getShort(i * 2)));
            int d = Math.abs(b.getShort(i * 2) - b.getShort(i * 2 - 2));
            if (d > jump) { jump = d; jumpAt = i; }
        }
        double smooth = peak * 2 * Math.PI * 300 / 48000; // o maior passo de uma onda de 300 Hz
        assertTrue(jump < smooth * 1.35, "estalo na música em " + jumpAt / 48 + " ms: salto de " + jump + " (normal " + Math.round(smooth) + ")");
        for (int w = 48000; w + 480 < n - 9600; w += 480) { // 10 ms = 3 voltas da onda
            int top = 0;
            for (int i = w; i < w + 480; i++) top = Math.max(top, Math.abs(b.getShort(i * 2)));
            assertTrue(top > peak * 0.8, "buraco na música em " + w / 48 + " ms");
        }
    }

    private static boolean red(Path f, long ms) throws Exception {
        byte[] px = ff("-ss", String.valueOf(ms / 1000.0), "-i", f.toString(), "-frames:v", "1", "-vf", "crop=8:8:28:32,scale=1:1:flags=area", "-f", "rawvideo", "-pix_fmt", "rgb24", "-");
        return (px[0] & 0xff) > 150 && (px[1] & 0xff) < 90;
    }

    /** Brilho do canto de baixo à direita de cada quadro (longe da imagem por cima). */
    private static int[] brightness(Path f) throws Exception {
        byte[] b = ff("-i", f.toString(), "-vf", "crop=100:60:200:110,format=yuv420p,scale=1:1:flags=area,format=gray", "-f", "rawvideo", "-");
        int[] r = new int[b.length];
        for (int k = 0; k < b.length; k++) r[k] = b[k] & 0xff;
        return r;
    }

    private static byte[] ff(String... args) throws Exception {
        List<String> cmd = new java.util.ArrayList<>(List.of(Exporter.ffmpeg(), "-v", "error", "-y"));
        cmd.addAll(List.of(args));
        Process pr = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        byte[] out = pr.getInputStream().readAllBytes();
        assertEquals(0, pr.waitFor(), String.join(" ", cmd));
        return out;
    }
}
