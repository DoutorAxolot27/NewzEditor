package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Project;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Os sons de uma faixa extra são emendados num só (com o silêncio entre eles) em vez de somados um a um: cada um tem de
 * tocar no instante exato, mesmo depois de um vídeo cujo som acaba antes da imagem.
 */
class ExportLanesTest {
    @TempDir Path tmp;

    @Test
    void cadaSomNoSeuInstante() throws Exception {
        Files.createDirectories(tmp.resolve("midia"));
        ff("-f", "lavfi", "-i", "color=black:s=160x90:r=30:d=12", "-c:v", "libx264", "midia/mudo.mp4");
        ff("-f", "lavfi", "-i", "sine=frequency=1000:duration=1:sample_rate=48000", "-ac", "2", "midia/bipe.wav");
        // imagem de 2 s com só 0,5 s de som
        ff("-f", "lavfi", "-i", "color=blue:s=160x90:r=30:d=2", "-f", "lavfi", "-i", "sine=frequency=1000:duration=0.5:sample_rate=48000", "-c:v", "libx264", "-c:a", "pcm_s16le", "midia/curto.mov");
        Project p = new Project();
        p.media.add(ExportPiecesTest.media("m1", "midia/mudo.mp4", 12000L));
        p.media.add(ExportPiecesTest.media("m2", "midia/bipe.wav", 1000L));
        p.media.add(ExportPiecesTest.media("m3", "midia/curto.mov", 2000L));
        Project.Clip main = new Project.Clip();
        main.id = "c1"; main.mediaId = "m1"; main.sourceInMs = 0; main.sourceOutMs = 12000;
        p.clips.add(main);
        Project.Track a = ExportPiecesTest.track("ta"), b = ExportPiecesTest.track("tb");
        p.tracks.add(a);
        p.tracks.add(b);
        // fora de ordem no arquivo, encostados um no outro, e o do som curto no meio
        a.clips.add(ExportPiecesTest.clip("a4", "m2", 7337, 0, 200));
        a.clips.add(ExportPiecesTest.clip("a1", "m2", 501, 0, 150));
        a.clips.add(ExportPiecesTest.clip("a2", "m3", 1003, 0, 2000));
        a.clips.add(ExportPiecesTest.clip("a3", "m2", 3503, 100, 300));
        b.clips.add(ExportPiecesTest.clip("b1", "m2", 9001, 0, 100)); // faixa com um item só
        Path out = tmp.resolve("saida/v.mp4");
        new Exporter(p, tmp, Exporter.Settings.auto()).export(out, MediaProbe.ffprobe(), f -> { });

        byte[] pcm = ff("-i", out.toString(), "-vn", "-ac", "1", "-ar", "48000", "-f", "s16le", "-");
        ByteBuffer s = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        List<Long> on = new ArrayList<>(), off = new ArrayList<>();
        boolean loud = false;
        for (int ms = 0; ms + 4 < pcm.length / 96; ms++) { // tocando = passa de 3 % em 4 ms (uma volta da onda dura 1 ms)
            int top = 0;
            for (int i = ms * 48; i < (ms + 4) * 48; i++) top = Math.max(top, Math.abs(s.getShort(i * 2)));
            if (top > 1000 != loud) { loud = !loud; (loud ? on : off).add((long) ms + (loud ? 3 : 0)); }
        }
        assertNear(List.of(501L, 1003L, 3503L, 7337L, 9001L), on, "começos");
        assertNear(List.of(651L, 1503L, 3703L, 7537L, 9101L), off, "fins");
    }

    private static void assertNear(List<Long> want, List<Long> got, String what) {
        assertEquals(want.size(), got.size(), what + ": " + got);
        for (int i = 0; i < want.size(); i++) assertEquals(want.get(i), got.get(i), 6, what + ": " + got); // a compressão do som borra uns ms
    }

    private byte[] ff(String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(Exporter.ffmpeg(), "-v", "error", "-y"));
        cmd.addAll(List.of(args));
        Process pr = new ProcessBuilder(cmd).directory(tmp.toFile()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        byte[] out = pr.getInputStream().readAllBytes();
        assertEquals(0, pr.waitFor(), String.join(" ", cmd));
        return out;
    }
}
