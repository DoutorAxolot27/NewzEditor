package com.emgn.newzeditor;

import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.BlurRegion;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.LinkedAudio;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Ripple;
import com.emgn.newzeditor.model.Timeline;
import com.emgn.newzeditor.ui.TextRenderer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Pôr e tirar trechos da principal: o que vem depois anda junto em todas as faixas (etapa 2 da lista de 28/12/2026). */
class RippleTest {

    private static Project.Clip clip(String id, String media, Long at, long in, long out) {
        Project.Clip c = new Project.Clip();
        c.id = id; c.mediaId = media; c.timelineStartMs = at; c.sourceInMs = in; c.sourceOutMs = out;
        return c;
    }

    private static void track(Project p, String id, boolean below, Project.Clip... clips) {
        Project.Track t = new Project.Track();
        t.id = id; t.kind = Project.TrackKind.ANY;
        t.clips.addAll(List.of(clips));
        if (below) p.tracks.add(0, t); else p.tracks.add(t);
    }

    /** Principal a 0–10 s, b 10–20 s, c 20–30 s, com o áudio de cada um, música, textos, efeito e marcadores. */
    private static Project project() {
        Project p = new Project();
        p.title = "ripple";
        for (String[] m : new String[][]{{"v", "jogo.mp4", "60000"}, {"s", "jogo (áudio 2).m4a", "60000"}, {"m", "musica.mp3", "200000"}, {"e", "efeito.wav", "1000"}}) {
            Project.Media x = new Project.Media();
            x.id = m[0]; x.path = m[1]; x.durationMs = Long.parseLong(m[2]);
            p.media.add(x);
        }
        p.clips.addAll(List.of(clip("a", "v", null, 0, 10000), clip("b", "v", null, 10000, 20000), clip("c", "v", null, 20000, 30000)));
        track(p, "som", true, clip("sa", "s", 0L, 0, 10000), clip("sb", "s", 10000L, 10000, 20000), clip("sc", "s", 20000L, 20000, 30000));
        track(p, "musica", true, clip("m1", "m", 0L, 0, 25000), clip("m2", "m", 25000L, 25000, 40000));
        track(p, "textos", false, TextRenderer.newTextClip("t1", 2000, 2000, "um"), TextRenderer.newTextClip("t2", 12000, 2000, "dois"),
                TextRenderer.newTextClip("t3", 20000, 2000, "três"), TextRenderer.newTextClip("t4", 23000, 2000, "quatro"));
        track(p, "efeitos", true, clip("e1", "e", 9950L, 0, 1000), clip("e2", "e", 28000L, 0, 1000));
        for (long at : new long[]{5000, 15000, 24000}) {
            Project.Marker k = new Project.Marker();
            k.id = "k" + at; k.atMs = at; k.note = "x";
            p.markers.add(k);
        }
        Project.Caption cap = new Project.Caption();
        cap.id = "l1"; cap.clipId = "c"; cap.startMs = 1000; cap.endMs = 2000; cap.text = "legenda";
        p.captions.add(cap);
        return p;
    }

    /** Como o editor faz numa edição. */
    private static void edit(Project p, Runnable change) {
        Project before = ProjectFile.copy(p);
        change.run();
        LinkedAudio.follow(before, p);
        BlurRegion.follow(before, p);
    }

    private static long at(Project p, String id) { return new Timeline(p).clipStartMs(id); }

    @Test
    void videoPostoNoMeioEmpurraTudoOQueVemDepois() {
        Project p = project();
        edit(p, () -> ClipEdit.insert(p, 1, clip("novo", "v", null, 40000, 45000), true));
        assertEquals(List.of("a", "novo", "b", "c"), p.clips.stream().map(c -> c.id).toList());
        // antes do ponto: nada anda
        assertEquals(0, at(p, "sa"));
        assertEquals(2000, at(p, "t1"));
        // depois: tudo 5 s para a frente, nas faixas de cima e de baixo
        assertEquals(15000, at(p, "sb"));
        assertEquals(25000, at(p, "sc"));
        assertEquals(17000, at(p, "t2"));
        assertEquals(25000, at(p, "t3"));
        assertEquals(28000, at(p, "t4"));
        assertEquals(33000, at(p, "e2"));
        assertEquals(14950, at(p, "e1"), "50 ms antes do corte é do trecho de depois");
        assertEquals(30000, at(p, "m2"));
        // a música que atravessa fica inteira
        assertEquals(0, at(p, "m1"));
        assertEquals(25000, p.clip("m1").durationMs());
        assertEquals(List.of(5000L, 20000L, 29000L), p.markers.stream().map(m -> m.atMs).toList());
        assertEquals(26000, new Timeline(p).captionStartMs(p.captions.get(0)));
        assertEquals(5, p.tracks.size(), "nenhuma faixa nova");
    }

