package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectValidator;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Texto comprido (quebra e, se preciso, diminui), emoji colorido e os avisos do validar, nos quadros que vão para o MP4. */
class TextWrapTest {
    static final int W = 1280, H = 720;
    static final String LONG = "QUANDO O CARA FALA QUE VAI CONSTRUIR UMA CASA SIMPLES E FAZ UM CASTELO COM QUATRO TORRES";
    @TempDir static Path tmp;
    static int n;

    @BeforeAll
    static void fx() { TextFramesFx.ensureFx(); }

    static Project.Clip clip(String content, double sizePct) {
        Project.Clip c = TextRenderer.newTextClip("x1", 0, 1000, content);
        c.fadeInMs = c.fadeOutMs = null;
        c.text.sizePct = sizePct;
        return c;
    }

    /** O 1º quadro do texto como vai para o MP4. */
    static BufferedImage frame(Project.Clip c) throws Exception {
        Path dir = tmp.resolve("t" + n++);
        return whole(new TextFramesFx().render(c, W, H, 30, dir), "q00000.png");
    }

    /** Um quadro gravado, de volta no lugar dele no quadro inteiro do vídeo. */
    static BufferedImage whole(com.emgn.newzeditor.io.Exporter.Drawn d, String name) throws Exception {
        BufferedImage part = ImageIO.read(d.list().resolveSibling(name).toFile()), im = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        assertTrue(d.x() % 2 == 0 && d.y() % 2 == 0 && d.x() + part.getWidth() <= W && d.y() + part.getHeight() <= H, "pedaço fora do quadro");
        im.getRaster().setRect(d.x(), d.y(), part.getRaster());
        return im;
    }

