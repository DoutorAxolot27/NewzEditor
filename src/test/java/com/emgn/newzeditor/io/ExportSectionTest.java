package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Exportar só um pedaço, onde o teste é gravado, e a falta de memória. */
class ExportSectionTest {
    @TempDir Path dir;

    private static Project project() {
        List<Problem> pr = new ArrayList<>();
        Project p = ProjectFile.parse("""
            {"format":"newzeditor-project","formatVersion":15,"timeUnit":"ms","color":{"saturation":-100},
             "media":[{"id":"m1","path":"a.mp4"},{"id":"m2","path":"som.wav"}],
             "tracks":[{"id":"a1","kind":"any","clips":[{"id":"s","mediaId":"m2","timelineStartMs":500,"sourceInMs":100,"sourceOutMs":5100,"fadeInMs":300,"fadeOutMs":300}]},
                       {"id":"v1","kind":"video","main":true,"clips":[{"id":"c1","mediaId":"m1","sourceInMs":0,"sourceOutMs":2000,"fadeInMs":200},
                          {"id":"c2","mediaId":"m1","sourceInMs":2000,"sourceOutMs":6000,"speed":2},{"id":"c3","mediaId":"m1","sourceInMs":0,"sourceOutMs":2000}]},
                       {"id":"t2","kind":"any","clips":[{"id":"z","mediaId":"m1","timelineStartMs":1500,"sourceInMs":1500,"sourceOutMs":1900},
                          {"id":"x","timelineStartMs":1900,"durationMs":1500,"text":{"content":"oi"},"animIn":{"type":"pop","durationMs":300}},
                          {"id":"fora","timelineStartMs":5000,"durationMs":500,"text":{"content":"tchau"}}]}],
             "captions":[{"id":"l1","clipId":"c1","startMs":0,"endMs":900,"text":"antes"},{"id":"l2","clipId":"c2","startMs":0,"endMs":1000,"text":"no meio"},{"id":"l3","clipId":"z","startMs":100,"endMs":400,"text":"presa ao de cima"}]}""", pr);
        assertTrue(pr.isEmpty(), pr.toString());
        return p;
    }

    @Test
    void opedacoTemSoOQueCaiNele() {
        Project whole = project(), p = Exporter.section(whole, 1700, 3200);
        assertEquals(ProjectFile.toJson(project()), ProjectFile.toJson(whole), "o projeto aberto não muda");
        assertEquals(1500, new Timeline(p).mainTotalMs());
        assertEquals(List.of("c1", "c2"), p.clips.stream().map(c -> c.id).toList());
        assertEquals(1700, p.clip("c1").sourceInMs);
        assertEquals(0, p.clip("c1").fadeIn(), "o fade de entrada já passou");
        assertEquals(2000, p.clip("c2").sourceInMs);
        assertEquals(4400, p.clip("c2").sourceOutMs, "1,2 s na timeline são 2,4 s do arquivo");
        assertEquals(0, p.clip("s").timelineStartMs);
        assertEquals(1300, p.clip("s").sourceInMs);
        assertEquals(1500, p.clip("s").durationMs());
        assertEquals(200, p.clip("x").timelineStartMs, "o texto continua no mesmo instante do vídeo");
        assertEquals(1300, p.clip("x").durationMs());
        assertNotNull(p.clip("x").animIn);
        assertNull(p.clip("fora"));
        assertEquals(List.of("l2 300-1300", "l3 0-200"), captions(p), "também a presa a um item de outra faixa");
        // vídeo comprido é feito em pedaços: nenhuma legenda se perde
        List<ExportPieces.Piece> parts = ExportPieces.plan(whole, 0, 1, 1);
        assertTrue(parts.size() >= 2, "em pedaços: " + parts.size());
        List<String> all = new java.util.ArrayList<>();
        for (ExportPieces.Piece x : parts) for (Project.Caption c : x.sub().captions) all.add(c.id + " " + (x.startMs() + c.startMs) + "-" + (x.startMs() + c.endMs));
        java.util.Collections.sort(all);
        assertEquals(List.of("l1 0-900", "l2 2000-3000", "l3 1600-1900"), all);
        assertEquals(-100, p.clip("z").color.saturation, "o zoom por cima leva a cor do vídeo todo");
        assertNull(Exporter.section(whole, 2500, 3000).clip("x").animIn, "texto pego no meio não entra de novo");
        long[] cap = {Exporter.section(whole, 2300, 2700).captions.get(0).startMs, Exporter.section(whole, 2300, 2700).captions.get(0).endMs};
        assertArrayEquals(new long[]{0, 400}, cap);
        assertTrue(ProjectValidator.validate(p, dir, null).stream().noneMatch(x -> x.isError() && !x.toString().contains("não encontrad")), ProjectValidator.validate(p, dir, null).toString());
    }

    private static List<String> captions(Project p) { return p.captions.stream().map(c -> c.id + " " + c.startMs + "-" + c.endMs).toList(); }

