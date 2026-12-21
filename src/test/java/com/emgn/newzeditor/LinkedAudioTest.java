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
             "media":[{"id":"m1","path":"G:/Videos/Video carro1 1.mp4","durationMs":552700},
                      {"id":"m3","path":"midia/video modia 1 (1) (áudio 2).m4a","durationMs":552683},
                      {"id":"m2","path":"G:/Videos/Video carro1 2.mp4","durationMs":221550},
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
        // projeto "virei-muie": a voz (dublagem) tem o mesmo tamanho do vídeo e vem vinculada; desvinculada, anda sozinha
        String json = """
            {"format":"newzeditor-project","formatVersion":12,"timeUnit":"ms",
             "media":[{"id":"m1","path":"G:/Videos/Virei mulher.mp4","durationMs":293000},
                      {"id":"m5","path":"midia/Virei mulher (áudio 2).m4a","durationMs":292990},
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
        // projeto "resenhando": o som do vídeo foi separado como "som.m4a" (mesmo tamanho), sem "(áudio N)"
        String json = """
            {"format":"newzeditor-project","formatVersion":12,"timeUnit":"ms",
             "media":[{"id":"m1","path":"G:/Videos/resenhando hehe.mp4","durationMs":990300},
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
}
