package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * "Edit drift" do MP4: com muitos trechos que não cabem em quadros inteiros (940 ms a 30 quadros/s), cada trecho
 * guardava um quadro a mais e a imagem ia atrasando em relação ao som a cada corte (40 cortes = ~1 s). Agora cada
 * trecho vai do quadro do seu começo ao do seu fim na régua da timeline inteira: a imagem acaba junto com o som.
 */
class ExportDriftTest {
    @TempDir Path tmp;

    @Test
    void imagemNaoAtrasaComMuitosCortes() throws Exception {
        Path root = Path.of(System.getProperty("newz.root", "."));
        Path dir = tmp.resolve("p");
        Files.createDirectories(dir.resolve("midia"));
        Files.copy(root.resolve("exemplos/corte-simples/midia/clipe-teste.mp4"), dir.resolve("midia/clipe-teste.mp4"));
        Project p = new Project();
        Project.Media m = new Project.Media();
        m.id = "m1"; m.path = "midia/clipe-teste.mp4"; m.durationMs = 12000L;
        p.media.add(m);
        for (int k = 0; k < 40; k++) {
            Project.Clip c = new Project.Clip();
            c.id = "c" + (k + 1); c.mediaId = "m1";
            c.sourceInMs = (k * 1300L) % 10000; c.sourceOutMs = c.sourceInMs + 940;
            p.clips.add(c);
        }
        Map<String, MediaInfo> infos = new HashMap<>();
        infos.put("m1", MediaInfo.probe(dir.resolve("midia/clipe-teste.mp4")));
        int w = 320, h = 180;
        double fps = 30;
        Exporter ex = new Exporter(p, dir, Exporter.Settings.auto());

        // a régua: a soma dos quadros dos trechos é o total da timeline em quadros
        String graph = String.join(" ", ex.buildCommand(infos, w, h, fps, tmp, tmp.resolve("x.mp4"), false));
        long frames = 0;
        java.util.regex.Matcher mt = java.util.regex.Pattern.compile("trim=end_frame=(\\d+)").matcher(graph);
        while (mt.find()) frames += Long.parseLong(mt.group(1));
        long total = new Timeline(p).mainTotalMs();
        assertEquals(Math.round(total * fps / 1000.0), frames, "quadros dos trechos = total da timeline em quadros");

        // e no MP4 de verdade: a imagem acaba junto com o som (antes sobrava ~1 s de imagem)
        Path out = tmp.resolve("drift.mp4");
        List<String> cmd = ex.buildCommand(infos, w, h, fps, tmp, out, false);
        Process pr = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String log = new String(pr.getInputStream().readAllBytes());
        assertEquals(0, pr.waitFor(), log);
        long videoMs = streamMs(out, "v:0"), audioMs = streamMs(out, "a:0");
        assertEquals(total, videoMs, 40, "imagem do MP4 (" + videoMs + " ms) com o tamanho da timeline (" + total + " ms)");
        assertEquals(audioMs, videoMs, 60, "imagem e som do mesmo tamanho");
    }

