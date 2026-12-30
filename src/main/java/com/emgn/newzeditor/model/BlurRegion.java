package com.emgn.newzeditor.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import static com.emgn.newzeditor.Idioma.t;

/**
 * "Desfocar uma parte": uma cópia muda do vídeo (ou imagem), por cima dele, desfocada e recortada. Para o usuário ela é
 * uma <b>janelinha</b> que borra o que está embaixo, então o que se move é o recorte, nunca a imagem da cópia: se a
 * imagem saísse do lugar, a janelinha levaria junto o pedaço borrado de onde estava antes.
 * <p>
 * Não há campo novo no formato: a janelinha é deduzida (desfoque + recorte, com a mesma mídia tocando o mesmo instante
 * numa faixa de baixo, ou na principal). Depois de cada edição, {@link #follow} mantém a cópia colada no original.
 * <p>
 * Uma cópia só mostra um trecho, então o desfoque que passa por cima de um corte tem uma cópia para cada trecho, uma
 * encostada na outra e com o mesmo recorte e a mesma força. Para o usuário é um desfoque só ({@link #run}): estica, encurta
 * ({@link #stretch}), anda e muda de lugar inteiro; as cópias nascem e somem sozinhas ({@link #paint}).
 */
public final class BlurRegion {
    private BlurRegion() { }

    /** Diferença aceita entre a cópia e o original para ainda mostrarem o mesmo instante. */
    static final long TOLERANCE_MS = 60;
    /** Menor lado da janelinha, em fração da imagem. */
    public static final double MIN_SIZE = 0.03;
    /** Janelinha do tamanho da imagem inteira: um fio de recorte, para continuar sendo reconhecida. */
    private static final double HAIR = 0.0005;

    /** Tem cara de janelinha (desfoque e recorte, por cima da principal)? */
    private static boolean looks(Project p, Project.Clip c) {
        if (c == null || c.isText() || c.timelineStartMs == null || c.color == null || c.color.blur <= 0 || !c.tf().hasCrop()) return false;
        Project.Track t = p.trackOf(c);
        return t != null && !t.main && !p.isBelowMain(t) && p.kindOf(c) == Project.TrackKind.VIDEO;
    }

    public static boolean is(Project p, Project.Clip c) { return sourceOf(p, c) != null; }

    /** O item que a janelinha borra: a mesma mídia, no mesmo instante, numa faixa de baixo. null = não é janelinha. */
    public static Project.Clip sourceOf(Project p, Project.Clip c) { return p == null || !looks(p, c) ? null : sourceOf(p, new Timeline(p), c); }

    private static Project.Clip sourceOf(Project p, Timeline tl, Project.Clip c) {
        if (!looks(p, c)) return null;
        Project.Clip best = null;
        long most = 0;
        // o mesmo que olhar cada item de under(), mas o que não é da mesma mídia ou não está ali sai logo (roda a cada quadro do arrasto)
        int top = p.tracks.indexOf(p.trackOf(c));
        for (int i = p.tracks.indexOf(p.main); i >= 0 && i < top; i++) {
            Project.Track t = p.tracks.get(i);
            for (int k = 0; k < t.clips.size(); k++) {
                Project.Clip o = t.clips.get(k);
                if (o.isText() || !Objects.equals(o.mediaId, c.mediaId)) continue;
                long at = t.main ? tl.clipStartMs(k) : o.timelineStartMs == null ? 0 : o.timelineStartMs;
                long both = Math.min(end(c), at + o.durationMs()) - Math.max(c.timelineStartMs, at);
                if (both <= 0 || both < most || !aligned(p, at, c, o) || p.kindOf(o) != Project.TrackKind.VIDEO || looks(p, o)) continue;
                best = o;
                most = both;
            }
        }
        return best;
    }

    /** As janelinhas que borram este item. */
    public static List<Project.Clip> regionsOf(Project p, Project.Clip source) {
        List<Project.Clip> out = new ArrayList<>();
        if (p == null || source == null) return out;
        for (Project.Track t : p.extraTracks()) for (Project.Clip c : t.clips) if (sourceOf(p, c) == source) out.add(c);
        return out;
    }

    /** Vídeos e imagens que aparecem embaixo de c, da faixa mais de baixo para a mais de cima (sem outras janelinhas). */
    private static List<Project.Clip> under(Project p, Project.Clip c) {
        List<Project.Clip> out = new ArrayList<>();
        int top = p.tracks.indexOf(p.trackOf(c));
        for (int i = p.tracks.indexOf(p.main); i >= 0 && i < top; i++)
            for (Project.Clip o : p.tracks.get(i).clips)
                if (!o.isText() && p.kindOf(o) == Project.TrackKind.VIDEO && !looks(p, o)) out.add(o);
        return out;
    }

    private static boolean isImage(Project p, Project.Clip c) {
        Project.Media m = p.media(c.mediaId);
        return m != null && m.path != null && com.emgn.newzeditor.io.MediaPaths.isImage(m.path);
    }

