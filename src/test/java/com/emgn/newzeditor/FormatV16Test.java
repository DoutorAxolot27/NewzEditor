package com.emgn.newzeditor;

import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Formato v16: velocidade do trecho até 100× (até a v15 o máximo era 4×). */
class FormatV16Test {
    static final String SCHEMA = "newzeditor-projeto.v16.schema.json";

    /** c1 (0 a 4000 do original) na velocidade pedida. */
    private static String v16(double speed) {
        return FormatV6Test.v6(",\"speed\":" + speed, "").replace("\"formatVersion\":6", "\"formatVersion\":16");
    }

    private static List<Problem> problems(String json) {
        return FormatV2Test.problems(json).stream().filter(x -> x.kind() != Problem.Kind.MEDIA_MISSING).toList();
    }

    @Test
    void ate100NaV16EAte4AntesDela() throws Exception {
        var schema = FormatV2Test.schema(SCHEMA);
        var json = new ObjectMapper();
        for (double ok : new double[]{0.25, 1.33, 4, 4.5, 10, 37.5, 100}) {
            assertTrue(schema.validate(json.readTree(v16(ok))).isEmpty(), "esquema " + ok);
            assertTrue(problems(v16(ok)).stream().noneMatch(Problem::isError), ok + ": " + problems(v16(ok)));
        }
        for (double bad : new double[]{0.2, 100.5, 1000, 0, -2}) {
            assertFalse(schema.validate(json.readTree(v16(bad))).isEmpty(), "esquema " + bad);
            assertTrue(problems(v16(bad)).toString().contains("speed precisa ficar entre 0.25 e 100"), bad + ": " + problems(v16(bad)));
        }
        for (int old : new int[]{6, 12, 15}) {
            String fast = v16(10).replace("\"formatVersion\":16", "\"formatVersion\":" + old);
            assertTrue(problems(fast).toString().contains("speed precisa ficar entre 0.25 e 4 até a versão 15"), old + ": " + problems(fast));
            assertTrue(problems(fast.replace("\"speed\":10.0", "\"speed\":4")).stream().noneMatch(Problem::isError), "4× continua valendo na v" + old);
        }
        assertFalse(FormatV2Test.schema(FormatV15Test.SCHEMA).validate(json.readTree(v16(10).replace("\"formatVersion\":16", "\"formatVersion\":15"))).isEmpty());

        Project p = ProjectFile.parse(v16(100), new ArrayList<>());
        assertEquals(40, p.clip("c1").durationMs(), "4 s do original a 100×");
        String out = ProjectFile.toJson(p);
        assertTrue(out.contains("\"formatVersion\": 16") && out.contains("\"speed\": 100.0"), out);
        assertEquals(out, ProjectFile.toJson(ProjectFile.parse(out, new ArrayList<>())));
        assertTrue(schema.validate(json.readTree(out)).isEmpty());
    }

    @Test
    void trechoCurtoNaoSome() {
        assertEquals(100, Project.Clip.speedLimit(60_000));
        assertEquals(100, Project.Clip.speedLimit(10_000));
        assertEquals(30, Project.Clip.speedLimit(3_000), "3 s vão até 30×: ainda dura 0,1 s");
        assertEquals(4, Project.Clip.speedLimit(300), "até 4× vale sempre, como antes");
        Project.Clip c = new Project.Clip();
        c.sourceOutMs = 20; c.speed = 100.0;
        assertEquals(1, c.durationMs(), "nunca zero");
        assertFalse(problems(v16(100)).toString().contains("menos de um quadro"), "40 ms ainda é um quadro");
        String tiny = v16(100).replace("\"sourceOutMs\":4000", "\"sourceOutMs\":2000");
        assertTrue(problems(tiny).stream().anyMatch(x -> !x.isError() && x.toString().contains("menos de um quadro")), problems(tiny).toString());
        // aparar um trecho a 50×: o mínimo é 0,1 s na timeline, não no original
        Project p = ProjectFile.parse(v16(50).replace("\"sourceOutMs\":4000", "\"sourceOutMs\":50000"), new ArrayList<>());
        assertNull(ClipEdit.apply(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, "c1", -5000)));
        assertEquals(ClipEdit.MIN_MS, p.clip("c1").durationMs());
        assertEquals(5000, p.clip("c1").sourceOutMs);
    }

    @Test
    void somAte10EQuadrosDescartadosAntesDosEfeitos() {
        Project.Clip c = new Project.Clip();
        for (double s : new double[]{1, 4, 10}) { c.speed = s; assertFalse(c.tooFastForSound(), "" + s); }
        for (double s : new double[]{10.5, 100}) { c.speed = s; assertTrue(c.tooFastForSound(), "" + s); }
        c.speed = 10.0;
        assertEquals(",atempo=2,atempo=2,atempo=2,atempo=1.25000", Exporter.speedAudio(c));
        c.speed = 100.0;
        assertEquals("setpts=(PTS-STARTPTS)/100,fps=60,", Exporter.speedVideo(c, "60"));
    }
}
