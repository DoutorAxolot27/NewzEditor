package com.emgn.newzeditor.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * "Desfocar uma parte": uma cópia muda do vídeo (ou imagem), por cima dele, desfocada e recortada. Para o usuário ela é
 * uma <b>janelinha</b> que borra o que está embaixo, então o que se move é o recorte, nunca a imagem da cópia: se a
 * imagem saísse do lugar, a janelinha levaria junto o pedaço borrado de onde estava antes.
 * <p>
 * Não há campo novo no formato: a janelinha é deduzida (desfoque + recorte, com a mesma mídia tocando o mesmo instante
 * numa faixa de baixo, ou na principal). Depois de cada edição, {@link #follow} mantém a cópia colada no original.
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
    public static Project.Clip sourceOf(Project p, Project.Clip c) {
        if (p == null || !looks(p, c)) return null;
        Project.Clip best = null;
        long most = 0;
        Timeline tl = new Timeline(p);
        for (Project.Clip o : under(p, c)) {
            if (!aligned(p, tl, c, o)) continue;
            long both = overlap(tl, c, o);
            if (both > 0 && both >= most) { best = o; most = both; }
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

    private static boolean aligned(Project p, Timeline tl, Project.Clip c, Project.Clip o) {
        if (!Objects.equals(c.mediaId, o.mediaId)) return false;
        if (isImage(p, o)) return true; // imagem parada: qualquer instante é o mesmo
        return Math.abs(c.speed() - o.speed()) < 1e-6
                && Math.abs(c.timelineStartMs - tl.clipStartMs(o.id) - o.toTimeline(c.sourceInMs - o.sourceInMs)) <= TOLERANCE_MS;
    }

    private static long overlap(Timeline tl, Project.Clip c, Project.Clip o) {
        long s = tl.clipStartMs(o.id);
        return Math.min(c.timelineStartMs + c.durationMs(), s + o.durationMs()) - Math.max(c.timelineStartMs, s);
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
     * <li>a janelinha foi levada para outro instante (ou colada): passa a borrar o que está embaixo dela ali;</li>
     * <li>o pedaço que ela borrava foi apagado: ela sai junto;</li>
     * <li>ela passou do fim do trecho que borra: acaba junto com ele (depois do corte a imagem é outra).</li>
     * </ul>
     *
     * @return quantas janelinhas mudaram
     */
    public static int follow(Project before, Project p) {
        int changed = 0;
        for (Project.Track t : List.copyOf(p.tracks)) for (Project.Clip c : List.copyOf(t.clips)) {
            if (!looks(p, c)) continue;
            Project.Clip c0 = before.clip(c.id);
            boolean fresh = c0 == null;
            if (fresh) c0 = twin(before, c); // colada ou dividida: vale o que a janelinha de onde ela saiu era
            Project.Clip s0 = sourceOf(before, c0);
            if (s0 == null) continue; // não era janelinha: é um item comum do usuário
            String was = state(c);
            Project.Clip s = sourceOf(p, c);
            if (s == null) {
                boolean moved = fresh || !Objects.equals(c0.timelineStartMs, c.timelineStartMs) || c0.sourceInMs != c.sourceInMs || c0.sourceOutMs != c.sourceOutMs;
                s = moved ? retarget(p, c) : p.clip(s0.id);
                if (moved && s == null) continue; // nada embaixo: fica como está
                if (!moved && (s == null || !carry(p, c, s))) { t.clips.remove(c); changed++; continue; } // o pedaço que ela borrava foi apagado
            } else if (fits(before, c0)) trim(p, c);
            if (fresh || sameImage(c0.tf(), s0.tf())) c.transform = onto(s.tf(), c.tf().crop);
            zoomWith(p, c, s);
            Project.Track now = p.trackOf(c);
            boolean under = p.tracks.indexOf(now) <= p.tracks.indexOf(p.trackOf(s)); // o original subiu de faixa: ela sobe junto
            if (state(c).equals(was) && !under) continue;
            c.fitFades();
            if (under || !free(now, c)) { now.clips.remove(c); place(p, c, s); }
            else now.clips.sort((a, b) -> Long.compare(a.timelineStartMs, b.timelineStartMs));
            changed++;
        }
        return changed;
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

    /** Levada para outro lugar: borra o item que aparece embaixo dela ali (o de cima primeiro). */
    private static Project.Clip retarget(Project p, Project.Clip c) {
        Timeline tl = new Timeline(p);
        Project.Clip s = null;
        for (Project.Clip o : under(p, c)) {
            Project.Track t = p.trackOf(o);
            long at = tl.clipStartMs(o.id);
            if (!t.hidden && c.timelineStartMs >= at && c.timelineStartMs < at + o.durationMs()) s = o;
        }
        if (s == null) return null;
        long dur = c.durationMs(), into = c.timelineStartMs - tl.clipStartMs(s.id);
        c.mediaId = s.mediaId;
        c.speed = s.speed;
        c.sourceInMs = Math.min(s.sourceOutMs - 1, s.sourceInMs + s.toSource(into));
        c.sourceOutMs = Math.max(c.sourceInMs + 1, Math.min(s.sourceOutMs, c.sourceInMs + s.toSource(dur)));
        return s;
    }

    /** {começo, fim} na timeline do que a janelinha pode borrar: o original e os pedaços dele sem corte no meio (dividido). */
    private static long[] reach(Project p, Project.Clip c) {
        Project.Clip s = sourceOf(p, c);
        if (s == null) return null;
        Timeline tl = new Timeline(p);
        long lo = tl.clipStartMs(s.id), hi = lo + s.durationMs();
        List<Project.Clip> same = under(p, c).stream().filter(o -> aligned(p, tl, c, o)).toList();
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
