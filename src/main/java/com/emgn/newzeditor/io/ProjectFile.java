package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Problem.Kind;
import com.emgn.newzeditor.model.Project;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Lê e grava o arquivo .newz.json. Nunca toca nos arquivos de mídia. */
public final class ProjectFile {

    private static final Set<String> ROOT_KEYS_V1 = Set.of("$schema", "format", "formatVersion", "timeUnit",
            "title", "createdBy", "notes", "media", "clips", "captions");
    private static final Set<String> ROOT_KEYS_V2 = Set.of("$schema", "format", "formatVersion", "timeUnit",
            "title", "createdBy", "notes", "output", "media", "tracks", "captions");
    private static final Set<String> ROOT_KEYS_V3 = Set.of("$schema", "format", "formatVersion", "timeUnit",
            "title", "createdBy", "notes", "output", "media", "tracks", "captions", "groups");
    private static final Set<String> ROOT_KEYS_V5 = Set.of("$schema", "format", "formatVersion", "timeUnit",
            "title", "createdBy", "notes", "output", "media", "tracks", "captions", "groups", "markers");
    private static final Set<String> ROOT_KEYS_V15 = new java.util.HashSet<>(ROOT_KEYS_V5);
    static { ROOT_KEYS_V15.add("color"); }
    /** v15: cor do vídeo todo, cores mais completas, zoom no trecho e música que abaixa sozinha. */
    private static final ThreadLocal<Boolean> V15 = ThreadLocal.withInitial(() -> false);
    /** v16: velocidade do trecho até 100×. */
    private static final ThreadLocal<Boolean> V16 = ThreadLocal.withInitial(() -> false);
    private static final Set<String> MARKER_KEYS = Set.of("id", "atMs", "durationMs", "note", "done", "reply");
    private static final Set<String> MARKER_KEYS_V10 = Set.of("id", "atMs", "durationMs", "note", "done", "reply", "personal");
    /** Versão do arquivo sendo lido é 10 ou mais (filtros e marcadores pessoais). */
    private static final ThreadLocal<Boolean> V10 = ThreadLocal.withInitial(() -> false);
    /** Versão do arquivo sendo lido é 11 ou mais (texto colorido). */
    private static final ThreadLocal<Boolean> V11 = ThreadLocal.withInitial(() -> false);
    /** v13: o transform aceita "crop" (recorte). */
    private static final ThreadLocal<Boolean> V13 = ThreadLocal.withInitial(() -> false);
    private static final Set<String> TRANSFORM_KEYS_V13 = Set.of("x", "y", "scale", "rotation", "flipH", "flipV", "corners", "crop");
    private static final Set<String> OUTPUT_KEYS = Set.of("width", "height", "fps");
    private static final Set<String> MEDIA_KEYS = Set.of("id", "path", "durationMs", "sizeBytes", "label");
    private static final Set<String> TRACK_KEYS = Set.of("id", "kind", "main", "label", "muted", "hidden", "locked", "volume", "clips");
    private static final Set<String> CLIP_KEYS_V1 = Set.of("id", "mediaId", "sourceInMs", "sourceOutMs", "label");
    private static final Set<String> CLIP_KEYS_V2 = Set.of("id", "mediaId", "sourceInMs", "sourceOutMs", "timelineStartMs", "volume", "label");
    private static final Set<String> CLIP_KEYS_V3 = Set.of("id", "mediaId", "sourceInMs", "sourceOutMs", "timelineStartMs", "volume", "label", "groupId");
    private static final Set<String> CLIP_KEYS_V4 = Set.of("id", "mediaId", "sourceInMs", "sourceOutMs", "timelineStartMs", "volume", "label", "groupId", "color");
    private static final Set<String> CLIP_KEYS_V6 = Set.of("id", "mediaId", "sourceInMs", "sourceOutMs", "timelineStartMs", "volume", "label", "groupId", "color", "speed");
    private static final Set<String> CLIP_KEYS_V7 = Set.of("id", "mediaId", "sourceInMs", "sourceOutMs", "timelineStartMs", "volume", "label", "groupId", "color", "speed",
            "fadeInMs", "fadeOutMs");
    private static final Set<String> CLIP_KEYS_V8 = Set.of("id", "mediaId", "sourceInMs", "sourceOutMs", "timelineStartMs", "volume", "label", "groupId", "color", "speed",
            "fadeInMs", "fadeOutMs", "transform");
    private static final Set<String> TRANSFORM_KEYS = Set.of("x", "y", "scale", "rotation", "flipH", "flipV");
    private static final Set<String> TRANSFORM_KEYS_V9 = Set.of("x", "y", "scale", "rotation", "flipH", "flipV", "corners");
    /** v9: mesmas chaves do trecho, mas o transform aceita "corners" (comparado pela identidade do conjunto). */
    private static final Set<String> CLIP_KEYS_V9 = new java.util.HashSet<>(CLIP_KEYS_V8);
    /** v12: "unlinked" (áudio separado que não anda mais junto com o vídeo). */
    private static final Set<String> CLIP_KEYS_V12 = new java.util.HashSet<>(CLIP_KEYS_V8);
    static { CLIP_KEYS_V12.add("unlinked"); }
    /** v14: "voice" (efeito no som) e volume do trecho até +40 dB. */
    private static final Set<String> CLIP_KEYS_V14 = new java.util.HashSet<>(CLIP_KEYS_V12);
    static { CLIP_KEYS_V14.add("voice"); }
    private static final Set<String> CLIP_KEYS_V15 = new java.util.HashSet<>(CLIP_KEYS_V14);
    static { CLIP_KEYS_V15.addAll(Set.of("skipVideoColor", "zooms", "duck")); }
    private static final Set<String> ZOOM_KEYS = Set.of("fromMs", "toMs", "scale", "x", "y", "inMs", "outMs");
    private static final Set<String> VOICE_KEYS = Set.of("effect", "amount");
    private static final Set<String> COLOR_KEYS = Set.of("exposure", "contrast", "saturation", "temperature", "transparency");
    private static final Set<String> COLOR_KEYS_V10 = Set.of("exposure", "contrast", "saturation", "temperature", "transparency", "blur", "sepia", "hue");
    private static final Set<String> COLOR_KEYS_V15 = new java.util.HashSet<>(COLOR_KEYS_V10);
    static { COLOR_KEYS_V15.addAll(Set.of("vibrance", "shadows", "highlights", "tint", "sharpness", "vignette")); }
    /** Nomes que o editor punha sozinho nas faixas (até a v3); na v4 as faixas não têm tipo nem nome automático. */
    private static final Set<String> AUTO_TRACK_LABELS = Set.of("Vídeo por cima", "Texto", "Áudio", "Música",
            "Overlay video", "Text", "Audio", "Music", "Video superpuesto");
    /** Trecho da faixa de texto (v3): sem mídia; tem durationMs e o texto. */
    private static final Set<String> TEXT_CLIP_KEYS = Set.of("id", "timelineStartMs", "durationMs", "text", "animIn", "animOut", "groupId", "label");
    private static final Set<String> TEXT_CLIP_KEYS_V7 = Set.of("id", "timelineStartMs", "durationMs", "text", "animIn", "animOut", "groupId", "label", "fadeInMs", "fadeOutMs");
    private static final Set<String> TEXT_KEYS = Set.of("content", "font", "sizePct", "color", "bold", "italic", "x", "y", "align", "outlineColor", "background");
    private static final Set<String> TEXT_KEYS_V11 = Set.of("content", "font", "sizePct", "color", "bold", "italic", "x", "y", "align", "outlineColor", "background", "colorCycle");
    private static final Set<String> CYCLE_KEYS = Set.of("mode", "colors", "speed", "perLetter");
    private static final Set<String> ANIM_KEYS = Set.of("type", "durationMs");
    private static final Set<String> GROUP_KEYS = Set.of("id", "label");
    private static final Set<String> CAPTION_KEYS = Set.of("id", "clipId", "startMs", "endMs", "text");

