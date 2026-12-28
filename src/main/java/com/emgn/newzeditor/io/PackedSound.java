package com.emgn.newzeditor.io;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

/**
 * O som pronto da prévia (estéreo, 16 bits), guardado menor e <b>sem perder nada</b>: cada amostra vira a diferença para o
 * que as anteriores faziam esperar, e a diferença vai em poucos bits (a ideia do FLAC, num formato só do editor, para o Java
 * ler sozinho). Silêncio não ocupa quase nada e som igual dos dois lados ocupa a metade: em gravações de verdade fica em
 * uns 20% do som cru, que enchia o disco (11,5 MB por minuto de cada som).
 *
 * <p>É feito de blocos de {@link #BLOCK} quadros, com o tamanho de cada um no fim do arquivo: ler qualquer ponto custa um
 * bloco. O arquivo é lido aos poucos e fecha na hora em {@link #close} (o mapeado na memória ficava preso ao editor, e o
 * Windows não deixava excluir o projeto).
 */
final class PackedSound implements AutoCloseable {
    static final int BLOCK = 4096;
    /** Uma escolha de "quantos bits" para cada pedaço deste tamanho: o som muda depressa. */
    private static final int PART = 256;
    private static final byte[] HEAD = {'N', 'Z', 'S', 'O', 'M', '1', 0, 0}, TAIL = {'N', 'Z', 'F', 'I', 'M', '1', 0, 0};
    /** Número grande demais para o jeito curto: vai inteiro, em 24 bits. */
    private static final int LONG = 24, LONG_BITS = 24;
    private static final int SILENT = 7;

    // ---------------------------------------------------------------- gravar

    /** Lê som cru (s16le, estéreo) até o fim e grava o arquivo pronto. Devolve quantos quadros havia. */
    static long write(InputStream raw, Path out) throws IOException {
        long frames = 0;
        int[] sizes = new int[256];
        int blocks = 0;
        byte[] in = new byte[BLOCK * 4];
        int[] left = new int[BLOCK], right = new int[BLOCK], mid = new int[BLOCK], side = new int[BLOCK];
        Bits bits = new Bits();
        try (OutputStream o = new BufferedOutputStream(Files.newOutputStream(out), 1 << 16)) {
            o.write(HEAD);
            for (int n; (n = raw.readNBytes(in, 0, in.length) / 4) > 0; ) {
                for (int i = 0; i < n; i++) {
                    left[i] = (short) ((in[i * 4] & 0xff) | in[i * 4 + 1] << 8);
                    right[i] = (short) ((in[i * 4 + 2] & 0xff) | in[i * 4 + 3] << 8);
                    side[i] = left[i] - right[i];
                    mid[i] = right[i] + (side[i] >> 1); // dá para voltar aos dois lados sem perder o bit de baixo
                }
                bits.clear();
                boolean together = cost(mid, n) + cost(side, n) < cost(left, n) + cost(right, n);
                bits.put(together ? 1 : 0, 1);
                channel(bits, together ? mid : left, n);
                channel(bits, together ? side : right, n);
                int size = bits.finish();
                o.write(bits.buf, 0, size);
                if (blocks == sizes.length) sizes = Arrays.copyOf(sizes, blocks * 2);
                sizes[blocks++] = size;
                frames += n;
            }
            ByteBuffer end = ByteBuffer.allocate(blocks * 4 + 12 + TAIL.length);
            for (int i = 0; i < blocks; i++) end.putInt(sizes[i]);
            end.putInt(blocks).putLong(frames).put(TAIL);
            o.write(end.array());
        }
        return frames;
    }

    /** Quanto um lado deve ocupar (a soma das diferenças de 2ª ordem): só para escolher entre dois jeitos. */
    private static long cost(int[] s, int n) {
        long sum = 0;
        for (int i = 2; i < n; i++) sum += Math.abs(s[i] - 2 * s[i - 1] + s[i - 2]);
        return sum;
    }