    /** O quadro inteiro desenhado direto, sem recortar. */
    static BufferedImage direct(Project.Clip c, long at) throws Exception {
        java.util.concurrent.CompletableFuture<BufferedImage> r = new java.util.concurrent.CompletableFuture<>();
        javafx.application.Platform.runLater(() -> {
            javafx.scene.canvas.Canvas cv = new javafx.scene.canvas.Canvas(W, H);
            TextRenderer.draw(cv.getGraphicsContext2D(), W, H, c, at);
            javafx.scene.SnapshotParameters sp = new javafx.scene.SnapshotParameters();
            sp.setFill(javafx.scene.paint.Color.TRANSPARENT);
            javafx.scene.image.WritableImage w = cv.snapshot(sp, null);
            BufferedImage im = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) im.setRGB(x, y, w.getPixelReader().getArgb(x, y));
            r.complete(im);
        });
        return r.get(30, java.util.concurrent.TimeUnit.SECONDS);
    }

    @Test
    void oPedacoGravadoTemOTextoInteiro() throws Exception {
        String[][] looks = {{"fade", "center"}, {"slide-up", "left"}, {"pop", "right"}, {"zoom", "center"}, {"slide-left", "center"}, {"typewriter", "left"}};
        for (int i = 0; i < looks.length; i++) {
            Project.Clip c = clip(i % 2 == 0 ? "Ágil çom pjgq 😭\nsegunda" : LONG, 6 + i * 2);
            c.text.align = looks[i][1];
            c.text.italic = i % 3 == 0;
            c.text.background = i % 2 == 1 ? "#000000aa" : null;
            c.text.x = 0.2 + 0.12 * i;
            c.text.y = 0.15 + 0.14 * i;
            c.animIn = TextRenderer.anim(looks[i][0], 300);
            com.emgn.newzeditor.io.Exporter.Drawn d = new TextFramesFx().render(c, W, H, 30, tmp.resolve("p" + i));
            List<TextFramesFx.Frame> plan = TextFramesFx.plan(c, 30);
            for (int k : new int[] {2, 5, 7, 9}) {
                BufferedImage want = direct(c, plan.get(k).atMs()), got = whole(d, String.format("q%05d.png", k));
                int bad = 0;
                for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
                    int a = want.getRGB(x, y), b = got.getRGB(x, y);
                    if (Math.abs((a >>> 24) - (b >>> 24)) > 6) bad++;
                }
                assertTrue(bad < 12, looks[i][0] + " quadro " + k + ": " + bad + " pontos diferentes do desenho inteiro");
            }
        }
    }

    /** A caixa do que foi pintado: esquerda, em cima, direita, embaixo. */
    static int[] box(BufferedImage im) {
        int[] b = {W, H, -1, -1};
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) if (im.getRGB(x, y) >>> 24 > 20) {
            b[0] = Math.min(b[0], x); b[1] = Math.min(b[1], y); b[2] = Math.max(b[2], x); b[3] = Math.max(b[3], y);
        }
        return b;
    }

    @Test
    void textoCompridoNaoSaiPelasBordas() throws Exception {
        for (double size : new double[] {8, 14, 30}) {
            int[] b = box(frame(clip(LONG, size)));
            assertTrue(b[0] > 4 && b[2] < W - 5 && b[1] > 0 && b[3] < H - 1, "tamanho " + size + ": sai do quadro " + java.util.Arrays.toString(b));
            assertTrue(b[2] - b[0] > W * 0.4, "tamanho " + size + ": ficou pequeno demais " + java.util.Arrays.toString(b));
        }
        // uma palavra só, sem onde quebrar: diminui
        int[] b = box(frame(clip("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", 10)));
        assertTrue(b[0] > 4 && b[2] < W - 5, "palavra comprida: " + java.util.Arrays.toString(b));
    }

    @Test
    void quebraNoMesmoLugarNaPreviaENoMp4() {
        for (String s : new String[] {LONG, "um dois três quatro cinco seis sete oito nove dez onze doze treze catorze", "😭 ".repeat(30).trim()}) {
            Project.Text tx = clip(s, 9).text;
            List<String> mp4 = TextRenderer.wrap(tx, 1.78).lines();
            assertTrue(mp4.size() > 1, "não quebrou: " + s);
            assertEquals(s, String.join(" ", mp4), "perdeu ou mudou alguma palavra");
            for (double[] v : new double[][] {{1920, 1080}, {1170, 658}, {854, 480}, {640, 360}, {355.6, 200}})
                assertEquals(mp4.size(), TextRenderer.linesForTest(tx, v[0], v[1]), "na prévia de " + v[0] + " quebra diferente");
        }
    }

    @Test
    void quemCabeFicaComoEstava() {
        for (String s : new String[] {"OLHA ISSO", "duas\nlinhas", "", "Local Forecast - Elevator - Kevin MacLeod"}) {
            TextRenderer.Wrapped w = TextRenderer.wrap(clip(s, 5).text, 1.78);
            assertEquals(List.of(s.split("\n", -1)), w.lines());
            assertEquals(1, w.factor());
        }
    }

    @Test
    void emojiSaiColorido() throws Exception {
        assertTrue(ColorEmoji.available(), "a fonte de emoji do Windows não abriu");
        Project.Clip c = clip("😭", 30);
        c.text.color = "#00ff00";
        c.text.outlineColor = null;
        BufferedImage im = frame(c);
        int yellow = 0, blue = 0, green = 0, all = 0;
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int p = im.getRGB(x, y), r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255;
            if (p >>> 24 < 200) continue;
            all++;
            if (r > 200 && g > 140 && b < 140) yellow++;
            if (b > 180 && r < 140) blue++;
            if (r < 60 && g > 200 && b < 60) green++;
        }
        assertTrue(yellow > all * 0.3 && blue > all * 0.05 && green < all * 0.02, "amarelo " + yellow + ", azul " + blue + ", verde " + green + " de " + all);
        // fica na altura das letras: o meio do emoji perto do meio de um "H" do mesmo tamanho
        int[] e = box(im), h = box(frame(clip("H", 30)));
        assertEquals((h[1] + h[3]) / 2.0, (e[1] + e[3]) / 2.0, H * 0.3 * 0.12, "emoji fora da linha: " + java.util.Arrays.toString(e) + " x " + java.util.Arrays.toString(h));
    }

    @Test
    void emojiNoMeioDoTextoNaoCobreAsLetras() throws Exception {
        Project.Clip c = clip("AB😭CD", 12);
        BufferedImage im = frame(c);
        int[] all = box(im), ab = box(frame(clip("AB", 12)));
        double emoji = ColorEmoji.width(ColorEmoji.split("😭").get(0).emoji(), 0.12 * H);
        assertEquals(2.0 * (ab[2] - ab[0]) + emoji, all[2] - all[0], 0.12 * H * 0.35, "larguras não somam");
        // junta tom de pele e profissão num desenho só; texto antigo sem emoji não muda
        assertEquals(1, ColorEmoji.split("👍🏽").size());
        assertEquals(1, ColorEmoji.split("👩‍🚀").size());
        assertEquals(List.of("ok ", "😭", " fim"), ColorEmoji.split("ok 😭 fim").stream().map(ColorEmoji.Run::text).toList());
        assertNull(ColorEmoji.split("R$ 10 © 2026 → 1º").get(0).emoji());
    }

    @Test
    void maquinaDeEscreverECorPorLetra() throws Exception {
        Project.Clip c = clip(LONG + " 😭", 10);
        c.animIn = TextRenderer.anim("typewriter", 400);
        Path dir = tmp.resolve("maquina");
        com.emgn.newzeditor.io.Exporter.Drawn d = new TextFramesFx().render(c, W, H, 30, dir);
        int[] some = box(whole(d, "q00006.png")), full = box(whole(d, "q00012.png"));
        assertTrue(some[3] < full[3] && some[1] == full[1], "as letras aparecem de cima para baixo sem o bloco andar");
        c.animIn = null;
        c.text.colorCycle = new Project.ColorCycle();
        c.text.colorCycle.mode = "rainbow";
        c.text.colorCycle.perLetter = true;
        BufferedImage im = frame(c);
        int red = 0, blue = 0;
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int p = im.getRGB(x, y);
            if (p >>> 24 < 250) continue;
            if ((p >> 16 & 255) > 200 && (p & 255) < 80) red++;
            if ((p & 255) > 200 && (p >> 16 & 255) < 80) blue++;
        }
        assertTrue(red > 100 && blue > 100, "cada letra com a sua cor: vermelho " + red + ", azul " + blue);
    }

    @Test
    void validarAvisa() {
        Project p = new Project();
        Project.Track t = new Project.Track();
        t.id = "t1";
        t.kind = Project.TrackKind.ANY;
        t.clips.add(clip(LONG, 8));
        t.clips.add(clip("curto", 8));
        t.clips.add(clip("canto do vídeo", 8));
        t.clips.add(clip("placa", 5));
        for (int i = 0; i < 4; i++) { t.clips.get(i).id = "x" + i; t.clips.get(i).timelineStartMs = i * 2000L; }
        t.clips.get(2).text.x = 0.05;
        t.clips.get(1).text.font = "Fonte Que Não Existe";
        t.clips.get(3).text.font = "Fonte Que Não Existe";
        p.tracks.add(t);
        List<Problem> l = ProjectValidator.validate(p, tmp, MediaProbe.none()).stream().filter(x -> x.toString().contains("text")).toList();
        String all = String.join("\n", l.stream().map(Problem::toString).toList());
        assertTrue(l.stream().noneMatch(Problem::isError), all);
        assertEquals(1, l.stream().filter(x -> x.message().contains("texto comprido") && x.where().contains("x0")).count(), all);
        assertEquals(1, l.stream().filter(x -> x.message().contains("borda esquerda") && x.where().contains("x2")).count(), all);
        assertEquals(1, l.stream().filter(x -> x.message().contains("Fonte Que Não Existe") && x.message().contains("x1, x3")).count(), all);
        assertEquals(3, l.size(), all);
    }
}
