package com.emgn.newzeditor.model;

import java.util.Locale;

/**
 * Edições feitas arrastando na timeline. A mesma regra serve para a prévia do arrasto (numa cópia)
 * e para a edição de verdade. apply() confere tudo antes de mudar: se devolve um erro, o projeto ficou igual.
 */
public final class ClipEdit {
    private ClipEdit() {}

    /** Menor trecho ou legenda que o arrasto deixa (ms). */
    public static final long MIN_MS = 100;

    public enum Kind {
        /** Faixa principal: muda a ordem. Outras faixas: muda o início na timeline (e pode trocar de faixa do mesmo tipo). */
        MOVE,
        /** Puxa o começo: corta (ou devolve) o início do trecho. */
        TRIM_IN,
        /** Puxa o fim. */
        TRIM_OUT,
        CAP_MOVE, CAP_IN, CAP_OUT
    }

    /**
     * @param id        trecho ou legenda
     * @param deltaMs   quanto andou, a partir de onde o trecho (ou a legenda) começa hoje na timeline
     * @param toTrack   MOVE: faixa de destino (null = a mesma; {@link #NEW_TRACK} = uma faixa nova)
     * @param toIndex   MOVE para a faixa principal: posição na lista
     */
    public record Op(Kind kind, String id, long deltaMs, String toTrack, int toIndex) {
        public static Op move(String id, long delta, String toTrack) { return new Op(Kind.MOVE, id, delta, toTrack, -1); }
        public static Op reorder(String id, int toIndex) { return new Op(Kind.MOVE, id, 0, null, toIndex); }
        /** Para a faixa principal (vindo de qualquer faixa de vídeo), na posição toIndex. */
        public static Op toMain(String id, String mainId, int toIndex) { return new Op(Kind.MOVE, id, 0, mainId, toIndex); }
        public static Op of(Kind k, String id, long delta) { return new Op(k, id, delta, null, -1); }
    }

    /** Destino "faixa nova": vídeo entra em cima de todos, áudio embaixo de todos. */
    public static final String NEW_TRACK = "+nova";

    /** Texto curto para o histórico ("moveu o trecho c3"). */
    public static String describe(Op op) {
        return switch (op.kind()) {
            case MOVE -> "arrastou o trecho " + op.id();
            case TRIM_IN -> "puxou o começo do trecho " + op.id();
            case TRIM_OUT -> "puxou o fim do trecho " + op.id();
            case CAP_MOVE -> "arrastou a legenda " + op.id();
            case CAP_IN -> "puxou o começo da legenda " + op.id();
            case CAP_OUT -> "puxou o fim da legenda " + op.id();
        };
    }

    /** Aplica a edição. Devolve null se deu certo ou o motivo de não dar (e aí nada muda). */
    public static String apply(Project p, Op op) {
        return switch (op.kind()) {
            case MOVE, TRIM_IN, TRIM_OUT -> clip(p, op);
            default -> caption(p, op);
        };
    }

    private static String clip(Project p, Op op) {
        Project.Clip c = p.clip(op.id());
        if (c == null) return "trecho " + op.id() + " não existe";
        Project.Track from = p.trackOf(c);
        if (from.locked) return "a faixa " + up(from.id) + " está travada";
        Project.Media m = p.media(c.mediaId);
        long mediaEnd = m == null || m.durationMs == null ? Long.MAX_VALUE : m.durationMs;
        long d = op.deltaMs();

        if (op.kind() == Kind.MOVE) return move(p, c, from, op);

        if (op.kind() == Kind.TRIM_IN) {
            long in = c.sourceInMs + d;
            if (c.timelineStartMs != null) {
                // não volta antes do 0 nem para dentro do trecho anterior: para encostado nele
                long floor = 0;
                for (Project.Clip o : from.clips)
                    if (o != c && o.timelineStartMs != null && o.timelineStartMs + o.durationMs() <= c.timelineStartMs)
                        floor = Math.max(floor, o.timelineStartMs + o.durationMs());
                in = Math.max(in, c.sourceInMs - (c.timelineStartMs - floor));
            }
            in = Math.max(0, Math.min(in, c.sourceOutMs - MIN_MS));
            long moved = in - c.sourceInMs;
            if (moved == 0) return null;
            if (c.timelineStartMs != null) c.timelineStartMs = c.timelineStartMs + moved;
            c.sourceInMs = in;
            // as legendas ficam presas ao mesmo pedaço do vídeo
            for (Project.Caption cap : p.captions) {
                if (!cap.clipId.equals(c.id)) continue;
                cap.startMs = Math.max(0, cap.startMs - moved);
                cap.endMs = Math.max(cap.startMs + 1, cap.endMs - moved);
            }
            return null;
        }

        // TRIM_OUT
        long out = Math.min(mediaEnd, c.sourceOutMs + d);
        if (c.timelineStartMs != null) {
            // esticando o fim: para encostado no próximo trecho da faixa
            long end = c.timelineStartMs + c.durationMs();
            for (Project.Clip o : from.clips)
                if (o != c && o.timelineStartMs != null && o.timelineStartMs >= end)
                    out = Math.min(out, c.sourceInMs + (o.timelineStartMs - c.timelineStartMs));
        }
        out = Math.max(c.sourceInMs + MIN_MS, out);
        c.sourceOutMs = out;
        return null;
    }

