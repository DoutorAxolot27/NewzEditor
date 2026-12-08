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
 * Projeto com centenas de cortes passa do limite da linha de comando do Windows: as mídias entram pelo grafo
 * (filtro movie) e o grafo vai num arquivo. Aqui o modo é forçado num projeto pequeno e o MP4 tem que sair igual.
 */
class ExportGraphFileTest {
    @TempDir Path tmp;

    @Test
    void midiasPeloGrafoEGrafoNumArquivo() throws Exception {
        Path root = Path.of(System.getProperty("newz.root", "."));
        Path dir = tmp.resolve("p");
        Files.createDirectories(dir.resolve("midia"));
        Files.copy(root.resolve("exemplos/corte-simples/midia/clipe-teste.mp4"), dir.resolve("midia/clipe-teste.mp4"));
        Project p = new Project();
        Project.Media m = new Project.Media();
        m.id = "m1"; m.path = "midia/clipe-teste.mp4"; m.durationMs = 12000L;
        p.media.add(m);
        for (long[] r : new long[][] {{0, 4000}, {7000, 12000}}) {
            Project.Clip c = new Project.Clip();
            c.id = "c" + (p.clips.size() + 1); c.mediaId = "m1"; c.sourceInMs = r[0]; c.sourceOutMs = r[1];
            p.clips.add(c);
        }
        Map<String, MediaInfo> infos = new HashMap<>();
        infos.put("m1", MediaInfo.probe(dir.resolve("midia/clipe-teste.mp4")));
        MediaInfo i = infos.get("m1");
        Path out = tmp.resolve("grafo.mp4");
        Exporter ex = new Exporter(p, dir, Exporter.Settings.auto());
        List<String> cmd = ex.buildCommand(infos, i.width(), i.height(), i.fps(), tmp, out, true);
        assertTrue(cmd.contains("-/filter_complex"), "o grafo tem que ir num arquivo");
        assertEquals(0, cmd.stream().filter("-i"::equals).count(), "nenhum -i: as mídias entram pelo grafo");
        String graph = Files.readString(tmp.resolve("grafo.txt"));
        assertTrue(graph.contains("movie=filename="), graph);
        assertTrue(Exporter.commandLength(cmd) < 2000);

        Process pr = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String log = new String(pr.getInputStream().readAllBytes());
        assertEquals(0, pr.waitFor(), log);
        long got = MediaProbe.ffprobe().durationMs(out).orElseThrow();
        assertEquals(new Timeline(p).mainTotalMs(), got, 80);
    }
}
