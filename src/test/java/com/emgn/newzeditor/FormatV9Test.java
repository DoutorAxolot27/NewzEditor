package com.emgn.newzeditor;

import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.Project;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Formato v9: perspectiva e 4 cantos da imagem (transform.corners). */
class FormatV9Test {
    @TempDir Path tmp;

    static final String SCHEMA = "newzeditor-projeto.v9.schema.json";

    static String v9(String c1Extra) {
        return FormatV8Test.v8(c1Extra, "").replace("\"formatVersion\":8", "\"formatVersion\":9");
    }

    static final String SIDE = "[[0,0],[1,0.25],[1,0.75],[0,1]]";

    @Test
    void idaEVoltaEEsquema() throws Exception {
        String json = v9(",\"transform\":{\"scale\":0.8,\"corners\":" + SIDE + "}");
        var errors = FormatV2Test.schema(SCHEMA).validate(new ObjectMapper().readTree(json));
        assertTrue(errors.isEmpty(), errors.toString());
        List<Problem> pr = FormatV2Test.problems(json);
        assertTrue(pr.stream().filter(x -> x.kind() != Problem.Kind.MEDIA_MISSING).noneMatch(Problem::isError), pr.toString());
        Project p = ProjectFile.parse(json, new ArrayList<>());
        Project.Transform t = p.clip("c1").transform;
        assertTrue(t.hasCorners());
        assertEquals(0.25, t.cy(1), 1e-9);
        assertEquals(0.75, t.cy(2), 1e-9);
        String out = ProjectFile.toJson(p);
        assertTrue(out.contains("\"corners\"") && out.contains("\"formatVersion\": 14"), out);
        assertEquals(out, ProjectFile.toJson(ProjectFile.parse(out, new ArrayList<>())));
        assertTrue(FormatV2Test.schema(FormatV14Test.SCHEMA).validate(new ObjectMapper().readTree(out)).isEmpty());
        // cantos no lugar normal não vão para o arquivo
        p.clip("c1").transform.corners = Project.Transform.SQUARE.clone();
        assertFalse(ProjectFile.toJson(p).contains("corners"));
        // copiar (cortar o trecho) não divide a mesma lista
        Project.Transform a = new Project.Transform();
        a.corners = new double[]{0, 0, 1, 0.1, 1, 0.9, 0, 1};
        Project.Transform b = a.copy();
        b.corners[3] = 0.2;
        assertEquals(0.1, a.corners[3], 1e-9);
        assertNotEquals(a, b);
    }

    @Test
    void errosQueAIAPodeCometer() {
        String inV8 = FormatV2Test.problems(v9(",\"transform\":{\"corners\":" + SIDE + "}").replace("\"formatVersion\":9", "\"formatVersion\":8")).toString();
        assertTrue(inV8.contains("campo desconhecido \"corners\""), inV8);
        String crossed = FormatV2Test.problems(v9(",\"transform\":{\"corners\":[[0,0],[1,0],[0,1],[1,1]]}")).toString();
        assertTrue(crossed.contains("os cantos se cruzam"), crossed);
        String far = FormatV2Test.problems(v9(",\"transform\":{\"corners\":[[0,0],[3,0],[1,1],[0,1]]}")).toString();
        assertTrue(far.contains("entre -1 e 2"), far);
        String three = FormatV2Test.problems(v9(",\"transform\":{\"corners\":[[0,0],[1,0],[1,1]]}")).toString();
        assertTrue(three.contains("lista de 4 cantos"), three);
        String strong = FormatV2Test.problems(v9(",\"transform\":{\"corners\":[[-1,-1],[1,0.49],[1,0.51],[-1,2]]}")).toString();
        assertTrue(strong.contains("perspectiva forte demais"), strong);
    }

    @Test
    void contaDaPerspectiva() {
        double[] q = {0.1, 0, 0.9, 0.2, 1, 0.8, 0, 1};
        double[] hm = Project.Transform.homography(q);
        double[][] sq = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
        for (int i = 0; i < 4; i++) {
            double[] p = Project.Transform.map(hm, sq[i][0], sq[i][1]);
            assertEquals(q[2 * i], p[0], 1e-9);
            assertEquals(q[2 * i + 1], p[1], 1e-9);
        }
        assertTrue(Project.Transform.cornersOk(q));
        // o filtro: borda transparente em volta e perspective com os 4 cantos
        Project.Transform t = new Project.Transform();
        t.corners = new double[]{0, 0, 1, 0.25, 1, 0.75, 0, 1};
        String f = Exporter.transformFilters(t);
        assertTrue(f.contains(",crop=iw-2:ih-2,pad=iw+2:ih+2:1:1:color=black@0,pad=w=ceil(iw*1):h=ceil(ih*1)") && f.contains("perspective=x0=W*0:y0=H*0:x1=W*1:y1=H*0.25000:x2=W*0:y2=H*1:x3=W*1:y3=H*0.75000:sense=destination"), f);
    }

