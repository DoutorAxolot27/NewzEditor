package com.emgn.newzeditor.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Áudios separados de um vídeo ("vídeo (áudio 2).m4a", criados ao separar os áudios) que andam junto com o trecho
 * do vídeo na faixa principal: se o trecho muda de lugar, é cortado, dividido ou apagado, o áudio vai junto.
 * <p>
 * Não há campo novo no formato: a ligação é deduzida. Um trecho de áudio está ligado a um trecho de vídeo quando a
 * mídia dele é um áudio separado daquele vídeo e os dois estão alinhados (o mesmo instante do original toca no mesmo
 * instante da timeline). Se você mexe no áudio sozinho, ele sai do alinhamento e para de seguir o vídeo.
 */
public final class LinkedAudio {
    private LinkedAudio() { }

    public record Link(String audioId, String videoId) { }

    /** O áudio a saiu do vídeo do trecho v (pelo nome do arquivo que o separador cria)? */
    static boolean belongs(Project p, Project.Clip a, Project.Clip v) {
        Project.Media am = a.mediaId == null ? null : p.media(a.mediaId), vm = v.mediaId == null ? null : p.media(v.mediaId);
        if (am == null || vm == null || am.path == null || vm.path == null) return false;
        String an = am.path.replaceFirst("^.*/", ""), vn = vm.path.replaceFirst("^.*/", "").replaceFirst("\\.[^.]+$", "");
        if (an.startsWith(vn + " (áudio ") && an.endsWith(").m4a")) return true;
        if (sameLength(am, vm)) return true;
        // som com outro nome e o mesmo tamanho do vídeo (ex.: "som.m4a", "jogo.m4a", a dublagem "voz.m4a"): já vem
        // vinculado se estiver alinhado com o corte; para andar sozinho, o usuário desvincula ("unlinked")
        return near(am, vm);
    }

    private static boolean near(Project.Media am, Project.Media vm) {
        return am != vm && am.durationMs != null && vm.durationMs != null && vm.durationMs >= 2000 && Math.abs(am.durationMs - vm.durationMs) <= 200;
    }

    /**
     * Áudio separado de um vídeo com outro nome (o vídeo foi renomeado depois de separar): o nome termina em
     * "(áudio N).m4a", como o separador cria, e tem o mesmo tamanho do vídeo (diferença de até 0,2 s, o que a
     * separação costuma perder no fim). Som com outro nome e o mesmo tamanho também
     * conta (ver belongs); para um som andar sozinho, ele é desvinculado ("unlinked").
     */
    static boolean sameLength(Project.Media am, Project.Media vm) {
        if (am == vm || am.durationMs == null || vm.durationMs == null || vm.durationMs < 2000) return false;
        String an = am.path.replaceFirst("^.*/", "");
        if (!SPLIT_NAME.matcher(an).matches()) return false;
        return Math.abs(am.durationMs - vm.durationMs) <= 200;
    }

    /** Nome que o separador de áudios dá: "… (áudio 2).m4a". */
    static final java.util.regex.Pattern SPLIT_NAME = java.util.regex.Pattern.compile(".* \\(áudio \\d+\\)\\.m4a");

    /** Diferença aceita entre o áudio e o vídeo para ainda contar como alinhados (arredondamento da separação). */
    static final long TOLERANCE_MS = 100;

    /** Áudios separados deste vídeo que estão na biblioteca ("vídeo (áudio 2).m4a"...), em ordem de nome. */
    public static List<Project.Media> splitsOf(Project p, Project.Media video) {
        List<Project.Media> out = new ArrayList<>();
        if (video == null || video.path == null) return out;
        String vn = video.path.replaceFirst("^.*/", "").replaceFirst("\\.[^.]+$", "");
        for (Project.Media m : p.media) {
            if (m == video || m.path == null) continue;
            String an = m.path.replaceFirst("^.*/", "");
            if (an.startsWith(vn + " (áudio ") && an.endsWith(").m4a")) out.add(m);
        }
        out.sort(Comparator.comparing(m -> m.path));
        return out;
    }

    /** Pares áudio → trecho da faixa principal que estão ligados agora (sem os desvinculados). */
    public static List<Link> find(Project p) { return find(p, false); }

    /**
     * Áudios ligados ao item (se ele é um vídeo da principal) ou o vídeo e os outros áudios ligados ao mesmo vídeo
     * (se ele é um áudio). Com {@code includeUnlinked}, conta também os que você desvinculou (para vincular de novo).
     */
    public static List<Link> linksOf(Project p, String clipId, boolean includeUnlinked) {
        List<Link> all = find(p, includeUnlinked), out = new ArrayList<>();
        String video = null;
        for (Link l : all) if (l.audioId().equals(clipId) || l.videoId().equals(clipId)) video = l.videoId();
        for (Link l : all) if (l.videoId().equals(video)) out.add(l);
        return out;
    }

