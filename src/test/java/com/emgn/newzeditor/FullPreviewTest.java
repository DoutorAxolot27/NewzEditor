package com.emgn.newzeditor;

import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.io.FullPreview;
import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Prévia do vídeo inteiro: os pedaços juntos são o MP4, e editar um trecho só muda o pedaço dele. */
class FullPreviewTest {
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
        List<FullPreview.Chunk> l = FullPreview.plan(p, dir, 0, 1);
        List<Long> ends = new ArrayList<>();
        for (FullPreview.Chunk c : l) ends.add(c.endMs());
        // cortes em 1,5 3,0 4,5 6,0 7,5 9,0: o texto (2,0 a 4,0) tira o 3,0 e a legenda (7,0 a 8,0) tira o 7,5
        assertEquals(List.of(1500L, 4500L, 6000L, 9000L), ends);
        // a música é cortada em cada pedaço, no lugar certo do original e sem repetir o fade
        FullPreview.Chunk second = l.get(1);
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
        // tamanho normal: pedaços de uns 8 a 30 s (aqui o vídeo é curto: um pedaço só)
        assertEquals(1, FullPreview.plan(p, dir).size());
    }

    @Test
    void editarUmTrechoSoMudaOPedacoDele() throws Exception {
        Path dir = ProjectCoreTest.copyExample(tmp);
        Project p = project(dir, false);
        p.captions.clear();
        p.tracks.remove(0); // sem a música, que anda junto com os cortes
        List<FullPreview.Chunk> a = FullPreview.plan(p, dir, 0, 1);
        Project q = ProjectFile.copy(p);
        q.clips.get(3).sourceOutMs -= 500; // c4 mais curto
        List<FullPreview.Chunk> b = FullPreview.plan(q, dir, 0, 1);
        assertEquals(a.size(), b.size());
        for (int i = 0; i < a.size(); i++) {
            boolean same = a.get(i).key().equals(b.get(i).key());
            assertEquals(i != 3, same, "pedaço " + i + (same ? " mudou" : " não devia mudar"));
        }
    }

    /** Os pedaços feitos de verdade, juntos, dão o mesmo vídeo que a exportação (imagem, duração e volume). */
    @Test
    void pedacosJuntosSaoOMp4() throws Exception {
        Path dir = ProjectCoreTest.copyExample(tmp);
        Project p = project(dir, false);
        Files.writeString(dir.resolve("projeto.newz.json"), ProjectFile.toJson(p), StandardCharsets.UTF_8);
        p = ProjectFile.read(dir.resolve("projeto.newz.json"), MediaProbe.ffprobe()).project();
        List<FullPreview.Chunk> l = FullPreview.plan(p, dir, 0, 1);
        assertEquals(5, l.size(), l.stream().map(c -> c.startMs() + "-" + c.endMs()).toList() + " " + p.captions.size() + " legendas");
        StringBuilder list = new StringBuilder();
        for (FullPreview.Chunk c : l) {
            FullPreview.render(dir, c, null, null);
            assertTrue(FullPreview.ready(dir, c));
            list.append("file '").append(FullPreview.rawFile(dir, c).toAbsolutePath().toString().replace('\\', '/')).append("'\n");
        }
        Path txt = tmp.resolve("lista.txt"), joined = tmp.resolve("juntos.mp4"), whole = tmp.resolve("inteiro.mp4");
        Files.writeString(txt, list.toString(), StandardCharsets.UTF_8);
        ExportTest.ffmpeg("-y", "-f", "concat", "-safe", "0", "-i", txt.toString(), "-c", "copy", joined.toString());
        new Exporter(p, dir, FullPreview.settings()).export(whole, MediaProbe.ffprobe(), x -> { });

        long dj = MediaProbe.ffprobe().durationMs(joined).orElseThrow(), dw = MediaProbe.ffprobe().durationMs(whole).orElseThrow();
        assertEquals(dw, dj, 150, "mesma duração");
        for (long t : new long[]{700, 2200, 5000, 7200, 8500}) {
            int[] a = FormatV8Test.gray(whole, t), b = FormatV8Test.gray(joined, t);
            double d = 0;
            for (int i = 0; i < a.length; i++) d += Math.abs(a[i] - b[i]);
            d /= a.length;
            assertTrue(d < 12, "imagem igual em " + t + " ms (diferença média " + d + ")");
        }
        Exporter.Loudness lw = Exporter.loudnessOf(whole), lj = Exporter.loudnessOf(joined);
        assertEquals(lw.inputI(), lj.inputI(), 1.0, "mesmo volume");

        // o ganho do nivelamento: a média dos pedaços chega perto do volume do vídeo inteiro
        int g = FullPreview.gainTenths(dir, l);
        assertEquals(Exporter.LEVEL_LUFS - lw.inputI(), g / 10.0, 1.5, "ganho para -16 LUFS");
        Path lv = FullPreview.leveled(dir, l.get(1), g, true);
        assertTrue(Files.isRegularFile(lv) && lv.getFileName().toString().contains(".g"));
    }
}
