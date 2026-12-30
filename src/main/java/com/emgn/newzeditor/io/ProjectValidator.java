package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Problem.Kind;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.regex.Pattern;

/** Regras de conteúdo: IDs, referências, intervalos e mídias. */
public final class ProjectValidator {
    private static final Pattern ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$");
    /** Diferença tolerada entre o durationMs escrito e a duração real. */
    private static final long DURATION_TOLERANCE_MS = 50;

    private ProjectValidator() {}

    public static List<Problem> validate(Project p, Path projectDir, MediaProbe probe) {
        List<Problem> out = new ArrayList<>();

        if (p.clips.isEmpty()) out.add(Problem.warning(Kind.STRUCTURE, "clips", "projeto vazio: adicione ou arraste uma mídia"));

        // Mídias: IDs, caminhos e duração real
        Map<String, Long> realDuration = new HashMap<>();
        Set<String> seen = new HashSet<>();
        Set<String> used = new HashSet<>();
        for (Project.Clip c : p.allClips()) if (c.mediaId != null) used.add(c.mediaId);
        for (int i = 0; i < p.media.size(); i++) {
            Project.Media m = p.media.get(i);
            String w = "media[" + i + "] (" + m.id + ")";
            checkId(m.id, w, seen, out);
            String issue = MediaPaths.portabilityIssue(m.path);
            if (issue != null) { out.add(Problem.error(Kind.STRUCTURE, w, issue)); continue; }
            Path file = MediaPaths.resolve(projectDir, m.path);
            if (!Files.isRegularFile(file)) {
                out.add(Problem.error(Kind.MEDIA_MISSING, w, "mídia não encontrada: " + m.path));
                if (m.durationMs != null) realDuration.put(m.id, m.durationMs);
                continue;
            }
            MediaProbe.Read read = probe.read(file);
            if (read.problem() != null) {
                String text = "não dá para ler " + m.path + ": " + read.problem();
                out.add(used.contains(m.id) ? Problem.error(Kind.MEDIA_BROKEN, w, text + "; a exportação não funciona com ele: troque ou tire da timeline")
                        : Problem.warning(Kind.MEDIA_BROKEN, w, text + " (não é usado na timeline)"));
            }
            OptionalLong real = read.duration();
            if (real.isPresent()) {
                realDuration.put(m.id, real.getAsLong());
                if (m.durationMs != null && Math.abs(m.durationMs - real.getAsLong()) > DURATION_TOLERANCE_MS)
                    out.add(Problem.warning(Kind.MEDIA_INFO, w, "durationMs diz " + m.durationMs
                            + " mas a mídia tem " + real.getAsLong() + " ms"));
            } else if (m.durationMs != null) {
                realDuration.put(m.id, m.durationMs);
            }
        }

        // Saída
        if (p.output != null) {
            Project.Output o = p.output;
            if (o.width < 16 || o.width > 7680 || o.width % 2 != 0)
                out.add(Problem.error(Kind.RANGE, "output", "width precisa ser par, entre 16 e 7680 (veio " + o.width + ")"));
            if (o.height < 16 || o.height > 7680 || o.height % 2 != 0)
                out.add(Problem.error(Kind.RANGE, "output", "height precisa ser par, entre 16 e 7680 (veio " + o.height + ")"));
            if (!(o.fps >= 1 && o.fps <= 120))
                out.add(Problem.error(Kind.RANGE, "output", "fps precisa ficar entre 1 e 120 (veio " + o.fps + ")"));
        }

        // Faixas e trechos (IDs de trecho únicos no projeto inteiro: as legendas apontam para eles)
        Set<String> trackIds = new HashSet<>();
        Set<String> clipIds = new HashSet<>();
        for (int ti = 0; ti < p.tracks.size(); ti++) {
            Project.Track t = p.tracks.get(ti);
            String tw = "tracks[" + ti + "] (" + t.id + ")";
            checkId(t.id, tw, trackIds, out);
            if (t.main && t.kind != Project.TrackKind.VIDEO)
                out.add(Problem.error(Kind.STRUCTURE, tw, "a faixa principal precisa ser de vídeo (kind \"video\")"));
            checkVolume(t.volume, 2, tw, out);
            if (!t.main && !t.clips.isEmpty()) {
                long mainEnd = new com.emgn.newzeditor.model.Timeline(p).mainTotalMs();
                for (Project.Clip c : t.clips)
                    if (c.timelineStartMs != null && c.timelineStartMs + c.durationMs() > mainEnd && c.durationMs() > 0) {
                        out.add(Problem.warning(Kind.RANGE, tw + " (" + c.id + ")", "o trecho " + c.id + " passa do fim do vídeo principal ("
                                + mainEnd + " ms): o que passa não toca na prévia nem entra no MP4"));
                        break;
                    }
            }
            for (int i = 0; i < t.clips.size(); i++) {
                Project.Clip c = t.clips.get(i);
                String w = tw + ".clips[" + i + "] (" + c.id + ")";
                checkId(c.id, w, clipIds, out);
                if (c.groupId != null) {
                    if (t.main) out.add(Problem.error(Kind.STRUCTURE, w, "trecho da faixa principal não entra em bloco: tire \"groupId\""));
                    else if (p.group(c.groupId) == null) out.add(Problem.error(Kind.REFERENCE, w, "groupId \"" + c.groupId + "\" não existe em groups"));
                }
                if (t.main && c.isText())
                    out.add(Problem.error(Kind.STRUCTURE, w, "texto não vai na faixa principal: ponha numa faixa extra (kind \"any\")"));
                if (c.isText()) {
                    checkText(c, w, out);
                    checkTextFits(p, c, w, out);
                    if (c.timelineStartMs == null)
                        out.add(Problem.error(Kind.STRUCTURE, w, "fora da faixa principal o trecho precisa de \"timelineStartMs\""));
                    else if (c.timelineStartMs < 0)
                        out.add(Problem.error(Kind.RANGE, w, "timelineStartMs não pode ser negativo (" + c.timelineStartMs + ")"));
                    if (c.durationMs() <= 0)
                        out.add(Problem.error(Kind.RANGE, w, "durationMs precisa ser maior que 0 (" + c.durationMs() + ")"));
                    checkFades(c, w, out);
                    continue;
                }
                Project.Media m = p.media(c.mediaId);
                if (m == null)
                    out.add(Problem.error(Kind.REFERENCE, w, "mediaId \"" + c.mediaId + "\" não existe em media"));
                if (c.sourceInMs < 0)
                    out.add(Problem.error(Kind.RANGE, w, "sourceInMs não pode ser negativo (" + c.sourceInMs + ")"));
                if (c.sourceOutMs <= c.sourceInMs)
                    out.add(Problem.error(Kind.RANGE, w, "sourceOutMs (" + c.sourceOutMs
                            + ") precisa ser maior que sourceInMs (" + c.sourceInMs + ")"));
                Long dur = realDuration.get(c.mediaId);
                if (dur != null && c.sourceOutMs > dur && !(m != null && MediaPaths.anyLength(m.path)))
                    out.add(Problem.error(Kind.RANGE, w, "sourceOutMs (" + c.sourceOutMs
                            + ") passa da duração da mídia " + c.mediaId + " (" + dur + ")"));
                checkColor(c.color, w, out);
                checkZooms(c, m, w, out);
                if (c.duck != null) {
                    if (!(c.duck > 0 && c.duck <= Project.Clip.MAX_DUCK))
                        out.add(Problem.error(Kind.RANGE, w, "duck precisa ficar acima de 0 e até 40 dB (veio " + c.duck + ")"));
                    if (t.main) out.add(Problem.error(Kind.STRUCTURE, w, "\"duck\" (abaixar enquanto alguém fala) só vale nas faixas extras: na principal está a fala"));
                    else if (m != null && MediaPaths.anyLength(m.path))
                        out.add(Problem.error(Kind.STRUCTURE, w, "imagem não tem som: tire \"duck\""));
                }
                checkVolume(c.volume, com.emgn.newzeditor.model.Decibels.MAX_VOLUME, w, out);
                if (c.voice != null) {
                    if (!Project.VoiceFx.EFFECTS.contains(c.voice.effect))
                        out.add(Problem.error(Kind.RANGE, w + ".voice", "effect \"" + c.voice.effect + "\" não existe (use " + String.join(", ", Project.VoiceFx.EFFECTS) + ")"));
                    if (!(c.voice.amount() >= 0 && c.voice.amount() <= 100))
                        out.add(Problem.error(Kind.RANGE, w + ".voice", "amount precisa ficar entre 0 e 100 (veio " + c.voice.amount + ")"));
                    if (m != null && MediaPaths.anyLength(m.path))
                        out.add(Problem.error(Kind.STRUCTURE, w, "imagem não tem som: tire \"voice\""));
                }
                if (c.speed != null) {
                    if (!(c.speed >= Project.Clip.MIN_SPEED && c.speed <= Project.Clip.MAX_SPEED))
                        out.add(Problem.error(Kind.RANGE, w, "speed precisa ficar entre 0.25 e 100 (veio " + c.speed + ")"));
                    else if (m != null && MediaPaths.isImage(m.path))
                        out.add(Problem.error(Kind.STRUCTURE, w, "imagem não tem velocidade: tire \"speed\""));
                    else if (c.speed > Project.Clip.MAX_SPEED_V15 && c.sourceSpanMs() > 0 && c.sourceSpanMs() / c.speed < 33)
                        out.add(Problem.warning(Kind.RANGE, w, "com speed " + c.speed + " o trecho dura só " + c.durationMs() + " ms na timeline (menos de um quadro): quase não aparece"));
                }
                checkTransform(c, m, w, out);
                checkFades(c, w, out);
                if (t.main && c.timelineStartMs != null)
                    out.add(Problem.error(Kind.STRUCTURE, w, "na faixa principal a posição é calculada: tire \"timelineStartMs\""));
                if (!t.main && c.timelineStartMs == null)
                    out.add(Problem.error(Kind.STRUCTURE, w, "fora da faixa principal o trecho precisa de \"timelineStartMs\""));
                if (!t.main && c.timelineStartMs != null && c.timelineStartMs < 0)
                    out.add(Problem.error(Kind.RANGE, w, "timelineStartMs não pode ser negativo (" + c.timelineStartMs + ")"));
            }
            if (!t.main) checkOverlaps(t, tw, out);
        }

        checkColor(p.color, "raiz", out);
        if (p.color != null && (p.color.transparency != 0 || p.color.blur != 0))
            out.add(Problem.error(Kind.STRUCTURE, "raiz.color", "a cor do vídeo todo não tem transparency nem blur: ponha nos trechos"));

        // Blocos
        Set<String> groupIds = new HashSet<>();
        for (int i = 0; i < p.groups.size(); i++) {
            Project.Group g = p.groups.get(i);
            String w = "groups[" + i + "] (" + g.id + ")";
            checkId(g.id, w, groupIds, out);
            if (g.id != null && p.groupClips(g.id).isEmpty())
                out.add(Problem.warning(Kind.STRUCTURE, w, "bloco vazio: nenhum trecho aponta para ele"));
        }

        // Marcadores (pedidos para a IA): não entram no vídeo; só conferem os números
        Timeline tl = new Timeline(p);
        Set<String> markerIds = new HashSet<>();
        for (int i = 0; i < p.markers.size(); i++) {
            Project.Marker m = p.markers.get(i);
            String w = "markers[" + i + "] (" + m.id + ")";
            checkId(m.id, w, markerIds, out);
            if (m.note == null || m.note.isBlank())
                out.add(Problem.error(Kind.STRUCTURE, w, "o pedido (note) está vazio"));
            if (m.atMs < 0)
                out.add(Problem.error(Kind.RANGE, w, "atMs não pode ser negativo (" + m.atMs + ")"));
            if (m.durationMs != null && m.durationMs <= 0)
                out.add(Problem.error(Kind.RANGE, w, "durationMs precisa ser maior que 0 (" + m.durationMs + ")"));
            if (m.atMs > tl.totalMs() && tl.totalMs() > 0)
                out.add(Problem.warning(Kind.RANGE, w, "o marcador está depois do fim do vídeo (" + m.atMs + " > " + tl.totalMs() + " ms)"));
        }

        checkFonts(p, out);

        // Legendas
        seen.clear();
        for (int i = 0; i < p.captions.size(); i++) {
            Project.Caption c = p.captions.get(i);
            String w = "captions[" + i + "] (" + c.id + ")";
            checkId(c.id, w, seen, out);
            if (c.text == null || c.text.isBlank())
                out.add(Problem.error(Kind.STRUCTURE, w, "texto vazio"));
            if (c.startMs < 0)
                out.add(Problem.error(Kind.RANGE, w, "startMs não pode ser negativo (" + c.startMs + ")"));
            if (c.endMs <= c.startMs)
                out.add(Problem.error(Kind.RANGE, w, "endMs (" + c.endMs + ") precisa ser maior que startMs (" + c.startMs + ")"));
            Project.Clip clip = p.clip(c.clipId);
            if (clip == null) {
                out.add(Problem.error(Kind.REFERENCE, w, "clipId \"" + c.clipId + "\" não existe em nenhuma faixa"));
                continue;
            }
            long absEnd = tl.captionEndMs(c);
            if (absEnd > tl.totalMs())
                out.add(Problem.error(Kind.RANGE, w, "termina em " + absEnd + " ms da timeline, depois do fim da montagem ("
                        + tl.totalMs() + " ms)"));
            else if (c.endMs > clip.durationMs())
                out.add(Problem.warning(Kind.RANGE, w, "continua depois do fim do trecho " + c.clipId));
        }
        return out;
    }

