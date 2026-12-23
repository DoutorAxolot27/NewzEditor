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

    /** A mídia existe, mas não dá para ler (estragada, vazia ou de outro tipo). A mensagem diz o arquivo e o motivo. */
    public static final class Unreadable extends IOException {
        /** Só o motivo, sem o nome do arquivo. */
        public final String reason;

        Unreadable(Path file, String reason) {
            super("não dá para ler " + file.getFileName() + ": " + reason);
            this.reason = reason;
        }
    }

    /** O que um programa respondeu: a resposta e o primeiro aviso, separados. */
    record Answer(int exit, String out, String warning) {}

    /**
     * Roda o ffprobe e devolve a resposta sem os avisos no meio: um arquivo com um defeito pequeno (ex.: EXIF estragado) dá
     * aviso e abre normal, e o aviso misturado quebrava a leitura. Os avisos são lidos numa thread própria, para o
     * programa não parar esperando espaço no cano quando são muitos.
     */
    static Answer ask(java.util.List<String> cmd) throws IOException {
        Process p = new ProcessBuilder(cmd).start();
        String[] warning = {""};
        Thread drain = new Thread(() -> {
            try (java.io.BufferedReader r = p.errorReader(StandardCharsets.UTF_8)) {
                for (String l; (l = r.readLine()) != null; )
                    if (warning[0].isEmpty()) warning[0] = l.replaceFirst("^\\[[^\\]]*\\]\\s*", "").trim(); // sem o "[png @ 0000…]"
            } catch (IOException ignored) { }
        }, "newz-ffprobe-avisos");
        drain.setDaemon(true);
        drain.start();
        java.util.concurrent.CompletableFuture<Void> late = new java.util.concurrent.CompletableFuture<Void>().orTimeout(60, TimeUnit.SECONDS);
        late.whenComplete((x, slow) -> { if (slow != null) p.destroyForcibly(); });
        try (InputStream in = p.getInputStream()) {
            String out = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            int exit = p.waitFor();
            if (late.isCompletedExceptionally()) throw new IOException("ffprobe demorou demais");
            drain.join(2000);
            return new Answer(exit, out, warning[0]);
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("interrompido", e);
        } finally {
            late.complete(null);
        }
    }

    /**
     * A resposta do ffprobe sobre um arquivo, já conferida.
     *
     * @throws Unreadable se a mídia não pode ser lida; outra IOException se o ffprobe nem rodou
     */
    static JsonObject read(Path file, String entries) throws IOException { return read(file, entries, false); }

    /** @param quick só o que está no cabeçalho (a duração, por exemplo): não precisa analisar 5 MB do vídeo */
    static JsonObject read(Path file, String entries, boolean quick) throws IOException {
        // imagem: abre o quadro também (uma cortada no meio diz o tamanho certo, mas não abre)
        boolean still = MediaPaths.isImage(file.toString());
        if (still) entries += ":frame=width";
        String ffprobe = AppFolder.ffprobe();
        Answer a;
        try {
            java.util.List<String> cmd = new java.util.ArrayList<>(java.util.List.of(ffprobe, "-v", "error"));
            if (quick && FrameReader.fullHeader(file)) cmd.addAll(java.util.List.of("-probesize", "1M"));
            cmd.addAll(java.util.List.of("-show_entries", entries, "-of", "json", file.toAbsolutePath().toString()));
            a = ask(cmd);
        } catch (IOException e) { // o ffprobe não abriu ou demorou demais
            throw new IOException("não consegui conferir " + file.getFileName() + ": " + e.getMessage(), e);
        }
        JsonObject root = null;
        try {
            if (a.exit() == 0) root = JsonParser.parseString(a.out()).getAsJsonObject();
        } catch (RuntimeException notJson) { /* fica null: não dá para ler */ }
        JsonArray streams = root == null || !root.has("streams") ? new JsonArray() : root.getAsJsonArray("streams");
        boolean ok = !streams.isEmpty();
        for (JsonElement e : streams) {
            JsonObject s = e.getAsJsonObject();
            if (!isVideo(s)) continue;
            ok = !s.has("width") || s.get("width").getAsInt() > 0; // imagem estragada: o ffprobe "lê", mas com largura 0
            break;
        }
        if (ok && still) {
            ok = false;
            if (root.has("frames"))
                for (JsonElement e : root.getAsJsonArray("frames")) ok |= e.getAsJsonObject().has("width"); // som com nome de .png não tem
        }
        if (ok) return root;
        throw new Unreadable(file, java.nio.file.Files.size(file) == 0 ? "o arquivo está vazio"
                : "o arquivo está estragado, incompleto ou não é do tipo que o nome diz" + (a.warning().isEmpty() ? "" : " (" + a.warning().replace(file.toAbsolutePath() + ": ", "") + ")"));
    }

    /** Faixa de imagem de verdade (e não a capa de uma música)? */
    private static boolean isVideo(JsonObject s) {
        return s.has("codec_type") && s.get("codec_type").getAsString().equals("video")
                && !(s.has("disposition") && s.getAsJsonObject("disposition").has("attached_pic") && s.getAsJsonObject("disposition").get("attached_pic").getAsInt() == 1);
    }

    /** @throws Unreadable se a mídia não pode ser lida */
    public static MediaInfo probe(Path file) throws IOException {
        JsonArray streams = read(file, "stream=codec_type,codec_name,width,height,avg_frame_rate,r_frame_rate:stream_disposition=attached_pic:stream_tags=title,name,handler_name,rotate:stream_side_data=rotation")
                .getAsJsonArray("streams");
        boolean video = false, audio = false;
        int w = 0, h = 0;
        double fps = 0;
        java.util.List<String> codecs = new java.util.ArrayList<>(), titles = new java.util.ArrayList<>();
        for (JsonElement e : streams) {
            JsonObject s = e.getAsJsonObject();
            String type = s.has("codec_type") ? s.get("codec_type").getAsString() : "";
            if (isVideo(s) && !video) {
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
