package com.emgn.newzeditor.model;

import static com.emgn.newzeditor.Idioma.t;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Resume, em português, o que mudou entre duas versões do projeto (ex.: depois que o Claude editou). */
public final class ProjectDiff {
    private ProjectDiff() {}

    public static List<String> describe(Project before, Project after) {
        List<String> out = new ArrayList<>();
        if (before == null) { out.add(t("Projeto aberto.")); return out; }

        for (Project.Media a : after.media) {
            Project.Media b = before.media(a.id);
            if (b == null) out.add(t("Mídia {0} adicionada: {1}", a.id, a.path));
            else if (!Objects.equals(a.path, b.path)) out.add(t("Mídia {0}: caminho {1} → {2}", a.id, b.path, a.path));
        }
        for (Project.Media b : before.media)
            if (after.media(b.id) == null) out.add(t("Mídia {0} removida", b.id));

        for (Project.Track a : after.tracks) {
            Project.Track b = before.track(a.id);
            if (b == null) { out.add(t("Faixa {0} ({1}) adicionada", a.id, a.kind.json)); continue; }
            field(out, t("Faixa {0}", a.id), t("mudo"), b.muted, a.muted);
            field(out, t("Faixa {0}", a.id), t("escondida"), b.hidden, a.hidden);
            field(out, t("Faixa {0}", a.id), t("volume"), Decibels.label(b.volume), Decibels.label(a.volume));
            field(out, t("Faixa {0}", a.id), t("nome"), b.label, a.label);
        }
        for (Project.Track b : before.tracks)
            if (after.track(b.id) == null) out.add(t("Faixa {0} removida", b.id));

        for (Project.Clip a : after.allClips()) {
            Project.Clip b = before.clip(a.id);
            String where = a.timelineStartMs == null ? "" : " " + t("na faixa {0} em {1} ms", after.trackOf(a).id, a.timelineStartMs);
            if (b == null && a.isText()) { out.add(t("Texto {0} adicionado: \"{1}\", {2} ms", a.id, a.text.content, a.durationMs()) + where); continue; }
            if (b == null) { out.add(t("Trecho {0} adicionado: {1} {2} → {3} ms", a.id, a.mediaId, a.sourceInMs, a.sourceOutMs) + where); continue; }
            Project.Track tb = before.trackOf(b), ta = after.trackOf(a);
            field(out, t("Trecho {0}", a.id), t("faixa"), tb == null ? null : tb.id, ta == null ? null : ta.id);
            field(out, t("Trecho {0}", a.id), t("mídia"), b.mediaId, a.mediaId);
            field(out, t("Trecho {0}", a.id), t("entrada"), b.sourceInMs, a.sourceInMs);
            field(out, t("Trecho {0}", a.id), t("saída"), b.sourceOutMs, a.sourceOutMs);
            field(out, t("Trecho {0}", a.id), t("posição"), b.timelineStartMs, a.timelineStartMs);
            field(out, t("Trecho {0}", a.id), t("volume"), Decibels.label(b.volume), Decibels.label(a.volume));
            field(out, t("Trecho {0}", a.id), t("efeito na voz"), b.voice, a.voice);
            field(out, t("Trecho {0}", a.id), t("velocidade"), b.speed, a.speed);
            field(out, t("Trecho {0}", a.id), t("fade de entrada"), b.fadeInMs, a.fadeInMs);
            field(out, t("Trecho {0}", a.id), t("posição e tamanho"), b.transform, a.transform);
            field(out, t("Trecho {0}", a.id), t("cores"), b.color, a.color);
            field(out, t("Trecho {0}", a.id), t("usa a cor do vídeo todo"), yes(b.skipVideoColor == null), yes(a.skipVideoColor == null));
            field(out, t("Trecho {0}", a.id), t("zoom"), b.zooms, a.zooms);
            field(out, t("Trecho {0}", a.id), t("abaixar na fala (dB)"), b.duck, a.duck);
            field(out, t("Trecho {0}", a.id), t("fade de saída"), b.fadeOutMs, a.fadeOutMs);
            field(out, t("Trecho {0}", a.id), t("nome"), b.label, a.label);
            field(out, t("Trecho {0}", a.id), t("bloco"), b.groupId, a.groupId);
            if (a.isText() || b.isText()) {
                field(out, t("Texto {0}", a.id), t("texto"), b.text == null ? null : b.text.content, a.text == null ? null : a.text.content);
                field(out, t("Texto {0}", a.id), t("estilo"), style(b.text), style(a.text));
                field(out, t("Texto {0}", a.id), t("animação de entrada"), anim(b.animIn), anim(a.animIn));
                field(out, t("Texto {0}", a.id), t("animação de saída"), anim(b.animOut), anim(a.animOut));
            }
        }
        for (Project.Clip b : before.allClips())
            if (after.clip(b.id) == null) out.add(t("Trecho {0} removido", b.id));
        List<String> orderBefore = before.clips.stream().map(c -> c.id).filter(id -> after.clip(id) != null).toList();
        List<String> orderAfter = after.clips.stream().map(c -> c.id).filter(id -> before.clip(id) != null).toList();
        if (!orderBefore.equals(orderAfter)) out.add(t("Ordem dos trechos: {0}", String.join(", ", orderAfter)));

        for (Project.Caption a : after.captions) {
            Project.Caption b = caption(before, a.id);
            if (b == null) { out.add(t("Legenda {0} adicionada em {1} ({2} → {3} ms): \"{4}\"", a.id, a.clipId, a.startMs, a.endMs, a.text)); continue; }
            field(out, t("Legenda {0}", a.id), t("trecho"), b.clipId, a.clipId);
            field(out, t("Legenda {0}", a.id), t("início"), b.startMs, a.startMs);
            field(out, t("Legenda {0}", a.id), t("fim"), b.endMs, a.endMs);
            field(out, t("Legenda {0}", a.id), t("texto"), b.text, a.text);
        }
        for (Project.Caption b : before.captions)
            if (caption(after, b.id) == null) out.add(t("Legenda {0} removida", b.id));

        for (Project.Marker a : after.markers) {
            Project.Marker b = before.marker(a.id);
            if (b == null) { out.add(t("Marcador {0} adicionado em {1} ms: \"{2}\"", a.id, a.atMs, a.note)); continue; }
            if (a.done && !b.done) out.add(t("Marcador {0} feito", a.id) + (a.reply != null ? ": " + a.reply : ""));
            else if (!a.done && b.done) out.add(t("Marcador {0} voltou a pendente", a.id));
            field(out, t("Marcador {0}", a.id), t("instante"), b.atMs, a.atMs);
            field(out, t("Marcador {0}", a.id), t("pedido"), b.note, a.note);
        }
        for (Project.Marker b : before.markers)
            if (after.marker(b.id) == null) out.add(t("Marcador {0} removido", b.id));

        field(out, t("Projeto"), t("cor do vídeo todo"), before.color, after.color);
        field(out, t("Projeto"), t("saída"), output(before.output), output(after.output));
        field(out, t("Projeto"), t("título"), before.title, after.title);
        field(out, t("Projeto"), t("autor"), before.createdBy, after.createdBy);
        if (out.isEmpty()) out.add(t("Nenhuma mudança nos trechos, legendas ou mídias."));
        return out;
    }

