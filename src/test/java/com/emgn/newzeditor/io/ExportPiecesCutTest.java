package com.emgn.newzeditor.io;

import com.emgn.newzeditor.ProjectCoreTest;
import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Onde a exportação divide um vídeo comprido, e a limpeza do que a prévia antiga deixava no disco. */
class ExportPiecesCutTest {
    @TempDir Path tmp;

    /** 6 trechos de 1,5 s (com cortes), uma "música" atrás com fade, uma legenda que passa de um corte e, se pedir, um texto. */
    static Project project(Path dir, boolean withText) throws Exception {
        Project p = ProjectFile.read(dir.resolve("projeto.newz.json"), MediaProbe.ffprobe()).project();
        p.clips.clear();
        p.captions.clear();
        long[] ins = {0, 3000, 6000, 9000, 1000, 4000};
        for (int i = 0; i < ins.length; i++) {
            Project.Clip c = new Project.Clip();
            c.id = "c" + (i + 1);
            c.mediaId = "m1";
            c.sourceInMs = ins[i];
            c.sourceOutMs = ins[i] + 1500;
            p.clips.add(c);
        }
        // som atrás da principal (só o som toca), do 0 ao fim, com fade nas pontas
        Project.Track music = new Project.Track();
        music.id = "a1";
        music.kind = Project.TrackKind.ANY;
        Project.Clip s = new Project.Clip();
        s.id = "s1";
        s.mediaId = "m1";
        s.sourceInMs = 2000;
        s.sourceOutMs = 11000;
        s.timelineStartMs = 0L;
        s.volume = 0.5;
        s.fadeInMs = 500L;
        s.fadeOutMs = 500L;
        music.clips.add(s);
        p.tracks.add(0, music);
        // legenda de 7,0 s a 8,0 s: passa do corte de 7,5 s
        Project.Caption cap = new Project.Caption();
        cap.id = "t1";
        cap.clipId = "c5";
        cap.startMs = 1000;
        cap.endMs = 2000;
        cap.text = "Legenda que passa do corte";
        p.captions.add(cap);
        if (withText) {
            Project.Track over = new Project.Track();
            over.id = "x";
            over.kind = Project.TrackKind.ANY;
            Project.Clip t = new Project.Clip();
            t.id = "x1";
            t.timelineStartMs = 2000L;
            t.sourceInMs = 0;
            t.sourceOutMs = 2000;
            t.text = new Project.Text();
            t.text.content = "Oi";
            over.clips.add(t);
            p.tracks.add(over);
        }
        return p;
    }

    @Test
    void pedacosAcabamSoEmCortesLivres() throws Exception {
        Path dir = ProjectCoreTest.copyExample(tmp);
        Project p = project(dir, true);
        List<ExportPieces.Piece> l = ExportPieces.plan(p, 0, 1, Integer.MAX_VALUE);
        List<Long> ends = new ArrayList<>();
        for (ExportPieces.Piece c : l) ends.add(c.endMs());
        // cortes em 1,5 3,0 4,5 6,0 7,5 9,0: o texto (2,0 a 4,0) tira o 3,0 e a legenda (7,0 a 8,0) tira o 7,5
        assertEquals(List.of(1500L, 4500L, 6000L, 9000L), ends);
        // a música é cortada em cada pedaço, no lugar certo do original e sem repetir o fade
        ExportPieces.Piece second = l.get(1);
        Project.Clip s = second.sub().clip("s1");
        assertEquals(0L, s.timelineStartMs);
        assertEquals(2000 + 1500, s.sourceInMs);
        assertEquals(3000, s.durationMs());
        assertNull(s.fadeInMs);
        assertNull(s.fadeOutMs);
        assertEquals(500L, l.get(3).sub().clip("s1").fadeOutMs, "o fade do fim fica no último pedaço");
        // o texto vai inteiro para o pedaço dele, contado do começo do pedaço
        assertEquals(500L, second.sub().clip("x1").timelineStartMs);
        assertNull(l.get(0).sub().clip("x1"));
        // no tamanho de verdade, um vídeo curto fica num pedaço só
        assertEquals(1, ExportPieces.plan(p, Exporter.PIECE_MIN_MS, Exporter.PIECE_MAX_MS, Exporter.PIECE_CLIPS).size());
    }

    /** A pasta da prévia antiga some, mas a cópia leve ao lado e um arquivo que não é dela ficam. */
    @Test
    void limpaSoOsVideosDaPreviaAntiga() throws Exception {
        Path previa = Files.createDirectories(tmp.resolve(".newz-cache/previa/montagem")).getParent(), old = previa.resolve("montagem");
        Path copy = Files.writeString(previa.resolve("clipe-720.mp4"), "x");
        Files.writeString(old.resolve("0123456789abcdef0123.mp4"), "x");
        Files.writeString(old.resolve("0123456789abcdef0123.g35.mp4"), "x");
        Files.writeString(old.resolve("0123456789abcdef0123.lufs"), "x");
        Files.writeString(Files.createDirectories(old.resolve("0123456789abcdef0123.fazendo.1")).resolve("a.txt"), "x");
        ProjectStore.dropOldMontage(tmp);
        for (int i = 0; i < 100 && Files.exists(old); i++) Thread.sleep(50);
        assertFalse(Files.exists(old));
        assertTrue(Files.exists(copy));

        Path mine = Files.writeString(Files.createDirectories(old).resolve("meu video.mp4"), "x");
        Path piece = Files.writeString(old.resolve("aaaaaaaaaaaaaaaaaaaa.mp4"), "x");
        ProjectStore.dropOldMontage(tmp);
        for (int i = 0; i < 100 && Files.exists(piece); i++) Thread.sleep(50);
        assertFalse(Files.exists(piece));
        assertTrue(Files.exists(mine), "um arquivo que não é da prévia antiga não é apagado");
    }
}
