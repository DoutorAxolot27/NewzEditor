package com.emgn.newzeditor;

import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.BlurRegion;
import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** "Desfocar uma parte": a janelinha borra o que está embaixo dela, onde quer que ela ou o original estejam. */
class BlurRegionTest {

    /** Principal: c1 (0-4 s do arquivo) e c2 (10-16 s); b1 desfoca uma parte do c2, de 5 s a 7 s da timeline. */
    private static Project project() {
        Project p = ProjectFile.parse("""
            {"format":"newzeditor-project","formatVersion":13,"timeUnit":"ms",
             "media":[{"id":"m1","path":"midia/jogo.mp4","durationMs":20000},{"id":"m2","path":"midia/outro.mp4","durationMs":9000}],
             "tracks":[
               {"id":"v1","kind":"video","main":true,"clips":[
                 {"id":"c1","mediaId":"m1","sourceInMs":0,"sourceOutMs":4000},{"id":"c2","mediaId":"m1","sourceInMs":10000,"sourceOutMs":16000}]},
               {"id":"t2","kind":"any","clips":[{"id":"b1","mediaId":"m1","timelineStartMs":5000,"sourceInMs":11000,"sourceOutMs":13000,
                 "color":{"blur":60},"transform":{"crop":[0.3,0.3,0.3,0.3]}}]}],
             "captions":[]}
            """, new ArrayList<>());
        assertEquals("c2", BlurRegion.sourceOf(p, p.clip("b1")).id);
        return p;
    }

    private static Project.Clip after(java.util.function.Consumer<Project> change, Project p) {
        Project before = ProjectFile.copy(p);
        change.accept(p);
        BlurRegion.follow(before, p);
        return p.clip("b1");
    }

    @Test
    void soEJanelinhaEmCimaDoMesmoInstante() {
        Project p = project();
        p.clip("b1").sourceInMs += 500;
        p.clip("b1").sourceOutMs += 500;
        assertFalse(BlurRegion.is(p, p.clip("b1")), "mostra outro instante: é um item comum");
        assertFalse(BlurRegion.is(p, p.clip("c1")));
        p = project();
        p.clip("b1").color = null;
        assertFalse(BlurRegion.is(p, p.clip("b1")), "sem desfoque é um recorte comum");
    }

    @Test
    void arrastarMoveSoAJanelinhaEParaNaBorda() {
        double[] c = BlurRegion.move(new double[]{0.3, 0.3, 0.3, 0.3}, 0.2, -0.1);
        assertArrayEquals(new double[]{0.5, 0.2, 0.1, 0.4}, c, 1e-6);
        c = BlurRegion.move(c, 5, -5);
        assertArrayEquals(new double[]{0.6, 0, 0, 0.6}, c, 1e-6, "na borda ela para, do mesmo tamanho");
        assertTrue(Project.Transform.cropOk(c));
    }

    @Test
    void puxarCantoDeixaOOpostoParado() {
        double[] start = {0.3, 0.3, 0.3, 0.3};
        assertArrayEquals(new double[]{0.3, 0.3, 0.1, 0.2}, BlurRegion.resize(start, 2, 0.2, 0.1), 1e-6);
        assertArrayEquals(new double[]{0.1, 0.3, 0.3, 0.2}, BlurRegion.resize(start, 3, -0.2, 0.1), 1e-6);
        double[] tiny = BlurRegion.resize(start, 0, 9, 9);
        assertEquals(BlurRegion.MIN_SIZE, 1 - tiny[0] - tiny[2], 1e-6);
        double[] all = BlurRegion.resize(BlurRegion.resize(start, 0, -9, -9), 2, 9, 9);
        Project.Transform t = new Project.Transform();
        t.crop = all;
        assertTrue(t.hasCrop() && Project.Transform.cropOk(all), "cobrindo tudo continua sendo janelinha");
    }

    @Test
    void copiaQueTinhaSaidoDoLugarVoltaSemAJanelinhaPular() {
        Project.Transform copy = new Project.Transform(), source = new Project.Transform();
        copy.crop = new double[]{0.4, 0.4, 0.4, 0.4};
        copy.x = 0.7; copy.y = 0.4; // arrastada no editor antigo
        Project.Transform t = BlurRegion.rebase(copy, source, 1920, 1080, 1920, 1080);
        assertEquals(0.5, t.x);
        assertArrayEquals(new double[]{0.7, 0.4, 0.2, 0.2}, BlurRegion.window(t), 1e-3);
        // original com metade do tamanho, girado e espelhado: a conta volta para a imagem dele
        source.scale = 0.5; source.rotation = 90; source.flipH = true;
        t = BlurRegion.rebase(copy, source, 1920, 1080, 1920, 1080);
        assertEquals(0.5, t.scale);
        assertEquals(90, t.rotation);
        assertArrayEquals(new double[]{0.4, 0.4}, new double[]{BlurRegion.window(t)[2], BlurRegion.window(t)[3]}, 1e-3);
    }