    private static List<Link> find(Project p, boolean includeUnlinked) {
        List<Link> out = new ArrayList<>();
        if (p.clips.isEmpty()) return out;
        Timeline tl = new Timeline(p);
        Set<String> taken = new HashSet<>();
        // a resposta de "este áudio saiu deste vídeo" depende só dos dois arquivos: calcula uma vez por par
        // (com muitos cortes e sons, refazer a conta para cada trecho deixava o arrasto lento)
        java.util.Map<String, Boolean> pair = new java.util.HashMap<>();
        for (int i = 0; i < p.clips.size(); i++) {
            Project.Clip v = p.clips.get(i);
            long vs = tl.clipStartMs(i);
            for (Project.Track t : p.extraTracks()) {
                for (Project.Clip a : t.clips) {
                    if (a.timelineStartMs == null || taken.contains(a.id) || a.mediaId == null || v.mediaId == null) continue;
                    if (!pair.computeIfAbsent(a.mediaId + "\u0000" + v.mediaId, k -> p.kindOf(a) == Project.TrackKind.AUDIO && belongs(p, a, v))) continue;
                    if (!includeUnlinked && Boolean.TRUE.equals(a.unlinked)) continue; // desvinculado (v12): anda sozinho
                    boolean aligned = Math.abs(a.timelineStartMs - vs - v.toTimeline(a.sourceInMs - v.sourceInMs)) <= TOLERANCE_MS &&Objects.equals(a.speed, v.speed);
                    boolean overlaps = a.sourceInMs < v.sourceOutMs && a.sourceOutMs > v.sourceInMs;
                    if (aligned && overlaps) { out.add(new Link(a.id, v.id)); taken.add(a.id); }
                }
            }
        }
        return out;
    }

    /**
     * Depois de uma mudança: os áudios que estavam ligados em {@code before} vão para onde o vídeo foi.
     * Áudio que a própria mudança mexeu fica como está (você mexeu nele de propósito).
     *
     * @return quantos áudios mudaram (criados, movidos, cortados ou apagados)
     */
    public static int follow(Project before, Project p) {
        List<Link> links = find(before);
        if (links.isEmpty()) return 0;
        Set<String> beforeIds = new HashSet<>();
        for (Project.Clip c : before.allClips()) beforeIds.add(c.id);
        int changed = reverse(before, p, links, beforeIds);
        Timeline tl = new Timeline(p);
        List<Project.Clip> moved = new ArrayList<>();
        Set<String> linkedNow = null;
        for (Link l : links) {
            Project.Clip a0 = before.clip(l.audioId()), v0 = before.clip(l.videoId());
            Project.Clip a = p.clip(l.audioId()), v = p.clip(l.videoId());
            if (a == null || !same(a0, a)) continue;
            Project.Track at = p.trackOf(a);
            if (v == null) { at.clips.remove(a); changed++; continue; } // o vídeo foi apagado: o áudio vai junto
            Project.Track vt = p.trackOf(v);
            long vs = vt.main ? tl.clipStartMs(v.id) : v.timelineStartMs == null ? 0 : v.timelineStartMs;
            Long dur = p.media(a.mediaId) == null ? null : p.media(a.mediaId).durationMs;
            boolean full = Math.abs(a0.sourceInMs - v0.sourceInMs) <= TOLERANCE_MS
                    && Math.abs(a0.sourceOutMs - cap(v0.sourceOutMs, dur)) <= TOLERANCE_MS;
            long in = full ? v.sourceInMs : a.sourceInMs, out = full ? cap(v.sourceOutMs, dur) : a.sourceOutMs;
            long start = Math.max(0, vs + v.toTimeline(in - v.sourceInMs));
            if (in != a.sourceInMs || out != a.sourceOutMs || !Objects.equals(start, a.timelineStartMs) || !Objects.equals(a.speed, v.speed)) {
                a.speed = v.speed; // mudou a velocidade do vídeo: o áudio dele acompanha
                a.sourceInMs = in;
                a.sourceOutMs = out;
                a.timelineStartMs = start;
                a.fitFades(); // o fade do som continua cabendo no pedaço
                moved.add(a);
                changed++;
            }
            // o vídeo foi dividido sozinho (só ele): a parte nova também ganha o seu pedaço de áudio
            if (full && vt.main) {
                // quem já tem som deste arquivo: calcula uma vez (antes era a cada áudio, e ficava lento com muitos cortes);
                // conta por arquivo de som, para cada som do vídeo (ex.: as 2 trilhas) ganhar o seu pedaço
                if (linkedNow == null) {
                    linkedNow = new HashSet<>();
                    for (Link x : find(p)) { Project.Clip xa = p.clip(x.audioId()); if (xa != null) linkedNow.add(x.videoId() + "\u0000" + xa.mediaId); }
                }
                for (Project.Clip n : new ArrayList<>(p.clips)) {
                    if (beforeIds.contains(n.id) || linkedNow.contains(n.id + "\u0000" + a.mediaId) || !Objects.equals(n.mediaId, v0.mediaId)) continue;
                    if (n.sourceInMs < v0.sourceInMs || n.sourceOutMs > v0.sourceOutMs) continue;
                    long nout = cap(n.sourceOutMs, dur);
                    if (nout <= n.sourceInMs) continue;
                    Project.Clip c = new Project.Clip();
                    c.id = nextId(p, "c");
                    c.mediaId = a.mediaId;
                    c.sourceInMs = n.sourceInMs;
                    c.sourceOutMs = nout;
                    c.timelineStartMs = tl.clipStartMs(n.id);
                    c.volume = a.volume;
                    c.voice = a.voice == null ? null : a.voice.copy();
                    c.duck = a.duck;
                    c.speed = n.speed;
                    if (nout == cap(v0.sourceOutMs, dur) && a.fadeOutMs != null) { c.fadeOutMs = a.fadeOutMs; a.fadeOutMs = null; } // a saída vai com o fim
                    c.fitFades();
                    at.clips.add(c);
                    linkedNow.add(n.id + "\u0000" + a.mediaId);
                    moved.add(c);
                    changed++;
                }
            }
        }
        // ficou em cima de outro trecho da mesma faixa? vai para uma faixa livre do mesmo lado (ou nova)
        for (Project.Clip a : moved) {
            Project.Track t = p.trackOf(a);
            if (t == null || !overlapsOther(t, a)) continue;
            t.clips.remove(a);
            Project.Track free = null;
            for (Project.Track o : p.extraTracks())
                if (o != t && p.isBelowMain(o) == p.isBelowMain(t) && !o.locked && !overlapsOther(o, a)) { free = o; break; }
            if (free == null) {
                free = ClipEdit.newTrack(p, t, null);
                free.label = t.label;
            }
            free.clips.add(a);
        }
        for (Project.Track t : p.extraTracks())
            t.clips.sort(Comparator.comparingLong(c -> c.timelineStartMs == null ? 0 : c.timelineStartMs));
        return changed;
    }