    private static String yes(boolean on) { return on ? t("sim") : t("não"); }

    private static String output(Project.Output o) {
        if (o == null) return t("automática");
        String fps = o.fps == Math.rint(o.fps) ? String.valueOf((long) o.fps) : String.valueOf(o.fps);
        return o.width + "×" + o.height + " " + fps + " fps";
    }

    private static Project.Caption caption(Project p, String id) {
        for (Project.Caption c : p.captions) if (c.id.equals(id)) return c;
        return null;
    }

    private static String anim(Project.Anim a) { return a == null ? null : a.type + " " + a.durationMs + " ms"; }

    /** Estilo do texto numa linha (só o que foi escrito), para comparar. */
    private static String style(Project.Text t) {
        if (t == null) return null;
        StringBuilder sb = new StringBuilder();
        Object[][] parts = {{"fonte", t.font}, {"tamanho", t.sizePct}, {"cor", t.color}, {"negrito", t.bold}, {"itálico", t.italic},
                {"x", t.x}, {"y", t.y}, {"alinhar", t.align}, {"contorno", t.outlineColor}, {"fundo", t.background}};
        for (Object[] p : parts) if (p[1] != null) sb.append(sb.length() == 0 ? "" : ", ").append(p[0]).append(' ').append(p[1]);
        return sb.toString();
    }