    private static final Pattern COLOR = Pattern.compile("^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$");

    /** Um aviso por letra que falta no computador, com os textos que a usam. */
    private static void checkFonts(Project p, List<Problem> out) {
        Map<String, List<String>> gone = new java.util.TreeMap<>();
        for (Project.Track t : p.tracks)
            for (Project.Clip c : t.clips)
                if (c.isText() && Fonts.missing(c.text.font)) gone.computeIfAbsent(c.text.font, k -> new ArrayList<>()).add(c.id);
        gone.forEach((font, ids) -> out.add(Problem.warning(Kind.MEDIA_INFO, "textos (" + ids.get(0) + ")", "a fonte \"" + font
                + "\" não está instalada neste computador: " + (ids.size() == 1 ? "o texto " + ids.get(0) + " sai" : "os textos " + String.join(", ", ids) + " saem")
                + " com a " + Fonts.DEFAULT + " (instale a fonte ou escolha outra)")));
    }

    /** Avisos de um texto que não cabe no quadro. */
    private static void checkTextFits(Project p, Project.Clip c, String w, List<Problem> out) {
        Project.Text t = c.text;
        if (t.content == null || t.content.isBlank()) return;
        double size = t.sizePct == null ? 8 : t.sizePct;
        if (!(size >= 1 && size <= 50)) return; // já é erro
        boolean sized = p.output != null && p.output.width > 0 && p.output.height > 0;
        double aspect = sized ? (double) p.output.width / p.output.height : 16 / 9.0;
        // largura do texto em fração da largura do quadro
        double part = Fonts.width(t.content, t.font, Boolean.TRUE.equals(t.bold), Boolean.TRUE.equals(t.italic), size / 100) / aspect;
        if (part > 0.98)
            out.add(Problem.warning(Kind.RANGE, w + ".text", "texto comprido (" + Math.round(part * 100) + " % da largura do vídeo): sai quebrado em mais linhas"
                    + " e, se preciso, com a letra menor (para escolher onde quebra, use \\n)"));
        double half = Math.min(part, 0.92) / 2, x = t.x == null ? 0.5 : t.x;
        if (x - half < -0.01 || x + half > 1.01)
            out.add(Problem.warning(Kind.RANGE, w + ".text", "o texto passa da borda " + (x < 0.5 ? "esquerda" : "direita") + " do vídeo: mude x ou diminua sizePct"));
    }