    /**
     * O que você fez só no áudio vale também para o vídeo dele: apagar o áudio apaga o trecho do vídeo (e a faixa
     * principal fecha o buraco sozinha) e dividir o áudio divide o vídeo no mesmo ponto.
     *
     * @return quantos trechos do vídeo mudaram
     */
    private static int reverse(Project before, Project p, List<Link> links, Set<String> beforeIds) {
        int changed = 0;
        for (Link l : links) {
            Project.Clip a0 = before.clip(l.audioId()), v0 = before.clip(l.videoId());
            Project.Clip a = p.clip(l.audioId()), v = p.clip(l.videoId());
            if (v == null || !same(v0, v) || !p.clips.contains(v) || p.main.locked) continue; // o vídeo também mudou: ele manda
            if (a == null) { // apagou o áudio: apaga o vídeo junto
                p.clips.remove(v);
                p.captions.removeIf(x -> x.clipId.equals(v.id));
                changed++;
                continue;
            }
            // dividiu o áudio: a 1ª metade ficou com o ID e apareceu a 2ª, com ID novo, começando onde a 1ª acaba
            if (a.sourceInMs != a0.sourceInMs || a.sourceOutMs >= a0.sourceOutMs) continue;
            boolean secondHalf = false;
            for (Project.Clip n : p.allClips())
                if (!beforeIds.contains(n.id) && Objects.equals(n.mediaId, a.mediaId) && n.sourceInMs == a.sourceOutMs) secondHalf = true;
            if (!secondHalf) continue;
            // o mesmo instante do original nos dois (o áudio pode começar uns ms diferente do vídeo)
            long cut = v.sourceInMs + (a.sourceOutMs - a0.sourceInMs) + (a0.sourceInMs - v0.sourceInMs);
            if (cut <= v.sourceInMs || cut >= v.sourceOutMs) continue;
            Timeline tl = new Timeline(p);
            if (!ClipEdit.split(p, tl.clipStartMs(v.id) + v.toTimeline(cut - v.sourceInMs), v.id).isEmpty()) changed++;
        }
        return changed;
    }

    private static long cap(long out, Long dur) { return dur == null ? out : Math.min(out, dur); }

    private static boolean same(Project.Clip x, Project.Clip y) {
        return Objects.equals(x.timelineStartMs, y.timelineStartMs) && x.sourceInMs == y.sourceInMs
                && x.sourceOutMs == y.sourceOutMs && Objects.equals(x.mediaId, y.mediaId) && Objects.equals(x.speed, y.speed);
    }

    private static boolean overlapsOther(Project.Track t, Project.Clip a) {
        long s = a.timelineStartMs == null ? 0 : a.timelineStartMs, e = s + a.durationMs();
        for (Project.Clip o : t.clips) {
            if (o == a) continue;
            long os = o.timelineStartMs == null ? 0 : o.timelineStartMs;
            if (os < e && s < os + o.durationMs()) return true;
        }
        return false;
    }

    private static String nextId(Project p, String prefix) {
        Set<String> ids = new HashSet<>();
        for (Project.Clip c : p.allClips()) ids.add(c.id);
        int n = 1;
        while (ids.contains(prefix + n)) n++;
        return prefix + n;
    }
}
