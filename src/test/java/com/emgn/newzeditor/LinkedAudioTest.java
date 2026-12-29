package com.emgn.newzeditor;

import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.LinkedAudio;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Áudio separado de um vídeo anda junto com o trecho dele na faixa principal. */
class LinkedAudioTest {

    static Project project() {
        String json = """
            {"format":"newzeditor-project","formatVersion":3,"timeUnit":"ms",
             "media":[{"id":"m1","path":"midia/gravacao.mp4","durationMs":12000},
                      {"id":"m2","path":"midia/gravacao (áudio 2).m4a","durationMs":12000},
                      {"id":"m3","path":"midia/musica.mp3","durationMs":20000}],
             "tracks":[
               {"id":"v1","kind":"video","main":true,"clips":[
                 {"id":"c1","mediaId":"m1","sourceInMs":0,"sourceOutMs":4000},
                 {"id":"c2","mediaId":"m1","sourceInMs":7000,"sourceOutMs":12000}]},
               {"id":"a1","kind":"audio","clips":[
                 {"id":"s1","mediaId":"m2","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":4000},
                 {"id":"s2","mediaId":"m2","timelineStartMs":4000,"sourceInMs":7000,"sourceOutMs":12000}]},
               {"id":"a2","kind":"audio","clips":[
                 {"id":"s3","mediaId":"m3","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":9000}]}],
             "captions":[]}
            """;
        List<Problem> pr = new ArrayList<>();
        Project p = ProjectFile.parse(json, pr);
        assertTrue(pr.stream().noneMatch(Problem::isError), pr.toString());
        return p;
    }

    private static void change(Project p, Runnable r) {
        Project before = ProjectFile.copy(p);
        r.run();
        LinkedAudio.follow(before, p);
    }

    @Test
    void achaOsAudiosDoVideo() {
        Project p = project();
        assertEquals(List.of(new LinkedAudio.Link("s1", "c1"), new LinkedAudio.Link("s2", "c2")), LinkedAudio.find(p));
    }

    @Test
    void trocarAOrdemLevaOsAudios() {
        Project p = project();
        change(p, () -> { Project.Clip c2 = p.clips.remove(1); p.clips.add(0, c2); });
        assertEquals(0, p.clip("s2").timelineStartMs);
        assertEquals(5000, p.clip("s1").timelineStartMs);
        assertEquals(0, p.clip("s3").timelineStartMs, "a música não muda");
    }

    @Test
    void cortarOComecoCortaOAudio() {
        Project p = project();
        change(p, () -> ClipEdit.apply(p, new ClipEdit.Op(ClipEdit.Kind.TRIM_IN, "c1", 1000, null, -1)));
        assertEquals(1000, p.clip("s1").sourceInMs);
        assertEquals(0, p.clip("s1").timelineStartMs);
        assertEquals(3000, p.clip("s2").timelineStartMs);
    }

    @Test
    void apagarOVideoApagaOAudio() {
        Project p = project();
        change(p, () -> p.clips.remove(0));
        assertNull(p.clip("s1"));
        assertEquals(0, p.clip("s2").timelineStartMs);
    }

    @Test
    void dividirSoOVideoDivideOAudio() {
        Project p = project();
        change(p, () -> ClipEdit.split(p, 2000, "c1"));
        assertEquals(3, p.clips.size());
        assertEquals(3, p.track("a1").clips.size(), "a parte nova do vídeo ganhou o seu pedaço de áudio");
        assertEquals(2000, p.clip("s1").sourceOutMs);
        assertEquals(3, LinkedAudio.find(p).size());
    }

    @Test
    void audioQueVoceMexeuAndaSozinho() {
        Project p = project();
        change(p, () -> { p.clip("s1").timelineStartMs = 500L; p.clips.remove(0); });
        assertNotNull(p.clip("s1"), "você mexeu no áudio: ele não vai embora com o vídeo");
        assertEquals(500, p.clip("s1").timelineStartMs);
    }

    @Test
    void apagarOAudioApagaOVideoEJunta() {
        Project p = project();
        change(p, () -> p.track("a1").clips.remove(p.clip("s1")));
        assertNull(p.clip("c1"), "o vídeo foi junto com o áudio");
        assertEquals(1, p.clips.size());
        assertEquals(0, p.clip("s2").timelineStartMs, "o resto andou para fechar o buraco");
        assertEquals(0, p.clip("s3").timelineStartMs, "a música não muda");
    }