    private static boolean aligned(Project p, long at, Project.Clip c, Project.Clip o) {
        if (!Objects.equals(c.mediaId, o.mediaId)) return false;
        if (isImage(p, o)) return true; // imagem parada: qualquer instante é o mesmo
        return Math.abs(c.speed() - o.speed()) < 1e-6
                && Math.abs(c.timelineStartMs - at - o.toTimeline(c.sourceInMs - o.sourceInMs)) <= TOLERANCE_MS;
    }

    // ---------------------------------------------------------------- o desfoque inteiro, por cima dos cortes

    /** Diferença aceita entre o fim de uma cópia e o começo da seguinte (arredondamento da velocidade). */
    private static final long JOIN_MS = 2;
    /** Sobra que não vira uma cópia nova na ponta do desfoque: menos de um quadro. */
    private static final long SLIVER_MS = 20;

    /** Todas as cópias do desfoque de que esta faz parte, na ordem do tempo (só ela, se ele não passa de um corte); vazia = não é janelinha. */
    public static List<Project.Clip> run(Project p, Project.Clip c) {
        if (p == null || !looks(p, c)) return List.of();
        for (List<Project.Clip> r : runs(p, p.trackOf(c))) if (r.contains(c)) return r;
        return List.of();
    }

    /** Os desfoques desta faixa, cada um com as suas cópias na ordem do tempo. */
    public static List<List<Project.Clip>> runs(Project p, Project.Track t) {
        List<List<Project.Clip>> out = new ArrayList<>();
        if (p == null || t == null || t.main || t.clips.stream().noneMatch(c -> looks(p, c))) return out;
        Timeline tl = new Timeline(p);
        Project.Clip last = null, under = null;
        for (Project.Clip c : ordered(t)) {
            Project.Clip s = sourceOf(p, tl, c);
            if (s != null && last != null && joined(p, last, under, c, s)) out.get(out.size() - 1).add(c);
            else if (s != null) out.add(new ArrayList<>(List.of(c)));
            last = s == null ? null : c;
            under = s;
        }
        return out;
    }

    private static List<Project.Clip> ordered(Project.Track t) {
        List<Project.Clip> out = new ArrayList<>(t.clips);
        out.removeIf(c -> c.timelineStartMs == null);
        out.sort((a, b) -> Long.compare(a.timelineStartMs, b.timelineStartMs));
        return out;
    }

    private static long end(Project.Clip c) { return c.timelineStartMs + c.durationMs(); }

    /**
     * b é a continuação de a depois de um corte? Encostadas, iguais, e a imagem de baixo muda ali: onde ela não muda, foi o
     * usuário que dividiu o desfoque, e são dois.
     */
    private static boolean joined(Project p, Project.Clip a, Project.Clip sa, Project.Clip b, Project.Clip sb) {
        return Math.abs(end(a) - b.timelineStartMs) <= JOIN_MS && p.trackOf(sa) == p.trackOf(sb) && alike(a, b)
                && a.fadeOut() == 0 && b.fadeIn() == 0 && Objects.equals(a.groupId, b.groupId) && !continues(p, a, sa, b, sb);
    }

    /** O mesmo recorte e a mesma força (as cores podem ser outras: cada cópia tem as do trecho que borra). */
    private static boolean alike(Project.Clip a, Project.Clip b) {
        return Arrays.equals(a.tf().crop, b.tf().crop) && a.color.blur == b.color.blur && a.color.transparency == b.color.transparency;
    }

    private static Project.ColorAdjust look(Project.Clip c) { return new Project.ColorAdjust().withLook(c.color); }

    /** A cópia tem as cores do trecho que ela borra (ninguém mexeu nas dela)? */
    private static boolean inherits(Project.Clip c, Project.Clip s) { return look(c).equals(look(s)) && Objects.equals(c.skipVideoColor, s.skipVideoColor); }

    /** Entre a e b a imagem segue direto, sem corte (a = b embaixo, ou o trecho foi só dividido)? */
    private static boolean continues(Project p, Project.Clip a, Project.Clip sa, Project.Clip b, Project.Clip sb) {
        if (!Objects.equals(a.mediaId, b.mediaId)) return false;
        boolean still = isImage(p, a);
        if (!still && (Math.abs(a.speed() - b.speed()) > 1e-6 || Math.abs(a.sourceOutMs - b.sourceInMs) > 3 * Math.max(1, a.speed()))) return false;
        return sa == sb || !(still && sa.hasZooms()) && sameImage(sa.tf(), sb.tf()) && zooms(sa).equals(zooms(sb)) && look(sa).equals(look(sb));
    }

    /** Um pedaço sem corte do que está embaixo: de um trecho, ou de vários que foram só divididos. */
    private record Slice(List<Project.Clip> clips, long start, long end) {
        Project.Clip first() { return clips.get(0); }
        Project.Clip last() { return clips.get(clips.size() - 1); }
    }