    private static void field(List<String> out, String who, String name, Object b, Object a) {
        if (Objects.equals(a, b)) return;
        String fb = b instanceof String ? "\"" + b + "\"" : String.valueOf(b);
        String fa = a instanceof String ? "\"" + a + "\"" : String.valueOf(a);
        out.add(who + ": " + name + " " + fb + " → " + fa);
    }

    /** Onde mudou: IDs de trechos e legendas novos ou alterados (no projeto novo) e o primeiro instante da timeline. */
    public record Spots(java.util.Set<String> ids, long firstMs) {
        public boolean isEmpty() { return ids.isEmpty() && firstMs < 0; }
    }

    /**
     * Para ver a edição "ao vivo": o que piscar na timeline e para onde levar a agulha. Trecho que só andou porque
     * outro mudou antes dele (faixa principal) não conta; trecho apagado conta só para o instante.
     */
    public static Spots spots(Project before, Project after) {
        com.google.gson.Gson gson = new com.google.gson.Gson();
        java.util.Set<String> ids = new java.util.LinkedHashSet<>();
        Timeline ta = new Timeline(after), tb = new Timeline(before);
        long first = -1;
        for (Project.Clip c : after.allClips()) {
            Project.Clip o = before.clip(c.id);
            Project.Track tA = after.trackOf(c), tB = o == null ? null : before.trackOf(o);
            boolean changed = o == null || !gson.toJson(c).equals(gson.toJson(o))
                    || tB == null || !tA.id.equals(tB.id) || (tA.main && after.clips.indexOf(c) != before.clips.indexOf(o)
                    && !sameNeighbours(before, after, c.id));
            if (!changed) continue;
            ids.add(c.id);
            long s = ta.clipStartMs(c.id);
            if (s >= 0 && (first < 0 || s < first)) first = s;
        }
        for (Project.Clip o : before.allClips()) {
            if (after.clip(o.id) != null) continue;
            long s = tb.clipStartMs(o.id);
            if (s >= 0 && (first < 0 || s < first)) first = s;
        }
        for (Project.Caption c : after.captions) {
            Project.Caption o = before.captions.stream().filter(x -> x.id.equals(c.id)).findFirst().orElse(null);
            if (o != null && gson.toJson(o).equals(gson.toJson(c))) continue;
            ids.add(c.id);
            long s = ta.captionStartMs(c);
            if (s >= 0 && (first < 0 || s < first)) first = s;
        }
        return new Spots(ids, first);
    }

    /** Na principal, o trecho continua entre os mesmos vizinhos (só mudou de índice porque outro saiu ou entrou). */
    private static boolean sameNeighbours(Project before, Project after, String id) {
        int a = after.clipIndex(id), b = before.clipIndex(id);
        String pa = a > 0 ? after.clips.get(a - 1).id : null, pb = b > 0 ? before.clips.get(b - 1).id : null;
        String na = a + 1 < after.clips.size() ? after.clips.get(a + 1).id : null, nb = b + 1 < before.clips.size() ? before.clips.get(b + 1).id : null;
        return Objects.equals(pa, pb) || Objects.equals(na, nb);
    }
}
