package com.emgn.newzeditor;

import com.emgn.newzeditor.io.Exporter;
import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.ProjectDiff;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Formato v7: fade do trecho (fadeInMs, fadeOutMs): som e imagem, em vídeo, imagem, som e texto. */
class FormatV7Test {
    @TempDir Path tmp;

    /** c1 (0 a 4000) e c2 (7000 a 12000) na principal; música s1 (3 s) numa faixa extra. */
    static String v7(String c1Extra, String s1Extra) {
        return FormatV6Test.v6("", "")
                .replace("\"formatVersion\":6", "\"formatVersion\":7")
                .replace("\"sourceOutMs\":3000,\"speed\":0.5}", "\"sourceOutMs\":3000" + s1Extra + "}")
                .replace("\"id\":\"c1\",\"mediaId\":\"m1\",\"sourceInMs\":0,\"sourceOutMs\":4000", "\"id\":\"c1\",\"mediaId\":\"m1\",\"sourceInMs\":0,\"sourceOutMs\":4000" + c1Extra);
    }

    @Test
    void fadeIdaEVoltaEEsquema() throws Exception {
        String json = v7(",\"fadeInMs\":1000,\"fadeOutMs\":500", ",\"fadeOutMs\":2000");
        assertTrue(json.contains("fadeInMs"), json);
        var errors = FormatV2Test.schema("newzeditor-projeto.v7.schema.json").validate(new ObjectMapper().readTree(json));
        assertTrue(errors.isEmpty(), errors.toString());
        List<Problem> pr = FormatV2Test.problems(json);
        assertTrue(pr.stream().filter(x -> x.kind() != Problem.Kind.MEDIA_MISSING).noneMatch(Problem::isError), pr.toString());
        Project p = ProjectFile.parse(json, new ArrayList<>());
        assertEquals(1000L, p.clip("c1").fadeInMs);
        assertEquals(500L, p.clip("c1").fadeOutMs);
        assertEquals(2000L, p.clip("s1").fadeOutMs);
        String out = ProjectFile.toJson(p);
        assertEquals(out, ProjectFile.toJson(ProjectFile.parse(out, new ArrayList<>())));
        assertTrue(out.contains("\"fadeInMs\": 1000") && out.contains("\"fadeOutMs\": 2000"), out);
        assertTrue(FormatV2Test.schema("newzeditor-projeto.v7.schema.json").validate(new ObjectMapper().readTree(out)).isEmpty());
        // sem fade: o campo não vai para o arquivo
        p.clip("c1").fadeInMs = null;
        p.clip("c1").fadeOutMs = 0L;
        String plain = ProjectFile.toJson(p);
        assertFalse(plain.contains("\"fadeInMs\": 1000") || plain.contains("\"fadeOutMs\": 0"), plain);
    }

    @Test
    void contaDoVolumeNoFade() {
        Project.Clip c = new Project.Clip();
        c.sourceInMs = 0; c.sourceOutMs = 4000;
        c.fadeInMs = 1000L; c.fadeOutMs = 2000L;
        assertEquals(0, c.fadeGain(0), 1e-9);
        assertEquals(0.5, c.fadeGain(500), 1e-9);
        assertEquals(1, c.fadeGain(1500), 1e-9);
        assertEquals(0.5, c.fadeGain(3000), 1e-9, "no meio do fade de saída");
        assertEquals(0, c.fadeGain(4000), 1e-9);
        assertEquals(", afade=t=in:st=0:d=1.000,afade=t=out:st=2.000:d=2.000".replace(" ", ""), Exporter.soundFades(c));
        assertEquals(",fade=t=in:st=0:d=1.000,fade=t=out:st=2.000:d=2.000", Exporter.imageFades(c, false), "principal: some até o preto");
        assertEquals(",fade=t=in:st=0:d=1.000:alpha=1,fade=t=out:st=2.000:d=2.000:alpha=1", Exporter.imageFades(c, true), "por cima: some deixando ver o de baixo");
        // trecho encurtado: os fades encolhem para caber
        c.sourceOutMs = 1500;
        c.fitFades();
        assertTrue(c.fadeIn() + c.fadeOut() <= 1500, c.fadeIn() + " + " + c.fadeOut());
    }

