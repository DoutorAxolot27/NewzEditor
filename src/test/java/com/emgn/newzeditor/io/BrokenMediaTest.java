package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Mídia com defeito. Defeito pequeno (a imagem abre, mas o ffprobe dá um aviso): exporta normal. Mídia que não abre:
 * o validar e a exportação dizem qual arquivo é, sem travar e sem impedir de salvar.
 */
class BrokenMediaTest {
    @TempDir static Path tmp;

    @BeforeAll
    static void media() throws Exception {
        run("-f", "lavfi", "-i", "color=c=blue:s=320x180:r=30:d=2", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", file("azul.mp4"));
        run("-f", "lavfi", "-i", "color=c=blue:s=64x36:r=30:d=30", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", file("longo.mp4"));
        run("-f", "lavfi", "-i", "color=c=red:s=160x90", "-frames:v", "1", "-lossless", "1", file("vermelho.webp"));
        run("-f", "lavfi", "-i", "testsrc2=s=320x180", "-frames:v", "1", file("boa.png"));
        Files.write(tmp.resolve("logo.png"), badExif(Files.readAllBytes(tmp.resolve("vermelho.webp")), 160, 90));
        byte[] good = Files.readAllBytes(tmp.resolve("boa.png"));
        Files.write(tmp.resolve("cortada.png"), Arrays.copyOf(good, good.length / 5));
        Files.write(tmp.resolve("quase.png"), Arrays.copyOf(good, good.length * 9 / 10)); // o começo diz o tamanho certo
        run("-f", "lavfi", "-i", "sine=d=1", "-f", "mp3", file("som.png"));
        Files.writeString(tmp.resolve("texto.png"), "isto nao e uma imagem");
        Files.write(tmp.resolve("vazia.png"), new byte[0]);
    }

    /** O mesmo WebP, com um bloco EXIF que não faz sentido (como o da logo que derrubava a exportação). */
    private static byte[] badExif(byte[] webp, int w, int h) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write("WEBP".getBytes(StandardCharsets.US_ASCII));
        body.write("VP8X".getBytes(StandardCharsets.US_ASCII));
        ByteBuffer x = ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN).putInt(10).putInt(0x08); // 0x08 = tem EXIF
        for (int v : new int[]{w - 1, h - 1}) x.put((byte) v).put((byte) (v >> 8)).put((byte) (v >> 16));
        body.write(x.array());
        int from = 12; // depois de "RIFF" + tamanho + "WEBP"
        if (new String(webp, 12, 4, StandardCharsets.US_ASCII).equals("VP8X")) from += 18;
        body.write(webp, from, webp.length - from);
        body.write("EXIF".getBytes(StandardCharsets.US_ASCII));
        body.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(16).array());
        body.write("lixo-lixo-lixo--".getBytes(StandardCharsets.US_ASCII));
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        all.write("RIFF".getBytes(StandardCharsets.US_ASCII));
        all.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(body.size()).array());
        all.write(body.toByteArray());
        return all.toByteArray();
    }

    private static String file(String n) { return tmp.resolve(n).toString(); }

    private static void run(String... args) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String log = new String(p.getInputStream().readAllBytes());
        assertEquals(0, p.waitFor(), log);
    }

    private static String ffprobe() {
        String env = System.getenv("NEWZ_FFPROBE");
        return env == null || env.isBlank() ? "ffprobe" : env;
    }

    /** Vídeo azul de 2 s com a imagem por cima (ou só na biblioteca, sem uso). */
    private static Project project(String image, boolean used) {
        Project p = new Project();
        p.title = "teste";
        Project.Media v = new Project.Media(), i = new Project.Media();
        v.id = "m1"; v.path = "azul.mp4"; v.durationMs = 2000L;
        i.id = "m2"; i.path = image;
        p.media.addAll(List.of(v, i));
        Project.Clip c = new Project.Clip();
        c.id = "c1"; c.mediaId = "m1"; c.sourceInMs = 0; c.sourceOutMs = 2000;
        p.clips.add(c);
        if (!used) return p;
        Project.Clip o = new Project.Clip();
        o.id = "c2"; o.mediaId = "m2"; o.sourceInMs = 0; o.sourceOutMs = 2000; o.timelineStartMs = 0L;
        Project.Track t = new Project.Track();
        t.id = "f2"; t.kind = Project.TrackKind.ANY;
        t.clips.add(o);
        p.tracks.add(t);
        return p;
    }

    private static Path export(Project p, String name) throws IOException {
        Path out = tmp.resolve("saida").resolve(name);
        Files.createDirectories(out.getParent());
        new Exporter(p, tmp, Exporter.Settings.auto()).export(out, MediaProbe.ffprobe(), f -> { });
        return out;
    }

    @Test
    void imagemComAvisoExportaEAparece() throws Exception {
        MediaInfo.Answer a = MediaInfo.ask(List.of(ffprobe(), "-v", "error", "-show_entries", "stream=width", "-of", "json", file("logo.png")));
        assertEquals(0, a.exit());
        assertFalse(a.warning().isEmpty(), "a imagem deste teste tem de dar um aviso no ffprobe");
        assertEquals(160, MediaInfo.probe(tmp.resolve("logo.png")).width());

        Project p = project("logo.png", true);
        assertEquals(List.of(), ProjectValidator.validate(p, tmp, MediaProbe.ffprobe()));
        FrameReader.Still s = FrameReader.still(export(p, "logo.mp4"), 1000, 320, "", () -> false);
        assertNotNull(s);
        int i = (s.height() / 2 * s.width() + s.width() / 2) * 4;
        assertTrue((s.bgra()[i + 2] & 255) > 180 && (s.bgra()[i] & 255) < 80, "a imagem vermelha aparece por cima do vídeo azul");
    }

    @Test
    void muitosAvisosNaoTravamALeitura() throws Exception {
        List<String> cmd = List.of(ffprobe(), "-v", "trace", "-count_frames", "-show_entries", "stream=width", "-of", "json", file("longo.mp4"));
        // cabe mais no aviso do que no cano do Windows ou do Linux: quem não lesse os avisos ficaria esperando para sempre
        Path log = tmp.resolve("avisos.txt");
        assertEquals(0, new ProcessBuilder(cmd).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(log.toFile()).start().waitFor());
        assertTrue(Files.size(log) > 70_000, "poucos avisos para provar alguma coisa: " + Files.size(log));
        MediaInfo.Answer a = assertTimeoutPreemptively(Duration.ofSeconds(15), () -> MediaInfo.ask(cmd));
        assertEquals(0, a.exit());
        assertEquals(64, com.google.gson.JsonParser.parseString(a.out()).getAsJsonObject().getAsJsonArray("streams").get(0).getAsJsonObject().get("width").getAsInt());
    }

    @Test
    void midiaQueNaoAbreDizQualE() throws Exception {
        for (String n : List.of("cortada.png", "quase.png", "texto.png", "vazia.png", "som.png")) {
            IOException e = assertThrows(MediaInfo.Unreadable.class, () -> MediaInfo.probe(tmp.resolve(n)));
            assertTrue(e.getMessage().contains(n), e.getMessage());

            Project p = project(n, true);
            List<Problem> found = ProjectValidator.validate(p, tmp, MediaProbe.ffprobe());
            assertEquals(1, found.size(), found.toString());
            assertTrue(found.get(0).isError() && found.get(0).kind() == Problem.Kind.MEDIA_BROKEN && found.get(0).message().contains(n), found.toString());
            String stopped = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> assertThrows(IOException.class, () -> export(p, n + ".mp4"))).getMessage();
            assertTrue(stopped.contains(n), stopped);
        }
    }

    @Test
    void midiaQuebradaNaoImpedeDeSalvarNemDeExportarSeNaoForUsada() throws Exception {
        Path f = tmp.resolve("projeto.newz.json");
        assertTrue(ProjectFile.save(project("cortada.png", true), f, MediaProbe.ffprobe()).stream().anyMatch(Problem::isError));
        assertTrue(Files.isRegularFile(f), "dá para salvar e trocar a imagem depois");

        Project p = project("cortada.png", false);
        List<Problem> found = ProjectValidator.validate(p, tmp, MediaProbe.ffprobe());
        assertTrue(found.size() == 1 && !found.get(0).isError(), "sem uso na timeline é só aviso: " + found);
        assertTrue(Files.size(export(p, "sem-uso.mp4")) > 0);
    }
}
