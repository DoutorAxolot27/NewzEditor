package com.emgn.newzeditor;

import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.ColorMath;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** Formato v4: faixas livres (vídeo, imagem, som e texto na mesma faixa) e "Ajustar cores" do trecho. */
class FormatV4Test {

    static String v4(String mainColor, String extra) {
        return """
            {"format":"newzeditor-project","formatVersion":4,"timeUnit":"ms",
             "media":[{"id":"m1","path":"midia/clipe-teste.mp4"},{"id":"m2","path":"midia/musica-teste.m4a"}],
             "tracks":[
               {"id":"f1","kind":"any","clips":[{"id":"s1","mediaId":"m2","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":3000}]},
               {"id":"v1","kind":"video","main":true,"clips":[
                 {"id":"c1","mediaId":"m1","sourceInMs":0,"sourceOutMs":4000%s},
                 {"id":"c2","mediaId":"m1","sourceInMs":7000,"sourceOutMs":12000}]},
               {"id":"f2","kind":"any","clips":[%s]}],
             "captions":[]}
            """.formatted(mainColor, extra);
    }

    static final String MIXED = """
        {"id":"o1","mediaId":"m1","timelineStartMs":500,"sourceInMs":0,"sourceOutMs":1000,"color":{"saturation":-100}},
        {"id":"x1","timelineStartMs":2000,"durationMs":1000,"text":{"content":"Oi"}},
        {"id":"s2","mediaId":"m2","timelineStartMs":3500,"sourceInMs":0,"sourceOutMs":1000}""";

    @Test
    void faixaLivreComVideoTextoESomIdaEVolta() throws Exception {
        String json = v4(",\"color\":{\"exposure\":40,\"contrast\":-20,\"temperature\":50,\"transparency\":10}", MIXED);
        assertTrue(FormatV2Test.schema("newzeditor-projeto.v4.schema.json").validate(new ObjectMapper().readTree(json)).isEmpty(),
                FormatV2Test.schema("newzeditor-projeto.v4.schema.json").validate(new ObjectMapper().readTree(json)).toString());
        List<Problem> pr = FormatV2Test.problems(json);
        // musica-teste.m4a não existe na pasta do exemplo: só esse aviso pode aparecer
        assertTrue(pr.stream().filter(x -> x.kind() != Problem.Kind.MEDIA_MISSING).noneMatch(Problem::isError), pr.toString());

        Project p = ProjectFile.parse(json, new ArrayList<>());
        Project.Track f2 = p.track("f2");
        assertEquals(Project.TrackKind.ANY, f2.kind);
        assertEquals(Project.TrackKind.VIDEO, p.kindOf(p.clip("o1")));
        assertEquals(Project.TrackKind.TEXT, p.kindOf(p.clip("x1")));
        assertEquals(Project.TrackKind.AUDIO, p.kindOf(p.clip("s2")));
        assertTrue(p.isBelowMain(p.track("f1")), "f1 vem antes da principal: fica atrás dela");
        assertFalse(p.isBelowMain(f2));
        assertEquals(40, p.clip("c1").color.exposure);
        assertEquals(-100, p.clip("o1").color.saturation);

        String out = ProjectFile.toJson(p);
        assertEquals(out, ProjectFile.toJson(ProjectFile.parse(out, new ArrayList<>())));
        assertTrue(out.contains("\"transparency\": 10"), out);
        assertTrue(FormatV2Test.schema("newzeditor-projeto.v4.schema.json").validate(new ObjectMapper().readTree(out)).isEmpty());
    }