    @Test
    void noFimOuNaPrincipalVaziaNaoEmpurraNada() {
        Project p = project();
        String extras = extras(p);
        edit(p, () -> ClipEdit.insert(p, 3, clip("novo", "v", null, 40000, 45000), true));
        assertEquals(extras, extras(p));
        // música e textos já montados e nenhum vídeo ainda: o primeiro vídeo entra embaixo deles
        Project q = project();
        q.clips.clear();
        q.captions.clear();
        String before = extras(q);
        ClipEdit.insert(q, 0, clip("novo", "v", null, 40000, 45000), true);
        assertEquals(before, extras(q));
    }

    @Test
    void itemEmOutraFaixaNaoEmpurraNada() {
        Project p = project();
        ClipEdit.placeOnFreeTrack(p, TextRenderer.newTextClip("titulo", 10000, 4000, "título"), Project.TrackKind.TEXT);
        assertEquals(12000, at(p, "t2"));
        assertEquals(20000, at(p, "sc"));
        assertEquals(25000, at(p, "m2"));
    }

    @Test
    void apagarDaPrincipalPuxaOQueVemDepois() {
        Project p = project();
        Ripple.Result[] r = new Ripple.Result[1];
        edit(p, () -> r[0] = ClipEdit.delete(p, List.of("b"), true));
        assertEquals(List.of("a", "c"), p.clips.stream().map(c -> c.id).toList());
        assertNull(p.clip("sb"), "o áudio vinculado sai com o vídeo");
        assertEquals(10000, at(p, "sc"));
        assertEquals(10000, at(p, "t3"));
        assertEquals(13000, at(p, "t4"));
        assertEquals(18000, at(p, "e2"));
        // o que estava em cima do trecho não é apagado: fica no instante dele, em outra faixa se precisar
        assertEquals(12000, at(p, "t2"));
        assertEquals(2000, p.clip("t2").durationMs());
        assertNotSame(p.trackOf(p.clip("t4")), p.trackOf(p.clip("t2")), "o t2 (12–14 s) ficaria em cima do t4 (13–15 s)");
        assertFalse(p.isBelowMain(p.trackOf(p.clip("t2"))));
        assertEquals(1, r[0].relocated());
        // a música que atravessa acaba onde a seguinte começa: nunca duas tocando juntas
        assertEquals(15000, at(p, "m2"));
        assertEquals(15000, p.clip("m1").durationMs());
        assertEquals(1, r[0].shortened());
        assertEquals(List.of(5000L, 10000L, 14000L), p.markers.stream().map(m -> m.atMs).toList());
    }

    @Test
    void apagarOAudioVinculadoTambemPuxa() {
        Project p = project();
        edit(p, () -> ClipEdit.delete(p, List.of("sb"), true));
        assertNull(p.clip("b"));
        assertEquals(10000, at(p, "sc"));
        assertEquals(13000, at(p, "t4"));
    }

    @Test
    void semOAudioSeguindoOVideoTudoAndaPelaPosicao() {
        Project p = project();
        ClipEdit.insert(p, 1, clip("novo", "v", null, 40000, 45000), false);
        assertEquals(15000, at(p, "sb"));
        assertEquals(17000, at(p, "t2"));
        Project q = project();
        ClipEdit.delete(q, List.of("b"), false);
        assertNotNull(q.clip("sb"), "o áudio não é do vídeo: não é apagado");
        assertEquals(10000, at(q, "sc"));
    }

    @Test
    void faixaTravadaNaoAnda() {
        Project p = project();
        p.track("textos").locked = true;
        String was = ProjectFile.toJson(p);
        edit(p, () -> ClipEdit.insert(p, 0, clip("novo", "v", null, 40000, 45000), true));
        assertEquals(12000, at(p, "t2"));
        assertEquals(30000, at(p, "m2"));
        assertNotEquals(was, ProjectFile.toJson(p));
    }

