package com.emgn.newzeditor.io;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** Faixas de uma mídia (vídeo/áudio), tamanho e quadros por segundo, lidos pelo ffprobe. audioCodecs/audioTitles: uma entrada por faixa de áudio. */
public record MediaInfo(boolean hasVideo, boolean hasAudio, int width, int height, double fps,
                        java.util.List<String> audioCodecs, java.util.List<String> audioTitles) {

    public int audioStreams() { return audioCodecs.size(); }

    public static MediaInfo probe(Path file) throws IOException {
        String ffprobe = System.getenv("NEWZ_FFPROBE");
        if (ffprobe == null || ffprobe.isBlank()) ffprobe = "ffprobe";
        Process p = new ProcessBuilder(ffprobe, "-v", "error", "-show_entries",
                "stream=codec_type,codec_name,width,height,avg_frame_rate,r_frame_rate:stream_disposition=attached_pic:stream_tags=title,name,handler_name,rotate:stream_side_data=rotation",
                "-of", "json", file.toAbsolutePath().toString()).redirectErrorStream(true).start();
        String out;
        try (InputStream in = p.getInputStream()) { out = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
        try {
            if (!p.waitFor(20, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IOException("ffprobe demorou demais"); }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrompido", e);
        }
        if (p.exitValue() != 0) throw new IOException("ffprobe não leu " + file.getFileName() + ": " + out.trim());
        boolean video = false, audio = false;
        int w = 0, h = 0;
        double fps = 0;
        java.util.List<String> codecs = new java.util.ArrayList<>(), titles = new java.util.ArrayList<>();
        JsonArray streams = JsonParser.parseString(out).getAsJsonObject().getAsJsonArray("streams");
        for (JsonElement e : streams) {
            JsonObject s = e.getAsJsonObject();
            String type = s.has("codec_type") ? s.get("codec_type").getAsString() : "";
            boolean cover = s.has("disposition") && s.getAsJsonObject("disposition").has("attached_pic")
                    && s.getAsJsonObject("disposition").get("attached_pic").getAsInt() == 1;
            if (type.equals("video") && !cover && !video) {
                video = true;
                w = s.has("width") ? s.get("width").getAsInt() : 0;
                h = s.has("height") ? s.get("height").getAsInt() : 0;
                if (sideways(s)) { int x = w; w = h; h = x; } // celular em pé: a imagem é gravada deitada, com o giro anotado
                fps = rate(s, "avg_frame_rate");
                double real = rate(s, "r_frame_rate");
                // quadros variáveis: a média (ex.: 47,3) não serve para o MP4; vale o ritmo da gravação (60)
                if (fps <= 0 || real > fps * 1.005 && real <= fps * 2.05 && real <= 120) fps = real;
            } else if (type.equals("audio")) {
                audio = true;
                codecs.add(s.has("codec_name") ? s.get("codec_name").getAsString() : "");
                JsonObject tags = s.has("tags") ? s.getAsJsonObject("tags") : null;
                titles.add(title(tags));
            }
        }
        return new MediaInfo(video, audio, w, h, fps, java.util.List.copyOf(codecs), java.util.List.copyOf(titles));
    }

    /** Nome da faixa de áudio (title, name ou handler_name), sem os nomes genéricos dos programas ("SoundHandler"…). */
    private static String title(JsonObject tags) {
        if (tags == null) return "";
        for (String k : new String[]{"title", "name", "handler_name"}) {
            if (!tags.has(k)) continue;
            String v = tags.get(k).getAsString().trim();
            String low = v.toLowerCase(java.util.Locale.ROOT);
            if (v.isEmpty() || low.contains("handler") || low.startsWith("core media") || low.startsWith("iso media")) continue;
            return v;
        }
        return "";
    }

    /** O vídeo aparece girado de lado (90 ou 270 graus)? */
    private static boolean sideways(JsonObject s) {
        double r = 0;
        try {
            if (s.has("tags") && s.getAsJsonObject("tags").has("rotate")) r = s.getAsJsonObject("tags").get("rotate").getAsDouble();
            if (s.has("side_data_list")) for (JsonElement e : s.getAsJsonArray("side_data_list"))
                if (e.getAsJsonObject().has("rotation")) r = e.getAsJsonObject().get("rotation").getAsDouble();
        } catch (RuntimeException e) {
            return false;
        }
        return Math.abs(Math.round(r)) % 180 == 90;
    }

    private static double rate(JsonObject s, String key) { return s.has(key) ? rate(s.get(key).getAsString()) : 0; }

    /** "30000/1001" → 29,97 (0 se não der). */
    static double rate(String text) {
        String[] parts = text.split("/");
        try {
            double n = Double.parseDouble(parts[0]);
            double d = parts.length > 1 ? Double.parseDouble(parts[1]) : 1;
            return d == 0 ? 0 : n / d;
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
