package com.emgn.newzeditor.model;

import static com.emgn.newzeditor.Idioma.t;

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
        CAP_MOVE, CAP_IN, CAP_OUT,
        /** Vários trechos das faixas extras andam juntos (um bloco ou uma seleção); id = os IDs separados por vírgula. */
        MOVE_MANY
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
        /** Anda com vários trechos das faixas extras ao mesmo tempo, cada um na sua faixa. */
        public static Op moveMany(java.util.Collection<String> ids, long delta) { return new Op(Kind.MOVE_MANY, String.join(",", ids), delta, null, -1); }
        public java.util.List<String> ids() { return java.util.List.of(id.split(",")); }
    }

    /** Destino "faixa nova": vídeo entra em cima de todos, áudio embaixo de todos. */
    public static final String NEW_TRACK = "+nova";
    /** MOVE: faixa nova embaixo de todas (o item fica atrás da principal: só o som aparece). */
    public static final String NEW_TRACK_BELOW = "+nova-baixo";

    /** Texto curto para o histórico ("moveu o trecho c3"). */
    public static String describe(Op op) {
        return switch (op.kind()) {
            case MOVE -> t("arrastou o trecho {0}", op.id());
            case TRIM_IN -> t("puxou o começo do trecho {0}", op.id());
            case TRIM_OUT -> t("puxou o fim do trecho {0}", op.id());
            case CAP_MOVE -> t("arrastou a legenda {0}", op.id());
            case CAP_IN -> t("puxou o começo da legenda {0}", op.id());
            case CAP_OUT -> t("puxou o fim da legenda {0}", op.id());
            case MOVE_MANY -> t("arrastou {0} itens juntos", op.ids().size());
        };
    }

    /**
     * Divide no instante da timeline os trechos que estão debaixo do cursor, como nos editores do Windows:
     * em todas as faixas destravadas (só o trecho {@code onlyId}, se não for null). A segunda metade ganha um ID novo
     * e herda nome e volume; as legendas que começam depois do corte passam para ela.
     *
     * @return os IDs novos (vazio = nada estava debaixo do cursor; nada muda)
     */
    public static java.util.List<String> split(Project p, long tlMs, String onlyId) {
        java.util.List<String> created = new java.util.ArrayList<>();
        java.util.List<String> ids = new java.util.ArrayList<>(p.allClips().stream().map(c -> c.id).toList());
        Timeline tl = new Timeline(p);
        // ordem dos IDs novos: a principal primeiro, depois as outras de cima para baixo (como na tela)
        java.util.List<Project.Track> order = new java.util.ArrayList<>(p.tracks);
        java.util.Collections.reverse(order);
        order.remove(p.main);
        order.add(0, p.main);
        for (Project.Track t : order) {
            if (t.locked) continue;
            for (int i = 0; i < t.clips.size(); i++) {
                Project.Clip c = t.clips.get(i);
                if (onlyId != null && !onlyId.equals(c.id)) continue;
                long start = t.main ? tl.clipStartMs(i) : (c.timelineStartMs == null ? 0 : c.timelineStartMs);
                long inClip = tlMs - start;
                if (inClip <= 0 || inClip >= c.durationMs()) continue;
                int n = 1;
                while (ids.contains("c" + n)) n++;
                String newId = "c" + n;
                ids.add(newId);
                Project.Clip b = new Project.Clip();
                b.id = newId;
                b.mediaId = c.mediaId;
                b.sourceInMs = c.sourceInMs + c.toSource(inClip);
                b.speed = c.speed;
                b.sourceOutMs = c.sourceOutMs;
                b.volume = c.volume;
                b.label = c.label;
                b.groupId = c.groupId; // as duas metades continuam no bloco
                b.color = c.color == null ? null : c.color.copy(); // a 2ª metade continua com as cores ajustadas
                b.transform = c.transform == null ? null : c.transform.copy(); // e na mesma posição e tamanho
                b.unlinked = c.unlinked; // desvinculado do vídeo (v12) continua desvinculado
                if (c.text != null) { // texto: a 2ª metade continua com o mesmo texto; a animação de saída vai com o fim
                    b.text = c.text.copy();
                    b.animOut = c.animOut;
                    c.animOut = null;
                }
                // fade do som (v7): a entrada fica na 1ª metade e a saída vai para a 2ª
                b.fadeOutMs = c.fadeOutMs;
                c.fadeOutMs = null;
                if (!t.main) b.timelineStartMs = start + inClip;
                c.sourceOutMs = b.sourceInMs;
                t.clips.add(i + 1, b);
                c.fitFades();
                b.fitFades();
                for (Project.Caption cap : p.captions)
                    if (cap.clipId.equals(c.id) && cap.startMs >= inClip) {
                        cap.clipId = newId; cap.startMs -= inClip; cap.endMs -= inClip;
                    }
                created.add(newId);
                break; // a faixa não tem sobreposição: só um trecho por faixa está no cursor
            }
        }
        return created;
    }

    /**
     * Apagar tudo neste pedaço: tira, de todas as faixas destravadas, o que está entre {@code s} e {@code e} da timeline
     * (o que passa da borda é cortado nela) e puxa para trás tudo o que vem depois, em todas essas faixas, para nada
     * sair de sincronia. Marcadores depois do pedaço andam junto. Faixa travada não muda.
     *
     * @return quantos itens saíram
     */
    public static int deleteRange(Project p, long s, long e) {
        if (e <= s) return 0;
        long len = e - s;
        split(p, s, null);
        split(p, e, null);
        int removed = 0;
        java.util.Set<String> gone = new java.util.HashSet<>();
        Timeline tl = new Timeline(p);
        // principal: os trechos dentro do pedaço saem (ela é magnética: o resto encosta sozinho)
        if (!p.main.locked) {
            java.util.List<Project.Clip> out = new java.util.ArrayList<>();
            for (int i = 0; i < p.clips.size(); i++) {
                long cs = tl.clipStartMs(i);
                if (cs >= s - 1 && cs + p.clips.get(i).durationMs() <= e + 1) out.add(p.clips.get(i)); // 1 ms de folga (arredondamento da velocidade)
            }
            for (Project.Clip c : out) { p.clips.remove(c); gone.add(c.id); removed++; }
        }
        for (Project.Track t : p.extraTracks()) {
            if (t.locked) continue;
            java.util.Iterator<Project.Clip> it = t.clips.iterator();
            while (it.hasNext()) {
                Project.Clip c = it.next();
                long cs = c.timelineStartMs == null ? 0 : c.timelineStartMs;
                if (cs >= s - 1 && cs + c.durationMs() <= e + 1) { it.remove(); gone.add(c.id); removed++; }
                else if (cs >= e - 1) c.timelineStartMs = Math.max(0, cs - len);
            }
        }
        p.captions.removeIf(x -> gone.contains(x.clipId));
        for (Project.Marker m : p.markers) {
            if (m.atMs >= e) m.atMs -= len;
            else if (m.atMs > s) m.atMs = s;
        }
        return removed;
    }

    /** Aplica a edição. Devolve null se deu certo ou o motivo de não dar (e aí nada muda). */
    public static String apply(Project p, Op op) {
        return switch (op.kind()) {
            case MOVE, TRIM_IN, TRIM_OUT -> clip(p, op);
            case MOVE_MANY -> many(p, op);
            default -> caption(p, op);
        };
    }

    private static String clip(Project p, Op op) {
        Project.Clip c = p.clip(op.id());
        if (c == null) return t("trecho {0} não existe", op.id());
        Project.Track from = p.trackOf(c);
        if (from.locked) return t("a faixa {0} está travada", up(from.id));
        Project.Media m = p.media(c.mediaId);
        long mediaEnd = m == null || m.durationMs == null ? Long.MAX_VALUE : m.durationMs;
        long d = op.deltaMs();

        if (op.kind() == Kind.MOVE) return move(p, c, from, op);

        if (op.kind() == Kind.TRIM_IN) {
            long in = c.sourceInMs + c.toSource(d);
            if (c.timelineStartMs != null) {
                // não volta antes do 0 nem para dentro do trecho anterior: para encostado nele
                long floor = 0;
                for (Project.Clip o : from.clips)
                    if (o != c && o.timelineStartMs != null && o.timelineStartMs + o.durationMs() <= c.timelineStartMs)
                        floor = Math.max(floor, o.timelineStartMs + o.durationMs());
                in = Math.max(in, c.sourceInMs - c.toSource(c.timelineStartMs - floor));
            }
            // texto não tem arquivo: pode crescer para a esquerda (depois volta a ter sourceInMs = 0)
            in = Math.max(c.isText() ? Long.MIN_VALUE / 4 : 0, Math.min(in, c.sourceOutMs - MIN_MS));
            long moved = in - c.sourceInMs;
            if (moved == 0) return null;
            long movedTl = c.toTimeline(moved); // na timeline (com a velocidade)
            if (c.timelineStartMs != null) c.timelineStartMs = c.timelineStartMs + movedTl;
            c.sourceInMs = in;
            c.fitFades(); // o fade continua cabendo no trecho
            // as legendas ficam presas ao mesmo pedaço do vídeo
            for (Project.Caption cap : p.captions) {
                if (!cap.clipId.equals(c.id)) continue;
                cap.startMs = Math.max(0, cap.startMs - movedTl);
                cap.endMs = Math.max(cap.startMs + 1, cap.endMs - movedTl);
            }
            return null;
        }

        // TRIM_OUT
        long out = Math.min(mediaEnd, c.sourceOutMs + c.toSource(d));
        if (c.timelineStartMs != null) {
            // esticando o fim: para encostado no próximo trecho da faixa
            long end = c.timelineStartMs + c.durationMs();
            for (Project.Clip o : from.clips)
                if (o != c && o.timelineStartMs != null && o.timelineStartMs >= end)
                    out = Math.min(out, c.sourceInMs + c.toSource(o.timelineStartMs - c.timelineStartMs));
        }
        out = Math.max(c.sourceInMs + MIN_MS, out);
        c.sourceOutMs = out;
        c.fitFades();
        return null;
    }

    /** Mover: na mesma faixa, para qualquer outra faixa extra (são livres), para dentro ou para fora da principal, ou para uma faixa nova. */
    private static String move(Project p, Project.Clip c, Project.Track from, Op op) {
        boolean image = isImage(p, c);
        boolean newBelow = NEW_TRACK_BELOW.equals(op.toTrack());
        boolean newTrack = newBelow || NEW_TRACK.equals(op.toTrack());
        Project.Track to = op.toTrack() == null ? from : newTrack ? null : p.track(op.toTrack());
        if (op.toTrack() != null && !newTrack && to == null) return t("faixa {0} não existe", op.toTrack());
        Project.TrackKind what = p.kindOf(c);
        if (to != null && to.main && what != Project.TrackKind.VIDEO)
            return what == Project.TrackKind.TEXT ? t("texto não entra na faixa principal") : t("áudio não entra na faixa principal");
        if (to != null && to != from && to.locked) return t("a faixa {0} está travada", up(to.id));

        // para a faixa principal: entra na posição (a principal não tem buracos)
        if (to != null && to.main) {
            if (image) return t("imagem não entra na faixa principal (use uma faixa de vídeo por cima)");
            int j = Math.max(0, Math.min(op.toIndex() < 0 ? p.clips.size() : op.toIndex(), p.clips.size() - (from.main ? 1 : 0)));
            if (from.main && p.clips.indexOf(c) == j) return null;
            from.clips.remove(c);
            c.timelineStartMs = null;
            c.groupId = null; // a principal não tem blocos
            p.clips.add(j, c);
            return null;
        }

        if (from.main && p.clips.size() == 1) return t("a faixa principal precisa de pelo menos um trecho");
        long start = Math.max(0, new Timeline(p).clipStartMs(c.id) + op.deltaMs());
        long end = start + c.durationMs();
        // em cima de outro trecho, ou "faixa nova": cria a faixa sozinho
        if (to == null || overlap(to, c, start, end) != null) to = to != null ? newTrack(p, Project.TrackKind.ANY, to)
                : newTrack(p, newBelow ? Project.TrackKind.AUDIO : newTrack ? Project.TrackKind.VIDEO : from.main ? what : p.isBelowMain(from) ? Project.TrackKind.AUDIO : Project.TrackKind.VIDEO, null);
        from.clips.remove(c);
        c.timelineStartMs = start;
        if (!to.clips.contains(c)) to.clips.add(c);
        to.clips.sort((a, b) -> Long.compare(a.timelineStartMs, b.timelineStartMs));
        return null;
    }

    /**
     * Cria uma faixa livre (sem tipo nem nome). Sem "perto": som vai para baixo de todas, o resto para cima de todas.
     * Com "perto", a faixa nova aparece logo acima dela na tela.
     */
    public static Project.Track newTrack(Project p, Project.TrackKind kind, Project.Track near) {
        Project.Track t = new Project.Track();
        int n = 1;
        while (p.track("f" + n) != null) n++;
        t.id = "f" + n;
        t.kind = Project.TrackKind.ANY;
        if (near == null) p.tracks.add(kind == Project.TrackKind.AUDIO ? 0 : p.tracks.size(), t);
        else p.tracks.add(p.tracks.indexOf(near) + 1, t); // na tela a lista aparece de trás para frente: "acima" = depois
        return t;
    }

    /** Faixa nova do mesmo lado da principal que "irmã" (abaixo dela, se a irmã fica abaixo da principal). */
    public static Project.Track newTrack(Project p, Project.Track sister, Project.Track near) {
        if (near != null) return newTrack(p, Project.TrackKind.ANY, near);
        return newTrack(p, p.isBelowMain(sister) ? Project.TrackKind.AUDIO : Project.TrackKind.VIDEO, null);
    }

    /** Faixas extras que têm algum trecho (para {@link #removeEmptied} saber quais ficaram vazias). */
    public static java.util.Set<String> withClips(Project p) {
        java.util.Set<String> s = new java.util.HashSet<>();
        for (Project.Track t : p.extraTracks()) if (!t.clips.isEmpty()) s.add(t.id);
        return s;
    }

    /**
     * Tira as faixas extras que tinham trechos e ficaram vazias (como no Clipchamp). Faixa criada vazia de propósito
     * (botão + Faixa) fica até receber algo.
     *
     * @return os IDs das faixas tiradas
     */
    public static java.util.List<String> removeEmptied(Project p, java.util.Set<String> hadClips) {
        java.util.List<String> gone = new java.util.ArrayList<>();
        p.tracks.removeIf(t -> {
            boolean drop = !t.main && t.clips.isEmpty() && hadClips.contains(t.id);
            if (drop) gone.add(t.id);
            return drop;
        });
        return gone;
    }

    /**
     * Põe um trecho novo (com timelineStartMs) na primeira faixa livre naquele pedaço (som: abaixo da principal;
     * vídeo, imagem e texto: acima dela);
     * se todas estão ocupadas (ou travadas), cria uma faixa nova sozinho, como no Clipchamp.
     */
    public static Project.Track placeOnFreeTrack(Project p, Project.Clip c, Project.TrackKind kind) {
        long s = c.timelineStartMs == null ? 0 : c.timelineStartMs, e = s + c.durationMs();
        Project.Track to = null;
        for (Project.Track t : p.extraTracks())
            if ((kind == Project.TrackKind.AUDIO) == p.isBelowMain(t) && !t.locked && overlap(t, c, s, e) == null) { to = t; break; }
        if (to == null) to = newTrack(p, kind, null);
        to.clips.add(c);
        to.clips.sort((a, b) -> Long.compare(a.timelineStartMs, b.timelineStartMs));
        return to;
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
        if (cap == null) return t("legenda {0} não existe", op.id());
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
                    if (pos == null) return t("não há trecho na faixa principal");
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

    // ---------------------------------------------------------------- blocos (M4)

    /** Anda com vários trechos juntos, cada um na sua faixa. Não passa do 0 e não pode cair em cima de outro trecho. */
    private static String many(Project p, Op op) {
        java.util.List<Project.Clip> cs = new java.util.ArrayList<>();
        for (String id : op.ids()) {
            Project.Clip c = p.clip(id);
            if (c == null) return t("trecho {0} não existe", id);
            Project.Track tr = p.trackOf(c);
            if (tr.main) return t("trechos da faixa principal não andam em bloco");
            if (tr.locked) return t("a faixa {0} está travada", up(tr.id));
            cs.add(c);
        }
        if (cs.isEmpty()) return null;
        long first = cs.stream().mapToLong(c -> c.timelineStartMs == null ? 0 : c.timelineStartMs).min().orElse(0);
        long d = Math.max(-first, op.deltaMs());
        if (d == 0) return null;
        java.util.Set<Project.Clip> members = new java.util.HashSet<>(cs);
        for (Project.Clip c : cs) {
            long s = c.timelineStartMs + d, e = s + c.durationMs();
            for (Project.Clip o : p.trackOf(c).clips) {
                if (members.contains(o) || o.timelineStartMs == null) continue;
                if (s < o.timelineStartMs + o.durationMs() && e > o.timelineStartMs) return t("o bloco esbarra no trecho {0}", o.id);
            }
        }
        for (Project.Clip c : cs) c.timelineStartMs = c.timelineStartMs + d;
        for (Project.Clip c : cs) p.trackOf(c).clips.sort((a, b) -> Long.compare(a.timelineStartMs, b.timelineStartMs));
        return null;
    }

    /**
     * Junta os trechos num bloco novo (os que já estavam em outro bloco passam para este). Só trechos das faixas extras.
     *
     * @return o ID do bloco novo, ou null se não deu (menos de 2 trechos das faixas extras)
     */
    public static String group(Project p, java.util.Collection<String> ids) {
        java.util.List<Project.Clip> cs = new java.util.ArrayList<>();
        for (String id : ids) {
            Project.Clip c = p.clip(id);
            if (c != null && !p.trackOf(c).main) cs.add(c);
        }
        if (cs.size() < 2) return null;
        int n = 1;
        while (p.group("g" + n) != null) n++;
        Project.Group g = new Project.Group();
        g.id = "g" + n;
        g.label = t("Bloco {0}", n);
        p.groups.add(g);
        for (Project.Clip c : cs) c.groupId = g.id;
        pruneGroups(p);
        return g.id;
    }

    /** Desfaz o bloco: os trechos ficam soltos, no mesmo lugar. */
    public static boolean ungroup(Project p, String groupId) {
        if (groupId == null || p.group(groupId) == null) return false;
        for (Project.Clip c : p.groupClips(groupId)) c.groupId = null;
        p.groups.removeIf(g -> g.id.equals(groupId));
        return true;
    }

    /** Tira os blocos que ficaram com menos de 2 itens (o que sobrou fica solto). */
    public static void pruneGroups(Project p) {
        p.groups.removeIf(g -> {
            java.util.List<Project.Clip> cs = p.groupClips(g.id);
            if (cs.size() >= 2) return false;
            for (Project.Clip c : cs) c.groupId = null;
            return true;
        });
    }
}