    /** Texto e animação de um trecho de texto. */
    private static void checkText(Project.Clip c, String w, List<Problem> out) {
        Project.Text t = c.text;
        if (t.content == null || t.content.isBlank()) out.add(Problem.error(Kind.STRUCTURE, w + ".text", "texto vazio"));
        if (t.sizePct != null && !(t.sizePct >= 1 && t.sizePct <= 50))
            out.add(Problem.error(Kind.RANGE, w + ".text", "sizePct (altura da letra em % do vídeo) precisa ficar entre 1 e 50 (veio " + t.sizePct + ")"));
        if (t.x != null && !(t.x >= 0 && t.x <= 1)) out.add(Problem.error(Kind.RANGE, w + ".text", "x precisa ficar entre 0 e 1 (veio " + t.x + ")"));
        if (t.y != null && !(t.y >= 0 && t.y <= 1)) out.add(Problem.error(Kind.RANGE, w + ".text", "y precisa ficar entre 0 e 1 (veio " + t.y + ")"));
        if (t.align != null && !Project.Text.ALIGNS.contains(t.align))
            out.add(Problem.error(Kind.STRUCTURE, w + ".text", "align precisa ser left, center ou right (veio " + t.align + ")"));
        for (String[] col : new String[][] {{"color", t.color}, {"outlineColor", t.outlineColor}, {"background", t.background}})
            if (col[1] != null && !COLOR.matcher(col[1]).matches())
                out.add(Problem.error(Kind.STRUCTURE, w + ".text", col[0] + " precisa ser uma cor #RRGGBB ou #RRGGBBAA (veio " + col[1] + ")"));
        Project.ColorCycle cc = t.colorCycle;
        if (cc != null) {
            String cw = w + ".text.colorCycle";
            if (cc.mode != null && !Project.ColorCycle.MODES.contains(cc.mode))
                out.add(Problem.error(Kind.STRUCTURE, cw, "mode precisa ser rainbow ou colors (veio " + cc.mode + ")"));
            if (cc.speed != null && !(cc.speed >= 0.1 && cc.speed <= 5))
                out.add(Problem.error(Kind.RANGE, cw, "speed (voltas por segundo) precisa ficar entre 0.1 e 5 (veio " + cc.speed + ")"));
            if (Project.ColorCycle.COLORS.equals(cc.mode) && (cc.colors == null || cc.colors.size() < 2 || cc.colors.size() > 3))
                out.add(Problem.error(Kind.STRUCTURE, cw, "no modo colors, colors precisa ter 2 ou 3 cores"));
            if (!Project.ColorCycle.COLORS.equals(cc.mode) && cc.colors != null)
                out.add(Problem.error(Kind.STRUCTURE, cw, "colors só vale com \"mode\": \"colors\""));
            if (cc.colors != null)
                for (String col : cc.colors)
                    if (col == null || !col.matches("^#[0-9a-fA-F]{6}$"))
                        out.add(Problem.error(Kind.STRUCTURE, cw, "cada cor precisa ser #RRGGBB (veio " + col + ")"));
        }
        long anims = 0;
        for (Object[] a : new Object[][] {{"animIn", c.animIn}, {"animOut", c.animOut}}) {
            Project.Anim an = (Project.Anim) a[1];
            if (an == null) continue;
            if (!Project.Anim.TYPES.contains(an.type))
                out.add(Problem.error(Kind.STRUCTURE, w + "." + a[0], "type \"" + an.type + "\" não existe (use " + String.join(", ", Project.Anim.TYPES) + ")"));
            if (an.durationMs <= 0) out.add(Problem.error(Kind.RANGE, w + "." + a[0], "durationMs precisa ser maior que 0"));
            anims += Math.max(0, an.durationMs);
        }
        if (anims > c.durationMs() && c.durationMs() > 0)
            out.add(Problem.warning(Kind.RANGE, w, "entrada + saída (" + anims + " ms) passam do tempo do texto (" + c.durationMs() + " ms)"));
    }

