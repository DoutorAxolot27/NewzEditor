package com.emgn.newzeditor.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * O que vem depois anda junto: quando um trecho entra ou sai do meio da faixa principal, as músicas, os textos, os
 * efeitos e os marcadores que começam depois dele vão para a frente (ou voltam) o mesmo tanto, em todas as faixas
 * destravadas. Sem isto, pôr um vídeo no meio tirava do lugar tudo o que já estava montado.
 * <ul>
 * <li>O que <b>atravessa</b> o ponto (uma música de fundo) fica inteiro, no lugar dele.</li>
 * <li>Trecho posto no fim da principal não empurra nada: não há nada depois dele.</li>
 * <li>Ao apagar, o que estava em cima do trecho não é apagado: fica no mesmo instante. Se ele cai em cima do que voltou,
 * vai para outra faixa. Só o que atravessa o pedaço apagado acaba antes, se o item seguinte encostar nele.</li>
 * </ul>
 * Uso: {@link #before} antes de mexer na principal e {@link #settle} depois. O áudio vinculado e a janelinha de desfoque
 * seguem o item deles, e não a posição.
 */
public final class Ripple {
    /** Item que começa até isto antes do corte conta como começando nele (arredondamentos da separação de áudio e do arrasto). */
    static final long TOLERANCE_MS = LinkedAudio.TOLERANCE_MS;

    /** moved: itens que andaram; shortened: os que acabaram antes; relocated: os que foram para outra faixa. */
    public record Result(int moved, int shortened, int relocated) {
        public static final Result NOTHING = new Result(0, 0, 0);
    }

    /** Um trecho da principal, como estava antes. */
    private record Slot(String id, long start, long end) { }

    private final List<Slot> main = new ArrayList<>();
    /** Onde cada item das faixas extras estava: {começo, fim}. */
    private final Map<String, long[]> was = new HashMap<>();
    /** Áudio vinculado ou janelinha de desfoque → o item que ele segue. */
    private final Map<String, String> owner = new HashMap<>();
    /** Os áudios vinculados: quem mexe neles é o {@link LinkedAudio#follow}, logo depois; aqui só guardam o lugar deles. */
    private final java.util.Set<String> linked = new java.util.HashSet<>();

    /** Onde cada trecho que está na principal agora começa (preenchido em {@link #plan}). */
    private final Map<String, Long> now = new HashMap<>();

    private Ripple() { }

    /** Guarda como está. audioFollows: o áudio separado anda junto com o vídeo dele (a opção do editor). */
    public static Ripple before(Project p, boolean audioFollows) {
        Ripple r = new Ripple();
        Timeline tl = new Timeline(p);
        for (int i = 0; i < p.clips.size(); i++) r.main.add(new Slot(p.clips.get(i).id, tl.clipStartMs(i), tl.clipEndMs(i)));
        for (Project.Track t : p.extraTracks())
            for (Project.Clip c : t.clips) {
                if (c.timelineStartMs == null) continue;
                r.was.put(c.id, new long[]{c.timelineStartMs, c.timelineStartMs + c.durationMs()});
                Project.Clip under = BlurRegion.sourceOf(p, c);
                if (under != null) r.owner.put(c.id, under.id);
            }
        if (audioFollows) for (LinkedAudio.Link l : LinkedAudio.find(p)) { r.owner.put(l.audioId(), l.videoId()); r.linked.add(l.audioId()); }
        return r;
    }

    /** Depois de mexer na principal: tudo o que vem depois anda junto. */
    public Result settle(Project p) {
        if (unchanged(p)) return Result.NOTHING;
        Map<String, long[]> to = plan(p); // também guarda em now a principal de agora
        int shortened = 0, relocated = 0, moved = 0;
        for (Project.Track t : List.copyOf(p.extraTracks())) {
            if (t.locked) continue;
            List<Project.Clip> order = new ArrayList<>(t.clips);
            order.removeIf(c -> !to.containsKey(c.id) || !was.containsKey(c.id));
            order.sort(Comparator.comparingLong(c -> was.get(c.id)[0]));
            List<Project.Clip> out = new ArrayList<>();
            for (int i = 0; i < order.size(); i++) {
                Project.Clip x = order.get(i);
                if (out.contains(x)) continue;
                for (int j = i + 1; j < order.size(); j++) {
                    Project.Clip y = order.get(j);
                    long[] a = to.get(x.id), b = to.get(y.id);
                    if (out.contains(y) || a[0] >= b[1] || b[0] >= a[1]) continue;
                    if (linked.contains(x.id)) { // o lugar do áudio vinculado é do vídeo dele: sai o outro
                        if (!linked.contains(y.id)) out.add(y);
                        continue;
                    }
                    if (inside(x.id) || b[0] - a[0] < ClipEdit.MIN_MS) { out.add(x); break; }
                    // atravessa o pedaço que saiu: acaba onde o seguinte começa
                    a[1] = b[0];
                }
            }
            for (Project.Clip c : t.clips) {
                long[] at = to.get(c.id), old = was.get(c.id);
                if (at == null || old == null || linked.contains(c.id)) continue;
                if (at[0] != old[0]) { c.timelineStartMs = at[0]; moved++; }
                long over = c.timelineStartMs + c.durationMs() - at[1];
                if (over > 0) {
                    c.sourceOutMs = Math.max(c.sourceInMs + 1, c.sourceOutMs - Math.max(1, (long) Math.ceil(over * c.speed())));
                    c.fitFades();
                    shortened++;
                }
            }
            for (Project.Clip c : out) { t.clips.remove(c); relocate(p, t, c, to); relocated++; }
        }
        for (Project.Track t : p.extraTracks())
            if (!t.locked) t.clips.sort(Comparator.comparingLong(c -> c.timelineStartMs == null ? 0 : c.timelineStartMs));
        for (Project.Marker m : p.markers) {
            long at = markerAt(m.atMs);
            if (at != m.atMs) { m.atMs = at; moved++; }
        }
        return new Result(moved, shortened, relocated);
    }

    private boolean unchanged(Project p) {
        if (p.clips.size() != main.size()) return false;
        Timeline tl = new Timeline(p);
        for (int i = 0; i < main.size(); i++)
            if (!p.clips.get(i).id.equals(main.get(i).id) || tl.clipStartMs(i) != main.get(i).start || tl.clipEndMs(i) != main.get(i).end) return false;
        return true;
    }

    /** Onde cada item das faixas extras vai ficar: {começo, fim}. Fora do mapa: o que vai sair junto com o dono dele. */
    Map<String, long[]> plan(Project p) {
        Map<String, long[]> to = new LinkedHashMap<>();
        Timeline tl = new Timeline(p);
        now.clear();
        for (int i = 0; i < p.clips.size(); i++) now.put(p.clips.get(i).id, tl.clipStartMs(i));
        for (Project.Track t : p.extraTracks())
            for (Project.Clip c : t.clips) {
                if (c.timelineStartMs == null) continue;
                long[] old = was.get(c.id);
                if (old == null) { to.put(c.id, new long[]{c.timelineStartMs, c.timelineStartMs + c.durationMs()}); continue; } // entrou agora
                if (owner.containsKey(c.id)) continue;
                long s = t.locked ? old[0] : startOf(old[0], old[1]);
                to.put(c.id, new long[]{s, s + old[1] - old[0]});
            }
        // quem segue outro item anda o mesmo tanto que ele
        for (Project.Track t : p.extraTracks())
            for (Project.Clip c : t.clips) {
                String own = owner.get(c.id);
                long[] old = was.get(c.id);
                if (own == null || old == null) continue;
                Long from = oldStart(own), into = now.containsKey(own) ? now.get(own) : to.containsKey(own) ? (Long) to.get(own)[0] : null;
                if (from == null || into == null) continue; // o dono foi apagado: sai junto
                long s = t.locked && !linked.contains(c.id) ? old[0] : Math.max(0, old[0] + into - from);
                to.put(c.id, new long[]{s, s + old[1] - old[0]});
            }
        return to;
    }

    private Long oldStart(String id) {
        for (Slot s : main) if (s.id.equals(id)) return s.start;
        long[] w = was.get(id);
        return w == null ? null : (Long) w[0];
    }

    /** O último trecho da principal que já tinha começado neste instante, ou -1. */
    private int slotAt(long ms) {
        int k = -1;
        for (int i = 0; i < main.size() && main.get(i).start <= ms + TOLERANCE_MS; i++) k = i;
        return k;
    }

    /** O começo novo de um item que ia de s a e. */
    private long startOf(long s, long e) {
        int k = slotAt(s);
        if (k < 0) return s;
        Slot in = main.get(k);
        if (now.containsKey(in.id)) return Math.max(0, s + now.get(in.id) - in.start);
        // começava num trecho que saiu
        Slot next = nextKept(k);
        if (next != null && e - next.start >= next.start - s) return now.get(next.id); // a maior parte dele é do que vem depois: começa no corte
        for (int i = k; i >= 0; i--) {
            Slot before = main.get(i);
            if (now.containsKey(before.id)) return Math.max(0, s + now.get(before.id) - before.start);
        }
        return s;
    }

    private Slot nextKept(int k) {
        for (int i = k + 1; i < main.size(); i++) if (now.containsKey(main.get(i).id)) return main.get(i);
        return null;
    }

    /** Estava todo em cima de trechos que saíram? */
    private boolean inside(String id) {
        long[] w = was.get(id);
        int k = slotAt(w[0]);
        if (k < 0 || now.containsKey(main.get(k).id)) return false;
        Slot next = nextKept(k);
        return next == null || w[1] <= next.start + TOLERANCE_MS;
    }

    /** Marcador em cima de um trecho que saiu vai para o corte; os de depois andam junto. */
    private long markerAt(long ms) {
        int k = slotAt(ms);
        Slot next = k < 0 || now.containsKey(main.get(k).id) ? null : nextKept(k);
        return next != null ? now.get(next.id) : startOf(ms, ms);
    }

    /** Põe o item numa faixa livre do mesmo lado da principal, com o mesmo som e a mesma visibilidade (ou numa nova, ao lado). */
    private static void relocate(Project p, Project.Track from, Project.Clip c, Map<String, long[]> to) {
        long s = c.timelineStartMs, e = s + c.durationMs();
        Project.Track free = null;
        for (Project.Track t : p.extraTracks()) {
            if (t == from || t.locked || p.isBelowMain(t) != p.isBelowMain(from)) continue;
            if (t.muted != from.muted || t.hidden != from.hidden || !Objects.equals(t.volume, from.volume)) continue;
            boolean busy = false;
            for (Project.Clip o : t.clips) {
                long[] at = to.get(o.id);
                if (at == null) at = o.timelineStartMs == null ? new long[]{0, 0} : new long[]{o.timelineStartMs, o.timelineStartMs + o.durationMs()};
                if (s < at[1] && e > at[0]) { busy = true; break; }
            }
            if (!busy) { free = t; break; }
        }
        if (free == null) {
            free = ClipEdit.newTrack(p, from, from);
            free.label = from.label;
            free.muted = from.muted;
            free.hidden = from.hidden;
            free.volume = from.volume;
        }
        free.clips.add(c);
        to.put(c.id, new long[]{s, e});
    }
}