    @Test
    void entrarNaPrincipalESairDelaTambemLevaOQueVemDepois() {
        Project p = project();
        track(p, "cima", false, clip("o", "v", 1000L, 50000, 53000));
        edit(p, () -> assertNull(ClipEdit.apply(p, ClipEdit.Op.toMain("o", p.main.id, 1))));
        assertEquals(15000, at(p, "t2"));
        assertEquals(13000, at(p, "sb"));
        edit(p, () -> assertNull(ClipEdit.apply(p, ClipEdit.Op.move("o", 0, ClipEdit.NEW_TRACK))));
        assertEquals(12000, at(p, "t2"));
        assertEquals(10000, at(p, "sb"));
        assertEquals(10000, at(p, "o"));
        // só trocar a ordem não empurra os textos
        edit(p, () -> assertNull(ClipEdit.apply(p, ClipEdit.Op.reorder("c", 0))));
        assertEquals(12000, at(p, "t2"));
        assertEquals(0, at(p, "sc"));
    }

    @Test
    void colarNaPrincipalEmpurraEOAudioDaCopiaNasce() {
        Project p = project();
        edit(p, () -> assertEquals(1, ClipEdit.paste(p, ProjectFile.copy(p), List.of("c"), 10000, 1).size()));
        assertEquals(20000, at(p, "b"));
        assertEquals(20000, at(p, "sb"));
        assertEquals(22000, at(p, "t2"));
        assertEquals(33000, at(p, "t4"));
        assertTrue(p.allClips().stream().anyMatch(c -> "s".equals(c.mediaId) && c.timelineStartMs == 10000 && c.sourceInMs == 20000), "o som da cópia");
    }

    @Test
    void aJanelinhaDeDesfoqueVaiComOOriginal() {
        Project p = project();
        Project.Clip b = clip("d", "v", 22000L, 22000, 24000);
        b.volume = 0.0;
        b.color = new Project.ColorAdjust();
        b.color.blur = 60;
        b.transform = new Project.Transform();
        b.transform.crop = new double[]{0.3, 0.3, 0.3, 0.3};
        track(p, "desfoque", false, b);
        assertTrue(BlurRegion.is(p, b));
        edit(p, () -> ClipEdit.insert(p, 1, clip("novo", "v", null, 40000, 45000), true));
        assertEquals(27000, at(p, "d"));
        assertTrue(BlurRegion.is(p, p.clip("d")));
        edit(p, () -> ClipEdit.delete(p, List.of("c"), true));
        assertNull(p.clip("d"), "o que ela borrava saiu");
    }

    /** O som acertado uns ms em relação ao vídeo (projeto de verdade: 33 ms em 200 trechos) não perde o acerto. */
    @Test
    void oAcertoFinoDoAudioContinua() {
        Project p = project();
        for (String id : List.of("sb", "sc")) { p.clip(id).sourceInMs -= 33; p.clip(id).sourceOutMs -= 33; }
        String was = ProjectFile.toJson(p);
        edit(p, () -> p.clip("t1").text.content = p.clip("t1").text.content);
        assertEquals(was, ProjectFile.toJson(p), "uma edição qualquer não mexe nele");
        edit(p, () -> ClipEdit.insert(p, 1, clip("novo", "v", null, 40000, 45000), true));
        assertEquals(15000, at(p, "sb"));
        assertEquals(9967, p.clip("sb").sourceInMs);
        edit(p, () -> ClipEdit.delete(p, List.of("novo"), true));
        assertEquals(was, ProjectFile.toJson(p));
        // aparar o vídeo apara o som, com o mesmo acerto
        edit(p, () -> assertNull(ClipEdit.apply(p, new ClipEdit.Op(ClipEdit.Kind.TRIM_OUT, "b", -2000, null, -1))));
        assertEquals(17967, p.clip("sb").sourceOutMs);
    }

    /** Trecho posto antes de outro que continua quase no mesmo ponto do arquivo: o áudio é de quem mais coincide. */
    @Test
    void oAudioNaoTrocaDeDonoNumCorteQuaseEmendado() {
        Project p = project();
        String was = ProjectFile.toJson(p);
        edit(p, () -> ClipEdit.insert(p, 1, clip("novo", "v", null, 5000, 10037), true));
        assertEquals("b", LinkedAudio.find(p).stream().filter(l -> l.audioId().equals("sb")).findFirst().orElseThrow().videoId());
        edit(p, () -> ClipEdit.delete(p, List.of("novo"), true));
        assertEquals(was, ProjectFile.toJson(p));
    }