    /** Posição e tamanho (v8): só vídeo e imagem, dentro dos limites. */
    private static void checkTransform(Project.Clip c, Project.Media m, String w, List<Problem> out) {
        Project.Transform t = c.transform;
        if (t == null) return;
        if (m != null && Project.isAudioPath(m.path))
            out.add(Problem.error(Kind.STRUCTURE, w, "som não tem imagem: tire \"transform\""));
        if (!(t.scale >= Project.Transform.MIN_SCALE && t.scale <= Project.Transform.MAX_SCALE))
            out.add(Problem.error(Kind.RANGE, w, "transform.scale precisa ficar entre 0.05 e 10 (veio " + t.scale + ")"));
        if (!(t.x >= Project.Transform.MIN_POS && t.x <= Project.Transform.MAX_POS && t.y >= Project.Transform.MIN_POS && t.y <= Project.Transform.MAX_POS))
            out.add(Problem.error(Kind.RANGE, w, "transform.x e transform.y precisam ficar entre -0.5 e 1.5 (0.5 = meio do quadro)"));
        if (!(t.rotation >= -360 && t.rotation <= 360))
            out.add(Problem.error(Kind.RANGE, w, "transform.rotation precisa ficar entre -360 e 360 graus (veio " + t.rotation + ")"));
        if (t.corners != null) {
            boolean in = true;
            for (double v : t.corners) in &= v >= Project.Transform.MIN_CORNER && v <= Project.Transform.MAX_CORNER;
            if (!in) out.add(Problem.error(Kind.RANGE, w, "transform.corners: cada canto precisa ficar entre -1 e 2 (em fração da imagem: 0 = esquerda/em cima, 1 = direita/embaixo)"));
            else if (!Project.Transform.convex(t.corners))
                out.add(Problem.error(Kind.RANGE, w, "transform.corners: os cantos se cruzam ou dobram para dentro (ordem: em cima à esquerda, em cima à direita, embaixo à direita, embaixo à esquerda)"));
            else if (!Project.Transform.cornersOk(t.corners))
                out.add(Problem.error(Kind.RANGE, w, "transform.corners: perspectiva forte demais (aproxime os cantos)"));
        }
        if (t.crop != null && !Project.Transform.cropOk(t.crop))
            out.add(Problem.error(Kind.RANGE, w, "transform.crop: cada lado vai de 0 a 0.98 e precisa sobrar pelo menos 2 % da imagem (esquerda + direita e em cima + embaixo no máximo 0.98)"));
    }

