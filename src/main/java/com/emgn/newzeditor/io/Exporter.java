package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Problem;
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
    public record Settings(int width, int height, double fps, int crf, String preset) {
        public static Settings auto() { return new Settings(0, 0, 0, 20, "medium"); }
    }

    public static final class ExportException extends IOException {
        public ExportException(String msg) { super(msg); }
    }

    private final Project project;
    private final Path projectDir;
    private final Settings settings;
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
        w -= w % 2;
        h -= h % 2;
        if (fps <= 0 || fps > 120) fps = 30;

        Files.createDirectories(output.getParent());
        Path work = Files.createTempDirectory("newz-export-");
        Path partial = output.resolveSibling(output.getFileName() + ".parcial.mp4");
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
            String start = secs(c.sourceInMs), dur = secs(c.durationMs());

            // cada trecho é uma entrada própria: -ss antes do -i é rápido e, recodificando, exato no quadro
            cmd.addAll(List.of("-ss", start, "-t", dur, "-i", file));
            int src = input++;
            String v, a;
            if (info.hasVideo()) {
                v = "[" + src + ":v:0]";
            } else {
                cmd.addAll(List.of("-f", "lavfi", "-t", dur, "-i", "color=c=black:s=" + w + "x" + h + ":r=" + fpsStr));
                v = "[" + input++ + ":v]";
            }
            if (info.hasAudio()) {
                a = "[" + src + ":a:0]";
            } else {
                cmd.addAll(List.of("-f", "lavfi", "-t", dur, "-i", "anullsrc=r=48000:cl=stereo"));
                a = "[" + input++ + ":a]";
            }
            graph.append(v).append("scale=").append(w).append(':').append(h)
                 .append(":force_original_aspect_ratio=decrease,pad=").append(w).append(':').append(h)
                 .append(":(ow-iw)/2:(oh-ih)/2:black,setsar=1,fps=").append(fpsStr)
                 .append(",format=yuv420p,trim=duration=").append(dur).append(",setpts=PTS-STARTPTS[v").append(i).append("];");
            graph.append(a).append("aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo,apad,atrim=duration=")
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

        // legendas: mesmos instantes da prévia (início incluso, fim excluso)
        Timeline tl = new Timeline(project);
        String last = "[vcat]";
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
        cmd.addAll(List.of("-filter_complex", graph.toString(), "-map", last, "-map", "[aout]",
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
        return !(a.mediaId.equals(b.mediaId) && a.sourceOutMs == b.sourceInMs);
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