    @Test
    void dividirSoOAudioDivideOVideo() {
        Project p = project();
        change(p, () -> ClipEdit.split(p, 1500, "s1"));
        assertEquals(3, p.clips.size(), "o vídeo também foi dividido");
        assertEquals(1500, p.clip("c1").sourceOutMs);
        assertEquals(3, LinkedAudio.find(p).size());
        // e apagar a metade do áudio apaga a metade do vídeo
        String half = p.track("a1").clips.get(1).id;
        change(p, () -> p.track("a1").clips.remove(p.clip(half)));
        assertEquals(2, p.clips.size());
        assertEquals(1500, p.clip("s2").timelineStartMs);
    }

    @Test
    void audioComOutroNomeMasMesmoTamanhoTambemAndaJunto() {
        String json = """
            {"format":"newzeditor-project","formatVersion":3,"timeUnit":"ms",
             "media":[{"id":"m1","path":"G:/Videos/gravacao 1.mp4","durationMs":552700},
                      {"id":"m3","path":"midia/video modia 1 (1) (áudio 2).m4a","durationMs":552683},
                      {"id":"m2","path":"G:/Videos/gravacao 2.mp4","durationMs":221550},
                      {"id":"m4","path":"midia/video modia 1 (2) (áudio 2).m4a","durationMs":221525}],
             "tracks":[
               {"id":"a1","kind":"any","clips":[
                 {"id":"c3","mediaId":"m3","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":552683},
                 {"id":"c4","mediaId":"m4","timelineStartMs":552725,"sourceInMs":0,"sourceOutMs":221525}]},
               {"id":"v1","kind":"video","main":true,"clips":[
                 {"id":"c1","mediaId":"m1","sourceInMs":0,"sourceOutMs":552700},
                 {"id":"c2","mediaId":"m2","sourceInMs":0,"sourceOutMs":221550}]}],
             "captions":[]}
            """;
        List<Problem> pr = new ArrayList<>();
        Project p = ProjectFile.parse(json, pr);
        assertEquals(List.of(new LinkedAudio.Link("c3", "c1"), new LinkedAudio.Link("c4", "c2")), LinkedAudio.find(p));
        change(p, () -> ClipEdit.split(p, 10000, "c1"));
        assertEquals(3, p.track("a1").clips.size(), "dividir o vídeo divide o áudio");
        String second = p.clips.get(1).id;
        change(p, () -> p.clips.remove(p.clip(second)));
        assertEquals(2, p.track("a1").clips.size(), "apagar o vídeo apaga o áudio");
        assertEquals(10000, p.clip("c4").timelineStartMs, "e o áudio do vídeo seguinte vem junto");
    }

    @Test
    void dublagemDesvinculadaNaoAndaJunto() {
        // projeto dublado: a voz (dublagem) tem o mesmo tamanho do vídeo e vem vinculada; desvinculada, anda sozinha
        String json = """
            {"format":"newzeditor-project","formatVersion":12,"timeUnit":"ms",
             "media":[{"id":"m1","path":"G:/Videos/dublado.mp4","durationMs":293000},
                      {"id":"m5","path":"midia/dublado (áudio 2).m4a","durationMs":292990},
                      {"id":"m2","path":"midia/voz.m4a","durationMs":292990}],
             "tracks":[
               {"id":"jg","kind":"any","clips":[
                 {"id":"jg0","mediaId":"m5","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":1750},
                 {"id":"jg1","mediaId":"m5","timelineStartMs":1750,"sourceInMs":5000,"sourceOutMs":8000}]},
               {"id":"vz","kind":"any","clips":[
                 {"id":"vz0","mediaId":"m2","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":1750,"unlinked":true},
                 {"id":"vz1","mediaId":"m2","timelineStartMs":1750,"sourceInMs":5000,"sourceOutMs":8000,"unlinked":true}]},
               {"id":"v1","kind":"video","main":true,"clips":[
                 {"id":"c1","mediaId":"m1","sourceInMs":0,"sourceOutMs":1750},
                 {"id":"c2","mediaId":"m1","sourceInMs":5000,"sourceOutMs":8000}]}],
             "captions":[]}
            """;
        List<Problem> pr = new ArrayList<>();
        Project p = ProjectFile.parse(json, pr);
        assertEquals(List.of(new LinkedAudio.Link("jg0", "c1"), new LinkedAudio.Link("jg1", "c2")), LinkedAudio.find(p),
                "só o som do jogo fica ligado ao vídeo; a voz desvinculada não");
        change(p, () -> p.track("jg").clips.remove(p.clip("jg0")));
        assertNull(p.clip("c1"), "apagar o som do jogo apaga o vídeo dele");
        assertNotNull(p.clip("vz0"), "a voz (dublagem) fica");
        assertEquals(0L, p.clip("vz0").timelineStartMs, "e não sai do lugar");
        assertEquals(1750L, p.clip("vz1").timelineStartMs);
    }