    @Test
    void dividirLevaASaidaParaASegundaMetadeECortarAjusta() {
        Project p = ProjectFile.parse(v7(",\"fadeInMs\":1000,\"fadeOutMs\":800", ""), new ArrayList<>());
        ClipEdit.split(p, 2000, "c1");
        Project.Clip a = p.clip("c1"), b = p.clips.get(1);
        assertEquals(1000L, a.fadeInMs, "a entrada fica na 1ª metade");
        assertNull(a.fadeOutMs);
        assertNull(b.fadeInMs);
        assertEquals(800L, b.fadeOutMs, "a saída vai para a 2ª metade");
        // puxar o fim do c1 para 600 ms: o fade de 1 s não cabe mais e encolhe
        assertNull(ClipEdit.apply(p, ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, "c1", -1400)));
        assertEquals(600, p.clip("c1").durationMs());
        assertTrue(p.clip("c1").fadeIn() <= 600);
    }

    @Test
    void errosQueAIAPodeCometer() {
        String inV6 = FormatV2Test.problems(v7(",\"fadeInMs\":1000", "").replace("\"formatVersion\":7", "\"formatVersion\":6")).toString();
        assertTrue(inV6.contains("campo desconhecido \"fadeInMs\""), inV6);
        String negative = FormatV2Test.problems(v7(",\"fadeInMs\":-5", "")).toString();
        assertTrue(negative.contains("não podem ser negativos"), negative);
        String tooLong = FormatV2Test.problems(v7(",\"fadeInMs\":3000,\"fadeOutMs\":2000", "")).toString();
        assertTrue(tooLong.contains("passa da duração do trecho"), tooLong);
        String image = FormatV2Test.problems(v7("", "").replace("\"media\":[", "\"media\":[{\"id\":\"m9\",\"path\":\"midia/foto.png\"},")
                .replace("\"id\":\"f2\",\"kind\":\"any\",\"clips\":[]", "\"id\":\"f2\",\"kind\":\"any\",\"clips\":[{\"id\":\"i1\",\"mediaId\":\"m9\",\"timelineStartMs\":0,\"sourceInMs\":0,\"sourceOutMs\":5000,\"fadeInMs\":500}]")).toString();
        assertFalse(image.contains("fadeInMs"), "imagem agora pode ter fade (some aos poucos): " + image);
        String textV6 = FormatV2Test.problems(v7("", "").replace("\"formatVersion\":7", "\"formatVersion\":6").replace(TEXT_SLOT, TEXT_SLOT_FADE)).toString();
        assertTrue(textV6.contains("campo desconhecido \"fadeInMs\""), textV6);
        String textTooLong = FormatV2Test.problems(v7("", "").replace(TEXT_SLOT, TEXT_SLOT_FADE.replace("\"fadeOutMs\":300", "\"fadeOutMs\":2000"))).toString();
        assertTrue(textTooLong.contains("passa da duração do trecho"), textTooLong);
    }

    static final String TEXT_SLOT = "\"id\":\"f2\",\"kind\":\"any\",\"clips\":[]";
    static final String TEXT_SLOT_FADE = "\"id\":\"f2\",\"kind\":\"any\",\"clips\":[{\"id\":\"t1\",\"timelineStartMs\":0,\"durationMs\":2000,\"text\":{\"content\":\"oi\"},\"fadeInMs\":400,\"fadeOutMs\":300}]";

    /** Aba Fade: texto também tem fade; o "Esmaecer" antigo vira o fade (mesma conta). */
    @Test
    void textoComFadeEEsmaecerAntigo() throws Exception {
        String json = v7("", "").replace(TEXT_SLOT, TEXT_SLOT_FADE);
        assertTrue(FormatV2Test.schema("newzeditor-projeto.v7.schema.json").validate(new ObjectMapper().readTree(json)).isEmpty());
        List<Problem> pr = FormatV2Test.problems(json);
        assertTrue(pr.stream().filter(x -> x.kind() != Problem.Kind.MEDIA_MISSING).noneMatch(Problem::isError), pr.toString());
        Project p = ProjectFile.parse(json, new ArrayList<>());
        assertEquals(400L, p.clip("t1").fadeInMs);
        String out = ProjectFile.toJson(p);
        assertTrue(out.contains("\"fadeInMs\": 400") && out.contains("\"fadeOutMs\": 300"), out);
        // texto antigo com a animação "fade": no editor vira fadeInMs/fadeOutMs; slide continua slide
        Project old = ProjectFile.parse(v7("", "").replace(TEXT_SLOT, TEXT_SLOT.replace("[]",
                "[{\"id\":\"t2\",\"timelineStartMs\":0,\"durationMs\":2000,\"text\":{\"content\":\"oi\"},\"animIn\":{\"type\":\"fade\",\"durationMs\":300},\"animOut\":{\"type\":\"slide-up\",\"durationMs\":500}}]")), new ArrayList<>());
        assertTrue(old.textAnimFadesToFades());
        Project.Clip t2 = old.clip("t2");
        assertNull(t2.animIn);
        assertEquals(300L, t2.fadeInMs);
        assertEquals("slide-up", t2.animOut.type);
        assertNull(t2.fadeOutMs);
        assertFalse(old.textAnimFadesToFades(), "a segunda vez não muda nada");
    }

    @Test
    void abaMudancasMostraOFade() {
        Project before = ProjectFile.parse(v7("", ""), new ArrayList<>());
        Project after = ProjectFile.copy(before);
        after.clip("c1").fadeInMs = 1500L;
        String diff = String.join("\n", ProjectDiff.describe(before, after));
        assertTrue(diff.contains("Trecho c1") && diff.contains("fade de entrada"), diff);
    }

    /** MP4 de verdade: com 1,5 s de fade de entrada no c1, o som e a imagem começam baixos e chegam ao cheio. */
    @Test
    void mp4ComOSomSubindoNoComeco() throws Exception {
        Path dir = ProjectCoreTest.copyExample(tmp);
        Path file = dir.resolve("projeto.newz.json");
        Project p = ProjectFile.read(file, MediaProbe.ffprobe()).project();
        p.clips.get(0).fadeInMs = 1500L;
        p.clips.get(p.clips.size() - 1).fadeOutMs = 1500L;
        Files.writeString(file, ProjectFile.toJson(p), StandardCharsets.UTF_8);
        ProjectFile.Loaded loaded = ProjectFile.read(file, MediaProbe.ffprobe());
        assertTrue(loaded.problems().stream().noneMatch(Problem::isError), loaded.problems().toString());
        Path mp4 = tmp.resolve("fade.mp4");
        new Exporter(loaded.project(), dir, Exporter.Settings.auto().withEncoder("cpu")).export(mp4, MediaProbe.ffprobe(), x -> { });
        long total = MediaProbe.ffprobe().durationMs(mp4).orElseThrow();
        double start = rms(mp4, 150), mid = rms(mp4, 750), full = rms(mp4, 2500), end = rms(mp4, total - 150);
        assertTrue(start < full * 0.25, "começo baixo: " + start + " vs " + full);
        assertTrue(mid > start && mid < full * 0.75, "no meio do fade, no meio do caminho: " + mid);
        assertTrue(end < full * 0.25, "fim baixo: " + end + " vs " + full);
        // aba Fade: a imagem também vem do preto e volta ao preto
        double lStart = luma(mp4, 100), lMid = luma(mp4, 750), lFull = luma(mp4, 2500), lEnd = luma(mp4, total - 100);
        assertTrue(lStart < lFull * 0.25, "imagem escura no começo: " + lStart + " vs " + lFull);
        assertTrue(lMid > lStart && lMid < lFull * 0.8, "imagem no meio do caminho: " + lMid);
        assertTrue(lEnd < lFull * 0.25, "imagem escura no fim: " + lEnd + " vs " + lFull);
    }

    /** Brilho médio (0 a 255) do quadro em tMs. */
    static double luma(Path f, long tMs) throws Exception {
        byte[] px = ExportTest.ffmpeg("-ss", ExportTest.secs(tMs), "-i", f.toString(), "-frames:v", "1", "-vf", "scale=32:18,format=gray", "-f", "rawvideo", "-");
        double sum = 0;
        for (byte v : px) sum += v & 0xff;
        return sum / Math.max(1, px.length);
    }

    /** Volume (RMS) de 100 ms do som em volta de tMs. */
    static double rms(Path f, long tMs) throws Exception {
        byte[] pcm = ExportTest.ffmpeg("-ss", ExportTest.secs(tMs - 50), "-t", "0.100", "-i", f.toString(), "-vn", "-ac", "1", "-ar", "48000", "-f", "s16le", "-");
        ByteBuffer b = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        double sum = 0;
        int n = pcm.length / 2;
        for (int i = 0; i < n; i++) { double v = b.getShort(i * 2); sum += v * v; }
        return Math.sqrt(sum / Math.max(1, n));
    }
}
