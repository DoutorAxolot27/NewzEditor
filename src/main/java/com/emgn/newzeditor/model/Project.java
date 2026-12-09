package com.emgn.newzeditor.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Projeto NewzEditor (formato v5: v4 + marcadores com pedidos para a IA; v4: faixas livres e cores do trecho). Tempos sempre em milissegundos inteiros.
 * <p>
 * {@link #tracks} tem todas as faixas, na ordem das camadas (as de depois ficam por cima).
 * Uma delas é a faixa principal ({@link #main}): trechos em sequência, sem buraco, como na v1.
 * {@link #clips} é a mesma lista dos trechos da faixa principal.
 */
public final class Project {
    public static final String FORMAT = "newzeditor-project";
    public static final int FORMAT_VERSION = 8;
    public static final String TIME_UNIT = "ms";

    public String title;
    public String createdBy;
    public String notes;
    /** Tamanho e fps do vídeo final; null = automático (pela 1ª mídia). */
    public Output output;
    public final List<Media> media = new ArrayList<>();
    /** Trechos da faixa principal, na ordem da timeline. */
    public final List<Clip> clips = new ArrayList<>();
    public final Track main = new Track();
    public final List<Track> tracks = new ArrayList<>();
    public final List<Caption> captions = new ArrayList<>();
    /** Blocos (v3): itens das faixas extras que andam juntos; cada trecho aponta com groupId. */
    public final List<Group> groups = new ArrayList<>();
    /** Marcadores (v5): pedidos deixados na timeline para a IA. Não aparecem no vídeo. */
    public final List<Marker> markers = new ArrayList<>();

    public Project() {
        main.id = "v1";
        main.kind = TrackKind.VIDEO;
        main.main = true;
        main.clips = clips;
        tracks.add(main);
    }

    public Media media(String id) {
        for (Media m : media) if (m.id.equals(id)) return m;
        return null;
    }

    /** Trecho de qualquer faixa. */
    public Clip clip(String id) {
        for (Track t : tracks) for (Clip c : t.clips) if (c.id.equals(id)) return c;
        return null;
    }

    /** Posição do trecho na faixa principal, ou -1 se ele não está nela. */
    public int clipIndex(String id) {
        for (int i = 0; i < clips.size(); i++) if (clips.get(i).id.equals(id)) return i;
        return -1;
    }

    public Track track(String id) {
        for (Track t : tracks) if (t.id.equals(id)) return t;
        return null;
    }

    /** Faixa onde o trecho está, ou null. */
    public Track trackOf(Clip c) {
        for (Track t : tracks) if (t.clips.contains(c)) return t;
        return null;
    }

    /** Faixas fora a principal. */
    public List<Track> extraTracks() {
        return tracks.stream().filter(t -> t != main).toList();
    }

    public Group group(String id) {
        for (Group g : groups) if (g.id.equals(id)) return g;
        return null;
    }

    /** Trechos de um bloco, em qualquer faixa. */
    public List<Clip> groupClips(String groupId) {
        List<Clip> out = new ArrayList<>();
        if (groupId == null) return out;
        for (Track t : tracks) for (Clip c : t.clips) if (groupId.equals(c.groupId)) out.add(c);
        return out;
    }

    /** Tipo do item: TEXT (texto), AUDIO (arquivo só de som) ou VIDEO (vídeo ou imagem). */
    public TrackKind kindOf(Clip c) {
        if (c.isText()) return TrackKind.TEXT;
        Media m = media(c.mediaId);
        return m != null && isAudioPath(m.path) ? TrackKind.AUDIO : TrackKind.VIDEO;
    }

    /** Faixa abaixo da principal (fica atrás do vídeo principal: só o som dela aparece). */
    public boolean isBelowMain(Track t) { return tracks.indexOf(t) < tracks.indexOf(main); }

    /** Faixa com trechos, todos só de som (fica mais baixa na timeline). */
    public boolean isAudioOnly(Track t) {
        return !t.main && !t.clips.isEmpty() && t.clips.stream().allMatch(c -> kindOf(c) == TrackKind.AUDIO);
    }

    public static boolean isAudioPath(String path) {
        String s = path == null ? "" : path.toLowerCase(java.util.Locale.ROOT);
        for (String e : AUDIO_EXT) if (s.endsWith("." + e)) return true;
        return false;
    }

    public static final java.util.Set<String> AUDIO_EXT = java.util.Set.of("mp3", "wav", "m4a", "aac", "ogg", "oga", "opus", "flac", "aif", "aiff", "wma");

    public List<Clip> allClips() {
        List<Clip> out = new ArrayList<>();
        for (Track t : tracks) out.addAll(t.clips);
        return out;
    }

    public enum TrackKind {
        VIDEO("video"), AUDIO("audio"), TEXT("text"),
        /** Faixa livre (v4): aceita vídeo, imagem, áudio e texto. Todas as faixas extras da v4 são assim. */
        ANY("any");
        public final String json;
        TrackKind(String json) { this.json = json; }
        public static TrackKind of(String s) {
            for (TrackKind k : values()) if (k.json.equals(s)) return k;
            return null;
        }
    }

    public static final class Track {
        public String id;
        public TrackKind kind;
        /** Faixa principal: trechos em sequência, sem timelineStartMs. */
        public boolean main;
        public String label;
        public boolean muted;
        public boolean hidden;
        public boolean locked;
        /** Volume da faixa (1 = original); null = 1. */
        public Double volume;
        public List<Clip> clips = new ArrayList<>();
    }

    public static final class Output {
        public int width;
        public int height;
        public double fps;
    }

    public static final class Media {
        public String id;
        /** Relativo à pasta do arquivo de projeto, com '/' (ou caminho completo com '/'). */
        public String path;
        public Long durationMs;
        public Long sizeBytes;
        public String label;
    }

    public static final class Clip {
        public String id;
        public String mediaId;
        /** Entrada dentro do arquivo original. */
        public long sourceInMs;
        /** Saída dentro do arquivo original (exclusiva). */
        public long sourceOutMs;
        /** Só fora da faixa principal: onde o trecho começa na timeline. */
        public Long timelineStartMs;
        /** Volume do trecho (1 = original); null = 1. */
        public Double volume;
        /** Bloco (v3) a que o trecho pertence; só fora da faixa principal. */
        public String groupId;
        /** Só na faixa de texto (v3): o texto e o estilo. Trecho de texto não tem mídia: sourceInMs = 0 e sourceOutMs = durationMs. */
        public Text text;
        /** Animação de entrada e de saída (v3, trechos de texto). */
        public Anim animIn, animOut;
        /** Ajuste de cores (v4, trechos de vídeo e imagem); null = sem ajuste. */
        public ColorAdjust color;
        public String label;

        /** Velocidade (v6): 0.5 = metade (fica o dobro do tempo na timeline), 2 = o dobro; null = 1. Só vídeo e som. */
        public Double speed;

        /** Menor e maior velocidade aceitas (v6). */
        public static final double MIN_SPEED = 0.25, MAX_SPEED = 4;

        public double speed() { return speed == null || speed <= 0 ? 1 : speed; }

        /** Quanto do arquivo original o trecho usa (sem contar a velocidade). */
        public long sourceSpanMs() { return sourceOutMs - sourceInMs; }

        /** Quanto o trecho dura na timeline (o original dividido pela velocidade). */
        public long durationMs() { return speed == null ? sourceOutMs - sourceInMs : toTimeline(sourceOutMs - sourceInMs); }

        /** Tempo do original → tempo na timeline, com a velocidade deste trecho. */
        public long toTimeline(long sourceMs) { return speed == null ? sourceMs : Math.round(sourceMs / speed()); }

        /** Tempo na timeline → tempo do original, com a velocidade deste trecho. */
        public long toSource(long timelineMs) { return speed == null ? timelineMs : Math.round(timelineMs * speed()); }

        public boolean isText() { return text != null; }

        /** Fade do som (v7), em ms da timeline: o som sobe do zero no começo / desce até o zero no fim. null = sem fade. */
        public Long fadeInMs, fadeOutMs;
        /** Posição, tamanho, giro e espelho da imagem (v8, vídeo e imagem); null = no meio, inteira, sem giro. */
        public Transform transform;

        /** A transformação (nunca null). */
        public Transform tf() { return transform == null ? Transform.NONE : transform; }

        public long fadeIn() { return fadeInMs == null ? 0 : Math.max(0, fadeInMs); }
        public long fadeOut() { return fadeOutMs == null ? 0 : Math.max(0, fadeOutMs); }

        /**
         * Quanto do volume vale neste ponto do trecho (0 a 1), pelos fades: sobe em linha reta no fade de entrada e
         * desce no de saída (a mesma conta do afade do ffmpeg, para a prévia soar como o MP4).
         */
        public double fadeGain(long inClipMs) {
            long d = durationMs(), fi = fadeIn(), fo = fadeOut();
            double g = 1;
            if (fi > 0 && inClipMs < fi) g = Math.min(g, Math.max(0, inClipMs) / (double) fi);
            if (fo > 0 && inClipMs > d - fo) g = Math.min(g, Math.max(0, d - inClipMs) / (double) fo);
            return Math.max(0, Math.min(1, g));
        }

        /** Depois de cortar ou mudar a velocidade: os fades cabem no trecho (somados, no máximo a duração). */
        public void fitFades() {
            long d = Math.max(0, durationMs()), fi = fadeIn(), fo = fadeOut();
            if (fi + fo > d && fi + fo > 0) {
                double k = d / (double) (fi + fo);
                fi = (long) Math.floor(fi * k);
                fo = (long) Math.floor(fo * k);
            }
            fadeInMs = fi > 0 ? fi : null;
            fadeOutMs = fo > 0 ? fo : null;
        }

        /** Texto com a animação "fade" (antiga): vira o fade da aba Fade, que faz o mesmo. Devolve se mudou. */
        public boolean animFadeToFade() {
            if (!isText()) return false;
            boolean changed = false;
            if (animIn != null && "fade".equals(animIn.type)) { fadeInMs = Math.max(fadeIn(), animIn.durationMs); animIn = null; changed = true; }
            if (animOut != null && "fade".equals(animOut.type)) { fadeOutMs = Math.max(fadeOut(), animOut.durationMs); animOut = null; changed = true; }
            if (changed) fitFades();
            return changed;
        }
    }

    /** No editor: textos com a animação "fade" passam a usar o fade da aba Fade (a mesma conta). */
    public boolean textAnimFadesToFades() {
        boolean changed = false;
        for (Track t : tracks) for (Clip c : t.clips) changed |= c.animFadeToFade();
        return changed;
    }

    /** Texto de um trecho da faixa de texto. Posição e tamanho são relativos ao quadro do vídeo. */
    public static final class Text {
        public String content;
        public String font;
        /** Altura da letra, em % da altura do vídeo (padrão 8). */
        public Double sizePct;
        /** Cor #RRGGBB ou #RRGGBBAA (padrão branco). */
        public String color;
        public Boolean bold, italic;
        /** Centro do texto no quadro, de 0 a 1 (padrão 0,5 e 0,5). */
        public Double x, y;
        /** left, center (padrão) ou right. */
        public String align;
        public String outlineColor;
        public String background;

        public static final java.util.Set<String> ALIGNS = java.util.Set.of("left", "center", "right");
    }

    /** Animação de entrada ou saída. */
    public static final class Anim {
        public String type;
        public long durationMs;

        public static final List<String> TYPES = List.of("fade", "slide-up", "slide-down", "slide-left", "slide-right", "zoom", "pop", "typewriter");
    }

    /** Ajustar cores (v4), como no Clipchamp. Cada valor de -100 a 100 (0 = sem mudança); transparência de 0 a 100. */
    public static final class ColorAdjust {
        public double exposure, contrast, saturation, temperature, transparency;

        public boolean isNeutral() { return exposure == 0 && contrast == 0 && saturation == 0 && temperature == 0 && transparency == 0; }

        public ColorAdjust copy() {
            ColorAdjust c = new ColorAdjust();
            c.exposure = exposure; c.contrast = contrast; c.saturation = saturation; c.temperature = temperature; c.transparency = transparency;
            return c;
        }
    }

    /**
     * Posição e tamanho da imagem no quadro (v8): centro em x/y (fração do quadro, 0,5 = meio), escala sobre o
     * tamanho que cabe no quadro, giro em graus (horário) e espelho. A mesma conta na prévia e no MP4.
     */
    public static final class Transform {
        public static final Transform NONE = new Transform();
        public static final double MIN_SCALE = 0.05, MAX_SCALE = 10, MIN_POS = -0.5, MAX_POS = 1.5;
        public double x = 0.5, y = 0.5, scale = 1, rotation = 0;
        public boolean flipH, flipV;

        public boolean isIdentity() {
            return Math.abs(x - 0.5) < 1e-6 && Math.abs(y - 0.5) < 1e-6 && Math.abs(scale - 1) < 1e-6 && Math.abs(norm(rotation)) < 1e-6 && !flipH && !flipV;
        }

        /** Giro entre -180 e 180. */
        public static double norm(double deg) {
            double r = deg % 360;
            if (r > 180) r -= 360;
            if (r <= -180) r += 360;
            return r;
        }

        public Transform copy() {
            Transform t = new Transform();
            t.x = x; t.y = y; t.scale = scale; t.rotation = rotation; t.flipH = flipH; t.flipV = flipV;
            return t;
        }

        @Override public boolean equals(Object o) {
            return o instanceof Transform t && t.x == x && t.y == y && t.scale == scale && t.rotation == rotation && t.flipH == flipH && t.flipV == flipV;
        }

        @Override public int hashCode() { return java.util.Objects.hash(x, y, scale, rotation, flipH, flipV); }

        @Override public String toString() {
            return String.format(java.util.Locale.ROOT, "x %.3f, y %.3f, %.0f%%, %.0f°%s%s", x, y, scale * 100, rotation, flipH ? ", ↔" : "", flipV ? ", ↕" : "");
        }
    }

    /** Bloco: itens que andam juntos (vem de um modelo ou de "agrupar"). */
    public static final class Group {
        public String id;
        public String label;
    }

    /** Marcador (v5): um pedido num instante (ou trecho) da timeline. */
    public static final class Marker {
        public String id;
        /** Instante na timeline (ms desde o começo do vídeo final). */
        public long atMs;
        /** Opcional: o pedido vale de atMs até atMs + durationMs. */
        public Long durationMs;
        public String note;
        public boolean done;
        /** O que foi feito (escrito por quem fez o pedido: Claude, GPT). */
        public String reply;
    }

    public Marker marker(String id) {
        for (Marker m : markers) if (m.id.equals(id)) return m;
        return null;
    }

    public static final class Caption {
        public String id;
        public String clipId;
        /** Contado a partir do início do trecho clipId na timeline. */
        public long startMs;
        public long endMs;
        public String text;
    }
}