    @Test
    void oPedacoSaiNoMp4() throws Exception {
        List<String> cmd = List.of(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-y", "-f", "lavfi", "-i", "testsrc=s=320x180:r=30:d=6", "-f", "lavfi", "-i", "sine=f=440:d=6", "-pix_fmt", "yuv420p", "a.mp4");
        assertEquals(0, new ProcessBuilder(cmd).directory(dir.toFile()).inheritIO().start().waitFor());
        assertEquals(0, new ProcessBuilder(Exporter.ffmpeg(), "-hide_banner", "-loglevel", "error", "-y", "-f", "lavfi", "-i", "sine=f=880:d=6", "som.wav").directory(dir.toFile()).inheritIO().start().waitFor());
        Project whole = project();
        whole.tracks.get(2).clips.removeIf(Project.Clip::isText); // o texto é desenhado pela janela
        whole.captions.clear();
        Path out = dir.resolve("pedaco.mp4");
        new Exporter(Exporter.section(whole, 1700, 3200), dir, new Exporter.Settings(320, 180, 30, 28, "ultrafast", 0, false, "cpu", false)).export(out, MediaProbe.ffprobe(), x -> { });
        assertEquals(1500, MediaProbe.ffprobe().durationMs(out).orElse(-1), 60);
    }

    @Test
    void oTesteNaoVaiParaAPastaDosVideosProntos() {
        Path file = dir.resolve("meu video").resolve("projeto.newz.json"), ready = dir.resolve("prontos");
        assertEquals(ready.resolve("meu video.mp4"), Exporter.suggestedOutput(file, ready, false, null));
        assertEquals(file.resolveSibling("exportado").resolve("projeto-teste.mp4"), Exporter.suggestedOutput(file, ready, true, null));
        assertEquals(ready.resolve("meu video-1m20s-a-1m25s5.mp4"), Exporter.suggestedOutput(file, ready, false, new long[]{80_000, 85_500}));
        assertEquals(file.resolveSibling("exportado").resolve("projeto-0m05s-a-0m10s-teste.mp4"), Exporter.suggestedOutput(file, ready, true, new long[]{5000, 10_000}));
        assertTrue(Exporter.Settings.auto().draft().isDraft());
        assertFalse(Exporter.Settings.auto().quality(720, false).isDraft());
    }

    @Test
    void tempoEscrito() {
        assertEquals(80_000, Exporter.parseTime("1:20"));
        assertEquals(85_500, Exporter.parseTime("1:25,5"));
        assertEquals(80_250, Exporter.parseTime("0:01:20.250"));
        assertEquals(80_000, Exporter.parseTime(" 80 "));
        assertEquals(80_123, Exporter.parseTime(com.emgn.newzeditor.Main.fmt(80_123)));
        for (String bad : new String[]{"", "abc", "1:", "-5", "1:2:3:4", "1.5:20"}) assertEquals(-1, Exporter.parseTime(bad), bad);
    }

    @Test
    void faltaDeMemoriaTemAvisoClaro() {
        assertTrue(Exporter.outOfMemory("[h264 @ 0x1] get_buffer() failed\nError: Cannot allocate memory"));
        assertTrue(Exporter.outOfMemory("OpenEncodeSessionEx failed: out of memory (10): (no details)"));
        assertFalse(Exporter.outOfMemory("a.mp4: No space left on device"));
        assertTrue(new Exporter.MemoryException("Cannot allocate memory").getMessage().startsWith("Faltou memória"));
    }

    @Test
    void coresSalvasComNome() throws Exception {
        Path f = dir.resolve(SavedColors.FILE);
        SavedColors s = new SavedColors(f);
        assertTrue(s.all().isEmpty());
        Project.ColorAdjust c = new Project.ColorAdjust();
        c.saturation = 15; c.vibrance = 20; c.blur = 40; c.transparency = 10;
        s.save("Minecraft do canal", c);
        s.save("Praia", c);
        c.saturation = 30;
        s.save("minecraft DO canal", c);
        List<SavedColors.Saved> all = new SavedColors(f).all();
        assertEquals(2, all.size(), "salvar com o mesmo nome troca");
        assertEquals(30, all.get(0).color().saturation);
        assertEquals(20, all.get(0).color().vibrance);
        assertEquals(0, all.get(0).color().blur, "o desfoque e a transparência não são cor");
        s.remove("Praia");
        assertEquals(1, new SavedColors(f).all().size());
        assertFalse(Files.exists(dir.resolve(SavedColors.FILE + ".tmp")));
        Files.writeString(f, "{ estragado");
        SavedColors broken = new SavedColors(f);
        assertTrue(broken.all().isEmpty(), "arquivo estragado não derruba o editor");
        broken.save("Nova", c);
        assertEquals("{ estragado", Files.readString(dir.resolve(SavedColors.FILE + ".bak")), "o que estava lá fica guardado antes de gravar por cima");
        broken.save("Outra", c);
        assertEquals(2, new SavedColors(f).all().size());
        assertFalse(Files.exists(dir.resolve(SavedColors.FILE + ".2.bak")), "arquivo bom não gera cópia");
    }
}
