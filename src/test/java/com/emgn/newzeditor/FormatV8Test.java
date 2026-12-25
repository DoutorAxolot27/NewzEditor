package com.emgn.newzeditor;

import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.ProjectDiff;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Formato v8: posição, tamanho, giro e espelho da imagem (transform). */
class FormatV8Test {
    @TempDir Path tmp;

    static final String SCHEMA = "newzeditor-projeto.v8.schema.json";

    /** O projeto da v7 em v8, com um pedaço extra no c1 e na música s1. */
    static String v8(String c1Extra, String s1Extra) {
        return FormatV7Test.v7(c1Extra, s1Extra).replace("\"formatVersion\":7", "\"formatVersion\":8");
    }

    @Test
    void idaEVoltaEEsquema() throws Exception {
        String json = v8(",\"transform\":{\"x\":0.25,\"y\":0.7,\"scale\":0.5,\"rotation\":90,\"flipH\":true}", "");
        var errors = FormatV2Test.schema(SCHEMA).validate(new ObjectMapper().readTree(json));
        assertTrue(errors.isEmpty(), errors.toString());
        List<Problem> pr = FormatV2Test.problems(json);
        assertTrue(pr.stream().filter(x -> x.kind() != Problem.Kind.MEDIA_MISSING).noneMatch(Problem::isError), pr.toString());
        Project p = ProjectFile.parse(json, new ArrayList<>());
        Project.Transform t = p.clip("c1").transform;
        assertEquals(0.25, t.x, 1e-9);
        assertEquals(0.7, t.y, 1e-9);
        assertEquals(0.5, t.scale, 1e-9);
        assertEquals(90, t.rotation, 1e-9);
        assertTrue(t.flipH);
        assertFalse(t.flipV);
        String out = ProjectFile.toJson(p);
        assertTrue(out.contains("\"transform\"") && out.contains("\"flipH\": true") && !out.contains("flipV"), out);
        assertEquals(out, ProjectFile.toJson(ProjectFile.parse(out, new ArrayList<>())));
        assertTrue(FormatV2Test.schema(FormatV15Test.SCHEMA).validate(new ObjectMapper().readTree(out)).isEmpty());
        // o normal (meio, inteira, sem giro) não vai para o arquivo
        p.clip("c1").transform = new Project.Transform();
        assertFalse(ProjectFile.toJson(p).contains("\"transform\""));
    }

    @Test
    void errosQueAIAPodeCometer() {
        String inV7 = FormatV2Test.problems(v8(",\"transform\":{\"scale\":2}", "").replace("\"formatVersion\":8", "\"formatVersion\":7")).toString();
        assertTrue(inV7.contains("campo desconhecido \"transform\""), inV7);
        String tiny = FormatV2Test.problems(v8(",\"transform\":{\"scale\":0}", "")).toString();
        assertTrue(tiny.contains("transform.scale"), tiny);
        String far = FormatV2Test.problems(v8(",\"transform\":{\"x\":3}", "")).toString();
        assertTrue(far.contains("transform.x"), far);
        String spin = FormatV2Test.problems(v8(",\"transform\":{\"rotation\":720}", "")).toString();
        assertTrue(spin.contains("transform.rotation"), spin);
        String unknown = FormatV2Test.problems(v8(",\"transform\":{\"zoom\":2}", "")).toString();
        assertTrue(unknown.contains("campo desconhecido \"zoom\""), unknown);
        String sound = FormatV2Test.problems(v8("", ",\"transform\":{\"scale\":0.5}")).toString();
        assertTrue(sound.contains("som não tem imagem"), sound);
    }

    @Test
    void dividirMantemAPosicaoEMudancasMostra() {
        Project p = ProjectFile.parse(v8(",\"transform\":{\"scale\":0.5}", ""), new ArrayList<>());
        ClipEdit.split(p, 2000, "c1");
        assertEquals(0.5, p.clips.get(1).tf().scale, 1e-9, "a 2ª metade fica do mesmo tamanho");
        assertNotSame(p.clips.get(0).transform, p.clips.get(1).transform);
        Project after = ProjectFile.copy(p);
        after.clip("c1").transform.rotation = 90;
        String diff = String.join("\n", ProjectDiff.describe(p, after));
        assertTrue(diff.contains("Trecho c1") && diff.contains("posição e tamanho"), diff);
    }