    @Test
    void originalAndaNaTimelineEAJanelinhaVaiJunto() {
        Project p = project();
        Project.Clip b = after(x -> x.clips.remove(0), p); // apagou o c1: o c2 começa 4 s antes
        assertEquals(1000, b.timelineStartMs);
        assertEquals(11000, b.sourceInMs);
        assertEquals("c2", BlurRegion.sourceOf(p, b).id);
    }

    @Test
    void originalMudaDeVelocidadeDeLugarEDeTamanho() {
        Project p = project();
        Project.Clip b = after(x -> x.clip("c2").speed = 2.0, p);
        assertEquals(2.0, b.speed);
        assertEquals(4500, b.timelineStartMs);
        assertEquals(1000, b.durationMs());
        b = after(x -> { Project.Transform t = new Project.Transform(); t.scale = 1.5; t.x = 0.6; x.clip("c2").transform = t; }, p);
        assertEquals(1.5, b.tf().scale);
        assertEquals(0.6, b.tf().x);
        assertArrayEquals(new double[]{0.3, 0.3, 0.3, 0.3}, b.tf().crop);
    }

    @Test
    void levadaParaOutroInstanteBorraOQueEstaLa() {
        Project p = project();
        Project.Clip b = after(x -> x.clip("b1").timelineStartMs = 3000L, p); // agora em cima do c1, que acaba em 4 s
        assertEquals(3000, b.sourceInMs, "o instante do c1 que aparece embaixo dela");
        assertEquals(4000, b.sourceOutMs, "e acaba no corte");
        assertEquals("c1", BlurRegion.sourceOf(p, b).id);
    }

    @Test
    void apagarOTrechoTiraAJanelinhaDele() {
        Project p = project();
        assertNull(after(x -> x.clips.remove(1), p));
    }

    @Test
    void esticadaAlemDoCorteAcabaNoCorte() {
        Project p = project();
        Project.Clip b = after(x -> x.clip("b1").sourceOutMs = 18000, p);
        assertEquals(10000, b.timelineStartMs + b.durationMs(), "o c2 acaba em 10 s");
    }

    @Test
    void dividirOOriginalNaoMudaAJanelinha() {
        Project p = project();
        Project.Clip b = after(x -> {
            Project.Clip half = ProjectFile.copy(x).clip("c2");
            half.id = "c9";
            half.sourceInMs = 12000;
            x.clip("c2").sourceOutMs = 12000;
            x.main.clips.add(half);
        }, p);
        assertEquals(5000, b.timelineStartMs);
        assertEquals(2000, b.durationMs());
    }

    @Test
    void itemComumComRecorteEDesfoqueNaoEMexido() {
        Project p = project();
        p.clip("b1").mediaId = "m2";
        p.clip("b1").sourceInMs = 0;
        p.clip("b1").sourceOutMs = 2000;
        Project.Clip b = after(x -> x.clips.remove(0), p);
        assertEquals(5000, b.timelineStartMs);
        assertEquals("m2", b.mediaId);
    }

    @Test
    void novaJanelinhaFicaAcimaDoOriginal() {
        Project p = project();
        Project.Clip over = new Project.Clip();
        over.id = "o1"; over.mediaId = "m2"; over.timelineStartMs = 0L; over.sourceOutMs = 2000;
        Project.Track t3 = com.emgn.newzeditor.model.ClipEdit.newTrack(p, Project.TrackKind.VIDEO, null);
        t3.clips.add(over);
        Project.Clip r = new Project.Clip();
        r.id = "r1"; r.mediaId = "m2"; r.timelineStartMs = 0L; r.sourceOutMs = 2000;
        BlurRegion.place(p, r, over); // a faixa t2 está livre ali, mas fica embaixo do original
        assertTrue(p.tracks.indexOf(p.trackOf(r)) > p.tracks.indexOf(t3));
    }

    @Test
    void unmapEOContrarioDeMap() {
        double[] hm = Project.Transform.homography(new double[]{0, 0, 1, 0.15, 1, 0.85, 0, 1});
        double[] a = Project.Transform.map(hm, 0.7, 0.2), b = Project.Transform.unmap(hm, a[0], a[1]);
        assertArrayEquals(new double[]{0.7, 0.2}, b, 1e-9);
    }
}
