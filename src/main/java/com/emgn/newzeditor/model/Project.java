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
    public static final int FORMAT_VERSION = 16;
    public static final String TIME_UNIT = "ms";

    public String title;
    public String createdBy;
    public String notes;
    /** Tamanho e fps do vídeo final; null = automático (pela 1ª mídia). */
    public Output output;
    /** Cor do vídeo todo (v15): vale para quem não tem cor própria, ver {@link #colorOf}. Sem transparência nem desfoque; null = nenhuma. */
    public ColorAdjust color;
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

    /**
     * O trecho é do vídeo principal? São os da faixa principal e, nas de cima, os vídeos que usam a mesma mídia de um deles
     * (um zoom ou uma parte desfocada feitos com cópia). Memes, logos e outros vídeos por cima não são.
     */
    public boolean ofMainVideo(Clip c) {
        if (c.isText() || kindOf(c) != TrackKind.VIDEO) return false;
        if (c.timelineStartMs == null) return true;
        if (c.mediaId == null) return false;
        for (Clip m : clips) if (c.mediaId.equals(m.mediaId)) return true;
        return false;
    }

    /** A cor do vídeo todo alcança este trecho (mesmo que ele tenha cor própria, que vence)? */
    public boolean takesVideoColor(Clip c) {
        return color != null && !color.isNeutral() && !Boolean.TRUE.equals(c.skipVideoColor) && ofMainVideo(c);
    }

    /**
     * A cor que aparece no trecho: a dele, se tem; senão a do vídeo todo. A transparência e o desfoque são sempre os dele.
     * null = sem ajuste.
     */
    public ColorAdjust colorOf(Clip c) {
        return !takesVideoColor(c) ? c.color : c.color == null ? color : c.color.hasLook() ? c.color : c.color.withLook(color);
    }

    /** Segurando "ver sem a cor": a prévia mostra os trechos sem as cores (a transparência e o desfoque ficam). Não vai para o arquivo. */
    public transient boolean hideColors;

    /** A cor que a prévia mostra: {@link #colorOf}, ou nenhuma enquanto o usuário compara o antes e o depois. */
    public ColorAdjust shownColor(Clip c) {
        ColorAdjust a = colorOf(c);
        return hideColors && a != null ? a.withLook(null) : a;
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

    /** Nome do arquivo de uma mídia, sem a pasta. */
    public static String fileName(String path) { return path == null ? "" : path.replaceFirst("^.*[/\\\\]", ""); }

    /**
     * Como a pessoa reconhece este item: o nome do arquivo (com o nome que ela deu na frente, se deu) ou o texto escrito.
     * O código (c47) fica para a IA e para o arquivo do projeto.
     */
    public String titleOf(Clip c) {
        String blur = BlurRegion.title(this, c);
        if (blur != null) return blur;
        String given = c.label == null || c.label.isBlank() ? null : c.label.strip();
        String own;
        if (c.isText()) own = c.text.content == null ? "" : c.text.content.strip().replaceAll("\\s+", " ");
        else {
            Media m = media(c.mediaId);
            own = m == null ? "" : fileName(m.path);
        }
        if (own.isEmpty()) return given != null ? given : c.id;
        return given == null || given.equals(own) ? own : c.isText() ? given : given + " · " + own;
    }

    /** Nome do bloco, ou o código dele se não tem nome. */
    public String groupTitle(String groupId) {
        Group g = group(groupId);
        return g == null || g.label == null || g.label.isBlank() ? groupId.toUpperCase(java.util.Locale.ROOT) : g.label.strip();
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
        /** Ajuste de cores (v4, trechos de vídeo e imagem); null = sem ajuste. O que aparece é {@link Project#colorOf}. */
        public ColorAdjust color;
        /** Este trecho não usa a cor do vídeo todo (v15); null = usa, se não tiver cor própria. */
        public Boolean skipVideoColor;
        /** Zooms do trecho (v15, vídeo e imagem), na ordem do tempo e sem se sobrepor; null = nenhum. */
        public List<Zoom> zooms;
        /** Som (v15): quantos dB ele abaixa sozinho enquanto alguém fala nos outros itens; null = não abaixa. */
        public Double duck;
        /** Maior valor de {@link #duck} e o que o editor põe ao ligar. */
        public static final double MAX_DUCK = 40, DEFAULT_DUCK = 12;

        public boolean hasZooms() { return zooms != null && !zooms.isEmpty(); }

        /** Passa para este trecho o que é da imagem e do som de outro (cor, zoom, música que abaixa…), em cópias. */
        public void copyLook(Clip c) {
            color = c.color == null ? null : c.color.copy();
            skipVideoColor = c.skipVideoColor;
            zooms = Zoom.copy(c.zooms);
            duck = c.duck;
        }

        /**
         * O pedaço da imagem que aparece neste ponto do trecho, pelos zooms: {quantas vezes maior, esquerda, em cima}, com
         * esquerda e em cima em fração da imagem; null = inteira. A mesma conta do MP4 (Exporter.zoomFilter).
         */
        public double[] zoomAt(double inClipMs) {
            if (zooms == null) return null;
            for (Zoom z : zooms) {
                double a = zoomStart(z), b = zoomEnd(z);
                if (inClipMs < a || inClipMs >= b) continue;
                double[] r = z.ramps(b - a);
                double e = Math.min(r[0] <= 0 ? 1 : Zoom.ease((inClipMs - a) / r[0]), r[1] <= 0 ? 1 : Zoom.ease((b - inClipMs) / r[1]));
                double s = 1 + (z.scale - 1) * e;
                return s < 1 + 1e-9 ? null : new double[]{s, z.pivotX() * (1 - 1 / s), z.pivotY() * (1 - 1 / s)};
            }
            return null;
        }

        /** Começo e fim do zoom em ms da timeline contados do começo do trecho (o começo pode ser negativo: o corte já o comeu). */
        public double zoomStart(Zoom z) { return (z.fromMs - sourceInMs) / speed(); }
        public double zoomEnd(Zoom z) { return (z.toMs - sourceInMs) / speed(); }
        public String label;

        /** Velocidade (v6): 0.5 = metade (fica o dobro do tempo na timeline), 2 = o dobro; null = 1. Só vídeo e som. */
        public Double speed;

        /** Menor e maior velocidade aceitas (v6). Até a v15 o máximo era {@link #MAX_SPEED_V15}. */
        public static final double MIN_SPEED = 0.25, MAX_SPEED = 100, MAX_SPEED_V15 = 4;
        /** Mais rápido que isto o trecho fica sem som, na prévia e no MP4: fala e música viram só chiado. */
        public static final double MAX_SOUND_SPEED = 10;

        /** Rápido demais para ter som? */
        public boolean tooFastForSound() { return speed() > MAX_SOUND_SPEED; }

        /**
         * Até que velocidade um trecho com este tanto do original pode ir sem sumir da timeline: ele fica com pelo menos
         * {@link ClipEdit#MIN_MS} (3 s do original a 100× durariam menos de um quadro). Até 4× vale sempre.
         */
        public static double speedLimit(long sourceSpanMs) {
            return Math.max(MAX_SPEED_V15, Math.min(MAX_SPEED, Math.floor(sourceSpanMs / (double) ClipEdit.MIN_MS)));
        }

        public double speed() { return speed == null || speed <= 0 ? 1 : speed; }

        /** Quanto do arquivo original o trecho usa (sem contar a velocidade). */
        public long sourceSpanMs() { return sourceOutMs - sourceInMs; }

        /** Quanto o trecho dura na timeline (o original dividido pela velocidade). */
        public long durationMs() {
            long span = sourceOutMs - sourceInMs;
            return speed == null ? span : span > 0 ? Math.max(1, toTimeline(span)) : toTimeline(span); // a 100×, 40 ms do original davam 0
        }

        /** Tempo do original → tempo na timeline, com a velocidade deste trecho. */
        public long toTimeline(long sourceMs) { return speed == null ? sourceMs : Math.round(sourceMs / speed()); }

        /** Tempo na timeline → tempo do original, com a velocidade deste trecho. */
        public long toSource(long timelineMs) { return speed == null ? timelineMs : Math.round(timelineMs * speed()); }

        public boolean isText() { return text != null; }

        /** Efeito no som (v14): voz grossa, robô, eco…; null = sem efeito. Só vídeo e som. */
        public VoiceFx voice;

        /** Fade do som (v7), em ms da timeline: o som sobe do zero no começo / desce até o zero no fim. null = sem fade. */
        public Long fadeInMs, fadeOutMs;
        /**
         * Desvinculado (v12, áudio separado de um vídeo): este som não anda mais junto com o vídeo de onde saiu
         * (mexer, cortar ou apagar um não muda o outro). null = vinculado, como sempre foi.
         */
        public Boolean unlinked;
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

    /** Efeito no som de um trecho (v14); a força vai de 0 a 100. Os filtros de cada um estão em io/VoiceFilters. */
    public static final class VoiceFx {
        public static final double DEFAULT_AMOUNT = 50;
        /** Na ordem do painel Áudio. */
        public static final List<String> EFFECTS = List.of("clean", "deep", "high", "monster", "robot", "radio", "megaphone", "echo", "cave", "underwater", "blown");
        public String effect;
        /** Força, de 0 a 100; null = 50. */
        public Double amount;

        public VoiceFx() {}
        public VoiceFx(String effect, Double amount) { this.effect = effect; this.amount = amount == null || amount == DEFAULT_AMOUNT ? null : amount; }

        public double amount() { return amount == null ? DEFAULT_AMOUNT : amount; }
        public VoiceFx copy() { return new VoiceFx(effect, amount); }
        @Override public boolean equals(Object o) { return o instanceof VoiceFx v && java.util.Objects.equals(effect, v.effect) && amount() == v.amount(); }
        @Override public int hashCode() { return java.util.Objects.hash(effect, amount()); }
        @Override public String toString() { return effect + " " + Math.round(amount()) + "%"; }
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

        /** Colorido (v11): o texto troca de cor sozinho enquanto está na tela (o contorno fica com a cor dele). */
        public ColorCycle colorCycle;

        public static final java.util.Set<String> ALIGNS = java.util.Set.of("left", "center", "right");

        public Text copy() {
            Text t = new Text();
            t.content = content; t.font = font; t.sizePct = sizePct; t.color = color; t.bold = bold; t.italic = italic;
            t.x = x; t.y = y; t.align = align; t.outlineColor = outlineColor; t.background = background;
            t.colorCycle = colorCycle == null ? null : colorCycle.copy();
            return t;
        }
    }

    /**
     * Texto colorido (v11): arco-íris (passa por todas as cores) ou entre 2 ou 3 cores, dando {@code speed} voltas por
     * segundo; com {@code perLetter}, cada letra fica numa fase diferente (uma onda de cor passando pelo texto).
     */
    public static final class ColorCycle {
        public static final String RAINBOW = "rainbow", COLORS = "colors";
        public static final double DEFAULT_SPEED = 0.5;
        public static final java.util.Set<String> MODES = java.util.Set.of(RAINBOW, COLORS);
        /** rainbow (padrão) ou colors. */
        public String mode;
        /** Só no modo colors: 2 ou 3 cores #RRGGBB. */
        public List<String> colors;
        /** Voltas por segundo, de 0,1 a 5 (padrão 0,5). */
        public Double speed;
        public Boolean perLetter;

        public double speedOrDefault() { return speed == null ? DEFAULT_SPEED : speed; }
        public boolean isRainbow() { return !COLORS.equals(mode); }

        public ColorCycle copy() {
            ColorCycle c = new ColorCycle();
            c.mode = mode; c.colors = colors == null ? null : new java.util.ArrayList<>(colors); c.speed = speed; c.perLetter = perLetter;
            return c;
        }
    }

    /** Animação de entrada ou saída. */
    public static final class Anim {
        public String type;
        public long durationMs;

        public static final List<String> TYPES = List.of("fade", "slide-up", "slide-down", "slide-left", "slide-right", "zoom", "pop", "typewriter");
    }

    /**
     * Zoom de um trecho (v15): a imagem se aproxima, fica e volta, dentro do espaço que ela já ocupa. O tempo é o do arquivo
     * original, como sourceInMs: cortar, dividir, mover ou mudar a velocidade do trecho não tira o zoom do lugar.
     */
    public static final class Zoom {
        public static final double DEFAULT_SCALE = 1.5, MAX_SCALE = 8;
        public static final long DEFAULT_RAMP_MS = 400;
        public long fromMs, toMs;
        /** Quantas vezes maior (acima de 1). */
        public double scale = DEFAULT_SCALE;
        /** O meio do pedaço que aparece no fim da aproximação, em fração da imagem (0,5 = meio). */
        public double x = 0.5, y = 0.5;
        /** Quanto leva para entrar e para sair, em ms da timeline (0 = de uma vez); null = {@link #DEFAULT_RAMP_MS}. */
        public Long inMs, outMs;

        public long in() { return inMs == null ? DEFAULT_RAMP_MS : Math.max(0, inMs); }
        public long out() { return outMs == null ? DEFAULT_RAMP_MS : Math.max(0, outMs); }

        /** Entrada e saída que cabem num zoom que dura len ms na timeline. */
        public double[] ramps(double len) {
            double i = in(), o = out(), k = i + o > len && i + o > 0 ? Math.max(0, len) / (i + o) : 1;
            return new double[]{i * k, o * k};
        }

        /** Começa e acaba devagar (0 a 1). */
        public static double ease(double u) { u = Math.max(0, Math.min(1, u)); return u * u * (3 - 2 * u); }

        /** O ponto da imagem (em fração) que não sai do lugar enquanto ela aumenta; a borda preta nunca aparece. */
        public double pivotX() { return pivot(x); }
        public double pivotY() { return pivot(y); }
        private double pivot(double c) {
            double room = 1 - 1 / Math.max(1, scale);
            return room < 1e-9 ? 0.5 : Math.max(0, Math.min(room, c - 0.5 / scale)) / room;
        }

        public Zoom copy() {
            Zoom z = new Zoom();
            z.fromMs = fromMs; z.toMs = toMs; z.scale = scale; z.x = x; z.y = y; z.inMs = inMs; z.outMs = outMs;
            return z;
        }

        public static List<Zoom> copy(List<Zoom> l) {
            if (l == null || l.isEmpty()) return null;
            List<Zoom> out = new ArrayList<>();
            for (Zoom z : l) out.add(z.copy());
            return out;
        }

        @Override public boolean equals(Object o) {
            return o instanceof Zoom z && z.fromMs == fromMs && z.toMs == toMs && z.scale == scale && z.x == x && z.y == y && z.in() == in() && z.out() == out();
        }
        @Override public int hashCode() { return java.util.Objects.hash(fromMs, toMs, scale, x, y); }
        @Override public String toString() { return String.format(java.util.Locale.ROOT, "%.1fx %d → %d ms", scale, fromMs, toMs); }
    }

    /** Ajustar cores (v4), como no Clipchamp. Cada valor de -100 a 100 (0 = sem mudança); transparência de 0 a 100. */
    public static final class ColorAdjust {
        public double exposure, contrast, saturation, temperature, transparency;
        /** Filtros (v10): desfoque de 0 a 100, amarelar (sépia) de 0 a 100 e girar a cor de -180 a 180 graus. */
        public double blur, sepia, hue;
        /**
         * Cores mais completas (v15), de -100 a 100: vibração (mexe mais no que está apagado), sombras (só o escuro), realces (só o
         * claro) e matiz (verde / magenta); de 0 a 100: nitidez e vinheta (cantos escuros).
         */
        public double vibrance, shadows, highlights, tint, sharpness, vignette;

        public boolean isNeutral() { return !hasLook() && transparency == 0 && blur == 0; }

        /** Tem alguma cor (tudo, menos a transparência e o desfoque, que são efeitos de um trecho só)? */
        public boolean hasLook() { return exposure != 0 || contrast != 0 || saturation != 0 || temperature != 0 || sepia != 0 || hue != 0 || hasNew(); }

        /** Usa algum ajuste da v15? */
        public boolean hasNew() { return vibrance != 0 || shadows != 0 || highlights != 0 || tint != 0 || sharpness != 0 || vignette != 0; }

        /** As cores de o com a transparência e o desfoque daqui. */
        public ColorAdjust withLook(ColorAdjust o) {
            ColorAdjust c = o == null ? new ColorAdjust() : o.copy();
            c.transparency = transparency;
            c.blur = blur;
            return c;
        }

        /** Estas cores com a transparência e o desfoque de o. */
        public ColorAdjust withBlurAndOpacity(ColorAdjust o) { return o.withLook(this); }

        @Override public boolean equals(Object o) {
            return o instanceof ColorAdjust a && java.util.Arrays.equals(values(), a.values());
        }
        @Override public int hashCode() { return java.util.Arrays.hashCode(values()); }
        private double[] values() {
            return new double[]{exposure, contrast, saturation, temperature, transparency, blur, sepia, hue, vibrance, shadows, highlights, tint, sharpness, vignette};
        }

        /** Só o que mudou, numa linha (para o painel Mudanças). */
        @Override public String toString() {
            String[] n = {"exposure", "contrast", "saturation", "temperature", "transparency", "blur", "sepia", "hue", "vibrance", "shadows", "highlights", "tint", "sharpness", "vignette"};
            double[] v = values();
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < v.length; i++) if (v[i] != 0) s.append(s.isEmpty() ? "" : ", ").append(n[i]).append(' ').append(Math.round(v[i]));
            return s.toString();
        }

        public ColorAdjust copy() {
            ColorAdjust c = new ColorAdjust();
            c.exposure = exposure; c.contrast = contrast; c.saturation = saturation; c.temperature = temperature; c.transparency = transparency;
            c.blur = blur; c.sepia = sepia; c.hue = hue;
            c.vibrance = vibrance; c.shadows = shadows; c.highlights = highlights; c.tint = tint; c.sharpness = sharpness; c.vignette = vignette;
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
        /**
         * Cantos (v9, opcional): onde fica cada canto da imagem, em fração do tamanho dela (antes do giro e do espelho),
         * na ordem em cima à esquerda, em cima à direita, embaixo à direita, embaixo à esquerda: {x0, y0, x1, y1, x2, y2, x3, y3}.
         * Sem distorção = {0, 0, 1, 0, 1, 1, 0, 1}. Serve para a perspectiva ("deixar de lado") e para distorcer livre.
         */
        public double[] corners;
        public static final double[] SQUARE = {0, 0, 1, 0, 1, 1, 0, 1};
        public static final double MIN_CORNER = -1, MAX_CORNER = 2;
        /**
         * Recorte (v13, opcional): quanto tirar de cada lado, em fração da imagem: {esquerda, em cima, direita, embaixo}.
         * O que sobra fica no mesmo lugar da tela; o resto fica transparente (por cima) ou preto (na principal).
         */
        public double[] crop;
        /** Cada lado tira no máximo isto, e sobra pelo menos {@link #MIN_KEEP} da imagem. */
        public static final double MAX_CROP = 0.98, MIN_KEEP = 0.02;

        /** Tem recorte? */
        public boolean hasCrop() {
            if (crop == null || crop.length != 4) return false;
            for (double v : crop) if (v > 1e-6) return true;
            return false;
        }
        public double cropL() { return hasCrop() ? crop[0] : 0; }
        public double cropT() { return hasCrop() ? crop[1] : 0; }
        public double cropR() { return hasCrop() ? crop[2] : 0; }
        public double cropB() { return hasCrop() ? crop[3] : 0; }
        /** O recorte é possível (cada lado de 0 a 0,98 e sobra pelo menos 2 % em cada direção)? */
        public static boolean cropOk(double[] c) {
            if (c == null) return true;
            if (c.length != 4) return false;
            for (double v : c) if (!(v >= 0 && v <= MAX_CROP)) return false;
            return c[0] + c[2] <= 1 - MIN_KEEP + 1e-9 && c[1] + c[3] <= 1 - MIN_KEEP + 1e-9;
        }

        /** Tem cantos fora do lugar? */
        public boolean hasCorners() {
            if (corners == null || corners.length != 8) return false;
            for (int i = 0; i < 8; i++) if (Math.abs(corners[i] - SQUARE[i]) > 1e-6) return true;
            return false;
        }

        /** Canto i (0 a 3) em fração da imagem. */
        public double cx(int i) { return corners == null || corners.length != 8 ? SQUARE[2 * i] : corners[2 * i]; }
        public double cy(int i) { return corners == null || corners.length != 8 ? SQUARE[2 * i + 1] : corners[2 * i + 1]; }

        /**
         * A conta da distorção (homografia): leva o quadrado da imagem (0,0) (1,0) (1,1) (0,1) para os 4 cantos.
         * Devolve {a, b, c, d, e, f, g, h}: x = (a·u + b·v + c) / (g·u + h·v + 1), y = (d·u + e·v + f) / (g·u + h·v + 1).
         */
        public static double[] homography(double[] q) {
            double x0 = q[0], y0 = q[1], x1 = q[2], y1 = q[3], x2 = q[4], y2 = q[5], x3 = q[6], y3 = q[7];
            double dx1 = x1 - x2, dx2 = x3 - x2, dx3 = x0 - x1 + x2 - x3, dy1 = y1 - y2, dy2 = y3 - y2, dy3 = y0 - y1 + y2 - y3;
            if (Math.abs(dx3) < 1e-12 && Math.abs(dy3) < 1e-12)
                return new double[]{x1 - x0, x2 - x1, x0, y1 - y0, y2 - y1, y0, 0, 0};
            double del = dx1 * dy2 - dx2 * dy1;
            double g = (dx3 * dy2 - dx2 * dy3) / del, h = (dx1 * dy3 - dx3 * dy1) / del;
            return new double[]{x1 - x0 + g * x1, x3 - x0 + h * x3, x0, y1 - y0 + g * y1, y3 - y0 + h * y3, y0, g, h};
        }

        /** Leva o ponto (u, v) da imagem (em fração) para onde ele fica com a distorção; null se cai no "horizonte". */
        public static double[] map(double[] hm, double u, double v) {
            double w = hm[6] * u + hm[7] * v + 1;
            if (w < 1e-3) return null;
            return new double[]{(hm[0] * u + hm[1] * v + hm[2]) / w, (hm[3] * u + hm[4] * v + hm[5]) / w};
        }

        /** O contrário de {@link #map}: de qual ponto da imagem (em fração) veio o ponto (x, y) da imagem distorcida; null = fora dela. */
        public static double[] unmap(double[] hm, double x, double y) {
            // x·(g·u + h·v + 1) = a·u + b·v + c  e  y·(g·u + h·v + 1) = d·u + e·v + f
            double a = hm[0] - x * hm[6], b = hm[1] - x * hm[7], c = x - hm[2], d = hm[3] - y * hm[6], e = hm[4] - y * hm[7], f = y - hm[5];
            double det = a * e - b * d;
            return Math.abs(det) < 1e-12 ? null : new double[]{(c * e - b * f) / det, (a * f - c * d) / det};
        }

        /**
         * Meia largura e meia altura (em fração da imagem) de uma caixa em volta do meio da imagem que cabe a
         * imagem e os cantos distorcidos: o MP4 aumenta a imagem com borda transparente até ela antes de distorcer,
         * e o meio continua no meio (o giro e o espelho são em volta dele, como na prévia).
         */
        public static double[] halfBox(double[] c) {
            double hx = 0.5, hy = 0.5;
            for (int i = 0; i < 4; i++) {
                hx = Math.max(hx, Math.abs(c[2 * i] - 0.5));
                hy = Math.max(hy, Math.abs(c[2 * i + 1] - 0.5));
            }
            return new double[]{hx, hy};
        }

        /**
         * Os cantos dão uma distorção que o MP4 consegue fazer igual à prévia: sem se cruzar (convexo) e sem a caixa
         * transparente em volta chegar no "horizonte" da perspectiva (perspectiva forte demais).
         */
        public static boolean cornersOk(double[] c) {
            if (c == null) return true;
            if (!convex(c)) return false;
            double[] hm = homography(c), hb = halfBox(c);
            for (int sx = -1; sx <= 1; sx += 2)
                for (int sy = -1; sy <= 1; sy += 2)
                    if (map(hm, 0.5 + sx * hb[0], 0.5 + sy * hb[1]) == null) return false;
            return true;
        }

        /** Os 4 cantos formam um quadrilátero sem se cruzar e sem dobrar para dentro (convexo)? */
        public static boolean convex(double[] c) {
            if (c == null) return true;
            if (c.length != 8) return false;
            int sign = 0;
            for (int i = 0; i < 4; i++) {
                double ax = c[2 * ((i + 1) % 4)] - c[2 * i], ay = c[2 * ((i + 1) % 4) + 1] - c[2 * i + 1];
                double bx = c[2 * ((i + 2) % 4)] - c[2 * ((i + 1) % 4)], by = c[2 * ((i + 2) % 4) + 1] - c[2 * ((i + 1) % 4) + 1];
                double z = ax * by - ay * bx;
                if (Math.abs(z) < 1e-9) return false;
                int s = z > 0 ? 1 : -1;
                if (sign == 0) sign = s; else if (s != sign) return false;
            }
            return true;
        }

        public boolean isIdentity() {
            return Math.abs(x - 0.5) < 1e-6 && Math.abs(y - 0.5) < 1e-6 && Math.abs(scale - 1) < 1e-6 && Math.abs(norm(rotation)) < 1e-6 && !flipH && !flipV && !hasCorners() && !hasCrop();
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
            t.corners = hasCorners() ? corners.clone() : null;
            t.crop = hasCrop() ? crop.clone() : null;
            return t;
        }

        @Override public boolean equals(Object o) {
            return o instanceof Transform t && t.x == x && t.y == y && t.scale == scale && t.rotation == rotation && t.flipH == flipH && t.flipV == flipV
                    && java.util.Arrays.equals(hasCorners() ? corners : null, t.hasCorners() ? t.corners : null)
                    && java.util.Arrays.equals(hasCrop() ? crop : null, t.hasCrop() ? t.crop : null);
        }

        @Override public int hashCode() { return java.util.Objects.hash(x, y, scale, rotation, flipH, flipV, java.util.Arrays.hashCode(hasCorners() ? corners : null)); }

        @Override public String toString() {
            return String.format(java.util.Locale.ROOT, "x %.3f, y %.3f, %.0f%%, %.0f°%s%s%s", x, y, scale * 100, rotation, flipH ? ", ↔" : "", flipV ? ", ↕" : "", hasCorners() ? ", ◇" : "");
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
        /** v10: anotação só para o usuário (a IA não faz nada com ela). Sem o campo = pedido para a IA. */
        public boolean personal;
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