    @Test
    void somComOutroNomeSemAudioSeparadoAndaJunto() {
        // gravação com o som à parte: o som do vídeo foi separado como "som.m4a" (mesmo tamanho), sem "(áudio N)"
        String json = """
            {"format":"newzeditor-project","formatVersion":12,"timeUnit":"ms",
             "media":[{"id":"m1","path":"G:/Videos/gravacao.mp4","durationMs":990300},
                      {"id":"m2","path":"midia/som.m4a","durationMs":990300}],
             "tracks":[
               {"id":"som","kind":"any","clips":[
                 {"id":"sc0","mediaId":"m2","timelineStartMs":0,"sourceInMs":600,"sourceOutMs":8190},
                 {"id":"sc1","mediaId":"m2","timelineStartMs":7590,"sourceInMs":9200,"sourceOutMs":10200,"unlinked":true}]},
               {"id":"v1","kind":"video","main":true,"clips":[
                 {"id":"c0","mediaId":"m1","sourceInMs":600,"sourceOutMs":8190},
                 {"id":"c1","mediaId":"m1","sourceInMs":9200,"sourceOutMs":10200}]}],
             "captions":[]}
            """;
        List<Problem> pr = new ArrayList<>();
        Project p = ProjectFile.parse(json, pr);
        assertEquals(List.of(new LinkedAudio.Link("sc0", "c0")), LinkedAudio.find(p),
                "o som.m4a alinhado já vem vinculado; o que foi desvinculado anda sozinho");
    }

    @Test
    void dividirOVideoDivideAsDuasTrilhas() {
        // vídeo com 2 trilhas de som separadas (áudio 1 e áudio 2), cada uma numa faixa: as duas ganham o pedaço novo
        String json = """
            {"format":"newzeditor-project","formatVersion":12,"timeUnit":"ms",
             "media":[{"id":"m1","path":"midia/jogo.mp4","durationMs":12000},
                      {"id":"a1","path":"midia/jogo (áudio 1).m4a","durationMs":12000},
                      {"id":"a2","path":"midia/jogo (áudio 2).m4a","durationMs":12000}],
             "tracks":[
               {"id":"t1","kind":"any","clips":[{"id":"s1","mediaId":"a1","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":4000}]},
               {"id":"t2","kind":"any","clips":[{"id":"z1","mediaId":"a2","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":4000}]},
               {"id":"v1","kind":"video","main":true,"clips":[{"id":"c1","mediaId":"m1","sourceInMs":0,"sourceOutMs":4000}]}],
             "captions":[]}
            """;
        Project p = ProjectFile.parse(json, new ArrayList<>());
        assertEquals(2, LinkedAudio.find(p).size());
        change(p, () -> ClipEdit.split(p, 2000, "c1"));
        assertEquals(2, p.track("t1").clips.size(), "a trilha 1 foi dividida");
        assertEquals(2, p.track("t2").clips.size(), "a trilha 2 também");
        assertEquals(4, LinkedAudio.find(p).size());
    }

    private static Project library(String... pathAndMs) {
        Project p = new Project();
        for (int i = 0; i < pathAndMs.length; i += 2) {
            Project.Media m = new Project.Media();
            m.id = "m" + (i / 2 + 1); m.path = pathAndMs[i]; m.durationMs = Long.parseLong(pathAndMs[i + 1]);
            p.media.add(m);
        }
        return p;
    }

    private static String videoOf(Project p, String audio) {
        Project.Media v = LinkedAudio.videoOf(p, p.media(audio));
        return v == null ? null : v.id;
    }