    private static void channel(Bits b, int[] s, int n) {
        long s0 = 0, s1 = 0, s2 = 0, s3 = 0;
        int max = 0;
        for (int i = 0; i < n; i++) max |= s[i];
        if (max == 0) { b.put(SILENT, 3); return; }
        for (int i = 3; i < n; i++) {
            int d0 = s[i], d1 = d0 - s[i - 1], d2 = d1 - (s[i - 1] - s[i - 2]), d3 = d2 - (s[i - 1] - 2 * s[i - 2] + s[i - 3]);
            s0 += Math.abs(d0); s1 += Math.abs(d1); s2 += Math.abs(d2); s3 += Math.abs(d3);
        }
        int order = s3 < s2 && s3 < s1 && s3 < s0 ? 3 : s2 < s1 && s2 < s0 ? 2 : s1 < s0 ? 1 : 0;
        b.put(order, 3);
        int[] d = new int[PART];
        for (int from = 0; from < n; from += PART) {
            int len = Math.min(PART, n - from);
            long sum = 0;
            for (int j = 0; j < len; j++) {
                int v = s[from + j] - guess(s, from + j, order);
                d[j] = v << 1 ^ v >> 31; // sem sinal: 0, -1, 1, -2, 2… viram 0, 1, 2, 3, 4…
                sum += d[j];
            }
            int k = 0;
            while (k < 20 && (long) len << (k + 1) < sum + len) k++;
            b.put(k, 5);
            for (int j = 0; j < len; j++) {
                int q = d[j] >>> k;
                if (q >= LONG) { b.ones(LONG); b.put(d[j], LONG_BITS); }
                else { b.ones(q); b.put(0, 1); if (k > 0) b.put(d[j] & (1 << k) - 1, k); }
            }
        }
    }

    /** O que as amostras anteriores fazem esperar (reta, curva…). Antes do começo do bloco vale 0: cada bloco se lê sozinho. */
    private static int guess(int[] s, int i, int order) {
        int a = i > 0 ? s[i - 1] : 0, b = i > 1 ? s[i - 2] : 0, c = i > 2 ? s[i - 3] : 0;
        return switch (order) {
            case 0 -> 0;
            case 1 -> a;
            case 2 -> 2 * a - b;
            default -> 3 * a - 3 * b + c;
        };
    }

    private static final class Bits {
        byte[] buf = new byte[BLOCK * 8];
        private int at, held;
        private long acc;

        void clear() { at = held = 0; acc = 0; }

        void put(int v, int n) {
            acc = acc << n | v & (1L << n) - 1;
            held += n;
            while (held >= 8) {
                if (at == buf.length) buf = Arrays.copyOf(buf, at * 2);
                buf[at++] = (byte) (acc >>> held - 8);
                held -= 8;
            }
        }

        void ones(int n) { if (n > 0) put((1 << n) - 1, n); }

        int finish() {
            if (held > 0) put(0, 8 - held);
            return at;
        }
    }

    // ---------------------------------------------------------------- ler

    private final FileChannel ch;
    private final long frames;
    private final long[] starts;
    /** Os últimos blocos abertos (o mesmo som pode tocar em dois trechos ao mesmo tempo). */
    private static final int KEEP = 3;
    private final int[] cachedBlock = {-1, -1, -1};
    private final short[][] cached = new short[KEEP][];
    private int turn;
    private byte[] packed = new byte[0];
    private final int[] one = new int[BLOCK], two = new int[BLOCK];

    private PackedSound(FileChannel ch, long frames, long[] starts) {
        this.ch = ch;
        this.frames = frames;
        this.starts = starts;
    }

    /** Abre um som pronto. Arquivo pela metade ou de outro tipo dá erro (quem chama faz de novo). */
    static PackedSound open(Path f) throws IOException {
        FileChannel ch = FileChannel.open(f, StandardOpenOption.READ);
        try {
            long size = ch.size();
            if (size < HEAD.length + 12 + TAIL.length) throw new IOException("som pronto incompleto");
            ByteBuffer end = read(ch, size - 12 - TAIL.length, 12 + TAIL.length);
            int blocks = end.getInt();
            long frames = end.getLong();
            byte[] tail = new byte[TAIL.length];
            end.get(tail);
            long table = size - 12 - TAIL.length - blocks * 4L;
            if (!Arrays.equals(tail, TAIL) || !Arrays.equals(read(ch, 0, HEAD.length).array(), HEAD) || blocks < 0 || table < HEAD.length
                    || frames > (long) blocks * BLOCK || frames <= (blocks - 1L) * BLOCK) throw new IOException("som pronto estragado");
            ByteBuffer t = read(ch, table, blocks * 4);
            long[] starts = new long[blocks + 1];
            starts[0] = HEAD.length;
            for (int i = 0; i < blocks; i++) starts[i + 1] = starts[i] + t.getInt();
            if (starts[blocks] != table) throw new IOException("som pronto estragado");
            return new PackedSound(ch, frames, starts);
        } catch (IOException | RuntimeException e) {
            ch.close();
            throw e instanceof IOException io ? io : new IOException(e);
        }
    }

