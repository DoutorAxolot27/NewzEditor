package com.emgn.newzeditor.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Resume, em português, o que mudou entre duas versões do projeto (ex.: depois que o Claude editou). */
public final class ProjectDiff {
    private ProjectDiff() {}

    public static List<String> describe(Project before, Project after) {
        List<String> out = new ArrayList<>();
        if (before == null) { out.add("Projeto aberto."); return out; }

        for (Project.Media a : after.media) {
            Project.Media b = before.media(a.id);
            if (b == null) out.add("Mídia " + a.id + " adicionada: " + a.path);
            else if (!Objects.equals(a.path, b.path)) out.add("Mídia " + a.id + ": caminho " + b.path + " → " + a.path);
        }
        for (Project.Media b : before.media)
            if (after.media(b.id) == null) out.add("Mídia " + b.id + " removida");

        for (Project.Track a : after.tracks) {
            Project.Track b = before.track(a.id);
            if (b == null) { out.add("Faixa " + a.id + " (" + a.kind.json + ") adicionada"); continue; }
            field(out, "Faixa " + a.id, "mudo", b.muted, a.muted);
            field(out, "Faixa " + a.id, "escondida", b.hidden, a.hidden);
            field(out, "Faixa " + a.id, "volume", b.volume, a.volume);
            field(out, "Faixa " + a.id, "nome", b.label, a.label);
        }
        for (Project.Track b : before.tracks)
            if (after.track(b.id) == null) out.add("Faixa " + b.id + " removida");

        for (Project.Clip a : after.allClips()) {
            Project.Clip b = before.clip(a.id);
            String where = a.timelineStartMs == null ? "" : " na faixa " + after.trackOf(a).id + " em " + a.timelineStartMs + " ms";
            if (b == null) { out.add("Trecho " + a.id + " adicionado: " + a.mediaId + " " + a.sourceInMs + " → " + a.sourceOutMs + " ms" + where); continue; }
            Project.Track tb = before.trackOf(b), ta = after.trackOf(a);
            field(out, "Trecho " + a.id, "faixa", tb == null ? null : tb.id, ta == null ? null : ta.id);
            field(out, "Trecho " + a.id, "mídia", b.mediaId, a.mediaId);
            field(out, "Trecho " + a.id, "entrada", b.sourceInMs, a.sourceInMs);
            field(out, "Trecho " + a.id, "saída", b.sourceOutMs, a.sourceOutMs);
            field(out, "Trecho " + a.id, "posição", b.timelineStartMs, a.timelineStartMs);
            field(out, "Trecho " + a.id, "volume", b.volume, a.volume);
            field(out, "Trecho " + a.id, "nome", b.label, a.label);
        }
        for (Project.Clip b : before.allClips())
            if (after.clip(b.id) == null) out.add("Trecho " + b.id + " removido");
        List<String> orderBefore = before.clips.stream().map(c -> c.id).filter(id -> after.clip(id) != null).toList();
        List<String> orderAfter = after.clips.stream().map(c -> c.id).filter(id -> before.clip(id) != null).toList();
        if (!orderBefore.equals(orderAfter)) out.add("Ordem dos trechos: " + String.join(", ", orderAfter));

        for (Project.Caption a : after.captions) {
            Project.Caption b = caption(before, a.id);
            if (b == null) { out.add("Legenda " + a.id + " adicionada em " + a.clipId + " (" + a.startMs + " → " + a.endMs + " ms): \"" + a.text + "\""); continue; }
            field(out, "Legenda " + a.id, "trecho", b.clipId, a.clipId);
            field(out, "Legenda " + a.id, "início", b.startMs, a.startMs);
            field(out, "Legenda " + a.id, "fim", b.endMs, a.endMs);
            field(out, "Legenda " + a.id, "texto", b.text, a.text);
        }
        for (Project.Caption b : before.captions)
            if (caption(after, b.id) == null) out.add("Legenda " + b.id + " removida");

        field(out, "Projeto", "saída", output(before.output), output(after.output));
        field(out, "Projeto", "título", before.title, after.title);
        field(out, "Projeto", "autor", before.createdBy, after.createdBy);
        if (out.isEmpty()) out.add("Nenhuma mudança nos trechos, legendas ou mídias.");
        return out;
    }

    private static String output(Project.Output o) {
        if (o == null) return "automática";
        String fps = o.fps == Math.rint(o.fps) ? String.valueOf((long) o.fps) : String.valueOf(o.fps);
        return o.width + "×" + o.height + " " + fps + " fps";
    }

    private static Project.Caption caption(Project p, String id) {
        for (Project.Caption c : p.captions) if (c.id.equals(id)) return c;
        return null;
    }

    private static void field(List<String> out, String who, String name, Object b, Object a) {
        if (Objects.equals(a, b)) return;
        String fb = b instanceof String ? "\"" + b + "\"" : String.valueOf(b);
        String fa = a instanceof String ? "\"" + a + "\"" : String.valueOf(a);
        out.add(who + ": " + name + " " + fb + " → " + fa);
    }
}
