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
     * @param id        trecho ou legenda (num desfoque, qualquer uma das cópias dele: ele muda inteiro)
     * @param deltaMs   quanto andou, a partir de onde o trecho (ou a legenda) começa hoje na timeline
     * @param toTrack   MOVE: faixa de destino (null = a mesma; {@link #NEW_TRACK} = uma faixa nova)
     * @param toIndex   MOVE para a faixa principal: posição na lista
     * @param slackMs   MOVE para uma faixa ocupada ali: até quanto ele pode andar para encaixar no espaço livre mais perto
     */
    public record Op(Kind kind, String id, long deltaMs, String toTrack, int toIndex, long slackMs) {
        public Op(Kind kind, String id, long deltaMs, String toTrack, int toIndex) { this(kind, id, deltaMs, toTrack, toIndex, 0); }
        public static Op move(String id, long delta, String toTrack) { return new Op(Kind.MOVE, id, delta, toTrack, -1); }
        public static Op move(String id, long delta, String toTrack, long slackMs) { return new Op(Kind.MOVE, id, delta, toTrack, -1, slackMs); }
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
        return splitThese(p, tlMs, onlyId == null ? null : java.util.Set.of(onlyId));
    }

    /** O mesmo, só nestes itens (null = em todos): a tesoura com algo escolhido. */
    public static java.util.List<String> splitThese(Project p, long tlMs, java.util.Collection<String> only) {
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
                if (only != null && !only.contains(c.id)) continue;
                long start = t.main ? tl.clipStartMs(i) : (c.timelineStartMs == null ? 0 : c.timelineStartMs);
                long inClip = tlMs - start;
                if (inClip <= 0 || inClip >= c.durationMs()) continue;
                long cut = c.sourceInMs + c.toSource(inClip);
                if (cut <= c.sourceInMs || cut >= c.sourceOutMs) continue; // câmera lenta: 1 ms da timeline pode não dar 1 ms do original
                int n = 1;
                while (ids.contains("c" + n)) n++;
                String newId = "c" + n;
                ids.add(newId);
                Project.Clip b = new Project.Clip();
                b.id = newId;
                b.mediaId = c.mediaId;
                b.sourceInMs = cut;
                b.speed = c.speed;
                b.sourceOutMs = c.sourceOutMs;
                b.volume = c.volume;
                b.voice = c.voice == null ? null : c.voice.copy(); // e o mesmo efeito no som
                b.label = c.label;
                b.groupId = c.groupId; // as duas metades continuam no bloco
                b.copyLook(c); // a 2ª metade continua com as cores e os zooms (contados no original: cada metade fica com a sua parte)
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
                c.sourceOutMs = b.sourceInMs;
                if (!t.main) b.timelineStartMs = start + c.durationMs(); // onde a 1ª metade acaba mesmo (com velocidade, arredonda)
                t.clips.add(i + 1, b);
                settle(t);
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
                // já foi dividido nas duas bordas: vale o meio do trecho (com velocidade, a borda arredonda alguns ms)
                long mid2 = 2 * tl.clipStartMs(i) + p.clips.get(i).durationMs();
                if (mid2 > 2 * s && mid2 < 2 * e) out.add(p.clips.get(i));
            }
            for (Project.Clip c : out) { p.clips.remove(c); gone.add(c.id); removed++; }
        }
        for (Project.Track t : p.extraTracks()) {
            if (t.locked) continue;
            java.util.Iterator<Project.Clip> it = t.clips.iterator();
            while (it.hasNext()) {
                Project.Clip c = it.next();
                long cs = c.timelineStartMs == null ? 0 : c.timelineStartMs;
                long mid2 = 2 * cs + c.durationMs();
                if (mid2 > 2 * s && mid2 < 2 * e) { it.remove(); gone.add(c.id); removed++; }
                else if (mid2 >= 2 * e) c.timelineStartMs = Math.max(0, cs - len);
            }
            settle(t);
        }
        p.captions.removeIf(x -> gone.contains(x.clipId));
        for (Project.Marker m : p.markers) {
            if (m.atMs >= e) m.atMs -= len;
            else if (m.atMs > s) m.atMs = s;
        }
        return removed;
    }

    /** Sobreposição que é só arredondamento da velocidade (ms). */
    private static final long ROUND_MS = 8;

    /**
     * Com velocidade, 1 ms do original não é 1 ms da timeline: ao dividir ou puxar uma borda, um item pode passar 1 a 4 ms
     * por cima do vizinho, e aí o projeto não valida nem exporta. O de trás acaba esse tiquinho antes.
     */
    static void settle(Project.Track t) {
        if (t.main) return;
        t.clips.sort((a, b) -> Long.compare(a.timelineStartMs == null ? 0 : a.timelineStartMs, b.timelineStartMs == null ? 0 : b.timelineStartMs));
        for (int i = 1; i < t.clips.size(); i++) {
            Project.Clip a = t.clips.get(i - 1), b = t.clips.get(i);
            if (a.timelineStartMs == null || b.timelineStartMs == null) continue;
            long over = a.timelineStartMs + a.durationMs() - b.timelineStartMs;
            if (over <= 0 || over > ROUND_MS) continue;
            long cut = Math.max(1, (long) Math.ceil(over * a.speed()));
            if (a.sourceSpanMs() > cut) { a.sourceOutMs -= cut; a.fitFades(); }
            else b.timelineStartMs = a.timelineStartMs + a.durationMs();
        }
    }

    /**
     * Apagar estes itens: na principal o buraco fecha, e o que vem depois volta junto em todas as faixas ({@link Ripple}).
     * Com o áudio seguindo o vídeo, apagar o áudio vinculado apaga também o vídeo dele. As legendas saem com os trechos.
     */
    public static Ripple.Result delete(Project p, java.util.Collection<String> ids, boolean audioFollows) {
        Ripple after = Ripple.before(p, audioFollows);
        java.util.Set<String> gone = new java.util.HashSet<>(ids);
        if (audioFollows && !p.main.locked)
            for (LinkedAudio.Link l : LinkedAudio.find(p)) if (ids.contains(l.audioId())) gone.add(l.videoId());
        for (Project.Track t : p.tracks) t.clips.removeIf(c -> gone.contains(c.id));
        p.captions.removeIf(x -> gone.contains(x.clipId));
        return after.settle(p);
    }

    /** Põe o trecho na principal, na posição at: o que vem depois anda para a frente em todas as faixas ({@link Ripple}). */
    public static Ripple.Result insert(Project p, int at, Project.Clip c, boolean audioFollows) {
        Ripple after = Ripple.before(p, audioFollows);
        p.clips.add(Math.max(0, Math.min(at, p.clips.size())), c);
        return after.settle(p);
    }

    /**
     * Vídeo ou som que passa do fim do arquivo (o arquivo foi trocado por um menor, ou a IA errou a conta) acaba onde o
     * arquivo acaba; o que vem depois na principal volta junto. O que está inteiro depois do fim não tem o que mostrar:
     * fica como está, com o erro na lista de problemas.
     *
     * @param real a duração de verdade de cada mídia (sem a entrada = não se sabe)
     * @return os IDs dos itens encurtados
     */
    public static java.util.List<String> cutPastEnd(Project p, java.util.Map<String, Long> real, boolean audioFollows) {
        java.util.List<String> cut = new java.util.ArrayList<>();
        // primeiro as faixas extras: o áudio que segue o vídeo já anda com o tamanho certo
        for (Project.Track t : p.extraTracks()) for (Project.Clip c : t.clips) if (cutPastEnd(p, c, real)) cut.add(c.id);
        Project before = com.emgn.newzeditor.io.ProjectFile.copy(p);
        Ripple after = Ripple.before(p, audioFollows);
        int n = cut.size();
        for (Project.Clip c : p.clips) if (cutPastEnd(p, c, real)) cut.add(c.id);
        if (cut.size() == n) return cut;
        after.settle(p);
        if (audioFollows) LinkedAudio.follow(before, p);
        BlurRegion.follow(before, p);
        return cut;
    }

    private static boolean cutPastEnd(Project p, Project.Clip c, java.util.Map<String, Long> real) {
        Long end = c.mediaId == null ? null : real.get(c.mediaId);
        Project.Media m = c.mediaId == null ? null : p.media(c.mediaId);
        if (end == null || m == null || com.emgn.newzeditor.io.MediaPaths.anyLength(m.path)) return false;
        if (c.sourceOutMs <= end || c.sourceInMs >= end) return false;
        c.sourceOutMs = end;
        c.fitFades();
        p.captions.removeIf(x -> x.clipId.equals(c.id) && x.startMs >= c.durationMs());
        for (Project.Caption x : p.captions) if (x.clipId.equals(c.id)) x.endMs = Math.min(x.endMs, c.durationMs());
        return true;
    }

    /** Aplica a edição. Devolve null se deu certo ou o motivo de não dar (e aí nada muda). */
    public static String apply(Project p, Op op) { return apply(p, op, true); }

    /** audioFollows: o áudio separado anda junto com o vídeo dele (a opção do editor). */
    public static String apply(Project p, Op op, boolean audioFollows) {
        return switch (op.kind()) {
            case MOVE, TRIM_IN, TRIM_OUT -> clip(p, op, audioFollows);
            case MOVE_MANY -> many(p, op);
            default -> caption(p, op);
        };
    }

    /** Leva um desfoque inteiro (as cópias dele em cada trecho) para outro instante ou outra faixa; {@link BlurRegion#follow} refaz as cópias lá. */
    private static String moveBlur(Project p, Op op) {
        java.util.List<Project.Clip> run = BlurRegion.run(p, p.clip(op.id()));
        Project.Track from = p.trackOf(run.get(0));
        boolean newTrack = NEW_TRACK.equals(op.toTrack());
        Project.Track to = op.toTrack() == null ? from : newTrack ? null : p.track(op.toTrack());
        if (NEW_TRACK_BELOW.equals(op.toTrack()) || to != null && (to.main || p.isBelowMain(to))) return t("o desfoque fica por cima do vídeo");
        if (to == null && !newTrack) return t("faixa {0} não existe", op.toTrack());
        if (to != null && to.locked) return t("a faixa {0} está travada", up(to.id));
        long first = run.get(0).timelineStartMs;
        Project.Clip last = run.get(run.size() - 1);
        long len = last.timelineStartMs + last.durationMs() - first;
        // depois do fim do vídeo não há o que borrar: ele para encostado no fim
        long start = Math.max(0, Math.min(first + op.deltaMs(), Math.max(first, BlurRegion.lastUnder(p, run.get(0)) - len)));
        if (to != null) {
            Project.Track free = new Project.Track();
            for (Project.Clip o : to.clips) if (!run.contains(o)) free.clips.add(o);
            start = fitNew(free, start, len, op.slackMs());
            if (start < 0) return t("não cabe aqui, essa faixa já tem outro item");
        } else to = newTrack(p, Project.TrackKind.VIDEO, null);
        for (Project.Clip c : run) {
            from.clips.remove(c);
            to.clips.add(c);
            c.timelineStartMs += start - first;
        }
        to.clips.sort((a, b) -> Long.compare(a.timelineStartMs, b.timelineStartMs));
        return null;
    }

    private static String clip(Project p, Op op, boolean audioFollows) {
        Project.Clip c = p.clip(op.id());
        if (c == null) return t("trecho {0} não existe", op.id());
        Project.Track from = p.trackOf(c);
        if (from.locked) return t("a faixa {0} está travada", up(from.id));
        Project.Media m = p.media(c.mediaId);
        long mediaEnd = m == null || m.durationMs == null || com.emgn.newzeditor.io.MediaPaths.anyLength(m.path) ? Long.MAX_VALUE : m.durationMs;
        long d = op.deltaMs();

        if (BlurRegion.is(p, c)) {
            if (op.kind() == Kind.MOVE) return moveBlur(p, op);
            BlurRegion.stretch(p, c, op.kind() == Kind.TRIM_IN, d);
            return null;
        }
        if (op.kind() == Kind.MOVE) return move(p, c, from, op, audioFollows);
        // o mínimo é na timeline: a 100×, 0,1 s do original não chega a um quadro
        long min = Math.min(Math.max(MIN_MS, c.toSource(MIN_MS)), c.sourceSpanMs()); // pedaço já menor que o mínimo (cortado bem curto) não cresce sozinho por cima do vizinho

        if (op.kind() == Kind.TRIM_IN) {
            long in = c.sourceInMs + c.toSource(d);
            if (c.timelineStartMs != null) {
                // não volta antes do 0 nem para dentro do trecho anterior: para encostado nele
                long floor = 0;
                for (Project.Clip o : from.clips)
                    if (o != c && o.timelineStartMs != null && o.timelineStartMs + o.durationMs() <= c.timelineStartMs)
                        floor = Math.max(floor, o.timelineStartMs + o.durationMs());
                in = Math.max(in, c.sourceInMs - (long) Math.floor((c.timelineStartMs - floor) * c.speed()));
            }
            // texto não tem arquivo: pode crescer para a esquerda (depois volta a ter sourceInMs = 0)
            in = Math.max(c.isText() ? Long.MIN_VALUE / 4 : 0, Math.min(in, c.sourceOutMs - min));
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
            settle(from);
            return null;
        }

        // TRIM_OUT
        long out = Math.min(mediaEnd, c.sourceOutMs + c.toSource(d));
        if (c.timelineStartMs != null) {
            // esticando o fim: para encostado no próximo trecho da faixa
            long end = c.timelineStartMs + c.durationMs();
            for (Project.Clip o : from.clips)
                if (o != c && o.timelineStartMs != null && o.timelineStartMs >= end)
                    out = Math.min(out, c.sourceInMs + (long) Math.floor((o.timelineStartMs - c.timelineStartMs) * c.speed()));
        }
        out = Math.max(c.sourceInMs + min, out);
        c.sourceOutMs = out;
        c.fitFades();
        settle(from);
        return null;
    }

    /** Mover: na mesma faixa, para qualquer outra faixa extra (são livres), para dentro ou para fora da principal, ou para uma faixa nova. */
    private static String move(Project p, Project.Clip c, Project.Track from, Op op, boolean audioFollows) {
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
            int j = Math.max(0, Math.min(op.toIndex() < 0 ? p.clips.size() : op.toIndex(), p.clips.size() - (from.main ? 1 : 0)));
            if (from.main && p.clips.indexOf(c) == j) return null;
            Ripple after = from.main ? null : Ripple.before(p, audioFollows); // só mudar a ordem não empurra nada
            from.clips.remove(c);
            c.timelineStartMs = null;
            c.duck = null; // na principal é ela que fala
            c.groupId = null; // a principal não tem blocos
            p.clips.add(j, c);
            if (after != null) after.settle(p);
            return null;
        }

        if (from.main && p.clips.size() == 1) return t("a faixa principal precisa de pelo menos um trecho");
        long start = Math.max(0, new Timeline(p).clipStartMs(c.id) + op.deltaMs());
        // saiu da principal: o buraco fecha e o que vem depois volta junto; o lugar livre já é contado assim
        Ripple after = from.main ? Ripple.before(p, audioFollows) : null;
        int index = from.clips.indexOf(c);
        if (after != null) from.clips.remove(c);
        if (to != null) {
            // ocupada ali: encaixa no espaço livre mais perto. Faixa nova, só quando você solta fora das que existem
            start = fit(to, c, start, op.slackMs(), after == null ? java.util.Map.of() : after.plan(p));
            if (start < 0) {
                if (after != null) from.clips.add(index, c);
                return t("não cabe aqui, essa faixa já tem outro item");
            }
        } else to = newTrack(p, newBelow ? Project.TrackKind.AUDIO : Project.TrackKind.VIDEO, null);
        from.clips.remove(c);
        c.timelineStartMs = start;
        if (!to.clips.contains(c)) to.clips.add(c);
        to.clips.sort((a, b) -> Long.compare(a.timelineStartMs, b.timelineStartMs));
        if (after != null) after.settle(p);
        return null;
    }

    /**
     * Onde o item cabe na faixa, começando o mais perto possível de start e andando no máximo slackMs; -1 = não cabe.
     * at: onde os itens da faixa vão ficar, se isso ainda vai mudar ({@link Ripple#plan}).
     */
    private static long fit(Project.Track to, Project.Clip c, long start, long slackMs, java.util.Map<String, long[]> at) {
        long dur = c.durationMs(), best = -1;
        java.util.List<long[]> busy = new java.util.ArrayList<>();
        for (Project.Clip o : to.clips) {
            if (o == c || o.timelineStartMs == null) continue;
            busy.add(at.getOrDefault(o.id, new long[]{o.timelineStartMs, o.timelineStartMs + o.durationMs()}));
        }
        java.util.List<Long> tries = new java.util.ArrayList<>(java.util.List.of(start));
        for (long[] b : busy) { tries.add(b[0] - dur); tries.add(b[1]); }
        for (long s : tries) {
            if (s < 0 || Math.abs(s - start) > slackMs || (best >= 0 && Math.abs(s - start) >= Math.abs(best - start))) continue;
            boolean free = true;
            for (long[] b : busy) if (s < b[1] && s + dur > b[0]) { free = false; break; }
            if (free) best = s;
        }
        return best;
    }

    /** O mesmo para um item que ainda vai entrar (arrastado da biblioteca): o começo dele, ou -1 se não cabe por perto. */
    public static long fitNew(Project.Track to, long start, long durMs, long slackMs) {
        Project.Clip c = new Project.Clip();
        c.sourceOutMs = durMs;
        return fit(to, c, start, slackMs, java.util.Map.of());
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

    /**
     * Põe itens novos que vêm um depois do outro (já com timelineStartMs) na mesma faixa extra: na trackId, se todos cabem
     * nela; senão numa faixa nova logo acima da nearId (ou da trackId). kind: de que lado da principal nasce a faixa nova
     * quando não há nenhuma por perto.
     */
    public static Project.Track placeRun(Project p, java.util.List<Project.Clip> run, Project.TrackKind kind, String trackId, String nearId) {
        Project.Track to = trackId == null ? null : p.track(trackId);
        if (to != null) {
            boolean fits = !to.main && !to.locked;
            for (Project.Clip c : run) if (fits && overlap(to, c, c.timelineStartMs, c.timelineStartMs + c.durationMs()) != null) fits = false;
            if (!fits) to = null;
        }
        if (to == null) {
            Project.Track near = p.track(nearId != null ? nearId : trackId);
            to = newTrack(p, kind, near);
        }
        to.clips.addAll(run);
        to.clips.sort((a, b) -> Long.compare(a.timelineStartMs, b.timelineStartMs));
        return to;
    }

    /** Põe embaixo da principal os áudios separados que faltam neste vídeo ({@link LinkedAudio#missing}). Devolve os IDs dos trechos novos. */
    public static java.util.List<String> placeSplits(Project p, Project.Clip video) {
        java.util.List<String> made = new java.util.ArrayList<>();
        for (Project.Clip a : LinkedAudio.missing(p, video)) {
            a.id = LinkedAudio.nextId(p, "c");
            placeOnFreeTrack(p, a, Project.TrackKind.AUDIO);
            made.add(a.id);
        }
        return made;
    }

    /**
     * Colar (Ctrl+V) e duplicar (Ctrl+D): põe no projeto cópias novas (IDs novos) dos itens "ids" de "snap" (uma cópia
     * do projeto feita ao copiar). O que era da faixa principal entra nela, na ordem, na posição "mainIndex"; o resto
     * começa em "atMs" mais a distância que tinha do primeiro item copiado, na mesma faixa se estiver livre, senão numa
     * faixa livre do mesmo lado (ou nova). O áudio vinculado de um vídeo da principal não é copiado: o editor refaz o
     * pedaço sozinho (LinkedAudio.follow), a não ser que o vídeo original já não exista. Vão junto as legendas e os blocos.
     *
     * @return os IDs dos itens novos
     */
    public static java.util.List<String> paste(Project p, Project snap, java.util.Collection<String> ids, long atMs, int mainIndex) {
        return paste(p, snap, ids, atMs, mainIndex, true);
    }

    public static java.util.List<String> paste(Project p, Project snap, java.util.Collection<String> ids, long atMs, int mainIndex, boolean audioFollows) {
        Ripple after = Ripple.before(p, audioFollows); // o que entra na principal empurra o que vem depois
        BlurRegion.Memory blurs = BlurRegion.remember(snap); // o desfoque colado borra o que está embaixo dele no lugar novo
        java.util.Set<String> want = new java.util.LinkedHashSet<>(ids);
        java.util.Set<String> mainVideos = new java.util.HashSet<>();
        for (String id : want) { Project.Clip c = snap.clip(id); if (c != null && snap.clips.contains(c)) mainVideos.add(id); }
        for (LinkedAudio.Link l : LinkedAudio.find(snap)) {
            Project.Clip v = snap.clip(l.videoId());
            if (v == null || !want.contains(v.id)) continue;
            // vídeo por cima: o som dele vai junto; vídeo da principal: o editor refaz o som se o original ainda existe
            if (!mainVideos.contains(v.id)) want.add(l.audioId());
            else if (p.clip(v.id) != null) want.remove(l.audioId());
            else want.add(l.audioId());
        }
        Timeline st = new Timeline(snap);
        long first = Long.MAX_VALUE;
        java.util.List<Project.Clip> mains = new java.util.ArrayList<>(), extras = new java.util.ArrayList<>();
        java.util.Map<Project.Clip, Project.Track> from = new java.util.HashMap<>();
        java.util.Map<Project.Clip, Long> startOf = new java.util.HashMap<>();
        for (Project.Track t : snap.tracks)
            for (Project.Clip c : t.clips) {
                if (!want.contains(c.id)) continue;
                long s = st.clipStartMs(c.id);
                first = Math.min(first, s);
                startOf.put(c, s);
                from.put(c, t);
                (t.main ? mains : extras).add(c);
            }
        java.util.List<String> made = new java.util.ArrayList<>();
        if (mains.isEmpty() && extras.isEmpty()) return made;
        java.util.Set<String> used = new java.util.HashSet<>();
        for (Project.Clip c : p.allClips()) used.add(c.id);
        java.util.Map<String, String> newId = new java.util.HashMap<>(), newGroup = new java.util.HashMap<>();
        java.util.function.Function<Project.Clip, String> fresh = c -> {
            String id = c.id.replaceAll("\\d+$", "");
            if (id.isEmpty()) id = "c";
            int n = 1;
            while (used.contains(id + n)) n++;
            used.add(id + n);
            newId.put(c.id, id + n);
            return id + n;
        };
        int at = Math.max(0, Math.min(mainIndex, p.clips.size()));
        if (!mains.isEmpty() && p.main.locked) mains.clear();
        for (Project.Clip c : mains) {
            c.id = fresh.apply(c);
            c.timelineStartMs = null;
            c.duck = null; // na principal é ela que fala
            c.groupId = null;
            p.clips.add(at++, c);
            made.add(c.id);
        }
        after.settle(p);
        for (Project.Clip c : extras) {
            Project.Track t0 = from.get(c);
            String old = c.id;
            c.id = fresh.apply(c);
            newId.put(old, c.id);
            c.timelineStartMs = Math.max(0, atMs + startOf.get(c) - first);
            if (c.groupId != null) {
                Project.Group g0 = snap.group(c.groupId);
                if (g0 == null) c.groupId = null;
                else c.groupId = newGroup.computeIfAbsent(c.groupId, k -> {
                    int n = 1;
                    while (p.group("g" + n) != null) n++;
                    Project.Group g = new Project.Group();
                    g.id = "g" + n;
                    g.label = g0.label;
                    p.groups.add(g);
                    return g.id;
                });
            }
            long s = c.timelineStartMs, e = s + c.durationMs();
            Project.Track to = p.track(t0.id);
            if (to == null || to.main || to.locked || overlap(to, c, s, e) != null) {
                boolean below = p.track(t0.id) != null ? p.isBelowMain(p.track(t0.id)) : snap.isBelowMain(t0);
                to = null;
                for (Project.Track o : p.extraTracks())
                    if (p.isBelowMain(o) == below && !o.locked && overlap(o, c, s, e) == null) { to = o; break; }
                if (to == null) {
                    to = newTrack(p, below ? Project.TrackKind.AUDIO : Project.TrackKind.VIDEO, null);
                    to.label = t0.label;
                }
            }
            to.clips.add(c);
            to.clips.sort((a, b) -> Long.compare(a.timelineStartMs, b.timelineStartMs));
            made.add(c.id);
        }
        // legendas dos trechos copiados (contadas do início do trecho: valem igual na cópia)
        java.util.Set<String> capIds = new java.util.HashSet<>();
        for (Project.Caption x : p.captions) capIds.add(x.id);
        for (Project.Caption x : snap.captions) {
            String to = newId.get(x.clipId);
            if (to == null) continue;
            Project.Caption y = new Project.Caption();
            int n = 1;
            while (capIds.contains("t" + n)) n++;
            capIds.add("t" + n);
            y.id = "t" + n; y.clipId = to; y.startMs = x.startMs; y.endMs = x.endMs; y.text = x.text;
            p.captions.add(y);
        }
        if (!blurs.isEmpty()) {
            java.util.Set<String> had = new java.util.HashSet<>();
            for (Project.Clip c : p.allClips()) had.add(c.id);
            java.util.Map<String, String> back = new java.util.HashMap<>();
            newId.forEach((old, now) -> back.put(now, old));
            blurs.land(p, back);
            for (Project.Clip c : p.allClips()) if (!had.contains(c.id)) made.add(c.id); // passou por cima de um corte: ganhou mais cópias
            made.removeIf(id -> p.clip(id) == null);
        }
        return made;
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

    /**
     * Legenda que passou do fim do vídeo (o trecho dela foi para o fim ou foi encurtado) acaba junto com ele; a que ficou
     * inteira para fora sai. Sem isto o projeto fica com erro e não exporta.
     *
     * @return quantas mudaram
     */
    public static int fitCaptions(Project p) {
        Timeline tl = new Timeline(p);
        long total = tl.totalMs();
        if (total <= 0 || p.captions.isEmpty()) return 0;
        int changed = 0;
        for (java.util.Iterator<Project.Caption> it = p.captions.iterator(); it.hasNext(); ) {
            Project.Caption c = it.next();
            if (tl.captionEndMs(c) <= total) continue;
            c.endMs -= tl.captionEndMs(c) - total;
            if (c.endMs <= c.startMs) it.remove();
            changed++;
        }
        return changed;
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
            java.util.List<Project.Clip> blur = BlurRegion.run(p, c); // o desfoque vai inteiro, com as cópias de cada trecho
            for (Project.Clip x : blur.isEmpty() ? java.util.List.of(c) : blur) if (!cs.contains(x)) cs.add(x);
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
            if (c != null && !p.trackOf(c).main && !p.trackOf(c).locked) cs.add(c);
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
