package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Vídeos que quebram outros editores (achados nas listas de defeitos do Concat, Shotcut e OpenShot): fundo transparente,
 * quadros variáveis, celular de lado e imagem que começa depois do som. A cópia leve da prévia, o leitor de quadros e o
 * MP4 têm de mostrar a mesma coisa que o arquivo. Nos vídeos de barras, cada quadro traz o seu número escrito na imagem.
 */
class OddMediaTest {
    private static final int BARS = 11;
    @TempDir static Path tmp;

    @BeforeAll
    static void media() throws Exception {
        String bars = "geq=lum='if(mod(floor(N/pow(2,floor(X/2))),2),235,16)':cb=128:cr=128,scale=704:396:flags=neighbor,format=yuv420p";
        String red = "color=c=black@0:s=320x180:r=30:d=2,format=rgba,drawbox=x=110:y=40:w=100:h=100:color=red@1:t=fill:replace=1";
        run("-f", "lavfi", "-i", "color=c=blue:s=320x180:r=30:d=2", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", file("azul.mp4"));
        run("-f", "lavfi", "-i", red, "-c:v", "libvpx-vp9", "-deadline", "realtime", "-pix_fmt", "yuva420p", file("vp9.webm"));
        run("-f", "lavfi", "-i", red, "-c:v", "libvpx", "-deadline", "realtime", "-auto-alt-ref", "0", "-pix_fmt", "yuva420p", file("vp8.webm"));
        run("-f", "lavfi", "-i", red, "-c:v", "prores_ks", "-profile:v", "4444", "-pix_fmt", "yuva444p10le", file("prores.mov"));
        run("-f", "lavfi", "-i", red, "-c:v", "qtrle", file("rle.mov"));
        run("-f", "lavfi", "-i", "color=c=black:s=22x12:r=30:d=12", "-f", "lavfi", "-i", "sine=300:d=12",
                "-vf", bars + ",select='not(between(t,4,8)*mod(n,3))'", "-fps_mode", "vfr", "-c:v", "libx264", "-preset", "ultrafast", "-c:a", "aac", file("variavel.mp4"));
        run("-f", "lavfi", "-i", "testsrc2=s=640x360:r=30:d=2", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", file("deitado.mp4"));
        run("-display_rotation", "90", "-i", file("deitado.mp4"), "-c", "copy", file("celular.mp4"));
        run("-itsoffset", "0.5", "-i", file("variavel.mp4"), "-i", file("variavel.mp4"), "-map", "0:v", "-map", "1:a", "-c", "copy", file("atrasado.mp4"));
    }

    private static String file(String n) { return tmp.resolve(n).toString(); }

    private static void run(String... args) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String log = new String(p.getInputStream().readAllBytes());
        assertEquals(0, p.waitFor(), log);
    }

    /** Faz a cópia leve como o editor faz (sem a placa de vídeo) e devolve o caminho dela. */
    private static Path copy(String name) throws Exception {
        Path original = tmp.resolve(name);
        VideoTraits a = VideoTraits.of(original);
        Path out = tmp.resolve(name + (a.alpha() ? VideoTraits.COPY_SUFFIX : ".copia.mp4"));
        List<String> cmd = PreviewCopies.command(original, out, false, a);
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String log = new String(p.getInputStream().readAllBytes());
        assertEquals(0, p.waitFor(), log);
        return out;
    }

    private static FrameReader.Still at(Path f, long ms) {
        FrameReader.Still s = FrameReader.still(f, ms, 704, "", () -> false);
        assertNotNull(s, "sem imagem em " + ms + " ms de " + f.getFileName());
        return s;
    }

    private static int[] pixel(FrameReader.Still s, double x, double y) {
        int i = ((int) (y * s.height()) * s.width() + (int) (x * s.width())) * 4;
        return new int[]{s.bgra()[i + 2] & 255, s.bgra()[i + 1] & 255, s.bgra()[i] & 255, s.bgra()[i + 3] & 255};
    }

    private static int bars(FrameReader.Still s) {
        int v = 0;
        for (int i = 0; i < BARS; i++) if (pixel(s, (i + 0.5) / BARS, 0.5)[1] > 128) v |= 1 << i;
        return v;
    }

    @Test
    void videoComFundoTransparenteContinuaTransparente() throws Exception {
        for (String n : List.of("vp9.webm", "vp8.webm", "prores.mov", "rle.mov")) {
            assertTrue(VideoTraits.of(tmp.resolve(n)).alpha(), n);
            for (Path f : List.of(tmp.resolve(n), copy(n))) {
                FrameReader.Still s = at(f, 1000);
                int[] corner = pixel(s, 0.1, 0.5), middle = pixel(s, 0.5, 0.5);
                assertEquals(180, s.height(), f.getFileName() + ": o tamanho é o da imagem, sem a máscara");
                assertTrue(corner[3] < 8, f.getFileName() + ": o fundo é transparente: " + corner[3]);
                assertTrue(middle[3] > 247 && middle[0] > 200 && middle[1] < 60, f.getFileName() + ": o desenho continua vermelho e cheio");
            }
        }
        assertFalse(VideoTraits.of(tmp.resolve("azul.mp4")).alpha());
        assertTrue(VideoTraits.of(tmp.resolve("azul.mp4")).steady());
    }

    @Test
    void noMp4OFundoTransparenteMostraAPrincipal() throws Exception {
        for (String n : List.of("vp9.webm", "vp8.webm", "prores.mov")) {
            Project p = project("azul.mp4", 2000);
            Project.Media m = new Project.Media();
            m.id = "m2"; m.path = n; m.durationMs = 2000L;
            p.media.add(m);
            Project.Track t = new Project.Track();
            t.id = "f2"; t.kind = Project.TrackKind.ANY;
            Project.Clip c = clip("c2", "m2", 0, 2000);
            c.timelineStartMs = 0L;
            t.clips.add(c);
            p.tracks.add(t);
            FrameReader.Still s = at(export(p, n + ".mp4"), 1000);
            int[] corner = pixel(s, 0.1, 0.5), middle = pixel(s, 0.5, 0.5);
            assertTrue(corner[2] > 200 && corner[0] < 60, n + ": em volta aparece o azul da principal, não preto");
            assertTrue(middle[0] > 200 && middle[2] < 60, n + ": no meio, o desenho vermelho");
        }
    }

    @Test
    void quadrosVariaveisEImagemAtrasadaFicamNoTempoCerto() throws Exception {
        for (String n : List.of("variavel.mp4", "atrasado.mp4")) {
            long shift = n.startsWith("a") ? 500 : 0;
            Path copy = copy(n), mp4 = export(project(n, 11000), n + ".final.mp4");
            // um corte bem no meio de um "buraco" entre dois quadros: a imagem do trecho não pode adiantar
            Project cut = project(n, 11000);
            cut.clips.clear();
            cut.clips.add(clip("c1", "m1", 6010, 7510));
            cut.clips.add(clip("c2", "m1", 9010, 10010));
            Path cutMp4 = export(cut, n + ".corte.mp4");
            for (long ms : new long[]{0, 300, 1000, 1400, 1600, 2400}) {
                long src = ms < 1500 ? 6010 + ms : 9010 + ms - 1500;
                int got = bars(at(cutMp4, ms));
                long want = Math.round((src - shift) * 30 / 1000.0);
                assertTrue(Math.abs(got - want) <= 2, n + " cortado, em " + ms + " ms: quadro " + got + ", devia ser " + want);
            }
            for (long ms : new long[]{1000, 3900, 4500, 6010, 7900, 9000, 10800}) {
                long want = Math.round((ms - shift) * 30 / 1000.0);
                for (Path f : List.of(tmp.resolve(n), copy, mp4)) {
                    int got = bars(at(f, ms));
                    assertTrue(Math.abs(got - want) <= 2, f.getFileName() + " em " + ms + " ms: quadro " + got + ", devia ser " + want);
                }
            }
        }
    }

    @Test
    void videoDeCelularDeLadoFicaEmPe() throws Exception {
        MediaInfo i = MediaInfo.probe(tmp.resolve("celular.mp4"));
        assertEquals("360x640", i.width() + "x" + i.height(), "o tamanho já conta o giro");
        for (Path f : List.of(tmp.resolve("celular.mp4"), copy("celular.mp4"), export(project("celular.mp4", 2000), "celular.final.mp4"))) {
            FrameReader.Still s = at(f, 1000);
            assertTrue(s.height() > s.width(), f.getFileName() + " saiu " + s.width() + "x" + s.height());
        }
    }

    private static Project.Clip clip(String id, String media, long in, long out) {
        Project.Clip c = new Project.Clip();
        c.id = id; c.mediaId = media; c.sourceInMs = in; c.sourceOutMs = out;
        return c;
    }

    private static Project project(String media, long ms) {
        Project p = new Project();
        p.title = "teste";
        Project.Media m = new Project.Media();
        m.id = "m1"; m.path = media; m.durationMs = ms;
        p.media.add(m);
        p.clips.add(clip("c1", "m1", 0, ms));
        return p;
    }

    private static Path export(Project p, String name) throws Exception {
        Path out = tmp.resolve("saida").resolve(name);
        java.nio.file.Files.createDirectories(out.getParent());
        new Exporter(p, tmp, Exporter.Settings.auto()).export(out, MediaProbe.ffprobe(), f -> { });
        return out;
    }
}