    /** Fade de entrada e saída (v7): som e imagem de vídeo, imagem, som e texto. */
    private static void checkFades(Project.Clip c, String w, List<Problem> out) {
        if (c.fadeInMs == null && c.fadeOutMs == null) return;
        if ((c.fadeInMs != null && c.fadeInMs < 0) || (c.fadeOutMs != null && c.fadeOutMs < 0))
            out.add(Problem.error(Kind.RANGE, w, "fadeInMs e fadeOutMs não podem ser negativos"));
        else if (c.fadeIn() + c.fadeOut() > c.durationMs())
            out.add(Problem.error(Kind.RANGE, w, "fadeInMs + fadeOutMs (" + (c.fadeIn() + c.fadeOut())
                    + ") passa da duração do trecho na timeline (" + c.durationMs() + ")"));
    }

    /** Zooms do trecho (v15): dentro dos limites, na ordem e sem um em cima do outro. */
    private static void checkZooms(Project.Clip c, Project.Media m, String w, List<Problem> out) {
        if (!c.hasZooms()) return;
        if (m != null && Project.isAudioPath(m.path))
            out.add(Problem.error(Kind.STRUCTURE, w, "som não tem imagem: tire \"zooms\""));
        Project.Zoom before = null;
        for (int i = 0; i < c.zooms.size(); i++) {
            Project.Zoom z = c.zooms.get(i);
            String zw = w + ".zooms[" + i + "]";
            if (z.fromMs < 0 || z.toMs <= z.fromMs)
                out.add(Problem.error(Kind.RANGE, zw, "toMs (" + z.toMs + ") precisa ser maior que fromMs (" + z.fromMs + "), contados no arquivo original como sourceInMs"));
            if (!(z.scale > 1 && z.scale <= Project.Zoom.MAX_SCALE))
                out.add(Problem.error(Kind.RANGE, zw, "scale precisa ser maior que 1 e até 8 (veio " + z.scale + ")"));
            if (!(z.x >= 0 && z.x <= 1 && z.y >= 0 && z.y <= 1))
                out.add(Problem.error(Kind.RANGE, zw, "x e y precisam ficar entre 0 e 1 (0.5 = meio da imagem)"));
            if ((z.inMs != null && z.inMs < 0) || (z.outMs != null && z.outMs < 0))
                out.add(Problem.error(Kind.RANGE, zw, "inMs e outMs não podem ser negativos"));
            if (before != null && z.fromMs < before.toMs)
                out.add(Problem.error(Kind.RANGE, zw, "começa em " + z.fromMs + " ms, antes de o zoom anterior acabar (" + before.toMs + " ms)"));
            before = z;
        }
    }