    @Test
    void filtrosDoFfmpeg() {
        Project.Transform t = new Project.Transform();
        assertEquals("", Exporter.transformFilters(t), "sem mudança, sem filtro");
        assertEquals("x=W*0.50000-w/2:y=H*0.50000-h/2", Exporter.overlayXY(null));
        t.scale = 0.5; t.flipH = true; t.rotation = 90; t.x = 0.25;
        String f = Exporter.transformFilters(t);
        assertTrue(f.startsWith(",format=rgba,scale=trunc(iw*0.50000):trunc(ih*0.50000),hflip,rotate=a=1.5708"), f);
        assertTrue(f.contains("c=none"), f);
        assertEquals("x=W*0.25000-w/2:y=H*0.50000-h/2", Exporter.overlayXY(t));
    }

    /** MP4 de verdade: c1 com metade do tamanho no canto de cima à esquerda; c2 espelhado. */
    @Test
    void mp4ComAImagemNoLugar() throws Exception {
        Path dir = ProjectCoreTest.copyExample(tmp);
        Path file = dir.resolve("projeto.newz.json");
        Path plain = tmp.resolve("normal.mp4"), moved = tmp.resolve("mexido.mp4");
        Project base = ProjectFile.read(file, MediaProbe.ffprobe()).project();
        new Exporter(base, dir, Exporter.Settings.auto().withEncoder("cpu")).export(plain, MediaProbe.ffprobe(), x -> { });

        Project p = ProjectFile.read(file, MediaProbe.ffprobe()).project();
        Project.Transform small = new Project.Transform();
        small.scale = 0.5; small.x = 0.25; small.y = 0.25;
        p.clips.get(0).transform = small;
        Project.Transform mirror = new Project.Transform();
        mirror.flipH = true;
        p.clips.get(p.clips.size() - 1).transform = mirror;
        Files.writeString(file, ProjectFile.toJson(p), StandardCharsets.UTF_8);
        ProjectFile.Loaded loaded = ProjectFile.read(file, MediaProbe.ffprobe());
        assertTrue(loaded.problems().stream().noneMatch(Problem::isError), loaded.problems().toString());
        new Exporter(loaded.project(), dir, Exporter.Settings.auto().withEncoder("cpu")).export(moved, MediaProbe.ffprobe(), x -> { });

        // c1: a imagem inteira, encolhida, no quarto de cima à esquerda; o resto preto
        int[] a = gray(plain, 1000), b = gray(moved, 1000);
        assertTrue(mean(b, 16, 32, 9, 18) < 8, "fora da imagem fica preto: " + mean(b, 16, 32, 9, 18));
        double diff = 0;
        for (int y = 0; y < 9; y++) for (int x = 0; x < 16; x++) {
            // pixel (x, y) do quarto = média de 2×2 da imagem normal
            double avg = (a[(2 * y) * 32 + 2 * x] + a[(2 * y) * 32 + 2 * x + 1] + a[(2 * y + 1) * 32 + 2 * x] + a[(2 * y + 1) * 32 + 2 * x + 1]) / 4.0;
            diff += Math.abs(b[y * 32 + x] - avg);
        }
        diff /= 16 * 9;
        assertTrue(diff < 30, "no quarto de cima à esquerda está a imagem encolhida (diferença média " + diff + ")");
        // c2: espelhado = a imagem normal lida de trás para frente
        long t2 = new com.emgn.newzeditor.model.Timeline(loaded.project()).clipStartMs(p.clips.size() - 1) + 1000;
        int[] c = gray(plain, t2), d = gray(moved, t2);
        double straight = 0, flipped = 0;
        for (int y = 0; y < 18; y++) for (int x = 0; x < 32; x++) {
            straight += Math.abs(d[y * 32 + x] - c[y * 32 + x]);
            flipped += Math.abs(d[y * 32 + x] - c[y * 32 + 31 - x]);
        }
        assertTrue(flipped < straight * 0.5, "espelhado: " + flipped + " vs sem espelhar " + straight);
    }

    /** Quadro em tMs, reduzido a 32×18 em cinza. */
    static int[] gray(Path f, long tMs) throws Exception {
        byte[] px = ExportTest.ffmpeg("-ss", ExportTest.secs(tMs), "-i", f.toString(), "-frames:v", "1", "-vf", "scale=32:18:flags=area,format=gray", "-f", "rawvideo", "-");
        int[] out = new int[px.length];
        for (int i = 0; i < px.length; i++) out[i] = px[i] & 0xff;
        return out;
    }

    static double mean(int[] g, int x0, int x1, int y0, int y1) {
        double s = 0;
        int n = 0;
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) { s += g[y * 32 + x]; n++; }
        return s / Math.max(1, n);
    }
}
