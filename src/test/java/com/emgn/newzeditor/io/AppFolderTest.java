package com.emgn.newzeditor.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** A pasta do editor e o ffmpeg: quem usa pelo código não muda nada; o programa baixado tem a pasta e o ffmpeg dele. */
class AppFolderTest {
    @Test
    void peloCodigoContinuaNaPastaDoCodigo() {
        assertFalse(AppFolder.DOWNLOADED);
        Path here = Path.of("").toAbsolutePath().normalize();
        assertEquals(here, AppFolder.dir());
        assertEquals(here, AppFolder.dir(false, "C:/outra"), "a variável só vale no programa baixado");
        assertEquals(here.resolve("modelos"), Models.defaultDir());
        assertEquals(here.resolve("pastas-vinculadas.json"), LinkedFolders.defaultFile());
        assertTrue(AppFolder.prefs().absolutePath().endsWith("com/emgn/newzeditor/ui"));
    }

    @Test
    void programaBaixadoUsaAPastaDaPessoa(@TempDir Path tmp) {
        assertEquals(StartFolder.videos().resolve("NewzEditor").toAbsolutePath().normalize(), AppFolder.dir(true, null));
        assertEquals(tmp.toAbsolutePath().normalize(), AppFolder.dir(true, tmp.toString()));
    }

    @Test
    void ffmpegDeDentroDoProgramaVemAntesDoPath(@TempDir Path tmp) throws Exception {
        assertEquals("ffmpeg", AppFolder.tool("ffmpeg", null, tmp), "sem a pasta ffmpeg: o do PATH");
        assertEquals("ffmpeg", AppFolder.tool("ffmpeg", null, null));
        Path own = Files.createDirectories(tmp.resolve("ffmpeg")).resolve("ffmpeg.exe");
        Files.writeString(own, "x");
        assertEquals(own.toString(), AppFolder.tool("ffmpeg", "", tmp));
        assertEquals("D:/meu/ffmpeg.exe", AppFolder.tool("ffmpeg", "D:/meu/ffmpeg.exe", tmp), "a variável de ambiente manda");
        assertTrue(AppFolder.toolsWork());
        assertFalse(AppFolder.works(tmp.resolve("nao-existe.exe").toString()));
    }
}