    /** O que esta faixa mostra em volta do instante at, sem buraco. Vazia = nada ali. */
    private static List<Slice> around(Project p, Project.Track st, long at) {
        Timeline tl = new Timeline(p);
        List<Slice> out = new ArrayList<>();
        List<Project.Clip> order = new ArrayList<>(st.main ? st.clips : ordered(st));
        order.removeIf(o -> o.isText() || p.kindOf(o) != Project.TrackKind.VIDEO || looks(p, o));
        for (Project.Clip o : order) {
            long a = tl.clipStartMs(o.id), b = a + o.durationMs();
            Slice before = out.isEmpty() ? null : out.get(out.size() - 1);
            if (before != null && a - before.end > 1) { // buraco: o que interessa é só o lado em que at está
                if (at < before.end) return out;
                out.clear();
                before = null;
            }
            if (before != null && continues(p, before.last(), before.last(), o, o)) {
                List<Project.Clip> all = new ArrayList<>(before.clips);
                all.add(o);
                out.set(out.size() - 1, new Slice(all, before.start, b));
            } else out.add(new Slice(List.of(o), a, b));
        }
        return out.isEmpty() || at < out.get(0).start || at >= out.get(out.size() - 1).end ? List.of() : out;
    }

    /**
     * Puxar o começo (in) ou o fim do desfoque: ele continua por cima dos cortes, até a borda do vizinho na faixa ou até
     * acabar o que está embaixo. Os outros trechos não mudam.
     */
    static void stretch(Project p, Project.Clip c, boolean in, long delta) {
        List<Project.Clip> run = run(p, c);
        Project.Track t = p.trackOf(c);
        Project.Clip fixed = in ? run.get(run.size() - 1) : run.get(0), s = sourceOf(p, fixed);
        long from = run.get(0).timelineStartMs, to = end(run.get(run.size() - 1)), min = Math.min(ClipEdit.MIN_MS, to - from);
        long at = new Timeline(p).clipStartMs(s.id); // a ponta que fica parada, dentro do que ela borra
        at = in ? Math.min(to, at + s.durationMs()) - 1 : Math.max(from, at);
        List<Slice> under = around(p, p.trackOf(s), at);
        if (under.isEmpty()) return;
        long lo = under.get(0).start, hi = under.get(under.size() - 1).end;
        for (Project.Clip o : t.clips) {
            if (run.contains(o) || o.timelineStartMs == null) continue;
            if (end(o) <= from) lo = Math.max(lo, end(o));
            if (o.timelineStartMs >= to) hi = Math.min(hi, o.timelineStartMs);
        }
        long now = in ? Math.max(Math.min(lo, from), Math.min(from + delta, to - min)) : Math.min(Math.max(hi, to), Math.max(to + delta, from + min));
        if (now == (in ? from : to)) return;
        paint(p, t, run, under, in ? now : from, in ? to : now, inherits(fixed, s));
    }

    /**
     * Refaz o desfoque de from a to: uma cópia para cada pedaço sem corte do que está embaixo. As cópias que já existiam
     * continuam com o ID delas; as que sobram saem. inherits: as cores vêm de cada trecho.
     */
    private static List<Project.Clip> paint(Project p, Project.Track t, List<Project.Clip> old, List<Slice> under, long from, long to, boolean inherits) {
        Project.Clip model = old.get(0);
        Long fadeIn = model.fadeInMs, fadeOut = old.get(old.size() - 1).fadeOutMs;
        double[] crop = model.tf().crop;
        Project.ColorAdjust color = model.color;
        Boolean skip = model.skipVideoColor;
        String label = named(p, model);
        long lo = Math.max(from, under.get(0).start), hi = Math.min(to, under.get(under.size() - 1).end);
        List<Slice> parts = new ArrayList<>(under);
        parts.removeIf(x -> x.end <= lo || x.start >= hi);
        if (parts.size() > 1 && parts.get(0).end - lo < SLIVER_MS) parts.remove(0);
        if (parts.size() > 1 && hi - parts.get(parts.size() - 1).start < SLIVER_MS) parts.remove(parts.size() - 1);
        if (parts.isEmpty()) return old;
        // cada pedaço fica com a cópia que já era dele; os novos aproveitam as que sobraram
        List<Project.Clip> spare = new ArrayList<>(old);
        java.util.Map<Slice, Project.Clip> own = new java.util.HashMap<>();
        for (Project.Clip c : old) {
            Project.Clip s = sourceOf(p, c);
            for (Slice x : parts) if (s != null && x.clips.contains(s) && !own.containsKey(x)) { own.put(x, c); spare.remove(c); break; }
        }
        java.util.Set<Project.Clip> same = java.util.Set.copyOf(own.values());
        for (Slice x : parts) if (!own.containsKey(x) && !spare.isEmpty()) own.put(x, spare.remove(0));
        java.util.Set<String> used = new java.util.HashSet<>();
        for (Project.Clip c : p.allClips()) used.add(c.id); // antes de tirar as antigas: elas voltam logo abaixo
        t.clips.removeAll(old);
        List<Project.Clip> made = new ArrayList<>();
        for (Slice x : parts) {
            Project.Clip c = own.get(x), s = x.first();
            if (c == null) {
                c = new Project.Clip();
                for (int n = 1; c.id == null; n++) if (used.add("c" + n)) c.id = "c" + n;
                c.volume = model.volume;
                c.groupId = model.groupId;
            }
            place(c, x, Math.max(lo, x.start), Math.min(hi, x.end));
            c.transform = onto(s.tf(), crop);
            c.zooms = Project.Zoom.copy(s.zooms);
            if (!same.contains(c)) { // a que continua no mesmo trecho fica com as cores dela
                c.color = inherits ? color.withLook(s.color) : color.copy();
                c.skipVideoColor = inherits ? s.skipVideoColor : skip;
            }
            c.label = label;
            c.fadeInMs = c.fadeOutMs = null;
            t.clips.add(c);
            made.add(c);
        }
        made.get(0).fadeInMs = fadeIn;
        made.get(made.size() - 1).fadeOutMs = fadeOut;
        made.get(0).fitFades();
        made.get(made.size() - 1).fitFades();
        t.clips.sort((a, b) -> Long.compare(a.timelineStartMs, b.timelineStartMs));
        return made;
    }

