package com.emgn.newzeditor;

import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.ProjectDiff;
import com.emgn.newzeditor.model.Timeline;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Formato v6: velocidade do trecho (speed). */
class FormatV6Test {

    /** c1 (0 a 4000 do original) a 2×, c2 normal; música s1 a 0,5×. */
    static String v6(String c1Speed, String extra) {
        return FormatV4Test.v4(c1Speed, extra)
                .replace("\"formatVersion\":4", "\"formatVersion\":6")
                .replace("\"sourceOutMs\":3000}", "\"sourceOutMs\":3000,\"speed\":0.5}");
    }

    @Test
    void velocidadeIdaEVoltaETimeline() throws Exception {
        String json = v6(",\"speed\":2", "");
        var errors = FormatV2Test.schema("newzeditor-projeto.v6.schema.json").validate(new ObjectMapper().readTree(json));
        assertTrue(errors.isEmpty(), errors.toString());
        List<Problem> pr = FormatV2Test.problems(json);
        assertTrue(pr.stream().filter(x -> x.kind() != Problem.Kind.MEDIA_MISSING).noneMatch(Problem::isError), pr.toString());

        Project p = ProjectFile.parse(json, new ArrayList<>());
        Project.Clip c1 = p.clip("c1"), s1 = p.clip("s1");
        assertEquals(2.0, c1.speed);
        assertEquals(2000, c1.durationMs(), "4 s do original a 2× = 2 s na timeline");
        assertEquals(4000, c1.sourceSpanMs());
        assertEquals(6000, s1.durationMs(), "3 s a 0,5× = 6 s");
        Timeline tl = new Timeline(p);
        assertEquals(2000, tl.clipStartMs("c2"));
        assertEquals(7000, tl.mainTotalMs());
        assertEquals(3000, tl.locate(1500).sourceMs(), "1,5 s na timeline = 3 s do original a 2×");
        assertEquals(8000, tl.locate(3000).sourceMs(), "c2 começa em 2 s: 3 s = 7000 + 1000");

        String out = ProjectFile.toJson(p);
        assertEquals(out, ProjectFile.toJson(ProjectFile.parse(out, new ArrayList<>())));
        assertTrue(out.contains("\"speed\": 2.0") || out.contains("\"speed\": 2"), out);
        assertTrue(FormatV2Test.schema("newzeditor-projeto.v9.schema.json").validate(new ObjectMapper().readTree(out)).isEmpty());
        // velocidade 1 não vai para o arquivo
        c1.speed = 1.0;
        assertFalse(ProjectFile.toJson(p).contains("\"speed\": 1"), "1× não aparece");
    }

    @Test
    void dividirECortarRespeitamAVelocidade() {
        Project p = ProjectFile.parse(v6(",\"speed\":2", ""), new ArrayList<>());
        // divide o c1 em 1 s da timeline: 2 s do original
        List<String> made = ClipEdit.split(p, 1000, null);
        assertEquals(1, made.stream().filter(id -> p.clipIndex(id) >= 0).count(), made.toString());
        Project.Clip a = p.clip("c1"), b = p.clips.get(1);
        assertEquals(2000, a.sourceOutMs);
        assertEquals(2000, b.sourceInMs);
        assertEquals(2.0, b.speed, "a outra metade continua a 2×");
        assertEquals(1000, a.durationMs());
        assertEquals(1000, b.durationMs());
        // cortar o fim do c1 em 500 ms da timeline tira 1 s do original
        assertNull(ClipEdit.apply(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, "c1", -500)));
        assertEquals(1000, p.clip("c1").sourceOutMs);
    }

    @Test
    void errosQueAIAPodeCometer() {
        String inV5 = FormatV2Test.problems(v6(",\"speed\":2", "").replace("\"formatVersion\":6", "\"formatVersion\":5")).toString();
        assertTrue(inV5.contains("campo desconhecido \"speed\""), inV5);
        String fast = FormatV2Test.problems(v6(",\"speed\":10", "")).toString();
        assertTrue(fast.contains("speed precisa ficar entre 0.25 e 4"), fast);
        String image = FormatV2Test.problems(v6("", "").replace("\"media\":[", "\"media\":[{\"id\":\"m9\",\"path\":\"midia/foto.png\"},")
                .replace("\"id\":\"f2\",\"kind\":\"any\",\"clips\":[]", "\"id\":\"f2\",\"kind\":\"any\",\"clips\":[{\"id\":\"i1\",\"mediaId\":\"m9\",\"timelineStartMs\":0,\"sourceInMs\":0,\"sourceOutMs\":5000,\"speed\":2}]")).toString();
        assertTrue(image.contains("imagem não tem velocidade"), image);
    }

    @Test
    void abaMudancasMostraAVelocidade() {
        Project before = ProjectFile.parse(v6("", ""), new ArrayList<>());
        Project after = ProjectFile.copy(before);
        after.clip("c1").speed = 1.5;
        String diff = String.join("\n", ProjectDiff.describe(before, after));
        assertTrue(diff.contains("Trecho c1") && diff.contains("velocidade"), diff);
    }

    @Test
    void exportarUsaSetptsEAtempo() {
        Project.Clip c = new Project.Clip();
        assertEquals("", com.emgn.newzeditor.io.Exporter.speedVideo(c));
        assertEquals("", com.emgn.newzeditor.io.Exporter.speedAudio(c));
        c.speed = 0.25;
        assertEquals("setpts=(PTS-STARTPTS)/0.25000,", com.emgn.newzeditor.io.Exporter.speedVideo(c));
        assertEquals(",atempo=0.5,atempo=0.50000", com.emgn.newzeditor.io.Exporter.speedAudio(c));
        c.speed = 3.0;
        assertEquals(",atempo=2,atempo=1.50000", com.emgn.newzeditor.io.Exporter.speedAudio(c));
    }
}