    private ProjectFile() {}

    /** Resultado da leitura. project é null se o arquivo não pôde ser entendido. */
    public record Loaded(Path file, Project project, List<Problem> problems) {
        public Path dir() { return file.toAbsolutePath().getParent(); }
        public boolean hasErrors() { return problems.stream().anyMatch(Problem::isError); }
    }

    public static Loaded read(Path file, MediaProbe probe) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        if (text.startsWith("﻿")) text = text.substring(1);
        List<Problem> problems = new ArrayList<>();
        Project project = parse(text, problems);
        if (project != null) problems.addAll(ProjectValidator.validate(project, file.toAbsolutePath().getParent(), probe));
        return new Loaded(file, project, problems);
    }

    /** Converte texto JSON em projeto, anotando problemas de estrutura. */
    public static Project parse(String text, List<Problem> problems) {
        JsonElement rootEl;
        try {
            JsonReader reader = new JsonReader(new StringReader(text));
            reader.setStrictness(Strictness.STRICT);
            rootEl = new Gson().getAdapter(JsonElement.class).read(reader);
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new JsonParseException("texto sobrando depois do JSON");
        } catch (JsonParseException | IOException | IllegalStateException e) {
            problems.add(Problem.error(Kind.JSON, "", "JSON inválido: " + e.getMessage()));
            return null;
        }
        if (!rootEl.isJsonObject()) {
            problems.add(Problem.error(Kind.JSON, "", "a raiz precisa ser um objeto { ... }"));
            return null;
        }
        JsonObject root = rootEl.getAsJsonObject();
        Fields f = new Fields(problems);

        String format = f.str(root, "format", "raiz", true);
        Long version = f.integer(root, "formatVersion", "raiz", true);
        String unit = f.str(root, "timeUnit", "raiz", true);
        if (format != null && !Project.FORMAT.equals(format))
            problems.add(Problem.error(Kind.STRUCTURE, "raiz", "format deve ser \"" + Project.FORMAT + "\""));
        if (version != null && (version < 1 || version > Project.FORMAT_VERSION)) {
            problems.add(Problem.error(Kind.STRUCTURE, "raiz", "formatVersion " + version
                    + " não é suportado por este editor (ele entende as versões 1 a " + Project.FORMAT_VERSION + ")"));
            return null;
        }
        boolean v1 = version != null && version == 1;
        boolean v3 = version != null && version >= 3;
        boolean v4 = version != null && version >= 4;
        boolean v5 = version != null && version >= 5;
        boolean v6 = version != null && version >= 6;
        boolean v7 = version != null && version >= 7;
        boolean v8 = version != null && version >= 8;
        boolean v9 = version != null && version >= 9;
        boolean v12 = version != null && version >= 12;
        boolean v14 = version != null && version >= 14;
        V10.set(version != null && version >= 10);
        V11.set(version != null && version >= 11);
        V13.set(version != null && version >= 13);
        V15.set(version != null && version >= 15);
        V16.set(version != null && version >= 16);
        f.unknown(root, v1 ? ROOT_KEYS_V1 : V15.get() ? ROOT_KEYS_V15 : v5 ? ROOT_KEYS_V5 : v3 ? ROOT_KEYS_V3 : ROOT_KEYS_V2, "raiz");
        if (unit != null && !Project.TIME_UNIT.equals(unit))
            problems.add(Problem.error(Kind.STRUCTURE, "raiz", "timeUnit deve ser \"ms\" (milissegundos inteiros)"));

        Project p = new Project();
        p.title = f.str(root, "title", "raiz", false);
        p.createdBy = f.str(root, "createdBy", "raiz", false);
        p.notes = f.str(root, "notes", "raiz", false);
        if (V15.get()) p.color = readColor(f, root, "raiz");

        JsonArray media = f.array(root, "media");
        for (int i = 0; media != null && i < media.size(); i++) {
            String w = "media[" + i + "]";
            JsonObject o = f.object(media.get(i), w);
            if (o == null) continue;
            Project.Media m = new Project.Media();
            m.id = f.str(o, "id", w, true);
            w = label(w, m.id);
            f.unknown(o, MEDIA_KEYS, w);
            m.path = f.str(o, "path", w, true);
            m.durationMs = f.integer(o, "durationMs", w, false);
            m.sizeBytes = f.integer(o, "sizeBytes", w, false);
            m.label = f.str(o, "label", w, false);
            if (m.id != null && m.path != null) p.media.add(m);
        }

        if (v1) {
            readClips(f, f.array(root, "clips"), "clips", CLIP_KEYS_V1, p.clips, ClipMode.MEDIA);
        } else {
            JsonElement outEl = root.get("output");
            if (outEl != null && !outEl.isJsonNull()) {
                JsonObject o = f.object(outEl, "output");
                if (o != null) {
                    f.unknown(o, OUTPUT_KEYS, "output");
                    Long w = f.integer(o, "width", "output", true);
                    Long h = f.integer(o, "height", "output", true);
                    Double fps = f.number(o, "fps", "output", true);
                    if (w != null && h != null && fps != null) {
                        p.output = new Project.Output();
                        p.output.width = (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, w));
                        p.output.height = (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, h));
                        p.output.fps = fps;
                    }
                }
            }
            p.tracks.clear();
            boolean hasMain = false;
            JsonArray tracks = f.array(root, "tracks");
            for (int i = 0; tracks != null && i < tracks.size(); i++) {
                String w = "tracks[" + i + "]";
                JsonObject o = f.object(tracks.get(i), w);
                if (o == null) continue;
                String id = f.str(o, "id", w, true);
                w = label(w, id);
                f.unknown(o, TRACK_KEYS, w);
                Boolean isMain = f.bool(o, "main", w);
                boolean main = Boolean.TRUE.equals(isMain);
                if (main && hasMain) {
                    problems.add(Problem.error(Kind.STRUCTURE, w, "só uma faixa pode ter \"main\": true"));
                    main = false;
                }
                Project.Track t = main ? p.main : new Project.Track();
                if (main) hasMain = true;
                t.id = id == null ? "faixa" + (i + 1) : id;
                t.main = main;
                String kind = f.str(o, "kind", w, true);
                t.kind = kind == null ? Project.TrackKind.VIDEO : Project.TrackKind.of(kind);
                if (kind != null && t.kind == null) {
                    problems.add(Problem.error(Kind.STRUCTURE, w, "kind \"" + kind + "\" não existe (use \"video\" na principal e \"any\" nas outras)"));
                    t.kind = Project.TrackKind.VIDEO;
                }
                if (t.kind == Project.TrackKind.TEXT && !v3)
                    problems.add(Problem.error(Kind.STRUCTURE, w, "faixa de texto precisa de \"formatVersion\": 3"));
                if (v4 && main && t.kind != Project.TrackKind.VIDEO)
                    problems.add(Problem.error(Kind.STRUCTURE, w, "a faixa principal é \"kind\": \"video\""));
                if (v4 && !main && t.kind != Project.TrackKind.ANY)
                    problems.add(Problem.error(Kind.STRUCTURE, w, "na versão 4 as faixas extras são livres: use \"kind\": \"any\""));
                if (!v4 && t.kind == Project.TrackKind.ANY)
                    problems.add(Problem.error(Kind.STRUCTURE, w, "faixa \"any\" precisa de \"formatVersion\": 4"));
                t.label = f.str(o, "label", w, false);
                t.muted = Boolean.TRUE.equals(f.bool(o, "muted", w));
                t.hidden = Boolean.TRUE.equals(f.bool(o, "hidden", w));
                t.locked = Boolean.TRUE.equals(f.bool(o, "locked", w));
                t.volume = f.number(o, "volume", w, false);
                if (v4) readClips(f, f.array(o, "clips", w), w + ".clips", V15.get() ? CLIP_KEYS_V15 : v14 ? CLIP_KEYS_V14 : v12 ? CLIP_KEYS_V12 : v9 ? CLIP_KEYS_V9 : v8 ? CLIP_KEYS_V8 : v7 ? CLIP_KEYS_V7 : v6 ? CLIP_KEYS_V6 : CLIP_KEYS_V4, t.clips, main ? ClipMode.MEDIA : ClipMode.MIXED);
                else {
                    boolean textTrack = t.kind == Project.TrackKind.TEXT;
                    readClips(f, f.array(o, "clips", w), w + ".clips", textTrack ? TEXT_CLIP_KEYS : v3 ? CLIP_KEYS_V3 : CLIP_KEYS_V2, t.clips,
                            textTrack ? ClipMode.TEXT : ClipMode.MEDIA);
                }
                p.tracks.add(t);
            }
            if (!hasMain) {
                if (tracks != null)
                    problems.add(Problem.error(Kind.STRUCTURE, "tracks", "falta a faixa principal: uma faixa de vídeo com \"main\": true"));
                p.tracks.add(0, p.main);
            }
            if (!v4) upgradeTracks(p);
        }

        if (v3 && root.has("groups")) {
            JsonArray groups = f.array(root, "groups");
            for (int i = 0; groups != null && i < groups.size(); i++) {
                String w = "groups[" + i + "]";
                JsonObject o = f.object(groups.get(i), w);
                if (o == null) continue;
                Project.Group g = new Project.Group();
                g.id = f.str(o, "id", w, true);
                w = label(w, g.id);
                f.unknown(o, GROUP_KEYS, w);
                g.label = f.str(o, "label", w, false);
                if (g.id != null) p.groups.add(g);
            }
        }

        if (v5 && root.has("markers")) {
            JsonArray markers = f.array(root, "markers");
            for (int i = 0; markers != null && i < markers.size(); i++) {
                String w = "markers[" + i + "]";
                JsonObject o = f.object(markers.get(i), w);
                if (o == null) continue;
                Project.Marker m = new Project.Marker();
                m.id = f.str(o, "id", w, true);
                w = label(w, m.id);
                f.unknown(o, V10.get() ? MARKER_KEYS_V10 : MARKER_KEYS, w);
                Long at = f.integer(o, "atMs", w, true);
                m.durationMs = f.integer(o, "durationMs", w, false);
                m.note = f.str(o, "note", w, true);
                m.done = Boolean.TRUE.equals(f.bool(o, "done", w));
                m.reply = f.str(o, "reply", w, false);
                if (V10.get()) m.personal = Boolean.TRUE.equals(f.bool(o, "personal", w));
                if (m.id != null && at != null && m.note != null) {
                    m.atMs = at;
                    p.markers.add(m);
                }
            }
        }

        JsonArray captions = f.array(root, "captions");
        for (int i = 0; captions != null && i < captions.size(); i++) {
            String w = "captions[" + i + "]";
            JsonObject o = f.object(captions.get(i), w);
            if (o == null) continue;
            Project.Caption c = new Project.Caption();
            c.id = f.str(o, "id", w, true);
            w = label(w, c.id);
            f.unknown(o, CAPTION_KEYS, w);
            c.clipId = f.str(o, "clipId", w, true);
            Long s = f.integer(o, "startMs", w, true);
            Long e = f.integer(o, "endMs", w, true);
            c.text = f.str(o, "text", w, true);
            if (c.id != null && c.clipId != null && s != null && e != null && c.text != null) {
                c.startMs = s;
                c.endMs = e;
                p.captions.add(c);
            }
        }
        return p;
    }

    private enum ClipMode { MEDIA, TEXT, MIXED }

    /**
     * Até a v3 as faixas tinham tipo (vídeo, áudio, texto). Na memória o editor usa sempre faixas livres (v4):
     * áudios vão para baixo da principal, vídeos e textos para cima (textos por cima dos vídeos), sem os nomes automáticos.
     */
    static void upgradeTracks(Project p) {
        List<Project.Track> audio = new ArrayList<>(), video = new ArrayList<>(), text = new ArrayList<>();
        for (Project.Track t : p.tracks) {
            if (t.main) continue;
            (t.kind == Project.TrackKind.AUDIO ? audio : t.kind == Project.TrackKind.TEXT ? text : video).add(t);
            t.kind = Project.TrackKind.ANY;
            if (t.label != null && AUTO_TRACK_LABELS.contains(t.label.trim())) t.label = null;
        }
        java.util.Collections.reverse(audio); // na tela a lista aparece de trás para frente
        p.tracks.clear();
        p.tracks.addAll(audio);
        p.tracks.add(p.main);
        p.tracks.addAll(video);
        p.tracks.addAll(text);
    }

    private static void readClips(Fields f, JsonArray clips, String prefix, Set<String> keys, List<Project.Clip> into, ClipMode mode) {
        Set<String> mediaKeys = keys;
        for (int i = 0; clips != null && i < clips.size(); i++) {
            String w = prefix + "[" + i + "]";
            JsonObject o = f.object(clips.get(i), w);
            if (o == null) continue;
            Project.Clip c = new Project.Clip();
            c.id = f.str(o, "id", w, true);
            w = label(w, c.id);
            boolean textClip = mode == ClipMode.TEXT || (mode == ClipMode.MIXED && o.has("text"));
            if (mode == ClipMode.MIXED) keys = textClip ? (mediaKeys.contains("fadeInMs") ? TEXT_CLIP_KEYS_V7 : TEXT_CLIP_KEYS) : mediaKeys; // faixa livre: cada item diz o que é
            f.unknown(o, keys, w);
            if (keys.contains("groupId")) c.groupId = f.str(o, "groupId", w, false);
            if (textClip) {
                // trecho de texto: sem mídia; no modelo, sourceInMs = 0 e sourceOutMs = durationMs
                c.timelineStartMs = f.integer(o, "timelineStartMs", w, false);
                Long dur = f.integer(o, "durationMs", w, true);
                c.label = f.str(o, "label", w, false);
                JsonElement te = o.get("text");
                if (te == null) f.problems().add(Problem.error(Kind.STRUCTURE, w, "falta o objeto \"text\""));
                else c.text = readText(f, f.object(te, w + ".text"), w + ".text");
                c.animIn = readAnim(f, o, "animIn", w);
                c.animOut = readAnim(f, o, "animOut", w);
                if (keys.contains("fadeInMs")) { c.fadeInMs = f.integer(o, "fadeInMs", w, false); c.fadeOutMs = f.integer(o, "fadeOutMs", w, false); }
                if (c.id != null && dur != null && c.text != null) {
                    c.sourceInMs = 0;
                    c.sourceOutMs = dur;
                    into.add(c);
                }
                continue;
            }
            c.mediaId = f.str(o, "mediaId", w, true);
            Long in = f.integer(o, "sourceInMs", w, true);
            Long out = f.integer(o, "sourceOutMs", w, true);
            if (keys.contains("timelineStartMs")) {
                c.timelineStartMs = f.integer(o, "timelineStartMs", w, false);
                c.volume = f.number(o, "volume", w, false);
                if (!keys.contains("voice") && c.volume != null && c.volume > 2)
                    f.problems().add(Problem.error(Kind.RANGE, w, "volume precisa ficar entre 0 (mudo) e 2 (dobro) até a versão 13; para mais (até 100 = +40 dB), use \"formatVersion\": 14 (veio " + c.volume + ")"));
            }
            if (keys.contains("voice")) c.voice = readVoice(f, o, w);
            if (keys.contains("color")) c.color = readColor(f, o, w);
            if (keys.contains("transform")) c.transform = readTransform(f, o, w, keys == CLIP_KEYS_V9 || keys.contains("unlinked"));
            if (keys.contains("unlinked") && Boolean.TRUE.equals(f.bool(o, "unlinked", w))) c.unlinked = true;
            if (keys.contains("zooms")) {
                if (Boolean.TRUE.equals(f.bool(o, "skipVideoColor", w))) c.skipVideoColor = true;
                c.zooms = readZooms(f, o, w);
                c.duck = f.number(o, "duck", w, false);
            }
            if (keys.contains("speed")) {
                c.speed = f.number(o, "speed", w, false);
                if (!V16.get() && c.speed != null && c.speed > Project.Clip.MAX_SPEED_V15)
                    f.problems().add(Problem.error(Kind.RANGE, w, "speed precisa ficar entre 0.25 e 4 até a versão 15; para mais (até 100), use \"formatVersion\": 16 (veio " + c.speed + ")"));
            }
            if (keys.contains("fadeInMs")) { c.fadeInMs = f.integer(o, "fadeInMs", w, false); c.fadeOutMs = f.integer(o, "fadeOutMs", w, false); }
            c.label = f.str(o, "label", w, false);
            if (c.id != null && c.mediaId != null && in != null && out != null) {
                c.sourceInMs = in;
                c.sourceOutMs = out;
                into.add(c);
            }
        }
    }

    private static Project.VoiceFx readVoice(Fields f, JsonObject clip, String w) {
        JsonElement e = clip.get("voice");
        if (e == null || e.isJsonNull()) return null;
        JsonObject o = f.object(e, w + ".voice");
        if (o == null) return null;
        f.unknown(o, VOICE_KEYS, w + ".voice");
        String effect = f.str(o, "effect", w + ".voice", true);
        return effect == null ? null : new Project.VoiceFx(effect, f.number(o, "amount", w + ".voice", false));
    }

    /** Os zooms do trecho (v15), na ordem do tempo. */
    private static List<Project.Zoom> readZooms(Fields f, JsonObject clip, String w) {
        if (!clip.has("zooms") || clip.get("zooms").isJsonNull()) return null;
        JsonArray a = f.array(clip, "zooms", w);
        List<Project.Zoom> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.size(); i++) {
            String zw = w + ".zooms[" + i + "]";
            JsonObject o = f.object(a.get(i), zw);
            if (o == null) continue;
            f.unknown(o, ZOOM_KEYS, zw);
            Project.Zoom z = new Project.Zoom();
            Long from = f.integer(o, "fromMs", zw, true), to = f.integer(o, "toMs", zw, true);
            Double v;
            if ((v = f.number(o, "scale", zw, true)) != null) z.scale = v;
            if ((v = f.number(o, "x", zw, false)) != null) z.x = v;
            if ((v = f.number(o, "y", zw, false)) != null) z.y = v;
            z.inMs = f.integer(o, "inMs", zw, false);
            z.outMs = f.integer(o, "outMs", zw, false);
            if (from == null || to == null) continue;
            z.fromMs = from;
            z.toMs = to;
            out.add(z);
        }
        out.sort(java.util.Comparator.comparingLong(z -> z.fromMs));
        return out.isEmpty() ? null : out;
    }

    private static JsonArray writeZooms(List<Project.Zoom> zooms) {
        JsonArray a = new JsonArray();
        for (Project.Zoom z : zooms) {
            JsonObject o = new JsonObject();
            o.addProperty("fromMs", z.fromMs);
            o.addProperty("toMs", z.toMs);
            o.addProperty("scale", z.scale);
            if (z.x != 0.5) o.addProperty("x", z.x);
            if (z.y != 0.5) o.addProperty("y", z.y);
            if (z.inMs != null) o.addProperty("inMs", z.inMs);
            if (z.outMs != null) o.addProperty("outMs", z.outMs);
            a.add(o);
        }
        return a;
    }

    private static Project.ColorAdjust readColor(Fields f, JsonObject clip, String w) {
        JsonElement e = clip.get("color");
        if (e == null || e.isJsonNull()) return null;
        String cw = w + ".color";
        JsonObject o = f.object(e, cw);
        if (o == null) return null;
        f.unknown(o, V15.get() ? COLOR_KEYS_V15 : V10.get() ? COLOR_KEYS_V10 : COLOR_KEYS, cw);
        Project.ColorAdjust c = new Project.ColorAdjust();
        Double v;
        if ((v = f.number(o, "exposure", cw, false)) != null) c.exposure = v;
        if ((v = f.number(o, "contrast", cw, false)) != null) c.contrast = v;
        if ((v = f.number(o, "saturation", cw, false)) != null) c.saturation = v;
        if ((v = f.number(o, "temperature", cw, false)) != null) c.temperature = v;
        if ((v = f.number(o, "transparency", cw, false)) != null) c.transparency = v;
        if (V10.get()) {
            if ((v = f.number(o, "blur", cw, false)) != null) c.blur = v;
            if ((v = f.number(o, "sepia", cw, false)) != null) c.sepia = v;
            if ((v = f.number(o, "hue", cw, false)) != null) c.hue = v;
        }
        if (V15.get()) {
            if ((v = f.number(o, "vibrance", cw, false)) != null) c.vibrance = v;
            if ((v = f.number(o, "shadows", cw, false)) != null) c.shadows = v;
            if ((v = f.number(o, "highlights", cw, false)) != null) c.highlights = v;
            if ((v = f.number(o, "tint", cw, false)) != null) c.tint = v;
            if ((v = f.number(o, "sharpness", cw, false)) != null) c.sharpness = v;
            if ((v = f.number(o, "vignette", cw, false)) != null) c.vignette = v;
        }
        return c;
    }

    /** Posição e tamanho (v8); campos que faltam valem o padrão (meio, inteira, sem giro). */
    private static Project.Transform readTransform(Fields f, JsonObject clip, String w, boolean v9) {
        JsonElement e = clip.get("transform");
        if (e == null || e.isJsonNull()) return null;
        String tw = w + ".transform";
        JsonObject o = f.object(e, tw);
        if (o == null) return null;
        f.unknown(o, V13.get() ? TRANSFORM_KEYS_V13 : v9 ? TRANSFORM_KEYS_V9 : TRANSFORM_KEYS, tw);
        Project.Transform t = new Project.Transform();
        Double v;
        if ((v = f.number(o, "x", tw, false)) != null) t.x = v;
        if ((v = f.number(o, "y", tw, false)) != null) t.y = v;
        if ((v = f.number(o, "scale", tw, false)) != null) t.scale = v;
        if ((v = f.number(o, "rotation", tw, false)) != null) t.rotation = v;
        Boolean b;
        if ((b = f.bool(o, "flipH", tw)) != null) t.flipH = b;
        if ((b = f.bool(o, "flipV", tw)) != null) t.flipV = b;
        if (v9 && o.has("corners")) t.corners = readCorners(f, o.get("corners"), tw + ".corners");
        if (V13.get() && o.has("crop")) t.crop = readCrop(f, o.get("crop"), tw + ".crop");
        return t;
    }

    /** [esquerda, em cima, direita, embaixo]: quanto tirar de cada lado, em fração da imagem (v13). */
    private static double[] readCrop(Fields f, JsonElement e, String w) {
        if (e == null || e.isJsonNull()) return null;
        String err = "precisa ser uma lista de 4 números [esquerda, em cima, direita, embaixo] (quanto tirar de cada lado, de 0 a 0,98)";
        if (!e.isJsonArray() || e.getAsJsonArray().size() != 4) { f.error(w, err); return null; }
        double[] c = new double[4];
        for (int i = 0; i < 4; i++) {
            JsonElement n = e.getAsJsonArray().get(i);
            if (!n.isJsonPrimitive() || !n.getAsJsonPrimitive().isNumber()) { f.error(w, err); return null; }
            c[i] = n.getAsDouble();
        }
        return c;
    }

    /** [[x, y], [x, y], [x, y], [x, y]]: os 4 cantos (v9). */
    private static double[] readCorners(Fields f, JsonElement e, String w) {
        if (e == null || e.isJsonNull()) return null;
        String err = "precisa ser uma lista de 4 cantos [x, y] (em cima à esquerda, em cima à direita, embaixo à direita, embaixo à esquerda)";
        if (!e.isJsonArray() || e.getAsJsonArray().size() != 4) { f.error(w, err); return null; }
        double[] c = new double[8];
        for (int i = 0; i < 4; i++) {
            JsonElement p = e.getAsJsonArray().get(i);
            if (!p.isJsonArray() || p.getAsJsonArray().size() != 2) { f.error(w, err); return null; }
            for (int k = 0; k < 2; k++) {
                JsonElement n = p.getAsJsonArray().get(k);
                if (!n.isJsonPrimitive() || !n.getAsJsonPrimitive().isNumber()) { f.error(w, err); return null; }
                c[2 * i + k] = n.getAsDouble();
            }
        }
        return c;
    }

    private static JsonObject writeTransform(Project.Transform t) {
        JsonObject o = new JsonObject();
        if (Math.abs(t.x - 0.5) > 1e-9) o.addProperty("x", round(t.x, 4));
        if (Math.abs(t.y - 0.5) > 1e-9) o.addProperty("y", round(t.y, 4));
        if (Math.abs(t.scale - 1) > 1e-9) o.addProperty("scale", round(t.scale, 4));
        if (Math.abs(t.rotation) > 1e-9) o.addProperty("rotation", round(t.rotation, 2));
        if (t.flipH) o.addProperty("flipH", true);
        if (t.flipV) o.addProperty("flipV", true);
        if (t.hasCorners()) {
            JsonArray a = new JsonArray();
            for (int i = 0; i < 4; i++) {
                JsonArray p = new JsonArray();
                p.add(round(t.cx(i), 4));
                p.add(round(t.cy(i), 4));
                a.add(p);
            }
            o.add("corners", a);
        }
        if (t.hasCrop()) {
            JsonArray a = new JsonArray();
            for (double v : t.crop) a.add(round(v, 4));
            o.add("crop", a);
        }
        return o;
    }

    private static double round(double v, int places) {
        double k = Math.pow(10, places);
        return Math.round(v * k) / k;
    }

    /** O "color" deste objeto, com os campos da versão atual (null = não tem, ou tem algo errado). */
    static Project.ColorAdjust colorFrom(JsonObject o) {
        List<Problem> problems = new ArrayList<>();
        boolean v10 = V10.get(), v15 = V15.get();
        V10.set(true);
        V15.set(true);
        try {
            Project.ColorAdjust c = readColor(new Fields(problems), o, "color");
            return problems.isEmpty() ? c : null;
        } finally {
            V10.set(v10);
            V15.set(v15);
        }
    }

    static JsonObject colorTo(Project.ColorAdjust c) { return writeColor(c); }

    private static JsonObject writeColor(Project.ColorAdjust c) {
        JsonObject o = new JsonObject();
        if (c.exposure != 0) o.addProperty("exposure", c.exposure);
        if (c.contrast != 0) o.addProperty("contrast", c.contrast);
        if (c.saturation != 0) o.addProperty("saturation", c.saturation);
        if (c.temperature != 0) o.addProperty("temperature", c.temperature);
        if (c.transparency != 0) o.addProperty("transparency", c.transparency);
        if (c.blur != 0) o.addProperty("blur", c.blur);
        if (c.sepia != 0) o.addProperty("sepia", c.sepia);
        if (c.hue != 0) o.addProperty("hue", c.hue);
        if (c.vibrance != 0) o.addProperty("vibrance", c.vibrance);
        if (c.shadows != 0) o.addProperty("shadows", c.shadows);
        if (c.highlights != 0) o.addProperty("highlights", c.highlights);
        if (c.tint != 0) o.addProperty("tint", c.tint);
        if (c.sharpness != 0) o.addProperty("sharpness", c.sharpness);
        if (c.vignette != 0) o.addProperty("vignette", c.vignette);
        return o;
    }

    private static Project.Text readText(Fields f, JsonObject o, String w) {
        if (o == null) return null;
        f.unknown(o, V11.get() ? TEXT_KEYS_V11 : TEXT_KEYS, w);
        Project.Text t = new Project.Text();
        t.content = f.str(o, "content", w, true);
        t.font = f.str(o, "font", w, false);
        t.sizePct = f.number(o, "sizePct", w, false);
        t.color = f.str(o, "color", w, false);
        t.bold = f.bool(o, "bold", w);
        t.italic = f.bool(o, "italic", w);
        t.x = f.number(o, "x", w, false);
        t.y = f.number(o, "y", w, false);
        t.align = f.str(o, "align", w, false);
        t.outlineColor = f.str(o, "outlineColor", w, false);
        t.background = f.str(o, "background", w, false);
        if (V11.get() && o.has("colorCycle") && !o.get("colorCycle").isJsonNull()) t.colorCycle = readCycle(f, f.object(o.get("colorCycle"), w + ".colorCycle"), w + ".colorCycle");
        return t.content == null ? null : t;
    }

    private static Project.ColorCycle readCycle(Fields f, JsonObject o, String w) {
        if (o == null) return null;
        f.unknown(o, CYCLE_KEYS, w);
        Project.ColorCycle c = new Project.ColorCycle();
        c.mode = f.str(o, "mode", w, false);
        c.speed = f.number(o, "speed", w, false);
        c.perLetter = f.bool(o, "perLetter", w);
        if (o.has("colors") && !o.get("colors").isJsonNull()) {
            if (!o.get("colors").isJsonArray()) f.error(w + ".colors", "colors precisa ser uma lista de cores");
            else {
                c.colors = new ArrayList<>();
                for (JsonElement e : o.getAsJsonArray("colors")) {
                    if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) c.colors.add(e.getAsString());
                    else f.error(w + ".colors", "cada cor precisa ser um texto \"#RRGGBB\"");
                }
            }
        }
        return c;
    }

    private static Project.Anim readAnim(Fields f, JsonObject clip, String key, String w) {
        JsonElement e = clip.get(key);
        if (e == null || e.isJsonNull()) return null;
        String aw = w + "." + key;
        JsonObject o = f.object(e, aw);
        if (o == null) return null;
        f.unknown(o, ANIM_KEYS, aw);
        Project.Anim a = new Project.Anim();
        a.type = f.str(o, "type", aw, true);
        Long d = f.integer(o, "durationMs", aw, true);
        if (a.type == null || d == null) return null;
        a.durationMs = d;
        return a;
    }

    private static JsonObject writeText(Project.Text t) {
        JsonObject o = new JsonObject();
        o.addProperty("content", t.content);
        if (t.font != null) o.addProperty("font", t.font);
        if (t.sizePct != null) o.addProperty("sizePct", t.sizePct);
        if (t.color != null) o.addProperty("color", t.color);
        if (t.bold != null) o.addProperty("bold", t.bold);
        if (t.italic != null) o.addProperty("italic", t.italic);
        if (t.x != null) o.addProperty("x", t.x);
        if (t.y != null) o.addProperty("y", t.y);
        if (t.align != null) o.addProperty("align", t.align);
        if (t.outlineColor != null) o.addProperty("outlineColor", t.outlineColor);
        if (t.background != null) o.addProperty("background", t.background);
        if (t.colorCycle != null) {
            JsonObject cc = new JsonObject();
            if (t.colorCycle.mode != null) cc.addProperty("mode", t.colorCycle.mode);
            if (t.colorCycle.colors != null) {
                JsonArray a = new JsonArray();
                for (String col : t.colorCycle.colors) a.add(col);
                cc.add("colors", a);
            }
            if (t.colorCycle.speed != null) cc.addProperty("speed", t.colorCycle.speed);
            if (t.colorCycle.perLetter != null) cc.addProperty("perLetter", t.colorCycle.perLetter);
            o.add("colorCycle", cc);
        }
        return o;
    }

    private static JsonObject writeAnim(
Project.Anim a) {
        JsonObject o = new JsonObject();
        o.addProperty("type", a.type);
        o.addProperty("durationMs", a.durationMs);
        return o;
    }

    /** Versão escrita no arquivo (1, 2…), ou -1 se não deu para ler. */
    public static int versionOf(String text) {
        try {
            JsonElement e = com.google.gson.JsonParser.parseString(text.startsWith("﻿") ? text.substring(1) : text);
            JsonElement v = e.isJsonObject() ? e.getAsJsonObject().get("formatVersion") : null;
            return v != null && v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber() ? v.getAsInt() : -1;
        } catch (RuntimeException ex) {
            return -1;
        }
    }

    private static String label(String where, String id) {
        return id == null ? where : where + " (" + id + ")";
    }

    // ---------- gravação ----------

    /**
     * Valida e grava. Erros de corte, legenda ou referência impedem a gravação.
     * Mídia não encontrada ou que não dá para ler não impede (ela pode ser trocada depois).
     * @return os problemas encontrados; se algum for erro bloqueante, nada foi gravado.
     */
    public static List<Problem> save(Project project, Path file, MediaProbe probe) throws IOException {
        Path dir = file.toAbsolutePath().getParent();
        List<Problem> problems = ProjectValidator.validate(project, dir, probe);
        boolean blocking = problems.stream().anyMatch(Problem::blocksSave);
        if (blocking) return problems;

        String json = toJson(project);
        try {
            backupOldVersion(file);
        } catch (IOException e) {
            throw DiskSpace.explain(e, dir, json.length());
        }
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) { // o projeto do disco continua inteiro; a metade nova sai
            try { Files.deleteIfExists(tmp); } catch (IOException ignored) { }
            throw DiskSpace.explain(e, dir, json.length());
        }
        return problems;
    }

    /** Antes de gravar por cima de um arquivo de versão antiga, guarda o original como projeto.newz.json.v1.bak (uma vez). */
    static void backupOldVersion(Path file) throws IOException {
        if (!Files.isRegularFile(file)) return;
        int v = versionOf(Files.readString(file, StandardCharsets.UTF_8));
        if (v < 1 || v >= Project.FORMAT_VERSION) return;
        Path bak = backupPath(file, v);
        if (Files.exists(bak)) return;
        try {
            Files.copy(file, bak);
        } catch (IOException e) { // pela metade não serve de volta, e impediria a certa
            try { Files.deleteIfExists(bak); } catch (IOException ignored) { }
            throw e;
        }
    }

    public static Path backupPath(Path file, int version) {
        return file.resolveSibling(file.getFileName() + ".v" + version + ".bak");
    }

    /** Cópia independente do projeto (para desfazer e para comparar versões). */
    public static Project copy(Project p) {
        return parse(toJson(p), new ArrayList<>());
    }

    public static String toJson(Project p) {
        JsonObject root = new JsonObject();
        root.addProperty("format", Project.FORMAT);
        root.addProperty("formatVersion", Project.FORMAT_VERSION);
        root.addProperty("timeUnit", Project.TIME_UNIT);
        if (p.title != null) root.addProperty("title", p.title);
        if (p.createdBy != null) root.addProperty("createdBy", p.createdBy);
        if (p.notes != null) root.addProperty("notes", p.notes);
        if (p.output != null) {
            JsonObject o = new JsonObject();
            o.addProperty("width", p.output.width);
            o.addProperty("height", p.output.height);
            o.addProperty("fps", p.output.fps);
            root.add("output", o);
        }

        if (p.color != null && !p.color.isNeutral()) root.add("color", writeColor(p.color));

        JsonArray media = new JsonArray();
        for (Project.Media m : p.media) {
            JsonObject o = new JsonObject();
            o.addProperty("id", m.id);
            o.addProperty("path", m.path);
            if (m.durationMs != null) o.addProperty("durationMs", m.durationMs);
            if (m.sizeBytes != null) o.addProperty("sizeBytes", m.sizeBytes);
            if (m.label != null) o.addProperty("label", m.label);
            media.add(o);
        }
        root.add("media", media);

        JsonArray tracks = new JsonArray();
        for (Project.Track t : p.tracks) {
            JsonObject o = new JsonObject();
            o.addProperty("id", t.id);
            o.addProperty("kind", t.kind.json);
            if (t.main) o.addProperty("main", true);
            if (t.label != null) o.addProperty("label", t.label);
            if (t.muted) o.addProperty("muted", true);
            if (t.hidden) o.addProperty("hidden", true);
            if (t.locked) o.addProperty("locked", true);
            if (t.volume != null) o.addProperty("volume", t.volume);
            JsonArray clips = new JsonArray();
            for (Project.Clip c : t.clips) {
                JsonObject co = new JsonObject();
                co.addProperty("id", c.id);
                if (c.isText()) {
                    if (c.timelineStartMs != null) co.addProperty("timelineStartMs", c.timelineStartMs);
                    co.addProperty("durationMs", c.durationMs());
                    co.add("text", writeText(c.text));
                    if (c.animIn != null) co.add("animIn", writeAnim(c.animIn));
                    if (c.animOut != null) co.add("animOut", writeAnim(c.animOut));
                    if (c.fadeIn() > 0) co.addProperty("fadeInMs", c.fadeIn());
                    if (c.fadeOut() > 0) co.addProperty("fadeOutMs", c.fadeOut());
                    if (c.groupId != null) co.addProperty("groupId", c.groupId);
                    if (c.label != null) co.addProperty("label", c.label);
                    clips.add(co);
                    continue;
                }
                co.addProperty("mediaId", c.mediaId);
                if (c.timelineStartMs != null) co.addProperty("timelineStartMs", c.timelineStartMs);
                co.addProperty("sourceInMs", c.sourceInMs);
                co.addProperty("sourceOutMs", c.sourceOutMs);
                if (c.volume != null) co.addProperty("volume", c.volume);
                if (c.voice != null) {
                    JsonObject vo = new JsonObject();
                    vo.addProperty("effect", c.voice.effect);
                    if (c.voice.amount != null) vo.addProperty("amount", c.voice.amount);
                    co.add("voice", vo);
                }
                if (c.label != null) co.addProperty("label", c.label);
                if (c.color != null && !c.color.isNeutral()) co.add("color", writeColor(c.color));
                if (Boolean.TRUE.equals(c.skipVideoColor)) co.addProperty("skipVideoColor", true);
                if (c.hasZooms()) co.add("zooms", writeZooms(c.zooms));
                if (c.duck != null) co.addProperty("duck", c.duck);
                if (c.transform != null && !c.transform.isIdentity()) co.add("transform", writeTransform(c.transform));
                if (c.speed != null && c.speed != 1) co.addProperty("speed", c.speed);
                if (c.fadeIn() > 0) co.addProperty("fadeInMs", c.fadeIn());
                if (c.fadeOut() > 0) co.addProperty("fadeOutMs", c.fadeOut());
                if (c.groupId != null) co.addProperty("groupId", c.groupId);
                if (Boolean.TRUE.equals(c.unlinked)) co.addProperty("unlinked", true);
                clips.add(co);
            }
            o.add("clips", clips);
            tracks.add(o);
        }
        root.add("tracks", tracks);
        if (!p.groups.isEmpty()) {
            JsonArray groups = new JsonArray();
            for (Project.Group g : p.groups) {
                JsonObject o = new JsonObject();
                o.addProperty("id", g.id);
                if (g.label != null) o.addProperty("label", g.label);
                groups.add(o);
            }
            root.add("groups", groups);
        }

        if (!p.markers.isEmpty()) {
            JsonArray markers = new JsonArray();
            for (Project.Marker m : p.markers) {
                JsonObject o = new JsonObject();
                o.addProperty("id", m.id);
                o.addProperty("atMs", m.atMs);
                if (m.durationMs != null) o.addProperty("durationMs", m.durationMs);
                o.addProperty("note", m.note);
                if (m.done) o.addProperty("done", true);
                if (m.reply != null) o.addProperty("reply", m.reply);
                if (m.personal) o.addProperty("personal", true);
                markers.add(o);
            }
            root.add("markers", markers);
        }

        JsonArray captions = new JsonArray();
        for (Project.Caption c : p.captions) {
            JsonObject o = new JsonObject();
            o.addProperty("id", c.id);
            o.addProperty("clipId", c.clipId);
            o.addProperty("startMs", c.startMs);
            o.addProperty("endMs", c.endMs);
            o.addProperty("text", c.text);
            captions.add(o);
        }
        root.add("captions", captions);

        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        return gson.toJson(root) + System.lineSeparator();
    }

    // ---------- leitura de campos com mensagens claras ----------

    private record Fields(List<Problem> problems) {

        void error(String where, String msg) { problems.add(Problem.error(Kind.STRUCTURE, where, msg)); }

        void unknown(JsonObject o, Set<String> allowed, String where) {
            for (String k : o.keySet())
                if (!allowed.contains(k))
                    problems.add(Problem.error(Kind.STRUCTURE, where, "campo desconhecido \"" + k + "\""));
        }

        JsonArray array(JsonObject root, String key) { return array(root, key, "raiz"); }

        JsonArray array(JsonObject o, String key, String where) {
            JsonElement e = o.get(key);
            if (e == null) { problems.add(Problem.error(Kind.STRUCTURE, where, "falta a lista \"" + key + "\"")); return null; }
            if (!e.isJsonArray()) { problems.add(Problem.error(Kind.STRUCTURE, where, "\"" + key + "\" precisa ser uma lista [ ... ]")); return null; }
            return e.getAsJsonArray();
        }

        Boolean bool(JsonObject o, String key, String where) {
            JsonElement e = o.get(key);
            if (e == null || e.isJsonNull()) return null;
            if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean()) return e.getAsBoolean();
            problems.add(Problem.error(Kind.STRUCTURE, where, "\"" + key + "\" precisa ser true ou false"));
            return null;
        }

        /** Número que pode ter casas decimais (volume, fps). */
        Double number(JsonObject o, String key, String where, boolean required) {
            JsonElement e = o.get(key);
            if (e == null || e.isJsonNull()) {
                if (required) problems.add(Problem.error(Kind.STRUCTURE, where, "falta o campo \"" + key + "\""));
                return null;
            }
            if (e.isJsonPrimitive() && ((JsonPrimitive) e).isNumber()) return e.getAsDouble();
            problems.add(Problem.error(Kind.STRUCTURE, where, "\"" + key + "\" precisa ser um número"));
            return null;
        }

        JsonObject object(JsonElement e, String where) {
            if (e != null && e.isJsonObject()) return e.getAsJsonObject();
            problems.add(Problem.error(Kind.STRUCTURE, where, "precisa ser um objeto { ... }"));
            return null;
        }

        String str(JsonObject o, String key, String where, boolean required) {
            JsonElement e = o.get(key);
            if (e == null || e.isJsonNull()) {
                if (required) problems.add(Problem.error(Kind.STRUCTURE, where, "falta o campo \"" + key + "\""));
                return null;
            }
            if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) return e.getAsString();
            problems.add(Problem.error(Kind.STRUCTURE, where, "\"" + key + "\" precisa ser texto"));
            return null;
        }

        Long integer(JsonObject o, String key, String where, boolean required) {
            JsonElement e = o.get(key);
            if (e == null || e.isJsonNull()) {
                if (required) problems.add(Problem.error(Kind.STRUCTURE, where, "falta o campo \"" + key + "\""));
                return null;
            }
            if (e.isJsonPrimitive() && ((JsonPrimitive) e).isNumber()) {
                BigDecimal d = e.getAsBigDecimal();
                if (d.signum() == 0 || d.stripTrailingZeros().scale() <= 0) {
                    try { return d.longValueExact(); } catch (ArithmeticException ignored) { /* cai no erro abaixo */ }
                }
                problems.add(Problem.error(Kind.STRUCTURE, where, "\"" + key + "\" precisa ser milissegundos inteiros (veio " + d.toPlainString() + ")"));
                return null;
            }
            problems.add(Problem.error(Kind.STRUCTURE, where, "\"" + key + "\" precisa ser um número"));
            return null;
        }
    }
}