    private static void checkColor(Project.ColorAdjust c, String w, List<Problem> out) {
        if (c == null) return;
        double[] v = {c.exposure, c.contrast, c.saturation, c.temperature, c.vibrance, c.shadows, c.highlights, c.tint};
        String[] n = {"exposure", "contrast", "saturation", "temperature", "vibrance", "shadows", "highlights", "tint"};
        for (int i = 0; i < v.length; i++)
            if (!(v[i] >= -100 && v[i] <= 100)) out.add(Problem.error(Kind.RANGE, w + ".color", n[i] + " precisa ficar entre -100 e 100 (veio " + v[i] + ")"));
        if (!(c.transparency >= 0 && c.transparency <= 100))
            out.add(Problem.error(Kind.RANGE, w + ".color", "transparency precisa ficar entre 0 e 100 (veio " + c.transparency + ")"));
        if (!(c.blur >= 0 && c.blur <= 100)) out.add(Problem.error(Kind.RANGE, w + ".color", "blur precisa ficar entre 0 e 100 (veio " + c.blur + ")"));
        if (!(c.sharpness >= 0 && c.sharpness <= 100)) out.add(Problem.error(Kind.RANGE, w + ".color", "sharpness precisa ficar entre 0 e 100 (veio " + c.sharpness + ")"));
        if (!(c.vignette >= 0 && c.vignette <= 100)) out.add(Problem.error(Kind.RANGE, w + ".color", "vignette precisa ficar entre 0 e 100 (veio " + c.vignette + ")"));
        if (!(c.sepia >= 0 && c.sepia <= 100)) out.add(Problem.error(Kind.RANGE, w + ".color", "sepia precisa ficar entre 0 e 100 (veio " + c.sepia + ")"));
        if (!(c.hue >= -180 && c.hue <= 180)) out.add(Problem.error(Kind.RANGE, w + ".color", "hue precisa ficar entre -180 e 180 (veio " + c.hue + ")"));
    }