    @Test
    void errosQueAIAPodeCometer() {
        String audioKind = FormatV2Test.problems(v4("", "").replace("\"id\":\"f1\",\"kind\":\"any\"", "\"id\":\"f1\",\"kind\":\"audio\"")).toString();
        assertTrue(audioKind.contains("use \"kind\": \"any\""), audioKind);
        String badColor = FormatV2Test.problems(v4(",\"color\":{\"exposure\":150,\"transparency\":-5,\"brilho\":1}", "")).toString();
        assertTrue(badColor.contains("exposure precisa ficar entre -100 e 100"), badColor);
        assertTrue(badColor.contains("transparency precisa ficar entre 0 e 100"), badColor);
        assertTrue(badColor.contains("campo desconhecido \"brilho\""), badColor);
        String textOnMain = FormatV2Test.problems(v4("", "").replace("{\"id\":\"c2\",\"mediaId\":\"m1\",\"sourceInMs\":7000,\"sourceOutMs\":12000}",
                "{\"id\":\"c2\",\"mediaId\":\"m1\",\"sourceInMs\":7000,\"sourceOutMs\":12000,\"text\":{\"content\":\"x\"}}")).toString();
        assertTrue(textOnMain.contains("campo desconhecido \"text\""), textOnMain);
        String anyInV3 = FormatV2Test.problems(v4("", "").replace("\"formatVersion\":4", "\"formatVersion\":3")).toString();
        assertTrue(anyInV3.contains("faixa \"any\" precisa de \"formatVersion\": 4"), anyInV3);
    }

    @Test
    void v3AbreComoFaixasLivres() {
        Project p = ProjectFile.parse(FormatV3Test.v3(FormatV3Test.TITLE, FormatV3Test.MUSIC + """
                ,{"id":"v2","kind":"video","label":"Vídeo por cima","clips":[]},{"id":"a2","kind":"audio","label":"Minha trilha","clips":[]}""",
                FormatV3Test.GROUPS), new ArrayList<>());
        // áudios atrás da principal (na tela, na mesma ordem de antes); vídeos e textos por cima (texto mais em cima)
        assertEquals(List.of("a2", "a1", "v1", "v2", "tx1"), p.tracks.stream().map(t -> t.id).toList());
        assertTrue(p.extraTracks().stream().allMatch(t -> t.kind == Project.TrackKind.ANY));
        assertNull(p.track("tx1").label, "nome automático sai");
        assertNull(p.track("v2").label);
        assertEquals("Minha trilha", p.track("a2").label, "nome que você deu fica");
    }

    /** O MP4 com "Ajustar cores" bate com a conta de {@link ColorMath} (a mesma da prévia). */
    @Test
    void coresNoMp4IguaisAConta(@TempDir Path tmp) throws Exception {
        Path dir = ProjectCoreTest.copyExample(tmp);
        Project p = ProjectFile.read(dir.resolve("projeto.newz.json"), MediaProbe.ffprobe()).project();
        Project.ColorAdjust c = new Project.ColorAdjust();
        c.exposure = 40; c.contrast = 30; c.temperature = 60; c.saturation = 0;
        p.clips.get(0).color = c;
        Path mp4 = tmp.resolve("cores.mp4");
        new Exporter(p, dir, Exporter.Settings.auto()).export(mp4, MediaProbe.ffprobe(), x -> { });
        Path src = dir.resolve("midia/clipe-teste.mp4");
        long t = 1000; // dentro do c1 (original 0..4000, sem legenda)
        byte[] a = rgb(mp4, t), b = rgb(src, p.clips.get(0).sourceInMs + t);
        double sum = 0;
        int n = 0;
        for (int i = 0; i + 2 < a.length; i += 3) {
            double[] want = ColorMath.apply(c, (b[i] & 0xff) / 255.0, (b[i + 1] & 0xff) / 255.0, (b[i + 2] & 0xff) / 255.0);
            for (int k = 0; k < 3; k++) { sum += Math.abs(want[k] * 255 - (a[i + k] & 0xff)); n++; }
        }
        double avg = sum / n;
        // a conversão RGB → YUV → RGB do MP4 erra alguns pontos; sem o ajuste a diferença seria bem maior
        double without = 0;
        for (int i = 0; i < a.length; i++) without += Math.abs((a[i] & 0xff) - (b[i] & 0xff));
        without /= a.length;
        System.out.printf(Locale.ROOT, "cores: diferença para a conta %.1f; para o original sem ajuste %.1f%n", avg, without);
        assertTrue(avg < 8, "MP4 longe da conta: " + avg);
        assertTrue(without > 3 * avg, "o ajuste não apareceu: " + without + " vs " + avg);
    }

    /** Quadro em t, reduzido a 64×36 em RGB. */
    static byte[] rgb(Path f, long tMs) throws Exception {
        return ExportTest.ffmpeg("-ss", ExportTest.secs(tMs), "-i", f.toString(), "-frames:v", "1", "-vf", "scale=64:36:flags=area,format=rgb24",
                "-f", "rawvideo", "-");
    }
}
