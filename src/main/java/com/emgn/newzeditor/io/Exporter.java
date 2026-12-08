package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.ColorMath;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.DoubleConsumer;
import java.util.stream.Stream;

/**
 * Exporta a montagem para MP4 (H.264 + AAC) com o ffmpeg, igual à prévia:
 * mesmos trechos, mesma ordem, legendas queimadas no vídeo nos mesmos instantes.
 * Os arquivos de mídia originais só são lidos.
 */
public final class Exporter {

    /** Configuração da saída. Tamanho e fps vêm da 1ª mídia com vídeo quando ficam em 0. */
    /** maxHeight: altura máxima do vídeo (0 = a do original); audioOnly: só o som, em .m4a. */
    public record Settings(int width, int height, double fps, int crf, String preset, int maxHeight, boolean audioOnly) {
        public static Settings auto() { return new Settings(0, 0, 0, 20, "medium", 0, false); }
        /** Mesma coisa com outra qualidade (como no Clipchamp: 1080p, 720p, 480p ou só o áudio). */
        public Settings quality(int maxH, boolean audio) { return new Settings(width, height, fps, crf, preset, maxH, audio); }
    }

    public static final class ExportException extends IOException {
        public ExportException(String msg) { super(msg); }
    }

    private final Project project;
    private final Path projectDir;
    private final Settings settings;
    /**
     * Desenha os quadros de um texto animado em PNG com transparência (quem desenha é a tela, com o JavaFX,
     * pela mesma conta da prévia). Devolve o arquivo de lista do ffmpeg (formato ffconcat, com a duração de cada quadro).
     */
    public interface TextFrames {
        Path render(Project.Clip clip, int width, int height, double fps, Path dir) throws IOException;
    }

    private TextFrames textFrames;

    /** Quem desenha os textos animados (sem isso, um projeto com texto não exporta). */
    public Exporter withTextFrames(TextFrames t) { this.textFrames = t; return this; }

    private final AtomicBoolean cancelled = new AtomicBoolean();
    private volatile Process process;

    public Exporter(Project project, Path projectDir, Settings settings) {
        this.project = project;
        this.projectDir = projectDir;
        this.settings = settings;
    }

    public void cancel() {
        cancelled.set(true);
        Process p = process;
        if (p != null) p.destroy();
    }

    /** Caminho sugerido: pasta do projeto / exportado / nome-do-projeto.mp4 */
    public static Path suggestedOutput(Path projectFile) {
        String name = projectFile.getFileName().toString().replaceAll("(?i)\\.newz\\.json$|\\.json$", "");
        return projectFile.toAbsolutePath().getParent().resolve("exportado").resolve(name + ".mp4");
    }

