package com.emgn.newzeditor.io;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Trabalho de fundo que não pode atrapalhar quem está tocando o vídeo: o ffmpeg das cópias leves, das miniaturas e do som
 * roda em prioridade baixa (o Windows só dá a ele o que sobra). Sem isto, num computador sem placa NVIDIA a cópia leve
 * usava o processador inteiro e a prévia não mostrava um quadro sequer.
 */
final class Background {
    private Background() {}

    /** Som, onda e miniaturas sendo feitos agora: a cópia leve, que demora minutos, espera por eles. */
    private static final AtomicInteger QUICK = new AtomicInteger();

    /** Abre o programa e o põe em prioridade baixa. */
    static Process start(ProcessBuilder b) throws IOException {
        Process p = b.start();
        calm(p);
        return p;
    }

    /** Põe o programa em prioridade baixa (quem muda é o ajudante do editor; sem ele, fica como está). */
    static void calm(Process p) {
        Path helper = PcVolume.helper();
        if (helper == null || !Files.isRegularFile(helper)) return;
        try {
            new ProcessBuilder(helper.toString(), "calma", String.valueOf(p.pid()))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException ignored) { /* antivírus ou outro sistema: só perde a gentileza */ }
    }

    static void quickStarted() { QUICK.incrementAndGet(); }
    static void quickDone() { QUICK.decrementAndGet(); }

    /** Espera o som e as miniaturas ficarem prontos (no máximo {@code maxMs}), para o disco não ser disputado por quatro. */
    static void awaitQuick(long maxMs) throws InterruptedException {
        Thread.sleep(300); // quem abriu o projeto pede tudo quase ao mesmo tempo: deixa os rápidos entrarem na fila
        for (long t0 = System.nanoTime(); QUICK.get() > 0 && System.nanoTime() - t0 < maxMs * 1_000_000L; ) Thread.sleep(100);
    }
}
