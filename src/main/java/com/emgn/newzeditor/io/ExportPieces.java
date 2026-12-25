package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Divide um vídeo comprido em pedaços para exportar vários ao mesmo tempo.
 *
 * <p>Os pedaços acabam sempre num corte da faixa principal e nunca no meio de um texto, imagem ou vídeo por cima, de
 * uma legenda ou de um fade (assim cada pedaço sai idêntico ao trecho do MP4). Som comprido (música, narração) é
 * cortado na emenda sem diferença. Cada pedaço é um projeto pequeno, exportado pelo próprio {@link Exporter}.
 */
public final class ExportPieces {
    /** Um pedaço: de startMs a endMs da timeline, os trechos first..last da principal e o projeto pequeno dele. */
    public record Piece(int index, long startMs, long endMs, int first, int last, Project sub, boolean fadeIn, boolean fadeOut) {
        public long durationMs() { return endMs - startMs; }
    }

    private ExportPieces() {}

    /**
     * Divide o projeto em pedaços. Projeto sem trechos na principal: lista vazia.
     *
     * @param maxClips com tantos trechos da principal, o pedaço também termina no próximo corte livre
     */
    public static List<Piece> plan(Project p, long minMs, long maxMs, int maxClips) {
        List<Piece> out = new ArrayList<>();
        int n = p.clips.size();
        if (n == 0) return out;
        Timeline tl = new Timeline(p);
        List<long[]> blocked = blockedSpans(p, tl);
        int first = 0;
        long start = 0;
        for (int i = 0; i < n; i++) {
            long end = tl.clipEndMs(i), len = end - start;
            boolean last = i == n - 1;
            boolean cut = last;
            if (!last && free(blocked, end)) {
                boolean lucky = (p.clips.get(i).id.hashCode() & 3) == 0;
                cut = (len >= minMs && lucky) || len >= maxMs || i - first + 1 >= maxClips;
            }
            if (!cut) continue;
            out.add(piece(p, out.size(), start, end, first, i));
            first = i + 1;
            start = end;
        }
        return out;
    }

    /** Instantes onde um pedaço não pode acabar: dentro de um item por cima, legenda ou fade. */
    private static List<long[]> blockedSpans(Project p, Timeline tl) {
        List<long[]> b = new ArrayList<>();
        for (Project.Track t : p.extraTracks()) {
            boolean soundOnly = p.isBelowMain(t);
            for (Project.Clip c : t.clips) {
                if (c.timelineStartMs == null) continue;
                long s = c.timelineStartMs, e = s + Math.max(0, c.durationMs());
                if (!soundOnly && p.kindOf(c) != Project.TrackKind.AUDIO) b.add(new long[]{s, e});
                else {
                    if (c.fadeIn() > 0) b.add(new long[]{s, s + c.fadeIn()});
                    if (c.fadeOut() > 0) b.add(new long[]{e - c.fadeOut(), e});
                }
            }
        }
        for (Project.Caption c : p.captions) {
            long s = tl.captionStartMs(c), e = tl.captionEndMs(c);
            if (s >= 0) b.add(new long[]{s, e});
        }
        return b;
    }

    private static boolean free(List<long[]> blocked, long t) {
        for (long[] s : blocked) if (s[0] < t && t < s[1]) return false;
        return true;
    }

    /**
     * As legendas que aparecem de a até b, contadas do começo do pedaço e presas ao 1º trecho dele: aquele em que ela estava
     * (que pode ser um vídeo ou um som de outra faixa) talvez não esteja no pedaço.
     */
    static List<Project.Caption> captionsIn(Project p, Timeline tl, long a, long b, String firstClip) {
        List<Project.Caption> out = new ArrayList<>();
        for (Project.Caption c : ProjectFile.copy(p).captions) {
            long s = tl.captionStartMs(c), e = Math.min(b, tl.captionEndMs(c));
            if (s < 0 || e <= a || s >= b) continue;
            c.clipId = firstClip;
            c.startMs = Math.max(a, s) - a;
            c.endMs = e - a;
            out.add(c);
        }
        return out;
    }

    /** O projeto pequeno de um pedaço: os trechos da principal e o que cai nele das outras faixas, contado do 0. */
    static Piece piece(Project p, int index, long a, long b, int first, int last) {
        Project s = ProjectFile.copy(p);
        s.markers.clear();
        List<Project.Clip> main = new ArrayList<>(s.clips.subList(first, last + 1));
        s.clips.clear();
        s.clips.addAll(main);
        for (Project.Track t : s.extraTracks()) {
            List<Project.Clip> keep = new ArrayList<>();
            for (Project.Clip c : t.clips) {
                if (c.timelineStartMs == null) continue;
                long cs = c.timelineStartMs, ce = cs + Math.max(0, c.durationMs());
                if (ce <= a || cs >= b) continue;
                if (cs < a) { // som comprido que começou antes: corta a parte de antes (o fade dele já passou)
                    long cut = a - cs;
                    if (c.isText()) c.sourceOutMs -= cut; else c.sourceInMs += c.toSource(cut);
                    c.fadeInMs = null;
                    cs = a;
                }
                if (ce > b) { // e a que passa do fim do pedaço (o fade de saída é depois)
                    long keepMs = b - cs;
                    c.sourceOutMs = c.sourceInMs + (c.isText() ? keepMs : c.toSource(keepMs));
                    c.fadeOutMs = null;
                }
                c.timelineStartMs = cs - a;
                keep.add(c);
            }
            t.clips = keep;
        }
        s.captions.clear();
        s.captions.addAll(captionsIn(p, new Timeline(p), a, b, main.get(0).id));
        Set<String> used = new HashSet<>();
        for (Project.Track t : s.tracks) for (Project.Clip c : t.clips) if (c.mediaId != null) used.add(c.mediaId);
        s.media.removeIf(m -> !used.contains(m.id));
        Set<String> groups = new HashSet<>();
        for (Project.Track t : s.tracks) for (Project.Clip c : t.clips) if (c.groupId != null) groups.add(c.groupId);
        s.groups.removeIf(g -> !groups.contains(g.id));
        boolean fadeIn = first > 0 && Exporter.isCut(p.clips.get(first - 1), p.clips.get(first));
        boolean fadeOut = last + 1 < p.clips.size() && Exporter.isCut(p.clips.get(last), p.clips.get(last + 1));
        return new Piece(index, a, b, first, last, s, fadeIn, fadeOut);
    }
}
