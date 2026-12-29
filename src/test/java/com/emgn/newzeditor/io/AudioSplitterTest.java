package com.emgn.newzeditor.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Separar os áudios: cada vídeo com o seu, mesmo com nomes iguais, e o que parou no meio fica anotado. */
class AudioSplitterTest {
    @TempDir Path tmp;

    private Path video(String name, int hz) throws Exception {
        Path f = tmp.resolve(name);
        Files.createDirectories(f.getParent());
        Process p = new ProcessBuilder(Exporter.ffmpegCommand(), "-v", "error", "-nostdin", "-y", "-f", "lavfi", "-i", "color=black:s=64x64:r=10:d=2",
                "-f", "lavfi", "-i", "sine=frequency=300:duration=2", "-f", "lavfi", "-i", "sine=frequency=" + hz + ":duration=2",
                "-map", "0:v", "-map", "1:a", "-map", "2:a", "-c:v", "libx264", "-preset", "ultrafast", "-c:a", "aac", f.toString()).redirectErrorStream(true).start();
        String log = new String(p.getInputStream().readAllBytes());
        assertEquals(0, p.waitFor(), log);
        return f;
    }

    @Test
    void videosComOMesmoNomeNaoTrocamDeAudio() throws Exception {
        Path a = video("a/cena.mp4", 500), b = video("b/cena.mp4", 4000), midia = tmp.resolve("midia");
        MediaInfo ia = MediaInfo.probe(a), ib = MediaInfo.probe(b);
        List<Path> first = AudioSplitter.extract(a, midia, ia, 2000, true);
        assertEquals("cena (áudio 2).m4a", first.get(0).getFileName().toString());
        List<Path> second = AudioSplitter.extract(b, midia, ib, 2000, true);
        assertEquals("cena-2 (áudio 2).m4a", second.get(0).getFileName().toString(), "a mesma duração e o mesmo nome: mesmo assim é outro vídeo");
        // de novo: cada um reaproveita o seu, sem refazer
        var made = Files.getLastModifiedTime(second.get(0));
        assertEquals(first, AudioSplitter.extract(a, midia, ia, 2000, true));
        assertEquals(second, AudioSplitter.extract(b, midia, ib, 2000, true));
        assertEquals(made, Files.getLastModifiedTime(second.get(0)));
        try (var all = Files.list(midia)) { assertEquals(2, all.count(), "nada além dos dois áudios"); }
    }

    @Test
    void oQueParouNoMeioFicaAnotado() {
        assertEquals(List.of(), AudioSplitter.pending(tmp));
        AudioSplitter.pending(tmp, "G:/Vídeos/ação 1.mp4", true);
        AudioSplitter.pending(tmp, "midia/b.mp4", true);
        AudioSplitter.pending(tmp, "midia/b.mp4", true);
        assertEquals(List.of("G:/Vídeos/ação 1.mp4", "midia/b.mp4"), AudioSplitter.pending(tmp));
        AudioSplitter.pending(tmp, "G:/Vídeos/ação 1.mp4", false);
        AudioSplitter.pending(tmp, "midia/b.mp4", false);
        assertFalse(Files.exists(tmp.resolve("separar.txt")), "acabou tudo: o arquivo some");
    }
}