    /**
     * Exporta. progress recebe de 0 a 1. Bloqueia até terminar: chame fora da thread da tela.
     */
    public void export(Path output, MediaProbe probe, DoubleConsumer progress) throws IOException {
        List<Problem> problems = ProjectValidator.validate(project, projectDir, probe);
        if (project.clips.isEmpty()) throw new ExportException("O projeto está vazio: adicione uma mídia antes de exportar.");
        List<Problem> errors = problems.stream().filter(Problem::isError).toList();
        if (!errors.isEmpty())
            throw new ExportException("O projeto tem problemas; corrija antes de exportar:\n"
                    + String.join("\n", errors.stream().map(Problem::toString).toList()));
        output = output.toAbsolutePath().normalize();
        for (Project.Media m : project.media)
            if (MediaPaths.resolve(projectDir, m.path).toAbsolutePath().normalize().equals(output))
                throw new ExportException("O MP4 não pode ter o mesmo caminho de uma mídia original (" + m.path + ").");

        Map<String, MediaInfo> infos = new HashMap<>();
        for (Project.Media m : project.media) infos.put(m.id, MediaInfo.probe(MediaPaths.resolve(projectDir, m.path)));

        int w = settings.width(), h = settings.height();
        double fps = settings.fps();
        if (project.output != null) {
            if (w <= 0 || h <= 0) { w = project.output.width; h = project.output.height; }
            if (fps <= 0) fps = project.output.fps;
        }
        for (Project.Clip c : project.clips) {
            MediaInfo i = infos.get(c.mediaId);
            if (i.hasVideo()) {
                if (w <= 0 || h <= 0) { w = i.width(); h = i.height(); }
                if (fps <= 0) fps = i.fps();
                break;
            }
        }
        if (w <= 0 || h <= 0) { w = 1920; h = 1080; }
        // qualidade escolhida: diminui mantendo a proporção (só áudio: vídeo pequeno, que é jogado fora)
        int maxH = settings.audioOnly() ? 144 : settings.maxHeight();
        if (maxH > 0 && h > maxH) { w = (int) Math.round((double) w * maxH / h); h = maxH; w -= w % 2; }
        w -= w % 2;
        h -= h % 2;
        if (fps <= 0 || fps > 120) fps = 30;

        Files.createDirectories(output.getParent());
        Path work = Files.createTempDirectory("newz-export-");
        Path partial = output.resolveSibling(output.getFileName() + (settings.audioOnly() ? ".parcial.m4a" : ".parcial.mp4"));
        try {
            List<String> cmd = buildCommand(infos, w, h, fps, work, partial);
            run(cmd, work, new Timeline(project).mainTotalMs(), progress);
            if (cancelled.get()) throw new ExportException("Exportação cancelada.");
            Files.move(partial, output, StandardCopyOption.REPLACE_EXISTING);
            progress.accept(1.0);
        } finally {
            Files.deleteIfExists(partial);
            deleteTree(work);
        }
    }

    /** Volume do trecho no MP4: faixa principal muda = 0; senão volume da faixa × do trecho (até 200 % cada). */
    double volumeOf(Project.Clip c) {
        Project.Track t = project.main;
        if (t == null) return c.volume == null ? 1 : c.volume;
        if (t.muted) return 0;
        return Math.max(0, (t.volume == null ? 1 : t.volume) * (c.volume == null ? 1 : c.volume));
    }

    /** Volume de um trecho de faixa extra: faixa muda = 0; senão volume da faixa × do trecho. */
    static double extraVolume(Project.Track t, Project.Clip c) {
        if (t.muted) return 0;
        return Math.max(0, (t.volume == null ? 1 : t.volume) * (c.volume == null ? 1 : c.volume));
    }

    /**
     * Ajustar cores (v4) em filtros do ffmpeg, com as mesmas contas da prévia ({@link ColorMath}): saturação, exposição e
     * contraste, temperatura e transparência (com alfa: some aos poucos; sem alfa, na principal: escurece até o preto).
     */
    static String colorFilters(Project.ColorAdjust c, boolean alpha) {
        if (c == null || c.isNeutral()) return "";
        StringBuilder f = new StringBuilder();
        double s = ColorMath.saturation(c);
        if (Math.abs(s - 1) > 1e-4) f.append(",hue=s=").append(fmt(s));
        f.append(alpha ? ",format=rgba" : ",format=rgb24");
        double b = ColorMath.brightness(c), k = ColorMath.contrast(c);
        if (Math.abs(b) > 1e-4 || Math.abs(k - 1) > 1e-4) {
            String v = b >= 0 ? "(val+(255-val)*" + fmt(b) + ")" : "(val*" + fmt(1 + b) + ")";
            String e = "clip((" + v + "-127.5)*" + fmt(k) + "+127.5\\,0\\,255)";
            f.append(",lutrgb=r=").append(e).append(":g=").append(e).append(":b=").append(e);
        }
        double[] m = ColorMath.temperature(c);
        double a = ColorMath.opacity(c);
        double mul = alpha ? 1 : a;
        if (Math.abs(m[0] * mul - 1) > 1e-4 || Math.abs(m[1] * mul - 1) > 1e-4 || Math.abs(m[2] * mul - 1) > 1e-4 || (alpha && a < 1)) {
            f.append(",colorchannelmixer=rr=").append(fmt(m[0] * mul)).append(":gg=").append(fmt(m[1] * mul)).append(":bb=").append(fmt(m[2] * mul));
            if (alpha) f.append(":aa=").append(fmt(a));
        }
        return f.toString();
    }