    /** A cópia mostra o pedaço de a até b deste trecho. Nos cortes ela começa e acaba exatamente junto com ele, sem quadro de fora. */
    private static void place(Project.Clip c, Slice x, long a, long b) {
        Project.Clip s = x.first();
        c.mediaId = s.mediaId;
        c.speed = s.speed;
        boolean whole = b == x.end;
        c.sourceInMs = a == x.start ? s.sourceInMs : Math.min(x.last().sourceOutMs - 1, s.sourceInMs + s.toSource(a - x.start));
        c.sourceOutMs = Math.max(c.sourceInMs + 1, whole ? x.last().sourceOutMs : c.sourceInMs + s.toSource(b - a));
        while (whole && a > x.start && b - c.durationMs() < a && c.sourceInMs < c.sourceOutMs - 1) c.sourceInMs++;
        c.timelineStartMs = whole && a > x.start ? b - c.durationMs() : a;
        while (end(c) > b && c.sourceOutMs > c.sourceInMs + 1) c.sourceOutMs--;
    }

    /** O nome que o usuário deu ao desfoque (a cópia nasce com o do trecho, que não conta); null = nenhum. */
    private static String named(Project p, Project.Clip c) {
        if (c.label == null || c.label.isBlank()) return null;
        for (Project.Clip o : p.allClips()) if (o != c && !looks(p, o) && c.label.equals(o.label)) return null;
        return c.label;
    }

    /** Como o item se chama na tela: "Desfoque", com o nome que o usuário deu, se deu. null = não é janelinha. */
    static String title(Project p, Project.Clip c) {
        if (!is(p, c)) return null;
        String name = named(p, c);
        return name == null ? t("Desfoque") : t("Desfoque") + " · " + name.strip();
    }

    /** O desfoque de onde uma cópia veio: todas as cópias dele, qual delas ela era, e se as cores vêm do trecho. */
    private record Origin(List<Project.Clip> run, int index, boolean inherits) { }

    /** Como os desfoques estavam, para depois saber quais saíram do lugar. */
    static final class Memory {
        private final java.util.Map<String, Origin> of = new java.util.HashMap<>();
        private Memory(Project p) {
            Timeline tl = new Timeline(p);
            for (Project.Track t : p.extraTracks()) for (List<Project.Clip> r : runs(p, t))
                for (int i = 0; i < r.size(); i++) of.put(r.get(i).id, new Origin(r, i, inherits(r.get(i), sourceOf(p, tl, r.get(i)))));
        }

        boolean isEmpty() { return of.isEmpty(); }

        /**
         * Os desfoques levados para outro instante (from: ID de agora → ID de antes) passam a borrar o que está embaixo
         * deles ali, do mesmo tamanho, por cima dos cortes. Devolve as cópias deles.
         */
        List<Project.Clip> land(Project p, java.util.Map<String, String> from) {
            List<Project.Clip> made = new ArrayList<>();
            for (Project.Track t : List.copyOf(p.tracks)) {
                if (t.main || p.isBelowMain(t)) continue;
                List<Project.Clip> group = new ArrayList<>();
                Origin last = null;
                for (Project.Clip c : ordered(t)) {
                    Origin o = from.containsKey(c.id) ? of.get(from.get(c.id)) : null;
                    if (o == null || !looks(p, c)) { made.addAll(land(p, t, group, last)); group.clear(); last = null; continue; }
                    boolean next = last != null && last.run == o.run && o.index == last.index + 1 && Math.abs(end(group.get(group.size() - 1)) - c.timelineStartMs) <= JOIN_MS;
                    if (!next) { made.addAll(land(p, t, group, last)); group.clear(); }
                    group.add(c);
                    last = o;
                }
                made.addAll(land(p, t, group, last));
            }
            return made;
        }