    /** Pôr um vídeo e apagar em seguida volta exatamente ao que era, em qualquer lugar e com qualquer coisa em volta. */
    @Test
    void porEApagarVoltaAoQueEra() {
        for (int seed = 0; seed < 400; seed++) {
            Random r = new Random(seed);
            Project p = project();
            for (int i = 0; i < 12; i++) {
                Project.Clip x = r.nextBoolean() ? TextRenderer.newTextClip("z" + i, r.nextInt(33000), 200 + r.nextInt(9000), "z") : clip("z" + i, "m", (long) r.nextInt(33000), 0, 200 + r.nextInt(20000));
                ClipEdit.placeOnFreeTrack(p, x, p.kindOf(x));
            }
            String was = ProjectFile.toJson(p);
            int at = r.nextInt(4), len = 100 + r.nextInt(20000);
            edit(p, () -> ClipEdit.insert(p, at, clip("novo", "v", null, 35000, 35000 + len), true));
            if (at < 3) assertNotEquals(was, ProjectFile.toJson(p));
            edit(p, () -> ClipEdit.delete(p, List.of("novo"), true));
            assertEquals(was, ProjectFile.toJson(p), "seed " + seed + ", posição " + at + ", " + len + " ms");
        }
    }

    // ---------------------------------------------------------------- passa do fim do arquivo (2.5)

    @Test
    void oQuePassaDoFimDoArquivoAcabaOndeEleAcaba() {
        Project p = project();
        // o som é 6 s menor do que o projeto pensa (24 s): a sc (20–30 s) passa do fim
        assertEquals(List.of("sc"), ClipEdit.cutPastEnd(p, Map.of("s", 24000L), true));
        assertEquals(24000, p.clip("sc").sourceOutMs);
        assertEquals(20000, at(p, "sc"));
        assertEquals(20000, p.clip("sb").sourceOutMs);
        assertTrue(ClipEdit.cutPastEnd(p, Map.of("s", 24000L), true).isEmpty(), "uma vez só");
        // sem saber a duração de verdade, não mexe
        assertTrue(ClipEdit.cutPastEnd(p, Map.of(), true).isEmpty());
    }

    @Test
    void videoEncurtadoNaPrincipalPuxaOResto() {
        Project p = project();
        p.clips.add(1, clip("d", "v", null, 50000, 60000)); // a 0–10, d 10–20, b 20–30, c 30–40
        for (String id : List.of("sb", "sc", "t2", "t3", "t4")) p.clip(id).timelineStartMs += 10000;
        Project.Caption cap = new Project.Caption();
        cap.id = "l2"; cap.clipId = "d"; cap.startMs = 1000; cap.endMs = 9000; cap.text = "comprida";
        p.captions.add(cap);
        assertEquals(List.of("d"), ClipEdit.cutPastEnd(p, Map.of("v", 57000L), true));
        assertEquals(7000, p.clip("d").durationMs());
        assertEquals(17000, at(p, "sb"));
        assertEquals(27000, at(p, "sc"));
        assertEquals(19000, at(p, "t2"));
        assertEquals(7000, cap.endMs);
    }

    @Test
    void oQueEstaTodoDepoisDoFimFicaComOErro() {
        Project p = project();
        assertEquals(List.of(), ClipEdit.cutPastEnd(p, Map.of("m", 0L), true));
        assertEquals(List.of("m1"), ClipEdit.cutPastEnd(p, Map.of("m", 20000L), true), "a m2 (25–40 s) não tem o que mostrar");
        assertEquals(40000, p.clip("m2").sourceOutMs);
    }

    // ---------------------------------------------------------------- tesoura (2.1)

    @Test
    void aTesouraCortaSoOEscolhidoEOVinculado() {
        Project p = project();
        int all = p.allClips().size();
        edit(p, () -> assertEquals(2, ClipEdit.splitThese(p, 15000, LinkedAudio.together(p, List.of("b"))).size()));
        assertEquals(all + 2, p.allClips().size(), "o vídeo e o áudio dele");
        assertEquals(25000, p.clip("m1").durationMs(), "a música não");
        // pelo áudio dá na mesma
        Project q = project();
        edit(q, () -> assertEquals(2, ClipEdit.splitThese(q, 15000, LinkedAudio.together(q, List.of("sb"))).size()));
        assertEquals(4, q.clips.size());
        // música e texto escolhidos: só eles
        Project s = project();
        edit(s, () -> assertEquals(2, ClipEdit.splitThese(s, 13000, LinkedAudio.together(s, List.of("m1", "t2"))).size()));
        assertEquals(3, s.clips.size());
        // sem escolha: tudo
        Project u = project();
        edit(u, () -> assertEquals(4, ClipEdit.splitThese(u, 13000, null).size()));
    }

    private static String extras(Project p) {
        StringBuilder s = new StringBuilder();
        for (Project.Track t : p.extraTracks()) for (Project.Clip c : t.clips) s.append(t.id).append(c.id).append(c.timelineStartMs).append('+').append(c.durationMs()).append(' ');
        for (Project.Marker m : p.markers) s.append(m.atMs).append(' ');
        return s.toString();
    }
}
