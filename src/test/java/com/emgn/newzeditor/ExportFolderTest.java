package com.emgn.newzeditor;

import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Pasta dos exportados, aviso de espaço e limpeza da pasta de trabalho. */
class ExportFolderTest {
    @TempDir Path tmp;

    @Test
    void caminhoSugerido() {
        Path proj = tmp.resolve("projetos/axolote/projeto.newz.json");
        assertEquals(tmp.resolve("projetos/axolote/exportado/projeto.mp4").toAbsolutePath(), Exporter.suggestedOutput(proj, null));
        // pasta escolhida: os projetos se chamam todos "projeto", então vale o nome da pasta do projeto
        assertEquals(tmp.resolve("Exportados/axolote.mp4"), Exporter.suggestedOutput(proj, tmp.resolve("Exportados")));
        assertEquals(tmp.resolve("Exportados/meu-video.mp4"),
                Exporter.suggestedOutput(tmp.resolve("x/meu-video.newz.json"), tmp.resolve("Exportados")));
    }

    @Test
    void avisoDeEspaco() throws Exception {
        Path out = tmp.resolve("nao-existe-ainda/video.mp4");
        assertNull(Exporter.lowSpaceWarning(out, 1000, 0), "1 KB cabe em qualquer disco");
        String w = Exporter.lowSpaceWarning(out, Long.MAX_VALUE / 4, 0);
        assertNotNull(w);
        assertTrue(w.contains("GB"), w);
    }

    @Test
    void tamanhoEstimado() throws Exception {
        Project p = new Project();
        Project.Media m = new Project.Media();
        m.id = "m1";
        m.path = "midia/a.mp4";
        p.media.add(m);
        Project.Clip c = new Project.Clip();
        c.id = "c1";
        c.mediaId = "m1";
        c.sourceInMs = 0;
        c.sourceOutMs = 60_000;
        p.clips.add(c);
        long full = Exporter.estimatedBytes(p, Exporter.Settings.auto());
        long small = Exporter.estimatedBytes(p, Exporter.Settings.auto().quality(480, false));
        long audio = Exporter.estimatedBytes(p, Exporter.Settings.auto().quality(0, true));
        assertTrue(full > small && small > audio && audio > 1_000_000, full + " " + small + " " + audio);
        // 1 min a 1080p30: uns 80 MB (medido em gravação de jogo: 2,6 GB em 16:47 a 60 quadros/s)
        assertTrue(full > 50_000_000 && full < 110_000_000, "" + full);
        assertEquals(0, Exporter.workBytes(p, Exporter.Settings.auto()), "vídeo curto não usa arquivos temporários grandes");
        // vídeo comprido: o tamanho dito é só o do vídeo; os temporários são contados à parte
        c.sourceOutMs = 600_000;
        long big = Exporter.estimatedBytes(p, Exporter.Settings.auto()), work = Exporter.workBytes(p, Exporter.Settings.auto());
        assertEquals(10.0, big / (double) full, 0.05);
        assertTrue(work > big * 0.8 && work < big * 2, big + " e " + work);
    }

    @Test
    void sobrasDeExportacaoInterrompidaSaoApagadas() throws Exception {
        Path old = Files.createDirectories(tmp.resolve(".newz-trabalho-123"));
        Files.writeString(old.resolve("bloco-000.mkv"), "x");
        Files.setLastModifiedTime(old, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 24 * 3600_000L));
        Path fresh = Files.createDirectories(tmp.resolve(".newz-trabalho-456")); // pode ser outra exportação rodando
        Path other = Files.createDirectories(tmp.resolve("outra-pasta"));
        Files.setLastModifiedTime(other, java.nio.file.attribute.FileTime.fromMillis(0));
        Exporter.deleteLeftoverWork(tmp);
        assertFalse(Files.exists(old));
        assertTrue(Files.exists(fresh));
        assertTrue(Files.exists(other));
    }
}