    private static void checkVolume(Double v, double max, String where, List<Problem> out) {
        if (v != null && !(v >= 0 && v <= max))
            out.add(Problem.error(Kind.RANGE, where, "volume precisa ficar entre 0 (mudo) e " + (max == 2 ? "2 (dobro)" : "100 (+40 dB)") + "; 1 é o original (veio " + v + ")"));
    }

    /** Numa faixa extra, dois trechos não podem ocupar o mesmo tempo. */
    private static void checkOverlaps(Project.Track t, String tw, List<Problem> out) {
        List<Project.Clip> sorted = t.clips.stream().filter(c -> c.timelineStartMs != null)
                .sorted(java.util.Comparator.comparingLong(c -> c.timelineStartMs)).toList();
        for (int i = 1; i < sorted.size(); i++) {
            Project.Clip a = sorted.get(i - 1), b = sorted.get(i);
            long aEnd = a.timelineStartMs + Math.max(0, a.durationMs());
            if (b.timelineStartMs < aEnd)
                out.add(Problem.error(Kind.RANGE, tw + ".clips (" + b.id + ")", "o trecho " + b.id + " começa em " + b.timelineStartMs
                        + " ms, antes de " + a.id + " terminar (" + aEnd + " ms): na mesma faixa eles não podem se sobrepor"));
        }
    }

    private static void checkId(String id, String where, Set<String> seen, List<Problem> out) {
        if (id == null || !ID.matcher(id).matches())
            out.add(Problem.error(Kind.STRUCTURE, where, "id inválido: use letras, números, _ ou - (ex.: c1)"));
        else if (!seen.add(id))
            out.add(Problem.error(Kind.REFERENCE, where, "id repetido \"" + id + "\""));
    }
}
