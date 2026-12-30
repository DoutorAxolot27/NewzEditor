package com.emgn.newzeditor;

import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.BlurRegion;
import com.emgn.newzeditor.model.ClipEdit;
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

    // ---------------------------------------------------------------- o desfoque inteiro, por cima dos cortes

    /** Cortes em 4, 7 e 12 s (c1, c2, c3 e uma imagem i4 até 15 s); b1 desfoca o c1 inteiro. */
    private static Project cuts() {
        Project p = ProjectFile.parse("""
            {"format":"newzeditor-project","formatVersion":15,"timeUnit":"ms",
             "media":[{"id":"m1","path":"midia/jogo.mp4","durationMs":60000},{"id":"m2","path":"midia/foto.png","durationMs":5000}],
             "tracks":[
               {"id":"v1","kind":"video","main":true,"clips":[
                 {"id":"c1","mediaId":"m1","sourceInMs":0,"sourceOutMs":4000},{"id":"c2","mediaId":"m1","sourceInMs":10000,"sourceOutMs":16000,"speed":2.0},
                 {"id":"c3","mediaId":"m1","sourceInMs":20000,"sourceOutMs":25000,"color":{"exposure":20}},{"id":"i4","mediaId":"m2","sourceInMs":0,"sourceOutMs":3000}]},
               {"id":"t2","kind":"any","clips":[{"id":"b1","mediaId":"m1","timelineStartMs":0,"sourceInMs":0,"sourceOutMs":4000,"volume":0,
                 "color":{"blur":60},"transform":{"crop":[0.3,0.3,0.3,0.3]}}]}],
             "captions":[]}
            """, new ArrayList<>());
        assertTrue(BlurRegion.is(p, p.clip("b1")));
        return p;
    }

    /** Uma edição do jeito do editor: a operação e depois o que acompanha. */
    private static String edit(Project p, ClipEdit.Op op) {
        Project before = ProjectFile.copy(p);
        String no = ClipEdit.apply(p, op);
        BlurRegion.follow(before, p);
        return no;
    }

    private static String shape(Project p, String track) {
        StringBuilder b = new StringBuilder();
        for (java.util.List<Project.Clip> r : BlurRegion.runs(p, p.track(track))) {
            for (Project.Clip c : r) b.append(c.timelineStartMs).append('-').append(c.timelineStartMs + c.durationMs()).append('(').append(BlurRegion.sourceOf(p, c).id).append(") ");
            b.append("| ");
        }
        return b.toString().strip();
    }

    @Test
    void esticarPassaPorCimaDosCortesEEncurtarVolta() {
        Project p = cuts();
        assertNull(edit(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, "b1", 5000)));
        assertEquals("0-4000(c1) 4000-7000(c2) 7000-9000(c3) |", shape(p, "t2"), "um desfoque só, com uma cópia por trecho");
        java.util.List<Project.Clip> run = BlurRegion.run(p, p.clip("b1"));
        assertEquals(2.0, run.get(1).speed, "a cópia tem a velocidade do trecho dela");
        assertEquals(10000, run.get(1).sourceInMs);
        assertEquals(16000, run.get(1).sourceOutMs, "no corte ela acaba junto com o trecho, sem quadro de fora");
        assertEquals(20, run.get(2).color.exposure, "e as cores dele");
        for (Project.Clip c : run) {
            assertEquals(60, c.color.blur);
            assertEquals(0.0, c.volume, "o som não toca dobrado");
            assertArrayEquals(new double[]{0.3, 0.3, 0.3, 0.3}, c.tf().crop);
        }
        // puxar o fim por qualquer uma das cópias mexe no desfoque inteiro
        assertNull(edit(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, run.get(2).id, 5000)));
        assertEquals("0-4000(c1) 4000-7000(c2) 7000-12000(c3) 12000-14000(i4) |", shape(p, "t2"), "por cima de imagem também");
        assertNull(edit(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, "b1", 90000)));
        assertEquals(15000, end(p), "não passa do fim do vídeo");
        assertNull(edit(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, "b1", -13000)));
        assertEquals("0-2000(c1) |", shape(p, "t2"), "encurtar engole as cópias que sobram");
        assertNull(edit(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, "b1", -9000)));
        assertEquals(ClipEdit.MIN_MS, end(p), "nunca some");
    }

    /** Um trecho de 44 ms apagado: a cópia dele ficava, porque o trecho seguinte continua a 11 ms dali no original. */
    @Test
    void apagarUmTrechoCurtinhoLevaACopiaDele() {
        Project p = cuts();
        Project.Clip a = p.clip("c1"), b = p.clip("c2"), c = p.clip("c3");
        a.sourceInMs = 9000; a.sourceOutMs = 9488; b.sourceInMs = 9488; b.sourceOutMs = 9499; c.sourceInMs = 9499; c.sourceOutMs = 12532;
        for (Project.Clip x : java.util.List.of(a, b, c)) x.speed = 0.25;
        Project.Clip blur = p.clip("b1");
        blur.speed = 0.25; blur.sourceInMs = 9000; blur.sourceOutMs = 9488;
        long[][] parts = {{9488, 9499, 1952}, {9499, 9738, 1996}}; // como ficam depois de dividir o vídeo com o desfoque por cima
        for (int i = 0; i < 2; i++) {
            Project.Clip x = ProjectFile.copy(p).clip("b1");
            x.id = "b" + (i + 2); x.sourceInMs = parts[i][0]; x.sourceOutMs = parts[i][1]; x.timelineStartMs = parts[i][2];
            p.track("t2").clips.add(x);
        }
        assertEquals("0-1952(c1) 1952-1996(c2) 1996-2952(c3) |", shape(p, "t2").replace(") | ", ") "));
        Project before = ProjectFile.copy(p);
        ClipEdit.delete(p, java.util.List.of("c2"), true);
        BlurRegion.follow(before, p);
        assertEquals("0-1952(c1) 1952-2908(c3) |", shape(p, "t2").replace(") | ", ") "));
    }

    private static long end(Project p) {
        java.util.List<Project.Clip> r = BlurRegion.runs(p, p.track("t2")).get(0);
        return r.get(r.size() - 1).timelineStartMs + r.get(r.size() - 1).durationMs();
    }

    @Test
    void esticarPeloComecoEPararNoVizinho() {
        Project p = cuts();
        edit(p, ClipEdit.Op.move("b1", 8000, null));
        assertEquals("8000-12000(c3) |", shape(p, "t2"));
        Project.Clip text = com.emgn.newzeditor.ui.TextRenderer.newTextClip("x1", 500, 1000, "OI");
        p.track("t2").clips.add(0, text);
        assertNull(edit(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_IN, "b1", -5000)));
        assertEquals("3000-4000(c1) 4000-7000(c2) 7000-12000(c3) |", shape(p, "t2"));
        assertNull(edit(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_IN, "b1", -5000)));
        assertEquals("1500-4000(c1) 4000-7000(c2) 7000-12000(c3) |", shape(p, "t2"), "para no item que já está na faixa");
        assertEquals(500, text.timelineStartMs);
    }

    @Test
    void levarODesfoqueNaoMudaOTamanhoDele() {
        Project p = cuts();
        assertNull(edit(p, ClipEdit.Op.move("b1", 2500, null)));
        assertEquals("2500-4000(c1) 4000-6500(c2) |", shape(p, "t2"));
        String second = BlurRegion.run(p, p.clip("b1")).get(1).id;
        assertNull(edit(p, ClipEdit.Op.move(second, 4500, ClipEdit.NEW_TRACK)), "por qualquer uma das cópias ele vai inteiro");
        String track = p.trackOf(p.clip("b1")).id;
        assertEquals("7000-11000(c3) |", shape(p, track));
        assertNull(edit(p, ClipEdit.Op.move("b1", 60000, null)));
        assertEquals("11000-12000(c3) 12000-15000(i4) |", shape(p, track), "encosta no fim do vídeo, do mesmo tamanho");
        assertNotNull(edit(p, ClipEdit.Op.move("b1", 0, "v1")), "não entra na principal");
    }

    @Test
    void colarODesfoqueBorraOQueEstaLa() {
        Project p = cuts();
        edit(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, "b1", 1000));
        Project before = ProjectFile.copy(p);
        java.util.List<String> made = ClipEdit.paste(p, ProjectFile.copy(p), BlurRegion.run(p, p.clip("b1")).stream().map(c -> c.id).toList(), 6000, 0);
        BlurRegion.follow(before, p);
        assertEquals("0-4000(c1) 4000-5000(c2) | 6000-7000(c2) 7000-11000(c3) |", shape(p, "t2"));
        for (String id : made) assertNotNull(p.clip(id));
        assertEquals(2, made.size());
    }

    @Test
    void oDivididoPeloUsuarioSaoDoisDesfoques() {
        Project p = cuts();
        edit(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, "b1", 3000));
        assertEquals(1, BlurRegion.runs(p, p.track("t2")).size());
        ClipEdit.splitThese(p, 2000, java.util.List.of("b1"));
        assertEquals("0-2000(c1) | 2000-4000(c1) 4000-7000(c2) |", shape(p, "t2"));
        p.clip("b1").transform.crop = new double[]{0.1, 0.1, 0.1, 0.1};
        assertEquals(2, BlurRegion.runs(p, p.track("t2")).size());
        // a tesoura no vídeo de baixo não corta o desfoque
        p = cuts();
        Project before = ProjectFile.copy(p);
        ClipEdit.splitThese(p, 1000, java.util.List.of("c1"));
        BlurRegion.follow(before, p);
        assertEquals("0-4000", shape(p, "t2").substring(0, 6));
        assertNull(edit(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, "b1", 1000)));
        assertEquals(2, BlurRegion.run(p, p.clip("b1")).size(), "e esticar não cria cópia onde não há corte");
    }

    @Test
    void puxarABordaDoVideoNoMeioNaoDeixaUmPedacoAMostra() {
        Project p = cuts();
        edit(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, "b1", 8000));
        assertEquals(12000, end(p));
        edit(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, "c1", 1500));
        assertEquals("0-5500(c1) 5500-8500(c2) 8500-13500(c3) |", shape(p, "t2"));
        edit(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, "c1", -2500));
        assertEquals("0-3000(c1) 3000-6000(c2) 6000-11000(c3) |", shape(p, "t2"));
    }

    @Test
    void emCimaDeUmVideoPorCimaEleSegueAFaixaDesseVideo() {
        Project p = cuts();
        p.track("t2").clips.clear();
        for (long[] x : new long[][]{{1000, 40000}, {3000, 50000}, {6000, 30000}}) { // dois encostados e um depois de um buraco
            Project.Clip o = new Project.Clip();
            o.id = "o" + x[0]; o.mediaId = "m1"; o.timelineStartMs = x[0]; o.sourceInMs = x[1]; o.sourceOutMs = x[1] + 2000;
            p.track("t2").clips.add(o);
        }
        Project.Clip b = ProjectFile.copy(p).clip("o1000");
        b.id = "b1";
        b.color = new Project.ColorAdjust();
        b.color.blur = 60;
        b.transform = new Project.Transform();
        b.transform.crop = new double[]{0.3, 0.3, 0.3, 0.3};
        BlurRegion.place(p, b, p.clip("o1000"));
        String track = p.trackOf(b).id;
        assertNull(edit(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, "b1", 9000)));
        assertEquals("1000-3000(o1000) 3000-5000(o3000) |", shape(p, track), "acaba onde o vídeo de cima acaba, não passa a borrar o de baixo");
    }

    @Test
    void oFadeFicaSoNasPontas() {
        Project p = cuts();
        p.clip("b1").fadeInMs = 300L;
        p.clip("b1").fadeOutMs = 400L;
        edit(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, "b1", 5000));
        java.util.List<Project.Clip> r = BlurRegion.run(p, p.clip("b1"));
        assertEquals(3, r.size());
        assertEquals(300, r.get(0).fadeIn());
        assertEquals(0, r.get(0).fadeOut() + r.get(1).fadeIn() + r.get(1).fadeOut() + r.get(2).fadeIn(), "no corte ele não pisca");
        assertEquals(400, r.get(2).fadeOut());
    }

    @Test
    void oNomeNaTelaEDesfoque() {
        Project p = cuts();
        assertEquals("Desfoque", p.titleOf(p.clip("b1")));
        p.clip("c1").label = "abertura";
        p.clip("b1").label = "abertura"; // a cópia nasce com o nome do trecho
        assertEquals("Desfoque", p.titleOf(p.clip("b1")));
        p.clip("b1").label = "placa do carro";
        assertEquals("Desfoque · placa do carro", p.titleOf(p.clip("b1")));
        assertFalse(p.titleOf(p.clip("c1")).contains("Desfoque"));
    }

    /** Puxões e arrastos ao acaso: a outra ponta não anda, não fica buraco, nada mais muda no projeto. */
    @Test
    void puxoesAoAcasoNuncaDeixamUmPedacoAMostra() {
        int checked = 0;
        for (int seed = 0; seed < 300; seed++) {
            java.util.Random r = new java.util.Random(seed);
            Project p = cuts();
            for (int i = 0; i < 6; i++) {
                Project.Clip c = new Project.Clip();
                c.id = "k" + i; c.mediaId = "m1"; c.sourceInMs = 26000 + i * 5000L + r.nextInt(500); c.sourceOutMs = c.sourceInMs + 700 + r.nextInt(3500);
                c.speed = new Double[]{null, 0.37, 1.3, 2.6, 4.0, 37.0}[r.nextInt(6)];
                if (c.speed() > 4) c.sourceOutMs = c.sourceInMs + 3700 + r.nextInt(2000); // o editor não deixa passar do que dura 0,1 s
                p.clips.add(c);
            }
            long total = new com.emgn.newzeditor.model.Timeline(p).totalMs();
            for (int k = 0; k < 25; k++) {
                java.util.List<Project.Clip> run = BlurRegion.run(p, p.clip(p.track("t2").clips.get(0).id));
                String where = "semente " + seed + " passo " + k + ": " + shape(p, "t2");
                assertFalse(run.isEmpty(), where);
                long from = run.get(0).timelineStartMs, to = end(p), d = r.nextInt(12000) - 6000;
                int what = r.nextInt(3);
                Project before = ProjectFile.copy(p);
                String id = run.get(r.nextInt(run.size())).id;
                assertNull(edit(p, what == 0 ? ClipEdit.Op.move(id, d, null) : ClipEdit.Op.of(what == 1 ? ClipEdit.Kind.TRIM_IN : ClipEdit.Kind.TRIM_OUT, id, d)), where);
                where += " -> " + (what == 0 ? "levar " : what == 1 ? "começo " : "fim ") + d + " -> " + shape(p, "t2");
                assertEquals(1, BlurRegion.runs(p, p.track("t2")).size(), where);
                long a = BlurRegion.run(p, p.track("t2").clips.get(0)).get(0).timelineStartMs, b = end(p);
                long wa = what == 0 ? Math.max(0, Math.min(from + d, Math.max(from, total - (to - from)))) : what == 1 ? Math.max(0, Math.min(from + d, to - ClipEdit.MIN_MS)) : from;
                long wb = what == 0 ? wa + to - from : what == 2 ? Math.min(total, Math.max(to + d, from + ClipEdit.MIN_MS)) : to;
                assertTrue(Math.abs(a - wa) <= 25 && Math.abs(b - wb) <= 25, where + " (esperado " + wa + "-" + wb + ")");
                java.util.List<Project.Clip> now = BlurRegion.run(p, p.track("t2").clips.get(0));
                for (int i = 0; i + 1 < now.size(); i++) {
                    assertTrue(Math.abs(now.get(i).timelineStartMs + now.get(i).durationMs() - now.get(i + 1).timelineStartMs) <= 1, where + ": buraco no corte");
                    assertEquals(BlurRegion.sourceOf(p, now.get(i)).sourceOutMs, now.get(i).sourceOutMs, where + ": quadro de fora no corte");
                }
                assertEquals(mainOf(before), mainOf(p), where);
                java.util.List<String> ids = p.allClips().stream().map(c -> c.id).toList();
                assertEquals(ids.size(), new java.util.HashSet<>(ids).size(), where + ": ID repetido em " + ids);
                checked++;
            }
        }
        assertEquals(7500, checked);
    }

    private static String mainOf(Project p) {
        StringBuilder b = new StringBuilder();
        for (Project.Clip c : p.clips) b.append(c.id).append(c.sourceInMs).append('-').append(c.sourceOutMs).append(c.speed);
        return b.toString();
    }
}