    /** Monta o comando do ffmpeg. Público para os testes e para conferência. */
    List<String> buildCommand(Map<String, MediaInfo> infos, int w, int h, double fps, Path work, Path out) throws IOException {
        List<String> cmd = new ArrayList<>(List.of(ffmpeg(), "-hide_banner", "-nostdin", "-y",
                "-loglevel", "error", "-progress", "pipe:1", "-nostats"));
        StringBuilder graph = new StringBuilder();
        String fpsStr = fmt(fps);
        int input = 0;
        StringBuilder concatIn = new StringBuilder();
        for (int i = 0; i < project.clips.size(); i++) {
            Project.Clip c = project.clips.get(i);
            MediaInfo info = infos.get(c.mediaId);
            String file = MediaPaths.resolve(projectDir, project.media(c.mediaId).path).toAbsolutePath().toString();
            String start = secs(c.sourceInMs), dur = secs(c.durationMs()), srcDur = secs(c.sourceSpanMs());

            // cada trecho é uma entrada própria: -ss antes do -i é rápido e, recodificando, exato no quadro
            cmd.addAll(List.of("-ss", start, "-t", srcDur, "-i", file));
            int src = input++;
            String v, a;
            if (info.hasVideo()) {
                v = "[" + src + ":v:0]";
            } else {
                cmd.addAll(List.of("-f", "lavfi", "-t", srcDur, "-i", "color=c=black:s=" + w + "x" + h + ":r=" + fpsStr));
                v = "[" + input++ + ":v]";
            }
            if (info.hasAudio()) {
                a = "[" + src + ":a:0]";
            } else {
                cmd.addAll(List.of("-f", "lavfi", "-t", srcDur, "-i", "anullsrc=r=48000:cl=stereo"));
                a = "[" + input++ + ":a]";
            }
            graph.append(v).append(speedVideo(c)).append("scale=").append(w).append(':').append(h)
                 .append(":force_original_aspect_ratio=decrease,pad=").append(w).append(':').append(h)
                 .append(":(ow-iw)/2:(oh-ih)/2:black,setsar=1").append(colorFilters(c.color, false)).append(",fps=").append(fpsStr)
                 .append(",format=yuv420p,trim=duration=").append(dur).append(",setpts=PTS-STARTPTS[v").append(i).append("];");
            graph.append(a).append("aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo").append(speedAudio(c)).append(",apad,atrim=duration=")
                 .append(dur).append(",asetpts=PTS-STARTPTS");
            double vol = volumeOf(c);
            if (Math.abs(vol - 1) > 0.0005) graph.append(",volume=").append(fmt(vol));
            // corte suave: fade de 10 ms no som de cada lado de um corte (evita o "estalo"); juntas contínuas ficam sem fade
            if (i > 0 && isCut(project.clips.get(i - 1), c)) graph.append(",afade=t=in:st=0:d=").append(secs(FADE_MS));
            if (i < project.clips.size() - 1 && isCut(c, project.clips.get(i + 1)) && c.durationMs() > 2 * FADE_MS)
                graph.append(",afade=t=out:st=").append(secs(c.durationMs() - FADE_MS)).append(":d=").append(secs(FADE_MS));
            graph.append("[a").append(i).append("];");
            concatIn.append("[v").append(i).append("][a").append(i).append(']');
        }
        graph.append(concatIn).append("concat=n=").append(project.clips.size()).append(":v=1:a=1[vcat][aout]");

        Timeline tl = new Timeline(project);
        long mainTotal = tl.mainTotalMs();
        String last = "[vcat]";
        List<String> extraAudio = new ArrayList<>();
        int ov = 0;

        // faixas extras de vídeo/imagem (na ordem: a de depois fica por cima) e o som de todas as faixas extras
        for (Project.Track t : project.extraTracks()) {
            for (Project.Clip c : t.clips) {
                if (c.timelineStartMs == null || c.isText()) continue;
                long s = c.timelineStartMs;
                if (s >= mainTotal) continue; // depois do fim da montagem: não entra
                long d = Math.min(c.durationMs(), mainTotal - s);
                Project.Media m = project.media(c.mediaId);
                MediaInfo info = infos.get(c.mediaId);
                if (m == null || info == null) continue;
                boolean image = MediaPaths.isImage(m.path);
                // faixas livres: cada item diz o que é; faixa abaixo da principal fica atrás dela (só o som aparece)
                boolean video = !project.isBelowMain(t) && !t.hidden && project.kindOf(c) == Project.TrackKind.VIDEO && (image || info.hasVideo());
                double vol = extraVolume(t, c);
                boolean audio = !image && info.hasAudio() && vol > 0.0005;
                if (!video && !audio) continue;
                String file = MediaPaths.resolve(projectDir, m.path).toAbsolutePath().toString();
                if (image) cmd.addAll(List.of("-loop", "1", "-framerate", fpsStr, "-t", secs(d), "-i", file));
                else cmd.addAll(List.of("-ss", secs(c.sourceInMs), "-t", secs(c.toSource(d)), "-i", file));
                int src = input++;
                if (video) {
                    String layer = "[ov" + ov + "]", out2 = "[vo" + ov + "]";
                    ov++;
                    // igual à prévia: cabe inteiro no quadro, no meio, sem esticar
                    graph.append(";[").append(src).append(":v:0]").append(image ? "" : speedVideo(c)).append("scale=").append(w).append(':').append(h)
                         .append(":force_original_aspect_ratio=decrease,fps=").append(fpsStr)
                         .append(",format=").append(image ? "rgba" : "yuva420p").append(colorFilters(c.color, true))
                         .append(",trim=duration=").append(secs(d))
                         .append(",setpts=PTS-STARTPTS+").append(secs(s)).append("/TB").append(layer);
                    graph.append(';').append(last).append(layer)
                         .append("overlay=x=(W-w)/2:y=(H-h)/2:eof_action=pass:repeatlast=0")
                         .append(":enable='gte(t,").append(secs(s)).append(")*lt(t,").append(secs(s + d)).append(")'").append(out2);
                    last = out2;
                }
                if (audio) {
                    String al = "[xa" + extraAudio.size() + "]";
                    graph.append(";[").append(src).append(":a:0]aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo").append(speedAudio(c))
                         .append(",atrim=duration=").append(secs(d)).append(",asetpts=PTS-STARTPTS");
                    if (Math.abs(vol - 1) > 0.0005) graph.append(",volume=").append(fmt(vol));
                    if (s > 0) graph.append(",adelay=delays=").append(s).append(":all=1");
                    graph.append(al);
                    extraAudio.add(al);
                }
            }
        }

        // textos animados: quadros desenhados pela mesma conta da prévia, por cima dos vídeos e abaixo das legendas
        for (Project.Track t : project.extraTracks()) {
            if (t.hidden || project.isBelowMain(t)) continue;
            for (Project.Clip c : t.clips) {
                if (c.timelineStartMs == null || !c.isText()) continue;
                long s = c.timelineStartMs;
                if (s >= mainTotal) continue;
                long d = Math.min(c.durationMs(), mainTotal - s);
                if (textFrames == null) throw new ExportException("Este projeto tem texto animado: exporte pela janela do editor.");
                Path list = textFrames.render(c, w, h, fps, work.resolve("texto-" + c.id));
                cmd.addAll(List.of("-f", "concat", "-safe", "0", "-i", list.toAbsolutePath().toString()));
                int src = input++;
                String layer = "[ov" + ov + "]", out2 = "[vo" + ov + "]";
                ov++;
                graph.append(";[").append(src).append(":v:0]fps=").append(fpsStr).append(",format=rgba")
                     .append(",trim=duration=").append(secs(d))
                     .append(",setpts=PTS-STARTPTS+").append(secs(s)).append("/TB").append(layer);
                graph.append(';').append(last).append(layer).append("overlay=0:0:eof_action=pass:repeatlast=0")
                     .append(":enable='gte(t,").append(secs(s)).append(")*lt(t,").append(secs(s + d)).append(")'").append(out2);
                last = out2;
            }
        }
        if (ov > 0) {
            graph.append(';').append(last).append("format=yuv420p[vlayers]");
            last = "[vlayers]";
        }
        String audioOut = "[aout]";
        if (!extraAudio.isEmpty()) {
            // mistura sem baixar o volume de ninguém (como a prévia: cada um no seu volume)
            graph.append(";[aout]");
            for (String a : extraAudio) graph.append(a);
            graph.append("amix=inputs=").append(extraAudio.size() + 1).append(":duration=first:dropout_transition=0:normalize=0[amix]");
            audioOut = "[amix]";
        }

        // legendas: mesmos instantes da prévia (início incluso, fim excluso)
        String font = fontFile();
        for (int k = 0; k < project.captions.size(); k++) {
            Project.Caption c = project.captions.get(k);
            Path txt = work.resolve("legenda-" + k + ".txt");
            Files.writeString(txt, c.text.replace("\r\n", "\n"), StandardCharsets.UTF_8);
            String s = secs(tl.captionStartMs(c)), e = secs(tl.captionEndMs(c));
            String next = "[vt" + k + "]";
            graph.append(';').append(last).append("drawtext=")
                 .append(font == null ? "font=Sans" : "fontfile='" + escapeFilterPath(font) + "'")
                 .append(":textfile=").append(txt.getFileName())
                 .append(":expansion=none:fontcolor=white:fontsize=h*0.05:line_spacing=6")
                 .append(":box=1:boxcolor=black@0.72:boxborderw=14")
                 .append(":x=(w-text_w)/2:y=h-text_h-h*0.07")
                 .append(":enable='gte(t,").append(s).append(")*lt(t,").append(e).append(")'")
                 .append(next);
            last = next;
        }
        if (settings.audioOnly()) { // só o som: o vídeo da montagem vai para um "ralo" (nullsink)
            graph.append(';').append(last).append("nullsink");
            cmd.addAll(List.of("-filter_complex", graph.toString(), "-map", audioOut,
                    "-c:a", "aac", "-b:a", "192k", "-ar", "48000",
                    "-movflags", "+faststart", "-t", secs(tl.mainTotalMs()), out.toAbsolutePath().toString()));
            return cmd;
        }
        cmd.addAll(List.of("-filter_complex", graph.toString(), "-map", last, "-map", audioOut,
                "-c:v", "libx264", "-preset", settings.preset(), "-crf", String.valueOf(settings.crf()),
                "-pix_fmt", "yuv420p", "-r", fpsStr,
                "-c:a", "aac", "-b:a", "192k", "-ar", "48000",
                "-movflags", "+faststart", "-t", secs(tl.mainTotalMs()), out.toAbsolutePath().toString()));
        return cmd;
    }