        private static List<Project.Clip> land(Project p, Project.Track t, List<Project.Clip> group, Origin o) {
            if (group.isEmpty()) return List.of();
            Project.Clip s = topAt(p, group.get(0));
            if (s == null) return List.of(); // nada embaixo: fica como está
            long from = group.get(0).timelineStartMs, to = end(group.get(group.size() - 1));
            return paint(p, t, List.copyOf(group), around(p, p.trackOf(s), from), from, to, o.inherits);
        }
    }

    static Memory remember(Project p) { return new Memory(p); }

    /** O item que aparece embaixo desta cópia, no instante em que ela começa (o de cima primeiro). */
    private static Project.Clip topAt(Project p, Project.Clip c) {
        Timeline tl = new Timeline(p);
        Project.Clip s = null;
        for (Project.Clip o : under(p, c)) {
            long at = tl.clipStartMs(o.id);
            if (!p.trackOf(o).hidden && c.timelineStartMs >= at && c.timelineStartMs < at + o.durationMs()) s = o;
        }
        return s;
    }

    /** O último instante em que ainda há vídeo ou imagem para borrar embaixo desta faixa. */
    static long lastUnder(Project p, Project.Clip c) {
        Timeline tl = new Timeline(p);
        long last = 0;
        for (Project.Clip o : under(p, c)) last = Math.max(last, tl.clipStartMs(o.id) + o.durationMs());
        return last;
    }

    /** Quanto a cópia está fora do instante que o trecho mostra (ms da timeline). */
    private static long slip(Timeline tl, Project.Clip c, Project.Clip o) {
        return Math.abs(c.timelineStartMs - tl.clipStartMs(o.id) - o.toTimeline(c.sourceInMs - o.sourceInMs));
    }

    // ---------------------------------------------------------------- a janelinha

    /** {meio x, meio y, largura, altura} da janelinha, em fração da imagem. */
    public static double[] window(Project.Transform t) {
        return new double[]{(t.cropL() + 1 - t.cropR()) / 2, (t.cropT() + 1 - t.cropB()) / 2, 1 - t.cropL() - t.cropR(), 1 - t.cropT() - t.cropB()};
    }

    /** O recorte de uma janelinha com esse meio e tamanho, sem sair da imagem (ela para na borda, sem encolher). */
    public static double[] crop(double cx, double cy, double w, double h) {
        w = clamp(w, MIN_SIZE, 1);
        h = clamp(h, MIN_SIZE, 1);
        double l = clamp(cx - w / 2, 0, 1 - w), t = clamp(cy - h / 2, 0, 1 - h);
        return crop4(l, t, 1 - l - w, 1 - t - h);
    }

    private static double[] crop4(double l, double t, double r, double b) {
        double[] c = {l, t, r, b};
        double sum = 0;
        for (int i = 0; i < 4; i++) { c[i] = Math.round(clamp(c[i], 0, Project.Transform.MAX_CROP) * 10000) / 10000.0; sum += c[i]; }
        if (sum < HAIR) c[0] = HAIR;
        return c;
    }

    /** Arrastar a janelinha por (dx, dy), em fração da imagem. */
    public static double[] move(double[] crop, double dx, double dy) {
        double w = 1 - crop[0] - crop[2], h = 1 - crop[1] - crop[3];
        return crop(crop[0] + w / 2 + dx, crop[1] + h / 2 + dy, w, h);
    }

    /** Puxar um canto (0 = em cima à esquerda, no sentido do relógio): o canto oposto fica parado. */
    public static double[] resize(double[] crop, int corner, double dx, double dy) {
        double l = crop[0], t = crop[1], r = 1 - crop[2], b = 1 - crop[3];
        if (corner == 0 || corner == 3) l = clamp(l + dx, 0, r - MIN_SIZE); else r = clamp(r + dx, l + MIN_SIZE, 1);
        if (corner < 2) t = clamp(t + dy, 0, b - MIN_SIZE); else b = clamp(b + dy, t + MIN_SIZE, 1);
        return crop4(l, t, 1 - r, 1 - b);
    }

    /** A mesma imagem do original (lugar, tamanho, giro, espelho e cantos), com esse recorte. */
    public static Project.Transform onto(Project.Transform source, double[] crop) {
        Project.Transform t = source.copy();
        t.crop = crop.clone();
        return t;
    }

    private static boolean sameImage(Project.Transform a, Project.Transform b) {
        double[] any = {0.1, 0.1, 0.1, 0.1};
        return onto(a, any).equals(onto(b, any));
    }

    /**
     * Cópia cuja imagem saiu de cima do original (o editor antigo movia a imagem): volta para cima dele, com a
     * janelinha no lugar da tela em que ela aparece agora. fw/fh: quadro do vídeo; w/h: a imagem com 100 % (em px).
     */
    public static Project.Transform rebase(Project.Transform copy, Project.Transform source, double fw, double fh, double w, double h) {
        if (sameImage(copy, source) || w <= 0 || h <= 0) return onto(source, copy.crop);
        double[] win = window(copy);
        double[] at = spin((win[0] - 0.5) * w * copy.scale * (copy.flipH ? -1 : 1), (win[1] - 0.5) * h * copy.scale * (copy.flipV ? -1 : 1), copy.rotation);
        double[] back = spin(at[0] + (copy.x - source.x) * fw, at[1] + (copy.y - source.y) * fh, -source.rotation);
        double k = copy.scale / source.scale;
        return onto(source, crop(0.5 + back[0] / (w * source.scale) * (source.flipH ? -1 : 1), 0.5 + back[1] / (h * source.scale) * (source.flipV ? -1 : 1), win[2] * k, win[3] * k));
    }