    /** MP4 de verdade: c1 "de lado" (a direita mais longe: em cima e embaixo dela fica preto); a esquerda igual. */
    @Test
    void mp4DeLado() throws Exception {
        Path dir = ProjectCoreTest.copyExample(tmp);
        Path file = dir.resolve("projeto.newz.json");
        Path plain = tmp.resolve("normal.mp4"), side = tmp.resolve("de-lado.mp4");
        Project base = ProjectFile.read(file, MediaProbe.ffprobe()).project();
        new Exporter(base, dir, Exporter.Settings.auto().withEncoder("cpu")).export(plain, MediaProbe.ffprobe(), x -> { });

        Project p = ProjectFile.read(file, MediaProbe.ffprobe()).project();
        Project.Transform t = new Project.Transform();
        t.corners = new double[]{0, 0, 1, 0.25, 1, 0.75, 0, 1};
        p.clips.get(0).transform = t;
        Files.writeString(file, ProjectFile.toJson(p), StandardCharsets.UTF_8);
        ProjectFile.Loaded loaded = ProjectFile.read(file, MediaProbe.ffprobe());
        assertTrue(loaded.problems().stream().noneMatch(Problem::isError), loaded.problems().toString());
        new Exporter(loaded.project(), dir, Exporter.Settings.auto().withEncoder("cpu")).export(side, MediaProbe.ffprobe(), x -> { });

        int[] a = FormatV8Test.gray(plain, 1000), b = FormatV8Test.gray(side, 1000);
        // canto de cima à direita (colunas 29-31, linhas 0-2): preto no "de lado", imagem no normal
        assertTrue(FormatV8Test.mean(b, 29, 32, 0, 3) < 12, "em cima à direita fica preto: " + FormatV8Test.mean(b, 29, 32, 0, 3));
        assertTrue(FormatV8Test.mean(a, 29, 32, 0, 3) > 40, "no normal ali tem imagem: " + FormatV8Test.mean(a, 29, 32, 0, 3));
        assertTrue(FormatV8Test.mean(b, 29, 32, 15, 18) < 12, "embaixo à direita também");
        // a borda esquerda não mexe
        double diff = 0;
        for (int y = 0; y < 18; y++) diff += Math.abs(a[y * 32] - b[y * 32]);
        assertTrue(diff / 18 < 25, "a esquerda fica igual (diferença " + diff / 18 + ")");
    }

    /** Puxar o lado de cima 40 % para baixo achata a foto inteira: em cima fica preto e nada é cortado (o alto da imagem desce para lá). */
    @Test
    void mp4Achatado() throws Exception {
        Path dir = ProjectCoreTest.copyExample(tmp);
        Path file = dir.resolve("projeto.newz.json");
        Path plain = tmp.resolve("normal.mp4"), low = tmp.resolve("achatado.mp4");
        Project p = ProjectFile.read(file, MediaProbe.ffprobe()).project();
        while (p.clips.size() > 1) { String id = p.clips.get(1).id; p.clips.remove(1); p.captions.removeIf(c -> id.equals(c.clipId)); }
        p.clips.get(0).sourceOutMs = p.clips.get(0).sourceInMs + 2000;
        new Exporter(p, dir, Exporter.Settings.auto().withEncoder("cpu")).export(plain, MediaProbe.ffprobe(), x -> { });
        Project.Transform t = new Project.Transform();
        t.corners = new double[]{0, 0.4, 1, 0.4, 1, 1, 0, 1};
        p.clips.get(0).transform = t;
        new Exporter(p, dir, Exporter.Settings.auto().withEncoder("cpu")).export(low, MediaProbe.ffprobe(), x -> { });

        int[] a = FormatV8Test.gray(plain, 1000), b = FormatV8Test.gray(low, 1000); // 32 x 18
        assertTrue(FormatV8Test.mean(b, 0, 32, 0, 6) < 12, "acima da foto fica preto: " + FormatV8Test.mean(b, 0, 32, 0, 6));
        double diff = 0;
        int n = 0;
        for (int y = 8; y < 17; y++) for (int x = 0; x < 32; x++) {
            double from = ((y + 0.5) / 18 - 0.4) / 0.6 * 18 - 0.5; // a linha da foto normal que desceu para cá
            int y0 = (int) Math.floor(from), y1 = Math.min(17, y0 + 1);
            double want = a[Math.max(0, y0) * 32 + x] * (1 - (from - y0)) + a[y1 * 32 + x] * (from - y0);
            diff += Math.abs(want - b[y * 32 + x]);
            n++;
        }
        assertTrue(diff / n < 12, "a foto inteira está ali, só mais baixa (diferença média " + diff / n + ")");
    }
}