    private void run(List<String> cmd, Path work, long totalMs, DoubleConsumer progress) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(work.toFile());
        Process p = pb.start();
        process = p;
        StringBuilder err = new StringBuilder();
        Thread drain = new Thread(() -> {
            try (InputStream in = p.getErrorStream()) {
                err.append(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException ignored) { }
        }, "newz-ffmpeg-stderr");
        drain.setDaemon(true);
        drain.start();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("out_time_us=") || line.startsWith("out_time_ms=")) {
                    try {
                        long us = Long.parseLong(line.substring(line.indexOf('=') + 1).trim());
                        if (totalMs > 0) progress.accept(Math.min(0.99, us / 1000.0 / totalMs));
                    } catch (NumberFormatException ignored) { }
                }
            }
        }
        int code;
        try {
            code = p.waitFor();
            drain.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
            throw new ExportException("Exportação interrompida.");
        } finally {
            process = null;
        }
        if (cancelled.get()) throw new ExportException("Exportação cancelada.");
        if (code != 0) throw new ExportException("O ffmpeg falhou (código " + code + "):\n" + err.toString().trim());
    }

    /** Duração do fade de áudio em cada lado de um corte. */
    static final long FADE_MS = 10;

    /** Há corte entre a e b se b não continua exatamente de onde a parou. */
    static boolean isCut(Project.Clip a, Project.Clip b) {
        return !(a.mediaId.equals(b.mediaId) && a.sourceOutMs == b.sourceInMs && java.util.Objects.equals(a.speed, b.speed));
    }

    /** Velocidade (v6) no vídeo: os quadros ficam mais perto (rápido) ou mais longe (lento). Vazio em 1×. */
    public static String speedVideo(Project.Clip c) {
        return c.speed == null || c.speed == 1 ? "" : "setpts=(PTS-STARTPTS)/" + fmt(c.speed()) + ",";
    }

    /** Velocidade no som sem mudar o tom (atempo; cada filtro aceita de 0,5 a 2, então encadeia). Vazio em 1×. */
    public static String speedAudio(Project.Clip c) {
        if (c.speed == null || c.speed == 1) return "";
        StringBuilder sb = new StringBuilder();
        double s = c.speed();
        while (s < 0.5) { sb.append(",atempo=0.5"); s /= 0.5; }
        while (s > 2) { sb.append(",atempo=2"); s /= 2; }
        if (Math.abs(s - 1) > 1e-6) sb.append(",atempo=").append(fmt(s));
        return sb.toString();
    }

    // ---------- plataforma ----------

    /** O executável do ffmpeg (para quem está fora deste pacote, como o autoteste). */
    public static String ffmpegCommand() { return ffmpeg(); }

    static String ffmpeg() {
        String env = System.getenv("NEWZ_FFMPEG");
        return env != null && !env.isBlank() ? env : "ffmpeg";
    }

    /** Fonte das legendas por sistema. null = deixa o ffmpeg escolher pelo fontconfig. */
    static String fontFile() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        List<String> candidates = os.contains("win")
                ? List.of(System.getenv().getOrDefault("WINDIR", "C:\\Windows") + "\\Fonts\\segoeui.ttf",
                          System.getenv().getOrDefault("WINDIR", "C:\\Windows") + "\\Fonts\\arial.ttf")
                : os.contains("mac")
                ? List.of("/System/Library/Fonts/Supplemental/Arial.ttf", "/Library/Fonts/Arial.ttf", "/System/Library/Fonts/Helvetica.ttc")
                : List.of("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", "/usr/share/fonts/TTF/DejaVuSans.ttf",
                          "/usr/share/fonts/dejavu/DejaVuSans.ttf", "/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf");
        for (String c : candidates) if (Files.isRegularFile(Path.of(c))) return c;
        return null;
    }

    /** C:\Windows\Fonts\a.ttf → C\:/Windows/Fonts/a.ttf (escape exigido pelos filtros do ffmpeg). */
    static String escapeFilterPath(String path) {
        return path.replace('\\', '/').replace(":", "\\:").replace("'", "\\'");
    }

    private static String secs(long ms) {
        return String.format(Locale.ROOT, "%d.%03d", ms / 1000, ms % 1000);
    }

    private static String fmt(double d) {
        if (Math.abs(d - Math.rint(d)) < 1e-6) return String.valueOf((long) Math.rint(d));
        return String.format(Locale.ROOT, "%.5f", d);
    }

    private static void deleteTree(Path dir) {
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> { try { Files.delete(p); } catch (IOException ignored) { } });
        } catch (IOException ignored) { }
    }
}