    /**
     * O de cima só olha o tamanho do arquivo, e o -t do fim esconde o atraso (corta o último trecho). Aqui cada quadro
     * da mídia tem o seu número no brilho: o MP4 tem de mostrar, em todo quadro, o quadro do original que a timeline
     * pede (antes o concat esperava o som exato de cada trecho e a imagem atrasava uns ms a cada corte: ~0,3 s no fim).
     */
    @Test
    void cadaQuadroNoLugarCerto() throws Exception {
        Path dir = tmp.resolve("q");
        Files.createDirectories(dir.resolve("midia"));
        Path src = dir.resolve("midia/numeros.mp4");
        run(Exporter.ffmpeg(), "-v", "error", "-y", "-f", "lavfi", "-i", "color=black:s=64x36:r=30:d=20",
                "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo", "-t", "20",
                "-vf", "geq=lum='40+mod(N\\,40)*4':cb=128:cr=128,format=yuv420p",
                "-c:v", "libx264", "-crf", "8", "-g", "1", "-c:a", "aac", "-shortest", src.toString());
        int[] key = brightness(src); // brilho lido de cada quadro do original (a mesma leitura do MP4)

        Project p = new Project();
        Project.Media m = new Project.Media();
        m.id = "m1"; m.path = "midia/numeros.mp4"; m.durationMs = 20000L;
        p.media.add(m);
        for (int k = 0; k < 40; k++) {
            Project.Clip c = new Project.Clip();
            c.id = "c" + (k + 1); c.mediaId = "m1";
            c.sourceInMs = 500 + (k * 1370L) % 17000; c.sourceOutMs = c.sourceInMs + 940 + (k % 3) * 7;
            p.clips.add(c);
        }
        Map<String, MediaInfo> infos = new HashMap<>();
        infos.put("m1", MediaInfo.probe(src));
        double fps = 30;
        Exporter ex = new Exporter(p, dir, Exporter.Settings.auto());
        Path out = tmp.resolve("numeros-saida.mp4");
        List<String> cmd = ex.buildCommand(infos, 320, 180, fps, tmp, out, false);
        Process pr = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String log = new String(pr.getInputStream().readAllBytes());
        assertEquals(0, pr.waitFor(), log);

        int[] got = brightness(out);
        Timeline tl = new Timeline(p);
        int checked = 0, worst = 0;
        String where = "";
        for (int f = 0; f < got.length; f++) {
            double t = f * 1000 / fps;
            int i = 0;
            while (i + 1 < p.clips.size() && tl.clipStartMs(i + 1) <= t) i++;
            double into = t - tl.clipStartMs(i);
            if (into < 40 || p.clips.get(i).durationMs() - into < 40) continue; // perto do corte: meio quadro de folga
            int want = (int) Math.round((p.clips.get(i).sourceInMs + into) * fps / 1000.0) % 40;
            int best = 0;
            for (int n = 1; n < 40; n++) if (Math.abs(key[n] - got[f]) < Math.abs(key[best] - got[f])) best = n;
            int off = Math.floorMod(best - want + 20, 40) - 20;
            if (Math.abs(off) > Math.abs(worst)) { worst = off; where = "quadro " + f + " (" + p.clips.get(i).id + ")"; }
            checked++;
        }
        assertTrue(checked > 800, "quadros conferidos: " + checked);
        assertTrue(Math.abs(worst) <= 1, "imagem fora do lugar: " + worst + " quadros em " + where);
    }

    /** Brilho médio de cada quadro do vídeo (do 0 em diante), um número por quadro; os 40 primeiros quadros do original dão a chave. */
    private static int[] brightness(Path f) throws Exception {
        Process pr = new ProcessBuilder(Exporter.ffmpeg(), "-v", "error", "-i", f.toString(),
                "-vf", "scale=320:180,format=yuv420p,scale=1:1:flags=area,format=gray", "-f", "rawvideo", "-").start();
        byte[] b = pr.getInputStream().readAllBytes();
        pr.waitFor();
        int[] r = new int[b.length];
        for (int k = 0; k < b.length; k++) r[k] = b[k] & 0xff;
        return r;
    }

    private static void run(String... cmd) throws Exception {
        Process pr = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String log = new String(pr.getInputStream().readAllBytes());
        assertEquals(0, pr.waitFor(), log);
    }

    private static long streamMs(Path f, String stream) throws Exception {
        Process pr = new ProcessBuilder(System.getenv().getOrDefault("NEWZ_FFPROBE", "ffprobe"), "-v", "error", "-select_streams", stream,
                "-show_entries", "stream=duration", "-of", "csv=p=0", f.toString()).redirectErrorStream(true).start();
        String s = new String(pr.getInputStream().readAllBytes()).trim();
        pr.waitFor();
        return Math.round(Double.parseDouble(s.split("\\R")[0]) * 1000);
    }
}
