package com.emgn.newzeditor.io;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * O que um vídeo tem de fora do comum e que precisa de cuidado, igual na prévia e no MP4 (defeitos conhecidos dos
 * editores abertos):
 * <ul>
 * <li><b>fundo transparente</b> (WebM do CapCut/Canva, MOV ProRes 4444 ou "animation"): em WebM a transparência vem
 * numa imagem à parte que o leitor padrão do ffmpeg ignora (o fundo saía preto), só o {@code libvpx} a lê; e a cópia
 * leve é H.264, que não tem transparência: ela guarda a máscara numa segunda imagem, embaixo da primeira, e
 * {@link #UNPACK} junta as duas;</li>
 * <li><b>quadros variáveis</b> (gravação de tela ou de celular) ou <b>imagem que começa depois do som</b>: um corte no
 * meio de um "buraco" entre dois quadros pegava o quadro seguinte e adiantava a imagem do trecho. {@link #lead} e
 * {@link #fill} leem um pouco antes e preenchem os buracos.</li>
 * </ul>
 *
 * @param alpha tem fundo transparente
 * @param decoder leitor que o ffmpeg precisa usar (null = o padrão)
 * @param steady quadros de tempo igual, desde o começo do arquivo
 * @param rate quadros por segundo para preencher os buracos (só importa quando não é {@code steady})
 */
public record VideoTraits(boolean alpha, String decoder, boolean steady, int rate) {

    public static final VideoTraits NONE = new VideoTraits(false, null, true, 30);

    /** Quanto ler antes do corte num vídeo de quadros variáveis (ms): o quadro que está na tela pode ter começado bem antes. */
    static final long LEAD_MS = 3000;

    /** Fim do nome da cópia leve que leva a máscara embaixo da imagem. */
    static final String COPY_SUFFIX = "-alfa.mp4";
    /** Imagem em cima e máscara embaixo (o {@code format} antes do split segura a cor: sem ele tudo saía cinza). */
    static final String PACK = "format=yuva420p,split[c][a];[a]alphaextract,format=yuv420p[m];[c]format=yuv420p[k];[k][m]vstack";
    /** O contrário de {@link #PACK}. Termina com vírgula. */
    static final String UNPACK = "format=yuv420p,split[c][a];[c]crop=iw:ih/2:0:0[k];[a]crop=iw:ih/2:0:ih/2,format=gray[m];[k][m]alphamerge,";

    /** Só estes tipos de arquivo podem ter transparência. */
    private static final Set<String> CAN = Set.of("webm", "mov", "mkv", "avi");
    private static final Map<String, VideoTraits> CACHE = new ConcurrentHashMap<>();

    /** Pela extensão, pode ter fundo transparente? */
    static boolean mayHaveAlpha(Path f) {
        String n = f == null ? "" : f.getFileName().toString().toLowerCase(Locale.ROOT);
        return CAN.contains(n.substring(n.lastIndexOf('.') + 1));
    }

    /** Cópia leve da prévia (sempre com quadros iguais). */
    static boolean copy(Path f) { return f.getParent() != null && f.getParent().endsWith(Path.of(".newz-cache", "previa")); }

    static boolean packed(Path f) { return f.getFileName().toString().endsWith(COPY_SUFFIX); }

    /** Pergunta ao ffprobe (uma vez por arquivo): não chame na linha da janela. */
    public static VideoTraits of(Path f) {
        if (copy(f) || packed(f) || MediaPaths.anyLength(f.toString())) return NONE;
        String key;
        try { key = MediaCache.key(f); } catch (IOException e) { return NONE; }
        VideoTraits known = CACHE.get(key);
        if (known != null) return known;
        VideoTraits a = probe(f);
        if (a == null) return NONE; // o ffprobe falhou: pergunta de novo na próxima
        CACHE.put(key, a);
        return a;
    }

    private static final Map<String, VideoTraits> QUICK = new ConcurrentHashMap<>();

    /**
     * Para a prévia: o que já se sabe, ou uma olhada rápida (só o primeiro 1 MB do arquivo). A pergunta completa leva 1 s e
     * atrasava o primeiro play; quem faz a cópia leve e o MP4 pergunta tudo ({@link #of}), e daí em diante vale a resposta deles.
     */
    static VideoTraits forPreview(Path f) {
        if (copy(f) || packed(f) || MediaPaths.anyLength(f.toString())) return NONE;
        if (!FrameReader.fullHeader(f)) return of(f);
        String key;
        try { key = MediaCache.key(f); } catch (IOException e) { return NONE; }
        VideoTraits known = CACHE.get(key);
        if (known == null) known = QUICK.get(key);
        if (known != null) return known;
        VideoTraits a = probe(f, "-probesize", "1M");
        if (a == null) return of(f);
        QUICK.put(key, a);
        return a;
    }

    private static VideoTraits probe(Path f, String... how) {
        List<String> cmd = new java.util.ArrayList<>(List.of(AppFolder.ffprobe(), "-v", "error"));
        cmd.addAll(List.of(how));
        cmd.addAll(List.of("-select_streams", "v:0", "-show_entries",
                    "stream=codec_name,pix_fmt,r_frame_rate,avg_frame_rate,start_time:stream_tags=alpha_mode:format=start_time", "-of", "default=nw=1", f.toAbsolutePath().toString()));
        try {
            Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            String out;
            try (InputStream in = p.getInputStream()) { out = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
            if (!p.waitFor(20, TimeUnit.SECONDS)) { p.destroyForcibly(); return null; }
            return p.exitValue() == 0 ? parse(out) : null;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    static VideoTraits parse(String probe) {
        String codec = "", pix = "";
        boolean mode = false;
        double real = 0, average = 0;
        List<Double> starts = new java.util.ArrayList<>(); // o do vídeo e o do arquivo, nesta ordem
        for (String line : probe.toLowerCase(Locale.ROOT).split("\\R")) {
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            String v = line.substring(eq + 1).trim();
            switch (line.substring(0, eq)) {
                case "codec_name" -> codec = v;
                case "pix_fmt" -> pix = v;
                case "r_frame_rate" -> real = MediaInfo.rate(v);
                case "avg_frame_rate" -> average = MediaInfo.rate(v);
                case "start_time" -> { try { starts.add(Double.parseDouble(v)); } catch (NumberFormatException e) { starts.add(0.0); } }
                case "tag:alpha_mode" -> mode = v.equals("1");
                default -> { }
            }
        }
        String decoder = !mode ? null : codec.equals("vp9") ? "libvpx-vp9" : codec.equals("vp8") ? "libvpx" : null;
        boolean alpha = decoder != null || pix.startsWith("yuva") || pix.startsWith("rgba") || pix.startsWith("bgra") || pix.startsWith("argb")
                || pix.startsWith("abgr") || pix.startsWith("gbrap") || pix.startsWith("ya8") || pix.startsWith("ya16");
        boolean same = real <= 0 || average <= 0 || Math.abs(real - average) <= average * 0.005;
        boolean late = starts.size() == 2 && starts.get(0) - starts.get(1) > 0.045;
        int rate = (int) Math.ceil(Math.max(24, Math.min(60, same ? average : real)) - 0.05);
        return new VideoTraits(alpha, decoder, same && !late, rate);
    }

    /** O que vai no comando do ffmpeg logo antes do {@code -i} deste arquivo. */
    public List<String> input() { return decoder == null ? List.of() : List.of("-c:v", decoder); }

    /** Quanto antes do corte começar a ler (0 = no próprio corte). */
    long lead(long inMs) { return steady ? 0 : Math.min(LEAD_MS, Math.max(0, inMs)); }

    /**
     * Filtros logo depois de abrir com {@link #lead}: repete o quadro da tela nos buracos e joga fora o que foi lido antes
     * do corte. Vazio no vídeo comum; senão termina com vírgula.
     */
    String fill(long leadMs) {
        return steady ? "" : "fps=" + rate + ":start_time=0,trim=start=" + String.format(Locale.ROOT, "%.3f", leadMs / 1000.0) + ",setpts=PTS-STARTPTS,";
    }

    /** O mesmo para o som que veio junto na mesma entrada. */
    String fillSound(long leadMs) {
        return steady ? "" : "atrim=start=" + String.format(Locale.ROOT, "%.3f", leadMs / 1000.0) + ",asetpts=PTS-STARTPTS,";
    }
}
