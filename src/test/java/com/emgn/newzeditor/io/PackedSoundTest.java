package com.emgn.newzeditor.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** O som pronto menor: volta igual, amostra por amostra, e o arquivo não fica preso. */
class PackedSoundTest {
    @TempDir Path tmp;

    private static byte[] bytes(short[] s) {
        byte[] b = new byte[s.length * 2];
        for (int i = 0; i < s.length; i++) { b[i * 2] = (byte) s[i]; b[i * 2 + 1] = (byte) (s[i] >> 8); }
        return b;
    }

    private static short[] voice(int frames, long seed) {
        Random r = new Random(seed);
        short[] s = new short[frames * 2];
        for (int i = 0; i < frames; i++) {
            double loud = 9000 * Math.max(0, Math.sin(i / 9000.0)), v = loud * Math.sin(i * 0.03 + 3 * Math.sin(i * 0.0007)) + r.nextGaussian() * 20;
            s[i * 2] = (short) v;
            s[i * 2 + 1] = (short) (v * 0.9 + r.nextGaussian() * 5);
        }
        return s;
    }

    @Test
    void voltaIgualEmQualquerSomETamanho() throws Exception {
        Random r = new Random(5);
        for (int frames : new int[]{1, 2, 3, 255, 257, 4095, 4096, 4097, 50_000}) for (int kind = 0; kind < 5; kind++) {
            short[] s = kind == 0 ? voice(frames, frames) : new short[frames * 2];
            for (int i = 0; i < s.length; i++) {
                if (kind == 1) s[i] = (short) r.nextInt(); // chiado no máximo
                if (kind == 2) s[i] = i / 2 % 2 == 0 ? Short.MIN_VALUE : Short.MAX_VALUE; // os maiores saltos que existem
                if (kind == 3) s[i] = (short) (i % 2 == 0 ? 32767 : -32768); // um lado o contrário do outro
            } // kind 4: silêncio
            Path f = tmp.resolve("a.som");
            assertEquals(frames, PackedSound.write(new ByteArrayInputStream(bytes(s)), f));
            try (PackedSound p = PackedSound.open(f)) {
                assertEquals(frames, p.frames());
                short[] all = new short[s.length];
                p.read(0, frames, all);
                assertArrayEquals(s, all, frames + " quadros, tipo " + kind);
            }
        }
    }

    @Test
    void leDeQualquerPontoComSilencioFora() throws Exception {
        int frames = 30_000;
        short[] s = voice(frames, 1);
        Path f = tmp.resolve("a.som");
        PackedSound.write(new ByteArrayInputStream(bytes(s)), f);
        Random r = new Random(2);
        try (PackedSound p = PackedSound.open(f)) {
            for (int k = 0; k < 3000; k++) {
                int n = 1 + r.nextInt(9000);
                long from = r.nextInt(frames + 20_000) - 10_000;
                short[] got = new short[n * 2 + 6];
                Arrays.fill(got, (short) 77);
                p.read(from, n, got);
                for (int i = 0; i < n; i++) {
                    long at = from + i;
                    short want = at < 0 || at >= frames ? 0 : s[(int) at * 2 + 1];
                    if (got[i * 2 + 1] != want) fail("quadro " + at + ": " + got[i * 2 + 1] + " em vez de " + want);
                }
                assertEquals(77, got[n * 2], "não escreve além do pedido");
            }
        }
    }

    @Test
    void ficaMenorEOSilencioQuaseNada() throws Exception {
        Path f = tmp.resolve("a.som");
        PackedSound.write(new ByteArrayInputStream(new byte[48_000 * 4 * 60]), f);
        assertTrue(Files.size(f) < 10_000, "1 min de silêncio: " + Files.size(f));
        short[] v = voice(48_000 * 5, 3);
        PackedSound.write(new ByteArrayInputStream(bytes(v)), f);
        assertTrue(Files.size(f) < v.length * 2 * 0.6, "voz: " + Files.size(f) * 100 / (v.length * 2) + "%");
    }

    @Test
    void arquivoPelaMetadeNaoAbreEAbertoPodeSerApagado() throws Exception {
        Path f = tmp.resolve("a.som");
        PackedSound.write(new ByteArrayInputStream(bytes(voice(20_000, 4))), f);
        byte[] all = Files.readAllBytes(f);
        Path half = tmp.resolve("b.som");
        for (int n : new int[]{0, 5, 40, all.length / 2, all.length - 1}) {
            Files.write(half, Arrays.copyOf(all, n));
            assertThrows(IOException.class, () -> PackedSound.open(half), n + " bytes");
        }
        PackedSound p = PackedSound.open(f);
        short[] out = new short[200];
        p.read(0, 100, out);
        p.close();
        Files.delete(f);
        assertFalse(Files.exists(f));
        p.read(9000, 100, out); // depois de fechado: silêncio, sem erro
        assertEquals(0, out[50]);
    }
}
