package com.emgn.newzeditor.model;

/**
 * Converte entre posição na timeline e posição no arquivo original.
 * A faixa principal é a sequência dos trechos, na ordem da lista, sem buracos.
 * As outras faixas têm posição explícita (timelineStartMs).
 */
public final class Timeline {
    private final Project project;
    private final long[] starts;
    private final long mainTotal;
    private final long total;

    public Timeline(Project project) {
        this.project = project;
        this.starts = new long[project.clips.size()];
        long t = 0;
        for (int i = 0; i < starts.length; i++) {
            starts[i] = t;
            t += Math.max(0, project.clips.get(i).durationMs());
        }
        this.mainTotal = t;
        long end = t;
        for (Project.Track tr : project.extraTracks())
            for (Project.Clip c : tr.clips)
                if (c.timelineStartMs != null) end = Math.max(end, c.timelineStartMs + Math.max(0, c.durationMs()));
        this.total = end;
    }

    /** Fim da montagem: o maior fim entre todas as faixas. */
    public long totalMs() { return total; }

    /** Fim da faixa principal. */
    public long mainTotalMs() { return mainTotal; }

    public long clipStartMs(int index) { return starts[index]; }

    public long clipEndMs(int index) { return starts[index] + project.clips.get(index).durationMs(); }

    /** Quanto passou desde o último corte da principal (o começo do vídeo também conta), ou -1 sem trechos ou depois do fim. */
    public long sinceCutMs(long timelineMs) {
        if (starts.length == 0 || timelineMs < 0 || timelineMs >= mainTotal) return -1;
        int i = java.util.Arrays.binarySearch(starts, timelineMs);
        return timelineMs - starts[i >= 0 ? i : -i - 2];
    }

    /** Início de um trecho de qualquer faixa na timeline, ou -1. */
    public long clipStartMs(String clipId) {
        int i = project.clipIndex(clipId);
        if (i >= 0) return starts[i];
        Project.Clip c = project.clip(clipId);
        return c == null || c.timelineStartMs == null ? -1 : c.timelineStartMs;
    }

    /** Instante da legenda na timeline, ou -1 se o trecho não existe. */
    public long captionStartMs(Project.Caption c) {
        long s = clipStartMs(c.clipId);
        return s < 0 ? -1 : s + c.startMs;
    }

    public long captionEndMs(Project.Caption c) {
        long s = clipStartMs(c.clipId);
        return s < 0 ? -1 : s + c.endMs;
    }

    /** Onde cai um instante da faixa principal: índice do trecho e posição dentro do arquivo original. */
    public record Position(int clipIndex, long sourceMs) {}

    public Position locate(long timelineMs) {
        if (starts.length == 0) return null;
        if (timelineMs < 0) timelineMs = 0;
        for (int i = 0; i < starts.length; i++) {
            if (timelineMs < clipEndMs(i)) {
                Project.Clip c = project.clips.get(i);
                return new Position(i, c.sourceInMs + c.toSource(timelineMs - starts[i]));
            }
        }
        int last = starts.length - 1;
        return new Position(last, project.clips.get(last).sourceOutMs);
    }
}