    private static double[] spin(double x, double y, double deg) {
        double a = Math.toRadians(deg);
        return new double[]{x * Math.cos(a) - y * Math.sin(a), x * Math.sin(a) + y * Math.cos(a)};
    }

    // ---------------------------------------------------------------- na timeline

    /** Põe a janelinha numa faixa livre acima do original (nova, logo acima dele, se não houver). */
    public static void place(Project p, Project.Clip region, Project.Clip source) {
        Project.Track st = p.trackOf(source);
        for (int i = p.tracks.indexOf(st) + 1; i < p.tracks.size(); i++) {
            Project.Track t = p.tracks.get(i);
            if (!t.main && !t.locked && !t.hidden && free(t, region)) { add(t, region); return; }
        }
        add(ClipEdit.newTrack(p, Project.TrackKind.VIDEO, st), region);
    }

    private static boolean free(Project.Track t, Project.Clip c) {
        long s = c.timelineStartMs, e = s + c.durationMs();
        return t.clips.stream().allMatch(o -> o == c || o.timelineStartMs == null || o.timelineStartMs + o.durationMs() <= s || o.timelineStartMs >= e);
    }

    private static void add(Project.Track t, Project.Clip c) {
        t.clips.add(c);
        t.clips.sort((a, b) -> Long.compare(a.timelineStartMs, b.timelineStartMs));
    }

    /**
     * Depois de uma edição, as janelinhas continuam borrando o que está embaixo delas:
     * <ul>
     * <li>o original mudou de lugar na timeline, de velocidade, de posição ou de tamanho: a janelinha vai junto;</li>
     * <li>a janelinha foi levada para outro instante (ou colada): passa a borrar o que está embaixo dela ali, do mesmo
     * tamanho, por cima dos cortes;</li>
     * <li>o pedaço que ela borrava foi apagado: ela sai junto;</li>
     * <li>ela passou do fim do trecho que borra: acaba junto com ele (depois do corte a imagem é outra).</li>
     * </ul>
     *
     * @return quantas janelinhas mudaram
     */
    public static int follow(Project before, Project p) {
        Memory was = remember(before);
        List<Project.Clip> landed = was.isEmpty() ? List.of() : was.land(p, moved(before, was, p));
        int changed = 0;
        java.util.Map<Project.Clip, Project.Clip> changes = new java.util.LinkedHashMap<>();
        Timeline tb = new Timeline(before), tl = new Timeline(p); // a principal não muda aqui
        for (Project.Track t : List.copyOf(p.tracks)) for (Project.Clip c : List.copyOf(t.clips)) {
            if (!looks(p, c)) continue;
            Project.Clip c0 = before.clip(c.id);
            boolean fresh = c0 == null;
            if (fresh) c0 = twin(before, c); // colada ou dividida: vale o que a janelinha de onde ela saiu era
            Project.Clip s0 = c0 == null ? null : sourceOf(before, tb, c0);
            if (s0 == null) continue; // não era janelinha: é um item comum do usuário
            String was0 = landed.contains(c) ? "" : state(c);
            Project.Clip s = sourceOf(p, tl, c);
            // o trecho dela foi apagado e o seguinte, que veio para o lugar, começa a poucos ms dali no original: não é o dela
            if (s != null && !fresh && p.clip(s0.id) == null && !changedPlace(c0, c) && !isImage(p, c) && (c.sourceOutMs <= s.sourceInMs || c.sourceInMs >= s.sourceOutMs)) s = null;
            if (s == null) {
                s = p.clip(s0.id);
                if ((fresh || changedPlace(c0, c)) && !stillOn(before, p, c0, c, s0)) continue; // levada para onde não há nada embaixo: fica como está
                if (s == null || !carry(p, c, s)) { t.clips.remove(c); changed++; continue; } // o pedaço que ela borrava foi apagado
            } else if (fits(before, c0)) trim(p, c);
            if (fresh || sameImage(c0.tf(), s0.tf())) c.transform = onto(s.tf(), c.tf().crop);
            zoomWith(p, c, s);
            Project.Track now = p.trackOf(c);
            boolean under = p.tracks.indexOf(now) <= p.tracks.indexOf(p.trackOf(s)); // o original subiu de faixa: ela sobe junto
            if (state(c).equals(was0) && !under) continue;
            c.fitFades();
            changes.put(c, s);
            changed++;
        }
        // só com todas no lugar novo dá para saber quem ficou em cima de quem
        changes.forEach((c, s) -> {
            Project.Track now = p.trackOf(c);
            if (p.tracks.indexOf(now) <= p.tracks.indexOf(p.trackOf(s)) || !free(now, c)) { now.clips.remove(c); place(p, c, s); }
            else now.clips.sort((a, b) -> Long.compare(a.timelineStartMs, b.timelineStartMs));
        });
        return changed + heal(before, was, p);
    }