    @Test
    void sabeDeQualVideoEOAudio() {
        // dois vídeos com o mesmo nome, de pastas diferentes: cada áudio é do seu
        Project p = library("G:/a/cena 1.mp4", "4000", "G:/b/cena 1.mp4", "5000", "midia/cena 1 (áudio 2).m4a", "4000", "midia/cena 1-2 (áudio 2).m4a", "5000");
        assertEquals("m1", videoOf(p, "m3"));
        assertEquals("m2", videoOf(p, "m4"));
        assertEquals(List.of(p.media("m4")), LinkedAudio.splitsOf(p, p.media("m2")));
        // com a mesma duração, vale a ordem: o "-2" é do segundo
        p = library("G:/a/r.mp4", "60000", "G:/b/r.mp4", "60000", "midia/r (áudio 2).m4a", "60000", "midia/r-2 (áudio 2).m4a", "60000");
        assertEquals("m1", videoOf(p, "m3"));
        assertEquals("m2", videoOf(p, "m4"));
        // cópia "-2" que é um vídeo de verdade; microfone que acaba antes; vídeo renomeado; música; sem o vídeo
        p = library("midia/x.mp4", "9000", "midia/x-2.mp4", "7000", "midia/x-2 (áudio 2).m4a", "6000");
        assertEquals("m2", videoOf(p, "m3"));
        p = library("midia/novo nome.mp4", "9000", "midia/velho (áudio 2).m4a", "9010", "midia/musica.m4a", "9000", "midia/outro (áudio 2).m4a", "3000", "midia/foto.png", "3000",
                "midia/jogo-12345678901234567890 (áudio 2).m4a", "1000");
        assertEquals("m1", videoOf(p, "m2"));
        assertNull(videoOf(p, "m3"), "música com o mesmo tamanho continua na biblioteca");
        assertNull(videoOf(p, "m4"), "o vídeo dele não está no projeto");
        assertNull(videoOf(p, "m6"));
    }

    @Test
    void poeDeVoltaOAudioApagado() {
        Project p = project();
        assertTrue(LinkedAudio.missing(p, p.clip("c1")).isEmpty() && LinkedAudio.missing(p, p.clip("c2")).isEmpty(), "não falta nenhum");
        p.clip("s2").unlinked = true;
        p.track("a1").clips.remove(p.clip("s2"));
        assertTrue(LinkedAudio.missing(p, p.clip("c1")).isEmpty());
        assertEquals(List.of("c2"), LinkedAudio.lacking(p, p.allClips()), "só o c2 ficou sem o áudio dele");
        p.clip("c2").speed = 2.0;
        List<String> made = ClipEdit.placeSplits(p, p.clip("c2"));
        assertEquals(1, made.size());
        Project.Clip a = p.clip(made.get(0));
        assertEquals(List.of(4000L, 7000L, 12000L, 2.0), List.of(a.timelineStartMs, a.sourceInMs, a.sourceOutMs, a.speed), "no mesmo lugar e pedaço do vídeo");
        assertTrue(p.isBelowMain(p.trackOf(a)) && LinkedAudio.find(p).contains(new LinkedAudio.Link(a.id, "c2")), "embaixo e vinculado");
        assertTrue(ClipEdit.placeSplits(p, p.clip("c2")).isEmpty(), "de novo: já está lá");
        assertTrue(LinkedAudio.missing(p, p.clip("s1")).isEmpty(), "som não tem áudio separado");
        // vídeo por cima: também ganha o dele
        Project.Clip over = new Project.Clip();
        over.id = "o1"; over.mediaId = "m1"; over.sourceInMs = 1000; over.sourceOutMs = 3000; over.timelineStartMs = 500L;
        ClipEdit.placeOnFreeTrack(p, over, Project.TrackKind.VIDEO);
        Project.Clip oa = p.clip(ClipEdit.placeSplits(p, over).get(0));
        assertEquals(List.of(500L, 1000L, 3000L), List.of(oa.timelineStartMs, oa.sourceInMs, oa.sourceOutMs));
    }

    @Test
    void variosUmDepoisDoOutroNaMesmaFaixa() {
        Project p = project();
        List<Project.Clip> run = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Project.Clip c = new Project.Clip();
            c.id = "n" + i; c.mediaId = "m3"; c.sourceOutMs = 1000; c.timelineStartMs = 9000L + i * 1000;
            run.add(c);
        }
        assertSame(p.track("a2"), ClipEdit.placeRun(p, run, Project.TrackKind.AUDIO, "a2", null), "cabem depois da música: na faixa dela");
        p.track("a2").clips.removeAll(run);
        for (Project.Clip c : run) c.timelineStartMs -= 1500; // o primeiro cai em cima da música
        Project.Track fresh = ClipEdit.placeRun(p, run, Project.TrackKind.AUDIO, "a2", null);
        assertEquals(p.tracks.indexOf(p.track("a2")) + 1, p.tracks.indexOf(fresh), "um não cabe: todos numa faixa nova logo acima");
        assertEquals(List.of("n0", "n1", "n2"), fresh.clips.stream().map(c -> c.id).toList());
    }
}