    private static ByteBuffer read(FileChannel ch, long at, int n) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(n);
        while (b.hasRemaining()) if (ch.read(b, at + b.position()) < 0) throw new IOException("som pronto incompleto");
        b.flip();
        return b;
    }

    long frames() { return frames; }

    /** Copia {@code n} quadros a partir de {@code from} para {@code out} (esquerda e direita alternadas); fora do som, silêncio. */
    synchronized void read(long from, int n, short[] out) {
        for (int done = 0; done < n; ) {
            long f = from + done;
            if (f < 0 || f >= frames) { // antes do começo ou depois do fim
                int skip = f < 0 ? (int) Math.min(n - done, -f) : n - done;
                Arrays.fill(out, done * 2, (done + skip) * 2, (short) 0);
                done += skip;
                continue;
            }
            int block = (int) (f / BLOCK), at = (int) (f % BLOCK);
            int take = (int) Math.min(Math.min(BLOCK - at, n - done), frames - f);
            short[] s = block(block);
            if (s == null) Arrays.fill(out, done * 2, (done + take) * 2, (short) 0);
            else System.arraycopy(s, at * 2, out, done * 2, take * 2);
            done += take;
        }
    }

    private short[] block(int b) {
        for (int i = 0; i < KEEP; i++) if (cachedBlock[i] == b) return cached[i];
        try {
            int size = (int) (starts[b + 1] - starts[b]), n = (int) Math.min(BLOCK, frames - (long) b * BLOCK);
            if (packed.length < size + 8) packed = new byte[size + 8 + size / 4];
            ByteBuffer to = ByteBuffer.wrap(packed, 0, size);
            while (to.hasRemaining()) if (ch.read(to, starts[b] + to.position()) < 0) return null;
            Arrays.fill(packed, size, size + 8, (byte) 0);
            bitAt = 0;
            boolean together = bits(1) == 1;
            unpack(one, n);
            unpack(two, n);
            turn = (turn + 1) % KEEP;
            cachedBlock[turn] = -1;
            short[] s = cached[turn] == null ? cached[turn] = new short[BLOCK * 2] : cached[turn];
            for (int i = 0; i < n; i++) {
                int right = together ? one[i] - (two[i] >> 1) : two[i];
                s[i * 2] = (short) (together ? right + two[i] : one[i]);
                s[i * 2 + 1] = (short) right;
            }
            cachedBlock[turn] = b;
            return s;
        } catch (IOException | RuntimeException e) {
            return null; // o disco sumiu ou o projeto fechou: silêncio
        }
    }

    private long bitAt;

    /** Os próximos 32 bits (o que passa do fim é zero). */
    private int peek() {
        int i = (int) (bitAt >>> 3), off = (int) (bitAt & 7);
        long w = (packed[i] & 0xffL) << 32 | (packed[i + 1] & 0xffL) << 24 | (packed[i + 2] & 0xff) << 16 | (packed[i + 3] & 0xff) << 8 | packed[i + 4] & 0xff;
        return (int) (w >>> 8 - off);
    }

    private int bits(int n) {
        if (n == 0) return 0;
        int v = peek() >>> 32 - n;
        bitAt += n;
        return v;
    }

    private void unpack(int[] s, int n) {
        int order = bits(3);
        if (order == SILENT) { Arrays.fill(s, 0, n, 0); return; }
        for (int from = 0; from < n; from += PART) {
            int len = Math.min(PART, n - from), k = bits(5);
            for (int j = 0; j < len; j++) {
                int q = Integer.numberOfLeadingZeros(~peek()), d;
                if (q >= LONG) { bitAt += LONG; d = bits(LONG_BITS); }
                else { bitAt += q + 1; d = q << k | bits(k); }
                s[from + j] = guess(s, from + j, order) + (d >>> 1 ^ -(d & 1));
            }
        }
    }

    @Override public synchronized void close() {
        try { ch.close(); } catch (IOException ignored) { }
    }
}
