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
}