    /** Continua no mesmo instante do trecho que borrava, mas ele mudou de faixa e ficou por cima (ela sobe junto, em {@link #follow}). */
    private static boolean stillOn(Project before, Project p, Project.Clip c0, Project.Clip c, Project.Clip s0) {
        Project.Clip s = p.clip(s0.id);
        if (s == null || !Objects.equals(s.mediaId, c.mediaId) || before.trackOf(s0).id.equals(p.trackOf(s).id)) return false;
        Timeline tb = new Timeline(before), tl = new Timeline(p);
        long at = tl.clipStartMs(s.id);
        return end(c) > at && c.timelineStartMs < at + s.durationMs()
                && (isImage(p, c) || slip(tl, c, s) <= slip(tb, c0, s0) + 1);
    }

    private static boolean changedPlace(Project.Clip c0, Project.Clip c) {
        return !Objects.equals(c0.timelineStartMs, c.timelineStartMs) || c0.sourceInMs != c.sourceInMs || c0.sourceOutMs != c.sourceOutMs;
    }

    /** As cópias que o usuário levou para outro instante (ou que nasceram de uma, em outro instante): ID de agora → ID de antes. */
    private static java.util.Map<String, String> moved(Project before, Memory was, Project p) {
        java.util.Map<String, String> out = new java.util.HashMap<>(), maybe = new java.util.HashMap<>();
        java.util.Set<List<Project.Clip>> gone = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        Timeline tb = new Timeline(before), tl = new Timeline(p);
        for (Project.Track t : p.extraTracks()) for (Project.Clip c : t.clips) {
            if (!looks(p, c)) continue;
            Project.Clip c0 = before.clip(c.id);
            boolean fresh = c0 == null;
            if (fresh) c0 = twin(before, c);
            Project.Clip s0 = sourceOf(before, tb, c0), s = s0 == null ? null : sourceOf(p, tl, c);
            if (s0 == null || !fresh && !changedPlace(c0, c) || s == null && stillOn(before, p, c0, c, s0)) continue;
            boolean away = s == null || !isImage(p, c) && slip(tl, c, s) > slip(tb, c0, s0) + 1
                    || isImage(p, c) && !Objects.equals(c0.timelineStartMs, c.timelineStartMs) && tl.clipStartMs(s.id) == tb.clipStartMs(s0.id) && !fits(p, c);
            maybe.put(c.id, c0.id);
            if (away) { out.put(c.id, c0.id); if (was.of.containsKey(c0.id)) gone.add(was.of.get(c0.id).run); }
        }
        // um desfoque anda inteiro: a cópia em cima de uma imagem parada não mostra que saiu do lugar, mas foi junto
        maybe.forEach((now, old) -> { if (was.of.containsKey(old) && gone.contains(was.of.get(old).run)) out.put(now, old); });
        return out;
    }

    /** O trecho embaixo cresceu (a borda dele foi puxada) no meio de um desfoque: a cópia dele cresce junto, sem deixar um pedaço à mostra. */
    private static int heal(Project before, Memory was, Project p) {
        int changed = 0;
        java.util.Set<List<Project.Clip>> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (Origin o : was.of.values()) {
            if (o.run.size() < 2 || !seen.add(o.run)) continue;
            Timeline tl = new Timeline(p);
            for (int i = 0; i + 1 < o.run.size(); i++) {
                Project.Clip a = p.clip(o.run.get(i).id), b = p.clip(o.run.get(i + 1).id);
                if (a == null || b == null || p.trackOf(a) != p.trackOf(b) || b.timelineStartMs <= end(a)) continue;
                Project.Clip sa = sourceOf(p, tl, a), sb = sourceOf(p, tl, b);
                if (sa == null || sb == null) continue;
                long cut = tl.clipStartMs(sb.id);
                if (Math.abs(tl.clipStartMs(sa.id) + sa.durationMs() - cut) > 1 || end(a) > cut + JOIN_MS || b.timelineStartMs < cut - JOIN_MS) continue; // entrou outro trecho no meio
                Project.Track t = p.trackOf(a);
                if (t.clips.stream().anyMatch(x -> x != a && x != b && x.timelineStartMs != null && x.timelineStartMs < b.timelineStartMs && end(x) > end(a))) continue;
                if (end(a) < cut) { a.sourceOutMs = sa.sourceOutMs; while (end(a) > cut && a.sourceOutMs > a.sourceInMs + 1) a.sourceOutMs--; }
                if (b.timelineStartMs > cut) { b.sourceInMs = sb.sourceInMs; b.timelineStartMs = cut; while (end(b) > endLimit(t, b) && b.sourceOutMs > b.sourceInMs + 1) b.sourceOutMs--; }
                changed++;
            }
        }
        return changed;
    }