    /** Mover: na mesma faixa, para outra do mesmo tipo, para dentro ou para fora da principal, ou para uma faixa nova. */
    private static String move(Project p, Project.Clip c, Project.Track from, Op op) {
        boolean image = isImage(p, c);
        Project.Track to = op.toTrack() == null ? from : NEW_TRACK.equals(op.toTrack()) ? null : p.track(op.toTrack());
        if (op.toTrack() != null && !NEW_TRACK.equals(op.toTrack()) && to == null) return "faixa " + op.toTrack() + " não existe";
        if (to != null && to.kind != from.kind)
            return from.kind == Project.TrackKind.AUDIO ? "áudio só vai para faixas de áudio" : "vídeo só vai para faixas de vídeo";
        if (to != null && to != from && to.locked) return "a faixa " + up(to.id) + " está travada";

        // para a faixa principal: entra na posição (a principal não tem buracos)
        if (to != null && to.main) {
            if (image) return "imagem não entra na faixa principal (use uma faixa de vídeo por cima)";
            int j = Math.max(0, Math.min(op.toIndex() < 0 ? p.clips.size() : op.toIndex(), p.clips.size() - (from.main ? 1 : 0)));
            if (from.main && p.clips.indexOf(c) == j) return null;
            from.clips.remove(c);
            c.timelineStartMs = null;
            p.clips.add(j, c);
            return null;
        }

        if (from.main && p.clips.size() == 1) return "a faixa principal precisa de pelo menos um trecho";
        long start = Math.max(0, new Timeline(p).clipStartMs(c.id) + op.deltaMs());
        long end = start + c.durationMs();
        // em cima de outro trecho, ou "faixa nova": cria a faixa sozinho
        if (to == null || overlap(to, c, start, end) != null) to = newTrack(p, from.kind, to);
        from.clips.remove(c);
        c.timelineStartMs = start;
        if (!to.clips.contains(c)) to.clips.add(c);
        to.clips.sort((a, b) -> Long.compare(a.timelineStartMs, b.timelineStartMs));
        return null;
    }

    /**
     * Cria uma faixa. Sem "perto", vídeo vai para cima de todos e áudio para baixo de todos.
     * Com "perto", a faixa nova aparece no lugar dela na tela (logo acima).
     */
    public static Project.Track newTrack(Project p, Project.TrackKind kind, Project.Track near) {
        Project.Track t = new Project.Track();
        String prefix = kind == Project.TrackKind.AUDIO ? "a" : "v";
        int n = 1;
        while (p.track(prefix + n) != null) n++;
        t.id = prefix + n;
        t.kind = kind;
        t.label = kind == Project.TrackKind.AUDIO ? "Áudio" : "Vídeo por cima";
        if (near == null) p.tracks.add(t);
        else {
            int i = p.tracks.indexOf(near);
            // na tela os vídeos aparecem de trás para frente: "acima" de um vídeo é depois dele na lista
            p.tracks.add(kind == Project.TrackKind.VIDEO ? i + 1 : i, t);
        }
        return t;
    }

    private static boolean isImage(Project p, Project.Clip c) {
        Project.Media m = p.media(c.mediaId);
        if (m == null || m.path == null) return false;
        String s = m.path.toLowerCase(Locale.ROOT);
        return s.endsWith(".png") || s.endsWith(".jpg") || s.endsWith(".jpeg") || s.endsWith(".webp") || s.endsWith(".bmp") || s.endsWith(".gif");
    }

    private static String caption(Project p, Op op) {
        Project.Caption cap = null;
        for (Project.Caption x : p.captions) if (x.id.equals(op.id())) cap = x;
        if (cap == null) return "legenda " + op.id() + " não existe";
        Timeline tl = new Timeline(p);
        long d = op.deltaMs();
        switch (op.kind()) {
            case CAP_IN -> cap.startMs = Math.max(0, Math.min(cap.endMs - MIN_MS, cap.startMs + d));
            case CAP_OUT -> cap.endMs = Math.max(cap.startMs + MIN_MS, cap.endMs + d);
            default -> {
                long dur = cap.endMs - cap.startMs;
                long at = Math.max(0, tl.captionStartMs(cap) + d);
                long clipStart = tl.clipStartMs(cap.clipId);
                Project.Clip owner = p.clip(cap.clipId);
                // passou para fora do trecho dela: vai para o trecho da faixa principal naquele instante
                if (owner == null || at < clipStart || at >= clipStart + owner.durationMs()) {
                    Timeline.Position pos = tl.locate(at);
                    if (pos == null) return "não há trecho na faixa principal";
                    cap.clipId = p.clips.get(pos.clipIndex()).id;
                    clipStart = tl.clipStartMs(pos.clipIndex());
                }
                cap.startMs = Math.max(0, at - clipStart);
                cap.endMs = cap.startMs + dur;
            }
        }
        return null;
    }

    private static String overlap(Project.Track t, Project.Clip self, long s, long e) {
        for (Project.Clip o : t.clips) {
            if (o == self || o.timelineStartMs == null) continue;
            long os = o.timelineStartMs, oe = os + o.durationMs();
            if (s < oe && e > os) return o.id;
        }
        return null;
    }

    private static String up(String id) { return id.toUpperCase(Locale.ROOT); }
}
