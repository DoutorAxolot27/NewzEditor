package com.emgn.newzeditor.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Projeto NewzEditor (formato v2). Tempos sempre em milissegundos inteiros.
 * <p>
 * {@link #tracks} tem todas as faixas, na ordem das camadas (as de depois ficam por cima).
 * Uma delas é a faixa principal ({@link #main}): trechos em sequência, sem buraco, como na v1.
 * {@link #clips} é a mesma lista dos trechos da faixa principal.
 */
public final class Project {
    public static final String FORMAT = "newzeditor-project";
    public static final int FORMAT_VERSION = 2;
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

    public List<Clip> allClips() {
        List<Clip> out = new ArrayList<>();
        for (Track t : tracks) out.addAll(t.clips);
        return out;
    }

    public enum TrackKind {
        VIDEO("video"), AUDIO("audio");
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
        public String label;

        public long durationMs() { return sourceOutMs - sourceInMs; }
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
