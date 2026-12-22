package com.emgn.newzeditor.io;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** A janela pergunta se a duração já foi lida antes de esperar pelo ffprobe. */
class ProbeApartTest {
    @Test
    void sabeOQueJaLeu() {
        MediaProbe.Ffprobe p = (MediaProbe.Ffprobe) MediaProbe.ffprobe();
        Path f = Path.of(System.getProperty("newz.root", "."), "exemplos/corte-simples/midia/clipe-teste.mp4");
        assertFalse(p.knows(f));
        assertTrue(p.durationMs(f).isPresent());
        assertTrue(p.knows(f));
        assertTrue(p.knows(Path.of("nao-existe.mp4")), "arquivo que sumiu: nada a esperar");
    }
}
