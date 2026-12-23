package com.emgn.newzeditor.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * O ajudante que abaixa a música do PC, com o misturador de volume de verdade. A "música" é outro Java tocando silêncio, e
 * o ajudante recebe ordem de mexer só nele: o som de quem está usando o computador não muda.
 */
class PcVolumeTest {
    /** Um "Spotify" que toca silêncio. */
    public static class FakeMusic {
        public static void main(String[] a) throws Exception {
            AudioFormat f = new AudioFormat(48_000, 16, 2, true, false);
            SourceDataLine l = AudioSystem.getSourceDataLine(f);
            l.open(f, 9600);
            l.start();
            byte[] zeros = new byte[9600];
            long end = System.nanoTime() + 40_000_000_000L;
            while (System.nanoTime() < end) l.write(zeros, 0, zeros.length);
        }
    }

    @TempDir Path tmp;
    private Process music;
    private PcVolume pc;

    private static Process fakeMusic() throws Exception {
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(), "-Xmx32m", "-cp",
                System.getProperty("java.class.path"), FakeMusic.class.getName()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
    }

    @BeforeEach void open() throws Exception {
        assumeTrue(System.getProperty("os.name").startsWith("Windows") && Files.isRegularFile(PcVolume.helper()), "sem o ajudante neste sistema");
        music = fakeMusic();
        pc = new PcVolume(PcVolume.helper(), safety(), music.pid());
        long t0 = System.nanoTime();
        while (volume() < 0 && System.nanoTime() - t0 < 6_000_000_000L) Thread.sleep(100);
        assumeTrue(volume() >= 0, "computador sem saída de som");
    }

    @AfterEach void stop() {
        if (pc != null) pc.close();
        if (music != null) music.destroyForcibly();
    }

    private Path safety() { return tmp.resolve("som-do-pc.txt"); }

    /** O programa aparece uma vez em cada saída de som do computador, e só abaixa naquela em que está tocando. */
    private double volume() throws Exception {
        double min = -1;
        for (String s : pc.volumesForTest().split(" ")) {
            if (!s.startsWith(music.pid() + "=")) continue;
            double v = Double.parseDouble(s.substring(s.indexOf('=') + 1));
            min = min < 0 ? v : Math.min(min, v);
        }
        return min;
    }

    private void waitVolume(double want, String what) throws Exception {
        long t0 = System.nanoTime();
        while (Math.abs(volume() - want) > 0.011 && System.nanoTime() - t0 < 5_000_000_000L) Thread.sleep(50);
        assertEquals(want, volume(), 0.011, what);
    }

    @Test void fecharDuasVezesNaoDaErro() {
        pc.lower(20);
        pc.close();
        pc.close(); // o editor desliga tudo no X da janela e de novo quando o JavaFX termina
        pc.lower(20);
        pc.restore();
    }

    @Test void abaixaNoPlayEVoltaNaPausa() throws Exception {
        double before = volume();
        pc.lower(20);
        waitVolume(before * 0.2, "tocando: 20% do que era");
        assertTrue(Files.exists(safety()), "enquanto está baixo, o volume de antes fica guardado");
        pc.lower(50);
        waitVolume(before * 0.5, "mudou nas Configurações com o vídeo tocando");
        pc.restore();
        waitVolume(before, "pausou: volta");
        for (int i = 0; i < 6; i++) { pc.lower(20); Thread.sleep(60); pc.restore(); Thread.sleep(60); }
        waitVolume(before, "play e pausa bem rápidos não deixam a música baixa");
        Thread.sleep(200);
        assertFalse(Files.exists(safety()), "tudo devolvido: nada guardado");
    }

    @Test void editorFechaDoNadaEOAjudanteDevolve() throws Exception {
        double before = volume();
        pc.lower(20);
        waitVolume(before * 0.2, "baixo");
        pc.close(); // a entrada fecha, como quando o editor cai
        Thread.sleep(700);
        pc = new PcVolume(PcVolume.helper(), safety(), music.pid());
        assertEquals(before, volume(), 0.011, "o volume voltou sozinho");
        assertFalse(Files.exists(safety()));
    }

    @Test void ajudanteFechadoAForcaDevolveNaProximaVez() throws Exception {
        double before = volume();
        pc.lower(20);
        waitVolume(before * 0.2, "baixo");
        pc.killForTest();
        assertTrue(Files.exists(safety()), "o volume de antes ficou guardado");
        pc = new PcVolume(PcVolume.helper(), safety(), music.pid()); // abrir o editor de novo já basta
        waitVolume(before, "devolvido ao abrir");
    }

    @Test void programaQueFechaENoMeioNaoFicaBaixoDepois() throws Exception {
        double before = volume();
        pc.lower(20);
        waitVolume(before * 0.2, "baixo");
        music.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
        pc.restore();
        Thread.sleep(1200);
        pc.close();
        music = fakeMusic(); // o mesmo programa abre de novo: o Windows lembra o volume dele
        pc = new PcVolume(PcVolume.helper(), safety(), music.pid());
        long t0 = System.nanoTime();
        while (volume() < 0 && System.nanoTime() - t0 < 6_000_000_000L) Thread.sleep(100);
        assertEquals(before, volume(), 0.011, "abriu com o volume de sempre");
    }
}
