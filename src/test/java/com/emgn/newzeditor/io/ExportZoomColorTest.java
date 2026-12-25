package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** O MP4 de verdade com o zoom e a cor do vídeo todo (v15), e sem piscar entre dois itens colados por cima. */
class ExportZoomColorTest {
    @TempDir Path dir;

    private void ff(String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).directory(dir.toFile()).inheritIO().start();
        assertEquals(0, p.waitFor(), String.join(" ", args));
    }

    private Path export(Project p, String name) throws Exception {
        Path out = dir.resolve(name);
        new Exporter(p, dir, new Exporter.Settings(640, 360, 30, 12, "ultrafast", 0, false, "cpu", false)).export(out, MediaProbe.ffprobe(), x -> { });
        return out;
    }

    /** Os quadros do vídeo em cinza ou cor. */
    private List<BufferedImage> frames(Path video) throws Exception {
        Path d = Files.createTempDirectory(dir, "quadros");
        ff("-i", video.toString(), d.resolve("%04d.png").toString());
        List<BufferedImage> out = new ArrayList<>();
        try (var s = Files.list(d)) { for (Path f : s.sorted().toList()) out.add(javax.imageio.ImageIO.read(f.toFile())); }
        return out;
    }

    private static int red(BufferedImage i, int x, int y) { return i.getRGB(x, y) >> 16 & 255; }
    private static int green(BufferedImage i, int x, int y) { return i.getRGB(x, y) >> 8 & 255; }

    private static Project project(String tracks, String root) {
        List<com.emgn.newzeditor.model.Problem> pr = new ArrayList<>();
        StringBuilder media = new StringBuilder();
        String[][] all = {{"m1", "regua.mp4"}, {"m2", "verde.mp4"}, {"m3", "vermelho.png"}};
        for (String[] m : all) if (tracks.contains("\"" + m[0] + "\"")) media.append(media.isEmpty() ? "" : ",").append("{\"id\":\"" + m[0] + "\",\"path\":\"" + m[1] + "\"}");
        Project p = ProjectFile.parse("""
            {"format":"newzeditor-project","formatVersion":15,"timeUnit":"ms"%s,
             "media":[%s],
             "tracks":[%s],"captions":[]}""".formatted(root, media, tracks), pr);
        assertTrue(pr.isEmpty(), pr.toString());
        return p;
    }

    /** Degradê da esquerda (preto) para a direita (branco): o brilho diz que ponto da imagem está ali. */
    private void ramp() throws Exception { ff("-f", "lavfi", "-i", "color=black:s=640x360:r=30:d=4,format=gray,geq=lum='16+X*219/640'", "-crf", "8", "-pix_fmt", "yuv420p", "regua.mp4"); }

    @Test
    void zoomDoMp4SegueAConta() throws Exception {
        ramp();
        String zoom = "\"zooms\":[{\"fromMs\":500,\"toMs\":3000,\"scale\":2,\"x\":0.7,\"inMs\":600,\"outMs\":400}]";
        Project p = project("{\"id\":\"v1\",\"kind\":\"video\",\"main\":true,\"clips\":[{\"id\":\"c1\",\"mediaId\":\"m1\",\"sourceInMs\":0,\"sourceOutMs\":1500," + zoom + "},"
                + "{\"id\":\"c2\",\"mediaId\":\"m1\",\"sourceInMs\":1500,\"sourceOutMs\":3600," + zoom + "}]}", "");
        List<BufferedImage> f = frames(export(p, "zoom.mp4"));
        int plain = 0, moved = 0;
        for (int k = 0; k < 108; k += 3) {
            double ms = k * 1000 / 30.0;
            Project.Clip c = p.clip(ms < 1500 ? "c1" : "c2");
            double[] z = c.zoomAt(ms < 1500 ? ms : ms - 1500);
            for (int x : new int[]{40, 320, 600}) {
                double at = z == null ? x / 640.0 : z[1] + x / 640.0 / z[0];
                assertEquals(16 + at * 219, red(f.get(k), x, 180), 4, "quadro " + k + ", ponto " + x);
            }
            if (z == null) plain++; else moved++;
        }
        assertTrue(plain > 5 && moved > 15, "os dois casos foram conferidos: " + plain + " e " + moved);
    }

    @Test
    void doisItensColadosPorCimaNaoPiscam() throws Exception {
        ff("-f", "lavfi", "-i", "color=0x00c000:s=640x360:r=30:d=4", "-pix_fmt", "yuv420p", "verde.mp4");
        ff("-f", "lavfi", "-i", "color=0xe00000:s=640x360:r=30:d=4", "-pix_fmt", "yuv420p", "regua.mp4");
        ff("-f", "lavfi", "-i", "color=0xe00000:s=640x360", "-frames:v", "1", "vermelho.png");
        for (String media : new String[]{"m1", "m3"}) {
            StringBuilder clips = new StringBuilder();
            long at = 0;
            for (int i = 0; i < 9; i++) { // emendas fora da grade de quadros
                long len = 211 + 17 * i;
                clips.append(i > 0 ? "," : "").append("{\"id\":\"x").append(i).append("\",\"mediaId\":\"").append(media).append("\",\"timelineStartMs\":").append(at)
                     .append(",\"sourceInMs\":").append(media.equals("m1") ? 100 * i + 7 : 0).append(",\"sourceOutMs\":").append((media.equals("m1") ? 100 * i + 7 : 0) + len).append("}");
                at += len;
            }
            Project p = project("{\"id\":\"v1\",\"kind\":\"video\",\"main\":true,\"clips\":[{\"id\":\"c1\",\"mediaId\":\"m2\",\"sourceInMs\":0,\"sourceOutMs\":3500}]},"
                    + "{\"id\":\"t2\",\"kind\":\"any\",\"clips\":[" + clips + "]}", "");
            List<BufferedImage> f = frames(export(p, media + ".mp4"));
            List<Integer> flashes = new ArrayList<>();
            for (int k = 0; k * 1000 / 30.0 < at - 0.01; k++) if (green(f.get(k), 320, 180) > 90) flashes.add(k);
            assertEquals(List.of(), flashes, "quadros em que o vídeo de baixo apareceu (" + media + ")");
            assertTrue(green(f.get((int) (at * 30 / 1000) + 2), 320, 180) > 90, "depois do último, ele sai da tela");
        }
    }

    @Test
    void corDoVideoTodoChegaNoMp4ENoZoomPorCima() throws Exception {
        ff("-f", "lavfi", "-i", "color=0xc04040:s=640x360:r=30:d=4", "-pix_fmt", "yuv420p", "regua.mp4");
        ff("-f", "lavfi", "-i", "color=0x00c000:s=640x360:r=30:d=4", "-pix_fmt", "yuv420p", "verde.mp4");
        Project p = project("{\"id\":\"v1\",\"kind\":\"video\",\"main\":true,\"clips\":[{\"id\":\"c1\",\"mediaId\":\"m1\",\"sourceInMs\":0,\"sourceOutMs\":1000},"
                + "{\"id\":\"c2\",\"mediaId\":\"m1\",\"sourceInMs\":1000,\"sourceOutMs\":2000,\"skipVideoColor\":true}]},"
                + "{\"id\":\"t2\",\"kind\":\"any\",\"clips\":[{\"id\":\"z\",\"mediaId\":\"m1\",\"timelineStartMs\":0,\"sourceInMs\":0,\"sourceOutMs\":2000,\"transform\":{\"scale\":0.3,\"x\":0.2}},"
                + "{\"id\":\"w\",\"mediaId\":\"m2\",\"timelineStartMs\":2000,\"sourceInMs\":0,\"sourceOutMs\":10}]}", ",\"color\":{\"saturation\":-100}");
        List<BufferedImage> f = frames(export(p, "cor.mp4"));
        assertTrue(Math.abs(red(f.get(10), 500, 180) - green(f.get(10), 500, 180)) < 8, "o trecho da principal ficou cinza");
        assertTrue(Math.abs(red(f.get(40), 128, 180) - green(f.get(40), 128, 180)) < 8, "o zoom por cima também");
        assertTrue(red(f.get(40), 500, 180) - green(f.get(40), 500, 180) > 90, "o trecho que não usa a cor do vídeo ficou como era");
    }
}