    /** Até onde esta cópia pode ir sem passar por cima da seguinte na faixa. */
    private static long endLimit(Project.Track t, Project.Clip c) {
        long lim = Long.MAX_VALUE;
        for (Project.Clip o : t.clips) if (o != c && o.timelineStartMs != null && o.timelineStartMs > c.timelineStartMs) lim = Math.min(lim, o.timelineStartMs);
        return lim;
    }

    private static String state(Project.Clip c) {
        Project.Transform t = c.tf();
        return c.mediaId + "|" + c.timelineStartMs + "|" + c.sourceInMs + "|" + c.sourceOutMs + "|" + c.speed + "|" + t.x + "|" + t.y + "|" + t.scale + "|"
                + t.rotation + "|" + t.flipH + t.flipV + "|" + Arrays.toString(t.hasCorners() ? t.corners : null) + "|" + Arrays.toString(t.crop) + "|" + zooms(c);
    }

    private static String zooms(Project.Clip c) {
        StringBuilder s = new StringBuilder();
        if (c.hasZooms()) for (Project.Zoom z : c.zooms) s.append(z).append(z.x).append(',').append(z.y).append(',').append(z.in()).append(',').append(z.out()).append(';');
        return s.toString();
    }

    /** A janelinha se aproxima junto com a imagem que ela borra (os mesmos zooms, nos mesmos instantes). */
    private static void zoomWith(Project p, Project.Clip c, Project.Clip s) {
        if (!c.hasZooms() && !s.hasZooms()) return;
        if (s.hasZooms() && isImage(p, s)) { // imagem parada: o tempo dela é inventado, então passa a contar igual ao do original
            long len = c.sourceOutMs - c.sourceInMs;
            c.sourceInMs = Math.max(0, s.sourceInMs + c.timelineStartMs - new Timeline(p).clipStartMs(s.id));
            c.sourceOutMs = c.sourceInMs + len;
        }
        c.zooms = Project.Zoom.copy(s.zooms);
    }

    /** A janelinha de antes que deu origem a esta (mesma mídia e mesmo recorte, com um pedaço em comum do original). */
    private static Project.Clip twin(Project before, Project.Clip c) {
        for (Project.Track t : before.extraTracks()) for (Project.Clip o : t.clips)
            if (Objects.equals(o.mediaId, c.mediaId) && o.tf().hasCrop() && Arrays.equals(o.tf().crop, c.tf().crop)
                    && c.sourceInMs < o.sourceOutMs && c.sourceOutMs > o.sourceInMs && sourceOf(before, o) != null) return o;
        return null;
    }

    /** O original andou (ou mudou de velocidade): a janelinha vai para o mesmo pedaço dele. */
    private static boolean carry(Project p, Project.Clip c, Project.Clip s) {
        if (!Objects.equals(c.mediaId, s.mediaId)) return false;
        long in = Math.max(c.sourceInMs, s.sourceInMs), out = Math.min(c.sourceOutMs, s.sourceOutMs);
        if (out <= in) return false; // esse pedaço foi cortado do original
        c.speed = s.speed;
        c.sourceInMs = in;
        c.sourceOutMs = out;
        c.timelineStartMs = Math.max(0, new Timeline(p).clipStartMs(s.id) + s.toTimeline(in - s.sourceInMs));
        return true;
    }

    /** {começo, fim} na timeline do que a janelinha pode borrar: o original e os pedaços dele sem corte no meio (dividido). */
    private static long[] reach(Project p, Project.Clip c) {
        Project.Clip s = sourceOf(p, c);
        if (s == null) return null;
        Timeline tl = new Timeline(p);
        long lo = tl.clipStartMs(s.id), hi = lo + s.durationMs();
        List<Project.Clip> same = under(p, c).stream().filter(o -> aligned(p, tl.clipStartMs(o.id), c, o)).toList();
        for (boolean grew = true; grew; ) {
            grew = false;
            for (Project.Clip o : same) {
                long a = tl.clipStartMs(o.id), b = a + o.durationMs();
                if (a > hi + 1 || b < lo - 1) continue;
                if (a < lo) { lo = a; grew = true; }
                if (b > hi) { hi = b; grew = true; }
            }
        }
        return new long[]{lo, hi};
    }

    private static boolean fits(Project p, Project.Clip c) {
        long[] r = reach(p, c);
        return r != null && c.timelineStartMs >= r[0] - TOLERANCE_MS && c.timelineStartMs + c.durationMs() <= r[1] + TOLERANCE_MS;
    }

    private static void trim(Project p, Project.Clip c) {
        if (fits(p, c)) return;
        long[] r = reach(p, c);
        long before = r[0] - c.timelineStartMs, after = c.timelineStartMs + c.durationMs() - r[1];
        if (after > 0) c.sourceOutMs -= c.toSource(after);
        if (before > 0) { c.sourceInMs += c.toSource(before); c.timelineStartMs = r[0]; }
    }

    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
}
