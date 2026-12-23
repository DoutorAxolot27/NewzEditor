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
    /**
     * encoder: "auto" (placa de vídeo NVIDIA quando existir, senão x264) ou "cpu" (sempre x264).
     * intermediate: bloco de trabalho da exportação em partes (.mkv leve, som sem perda), não o vídeo final.
     */
    public record Settings(int width, int height, double fps, int crf, String preset, int maxHeight, boolean audioOnly,
                           String encoder, boolean intermediate) {
        public Settings(int width, int height, double fps, int crf, String preset, int maxHeight, boolean audioOnly) {
            this(width, height, fps, crf, preset, maxHeight, audioOnly, "auto", false);
        }
        public static Settings auto() { return new Settings(0, 0, 0, 20, "medium", 0, false); }
        /** Mesma coisa com outra qualidade (como no Clipchamp: 1080p, 720p, 480p ou só o áudio). */
        public Settings quality(int maxH, boolean audio) { return new Settings(width, height, fps, crf, preset, maxH, audio, encoder, intermediate); }
        /** Exportação de teste: 720p, 30 fps, rápida (só para conferir). */
        public Settings draft() { return new Settings(width, height, 30, 26, "ultrafast", 720, false, encoder, intermediate); }
        public Settings withEncoder(String e) { return new Settings(width, height, fps, crf, preset, maxHeight, audioOnly, e, intermediate); }
        boolean gpu() { return !"cpu".equals(encoder) && gpuAvailable(); }
    }

    private static volatile Boolean gpu;

    /** A placa de vídeo NVIDIA codifica H.264? (testa uma vez: 5 quadros pequenos com h264_nvenc) */
    public static boolean gpuAvailable() {
        Boolean g = gpu;
        if (g != null) return g;
        // para imitar (ou contornar) um computador sem placa NVIDIA
        if (System.getenv("NEWZ_SEM_PLACA") != null) return gpu = false;
        boolean ok = false;
        try {
            Process p = new ProcessBuilder(ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-f", "lavfi", "-i",
                    "color=c=black:s=256x144:r=30", "-frames:v", "5", "-c:v", "h264_nvenc", "-f", "null", "-")
                    .redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            ok = p.waitFor(20, java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException | InterruptedException | RuntimeException e) {
            ok = false;
        }
        gpu = ok;
        return ok;
    }

    /** Argumentos do codificador de vídeo: placa de vídeo (NVENC) ou x264. */
    static List<String> videoCodec(Settings s, boolean useGpu) {
        List<String> a = new ArrayList<>(videoCodecBase(s, useGpu));
        // rápido (teste e Prévia): um quadro-chave por segundo, para o player pular para qualquer ponto na hora
        if ("ultrafast".equals(s.preset()) && !s.intermediate()) a.addAll(List.of("-g", "30"));
        return a;
    }

    private static List<String> videoCodecBase(Settings s, boolean useGpu) {
        if (useGpu) {
            return s.intermediate()
                    // bloco de trabalho: quase sem perda e o mais rápido possível (ainda vai ser recodificado)
                    ? List.of("-c:v", "h264_nvenc", "-preset", "p1", "-rc", "constqp", "-qp", "16")
                    : List.of("-c:v", "h264_nvenc", "-preset", "ultrafast".equals(s.preset()) ? "p1" : "p4", "-tune", "hq", // p4: 1,6 vez mais rápido que o p5, com a mesma imagem (SSIM 0,9291 x 0,9293)
                              "-rc", "vbr", "-cq", String.valueOf(s.crf() + 3), "-b:v", "0", "-bf", "2"); // +3: o NVENC gasta mais bits que o x264 no mesmo número (medido: 27 Mbps com 20)
        }
        return s.intermediate()
                ? List.of("-c:v", "libx264", "-preset", "superfast", "-crf", "15")
                : List.of("-c:v", "libx264", "-preset", s.preset(), "-crf", String.valueOf(s.crf()));
    }

    public static final class ExportException extends IOException {
        public ExportException(String msg) { super(msg); }
    }

    private final Project project;
    private final Path projectDir;
    private final Settings settings;
    /**
     * Desenha os quadros de um texto animado em PNG com transparência (quem desenha é a tela, com o JavaFX,
     * pela mesma conta da prévia). Devolve o arquivo de lista do ffmpeg (formato ffconcat, com a duração de cada quadro) e
     * onde a imagem entra no quadro do vídeo: ela tem só o pedaço em que o texto aparece.
     */
    public interface TextFrames {
        Drawn render(Project.Clip clip, int width, int height, double fps, Path dir) throws IOException;
    }

    /** Os quadros de um texto: a lista e o canto (em cima, à esquerda) em que entram. */
    public record Drawn(Path list, int x, int y) {}

    /** Nivelar o som no fim (loudnorm de 2 passadas, -16 LUFS, pico -1,5 dBTP). A janela e o terminal ligam; os testes não. */
    private boolean levelSound;

    public Exporter withLevelSound(boolean on) { this.levelSound = on; return this; }

    /** Alvo do nivelamento (o canal de referência fica perto de -17 LUFS). */
    public static final double LEVEL_LUFS = -16, LEVEL_TP = -1.5;

    private TextFrames textFrames;

    /** Quem desenha os textos animados (sem isso, um projeto com texto não exporta). */
    public Exporter withTextFrames(TextFrames t) { this.textFrames = t; return this; }

    /** Codificar na placa de vídeo (decidido no export; nos testes do comando fica no x264). */
    boolean useGpu;
    /** Bloco da exportação em partes: há um corte antes do 1º trecho / depois do último (fade de 10 ms na emenda). */
    boolean fadeInFirst, fadeOutLast;

    private final AtomicBoolean cancelled = new AtomicBoolean();
    private volatile Process process;
    /** Os que estão fazendo os pedaços agora (cancelar para todos). */
    private final java.util.Set<Exporter> helpers = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public Exporter(Project project, Path projectDir, Settings settings) {
        this.project = project;
        this.projectDir = projectDir;
        this.settings = settings;
    }

    public void cancel() {
        cancelled.set(true);
        Process p = process;
        if (p != null) p.destroy();
        for (Exporter e : helpers) e.cancel();
    }

    /** Caminho sugerido: pasta do projeto / exportado / nome-do-projeto.mp4 */
    public static Path suggestedOutput(Path projectFile) { return suggestedOutput(projectFile, null); }

    /** Preferência com a pasta dos vídeos exportados (vazia = exportado/ dentro de cada projeto). */
    public static final String PREF_FOLDER = "pastaExportados";

    /** A pasta escolhida nas Configurações (null = a de cada projeto). Vale para a janela e para o terminal. */
    public static Path exportFolderPref() {
        String s = AppFolder.prefs().get(PREF_FOLDER, "").trim();
        return s.isEmpty() ? null : Path.of(s);
    }

    /**
     * Caminho sugerido. Sem pasta escolhida: pasta do projeto / exportado / nome.mp4. Com pasta (ex.: Z:/Exportados):
     * pasta / nome-da-pasta-do-projeto.mp4 (os projetos se chamam todos projeto.newz.json e iam ter o mesmo nome).
     */
    public static Path suggestedOutput(Path projectFile, Path folder) {
        String name = projectFile.getFileName().toString().replaceAll("(?i)\\.newz\\.json$|\\.json$", "");
        Path dir = projectFile.toAbsolutePath().getParent();
        if (folder == null) return dir.resolve("exportado").resolve(name + ".mp4");
        if (name.equalsIgnoreCase("projeto") && dir.getFileName() != null) name = dir.getFileName().toString();
        return folder.resolve(name + ".mp4");
    }

    /**
     * Aviso de pouco espaço: null se no disco da pasta de saída cabem o MP4 ({@code video} bytes), os arquivos
     * temporários ({@code work}) e uma folga. A pasta pode ainda não existir: vale o disco dela.
     */
    public static String lowSpaceWarning(Path output, long video, long work) {
        Path dir = output.toAbsolutePath().getParent();
        while (dir != null && !Files.exists(dir)) dir = dir.getParent();
        if (dir == null) return null;
        try {
            long free = Files.getFileStore(dir).getUsableSpace();
            if (free / 1.5 >= (double) video + work) return null;
            String disk = dir.getRoot() == null ? dir.toString() : dir.getRoot().toString();
            if (work <= 0) return com.emgn.newzeditor.Idioma.t("Pouco espaço em {0}: {1} livres, e o vídeo deve ficar com uns {2}.", disk, gb(free), gb(video));
            return com.emgn.newzeditor.Idioma.t("Pouco espaço em {0}: {1} livres. O vídeo deve ficar com uns {2} e, só enquanto exporta, os arquivos temporários usam mais uns {3}.",
                    disk, gb(free), gb(video), gb(work));
        } catch (IOException e) {
            return null;
        }
    }

    static String gb(long bytes) {
        return bytes >= 1e9 ? String.format(Locale.ROOT, "%.1f GB", bytes / 1e9) : String.format(Locale.ROOT, "%d MB", Math.max(1, bytes / 1_000_000));
    }

    /** Tamanho aproximado do arquivo final: uns 0,17 bit por pixel por quadro no vídeo (medido em gravações de jogo) e 192 kbit/s no som. */
    public static long estimatedBytes(Project p, Settings s) { return estimate(p, s)[0]; }

    /** O que os arquivos temporários ocupam a mais durante a exportação (0 = quase nada). */
    public static long workBytes(Project p, Settings s) { return estimate(p, s)[1]; }

    private static long[] estimate(Project p, Settings s) {
        int w = p.output != null ? p.output.width : 1920, h = p.output != null ? p.output.height : 1080;
        double fps = p.output != null && p.output.fps > 0 ? p.output.fps : 30;
        if (s.fps() > 0) fps = s.fps();
        int maxH = s.audioOnly() ? 0 : s.maxHeight();
        if (maxH > 0 && h > maxH) { w = (int) Math.round((double) w * maxH / h); h = maxH; }
        long ms = new Timeline(p).mainTotalMs();
        double sound = ms / 1000.0 * 192_000 / 8, video = s.audioOnly() ? 0 : ms / 1000.0 * w * (double) h * fps * BITS_PER_PIXEL / 8;
        return new long[] {(long) (sound + video), !s.audioOnly() && longProject(p) ? pieceSpaceBytes(w, h, fps, ms) : 0};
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
        java.util.Set<String> used = new java.util.HashSet<>();
        for (Project.Clip c : project.allClips()) if (c.mediaId != null) used.add(c.mediaId);
        for (Project.Media m : project.media) // só as usadas: uma mídia estragada parada na biblioteca não impede o vídeo
            if (used.contains(m.id)) infos.put(m.id, MediaInfo.probe(MediaPaths.resolve(projectDir, m.path)));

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
        deleteLeftoverWork(output.getParent());
        // os arquivos de trabalho ficam ao lado do MP4 (não no C:, que costuma ter pouco espaço): na exportação em
        // blocos eles chegam a alguns GB
        Path work = Files.createTempDirectory(output.getParent(), WORK_PREFIX);
        List<ExportPieces.Piece> pieces = settings.audioOnly() || !longProject(project) ? List.of() : pieces();
        if (!pieces.isEmpty() || project.clips.size() > CHUNK_THRESHOLD) {
            long total = new Timeline(project).mainTotalMs();
            long need = pieces.isEmpty() ? chunkSpaceBytes(w, h, fps, total)
                    : pieceSpaceBytes(w, h, fps, total) + (long) (total / 1000.0 * w * h * fps * BITS_PER_PIXEL / 8);
            long free = Files.getFileStore(work).getUsableSpace();
            if (free < need) {
                deleteTree(work);
                throw new ExportException(String.format(Locale.ROOT,
                        "Pouco espaço no disco de %s: a exportação precisa de uns %.1f GB livres e há %.1f GB. Libere espaço ou exporte para outro disco.",
                        output.getParent(), need / 1e9, free / 1e9));
            }
        }
        Path partial = output.resolveSibling(output.getFileName() + (settings.audioOnly() ? ".parcial.m4a" : ".parcial.mp4"));
        useGpu = !settings.audioOnly() && settings.gpu();
        // com o nivelamento, a montagem vai até 92 % da barra e o som, o resto
        DoubleConsumer mainPart = levelSound ? p -> progress.accept(LEVEL_FROM * p) : progress;
        try {
            if (!pieces.isEmpty()) {
                exportInPieces(pieces, infos, w, h, fps, work, partial, progress);
                if (cancelled.get()) throw new ExportException("Exportação cancelada.");
                Files.move(partial, output, StandardCopyOption.REPLACE_EXISTING);
                progress.accept(1.0);
                return;
            }
            if (project.clips.size() > CHUNK_THRESHOLD) {
                // muitos cortes: abrir centenas de entradas de uma vez esgota a memória do ffmpeg
                exportInChunks(infos, w, h, fps, work, partial, mainPart);
                if (cancelled.get()) throw new ExportException("Exportação cancelada.");
                if (levelSound) levelAudio(partial, work, new Timeline(project).mainTotalMs(), p -> progress.accept(LEVEL_FROM + (1 - LEVEL_FROM) * p));
                if (cancelled.get()) throw new ExportException("Exportação cancelada.");
                Files.move(partial, output, StandardCopyOption.REPLACE_EXISTING);
                progress.accept(1.0);
                return;
            }
            // o Windows recusa linhas de comando acima de ~32 mil caracteres (projeto com centenas de cortes):
            // aí as mídias entram pelo próprio grafo (filtro movie) e o grafo vai num arquivo (ver fitCommand)
            final int fw = w, fh = h;
            final double ffps = fps;
            runRetrying(this, () -> fitCommand(this, infos, fw, fh, ffps, work, partial), work, new Timeline(project).mainTotalMs(), mainPart);
            if (cancelled.get()) throw new ExportException("Exportação cancelada.");
            if (levelSound) levelAudio(partial, work, new Timeline(project).mainTotalMs(), p -> progress.accept(LEVEL_FROM + (1 - LEVEL_FROM) * p));
            if (cancelled.get()) throw new ExportException("Exportação cancelada.");
            Files.move(partial, output, StandardCopyOption.REPLACE_EXISTING);
            progress.accept(1.0);
        } finally {
            Files.deleteIfExists(partial);
            deleteTree(work);
        }
    }

    private static final double LEVEL_FROM = 0.92;

    /** Volume medido pelo loudnorm (1ª passada). */
    public record Loudness(double inputI, double inputTp, double inputLra, double inputThresh, double targetOffset) {}

    /** Volume (LUFS integrado e pico) de um arquivo pronto: para os testes e para conferir. */
    public static Loudness loudnessOf(Path file) throws IOException {
        return new Exporter(new Project(), file.toAbsolutePath().getParent(), Settings.auto()).measureLoudness(file);
    }

    /** 1ª passada: mede o volume do som do arquivo (null se não deu para medir). */
    Loudness measureLoudness(Path file) throws IOException {
        Process p = new ProcessBuilder(ffmpeg(), "-hide_banner", "-nostdin", "-i", file.toAbsolutePath().toString(), "-vn",
                "-af", String.format(Locale.ROOT, "loudnorm=I=%s:TP=%s:LRA=11:print_format=json", fmt(LEVEL_LUFS), fmt(LEVEL_TP)), "-f", "null", "-")
                .redirectErrorStream(true).start();
        process = p;
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        try { p.waitFor(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
        int at = out.lastIndexOf("\"input_i\"");
        int open = at < 0 ? -1 : out.lastIndexOf('{', at), close = at < 0 ? -1 : out.indexOf('}', at);
        if (open < 0 || close < 0) return null;
        try {
            com.google.gson.JsonObject o = com.google.gson.JsonParser.parseString(out.substring(open, close + 1)).getAsJsonObject();
            return new Loudness(num(o, "input_i"), num(o, "input_tp"), num(o, "input_lra"), num(o, "input_thresh"), num(o, "target_offset"));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static double num(com.google.gson.JsonObject o, String k) {
        String s = o.get(k).getAsString().trim();
        return s.contains("inf") ? Double.NEGATIVE_INFINITY : Double.parseDouble(s);
    }

    /**
     * Nivelar o som (2ª passada): o vídeo é copiado sem mexer e só o som é refeito, com o loudnorm usando o que a
     * 1ª passada mediu (fica linear quando dá; senão o próprio loudnorm segura os picos). Silêncio: não mexe.
     */
    void levelAudio(Path file, Path work, long totalMs, DoubleConsumer progress) throws IOException {
        String af = levelFilter(measureLoudness(file));
        if (cancelled.get() || af == null) return;
        Path tmp = file.resolveSibling("nivelado-" + file.getFileName());
        List<String> cmd = new ArrayList<>(List.of(ffmpeg(), "-hide_banner", "-nostdin", "-y", "-loglevel", "error", "-progress", "pipe:1", "-nostats",
                "-i", file.toAbsolutePath().toString(), "-map", "0:v?", "-map", "0:a:0", "-c:v", "copy", "-af", af,
                "-c:a", "aac", "-b:a", "192k", "-ar", "48000"));
        if (file.getFileName().toString().endsWith(".mp4")) cmd.addAll(List.of("-movflags", "+faststart"));
        cmd.add(tmp.toAbsolutePath().toString());
        try {
            run(cmd, work, totalMs, progress);
            if (cancelled.get()) return;
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** O filtro da 2ª passada, com o que a 1ª mediu (null = silêncio ou não deu para medir: não mexe). */
    private static String levelFilter(Loudness m) {
        if (m == null || !(m.inputI() > -70)) return null;
        return String.format(Locale.ROOT,
                "loudnorm=I=%s:TP=%s:LRA=11:measured_I=%.2f:measured_TP=%.2f:measured_LRA=%.2f:measured_thresh=%.2f:offset=%.2f:linear=true,aresample=48000",
                fmt(LEVEL_LUFS), fmt(LEVEL_TP), m.inputI(), m.inputTp(), m.inputLra(), m.inputThresh(), m.targetOffset());
    }

    // ---------------------------------------------------------------- vídeo comprido: pedaços prontos

    /** Bits por pixel por quadro do MP4 final (medido em gravações de jogo a 1080p60). */
    static final double BITS_PER_PIXEL = 0.17;
    /** Um pedaço termina num corte livre a partir de 30 s, e no próximo corte livre depois de 60 s ou de 20 trechos. */
    static final long PIECE_MIN_MS = 30_000, PIECE_MAX_MS = 60_000;
    static final int PIECE_CLIPS = 20;
    /** Montagem a partir deste tamanho (ou com muitos trechos) é exportada em pedaços. */
    static final long PIECES_FROM_MS = 180_000;
    /** Só para os testes: usa o jeito antigo (blocos e uma 2ª passada). */
    static boolean blocksForTest;

    static boolean longProject(Project p) { return p.clips.size() > CHUNK_THRESHOLD || new Timeline(p).mainTotalMs() > PIECES_FROM_MS; }

    /** Temporários: a imagem dos pedaços (do tamanho da final) e o som sem perda. */
    static long pieceSpaceBytes(int w, int h, double fps, long totalMs) {
        return (long) (totalMs / 1000.0 * (w * (double) h * fps * BITS_PER_PIXEL / 8 + 600_000)) + 200_000_000L;
    }

    /**
     * Os pedaços da montagem, ou lista vazia se não dá para dividir (um item por cima que atravessa o vídeo todo deixaria
     * um pedaço com trechos demais abertos ao mesmo tempo: aí vale o jeito dos blocos).
     */
    private List<ExportPieces.Piece> pieces() {
        if (blocksForTest) return List.of();
        List<ExportPieces.Piece> l = ExportPieces.plan(project, PIECE_MIN_MS, PIECE_MAX_MS, PIECE_CLIPS);
        return l.size() < 2 || l.stream().anyMatch(c -> c.last() - c.first() + 1 > CHUNK_THRESHOLD) ? List.of() : l;
    }

    /** Este Exporter faz um pedaço: imagem já na qualidade final e som sem perda, com o número exato de quadros. */
    private boolean piece;

    private long pieceFrames(double fps, long lenMs) {
        return Math.max(1, Math.round((frameBaseMs + lenMs) * fps / 1000.0) - Math.round(frameBaseMs * fps / 1000.0));
    }

    /**
     * Exporta um vídeo comprido: cada pedaço (com os seus textos, imagens e legendas) sai pronto, codificado uma vez só, e
     * dois são feitos ao mesmo tempo. Depois a imagem é juntada sem recodificar e o som inteiro é misturado de uma vez
     * (música não tem emenda). Antes eram duas codificações, e na 2ª cada quadro passava por todos os itens do vídeo:
     * 16:47 a 1080p60 com 45 itens por cima levavam 16:51.
     */
    private void exportInPieces(List<ExportPieces.Piece> pieces, Map<String, MediaInfo> infos, int w, int h, double fps, Path work,
                                Path partial, DoubleConsumer progress) throws IOException {
        long total = new Timeline(project).mainTotalMs();
        int n = pieces.size();
        Path[] files = new Path[n];
        long[] frames = new long[n];
        double[] doneMs = new double[n];
        int workers = useGpu ? PerfProfile.current().exportWorkers() : 1; // o x264 sozinho já usa o processador todo
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(workers, r -> {
            Thread t = new Thread(r, "newz-exportar");
            t.setDaemon(true);
            return t;
        });
        try {
            List<java.util.concurrent.Future<Object>> jobs = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                final int k = i;
                ExportPieces.Piece c = pieces.get(k);
                Project s = c.sub();
                for (Project.Track t : s.extraTracks()) t.muted = true; // o som das faixas extras entra depois, inteiro
                Exporter ex = new Exporter(s, projectDir, settings).withTextFrames(textFrames);
                ex.useGpu = useGpu;
                ex.piece = true;
                ex.frameBaseMs = c.startMs();
                ex.fadeInFirst = c.fadeIn();
                ex.fadeOutLast = c.fadeOut();
                ex.threads = workers == 1 ? 0 : Math.max(2, PerfProfile.cores() / workers);
                files[k] = work.resolve(String.format(Locale.ROOT, "pedaco-%03d.mov", k));
                frames[k] = ex.pieceFrames(fps, c.durationMs());
                jobs.add(pool.submit(() -> {
                    if (cancelled.get()) return null;
                    helpers.add(ex);
                    try {
                        if (cancelled.get()) return null;
                        Path own = Files.createDirectories(work.resolve("p" + k)); // textos e legendas de cada um, sem misturar
                        ex.runRetrying(ex, () -> fitCommand(ex, infos, w, h, fps, own, files[k]), own, c.durationMs(), p -> {
                            synchronized (doneMs) {
                                doneMs[k] = p * c.durationMs();
                                progress.accept(0.86 * java.util.Arrays.stream(doneMs).sum() / total);
                            }
                        });
                        deleteTree(own);
                    } finally {
                        helpers.remove(ex);
                        retries += ex.retries;
                    }
                    return null;
                }));
            }
            for (java.util.concurrent.Future<Object> j : jobs) {
                try {
                    j.get();
                } catch (java.util.concurrent.ExecutionException e) {
                    boolean byUser = cancelled.get();
                    for (Exporter x : helpers) x.cancel(); // um falhou: os outros não adiantam mais
                    pool.shutdownNow();
                    if (byUser) throw new ExportException("Exportação cancelada.");
                    throw e.getCause() instanceof IOException io ? io : new IOException(String.valueOf(e.getCause()), e.getCause());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    for (Exporter x : helpers) x.cancel();
                    throw new ExportException("Exportação interrompida.");
                }
            }
        } finally {
            pool.shutdownNow();
            try { pool.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        if (cancelled.get()) return;

        Path list = work.resolve("pedacos.txt");
        StringBuilder sb = new StringBuilder("ffconcat version 1.0\n");
        for (int i = 0; i < n; i++)
            sb.append("file '").append(files[i].toAbsolutePath().toString().replace('\\', '/').replace("'", "'\\''")).append("'\n")
              .append(String.format(Locale.ROOT, "duration %.9f\n", frames[i] / fps)); // tempo exato: sem isto cada emenda somaria um arredondamento
        Files.writeString(list, sb.toString(), StandardCharsets.UTF_8);

        Path sound = work.resolve("som.mkv");
        run(mixCommand(list, infos, total, work, sound), work, total, p -> progress.accept(0.86 + 0.04 * p));
        String level = levelSound && !cancelled.get() ? levelFilter(measureLoudness(sound)) : null;
        if (cancelled.get()) return;
        progress.accept(0.93);
        List<String> cmd = new ArrayList<>(List.of(ffmpeg(), "-hide_banner", "-nostdin", "-y", "-loglevel", "error", "-progress", "pipe:1", "-nostats",
                "-f", "concat", "-safe", "0", "-i", list.toAbsolutePath().toString(), "-i", sound.toAbsolutePath().toString(),
                "-map", "0:v:0", "-map", "1:a:0", "-c:v", "copy"));
        if (level != null) cmd.addAll(List.of("-af", level));
        cmd.addAll(List.of("-c:a", "aac", "-b:a", "192k", "-ar", "48000", "-movflags", "+faststart", "-t", secs(total), partial.toAbsolutePath().toString()));
        run(cmd, work, total, p -> progress.accept(0.93 + 0.07 * p));
    }

    /** O som do vídeo inteiro: o da principal (nos pedaços) mais o de cada item das faixas extras, no instante dele. */
    private List<String> mixCommand(Path list, Map<String, MediaInfo> infos, long total, Path work, Path out) throws IOException {
        List<String> cmd = new ArrayList<>(List.of(ffmpeg(), "-hide_banner", "-nostdin", "-y", "-loglevel", "error", "-progress", "pipe:1", "-nostats",
                "-f", "concat", "-safe", "0", "-i", list.toAbsolutePath().toString()));
        StringBuilder graph = new StringBuilder("[0:a:0]aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo[aout]");
        List<String> extra = new ArrayList<>();
        int input = 1;
        for (Project.Track t : project.extraTracks()) {
            for (Project.Clip c : t.clips) {
                if (c.timelineStartMs == null || c.isText() || c.timelineStartMs >= total) continue;
                Project.Media m = project.media(c.mediaId);
                MediaInfo info = infos.get(c.mediaId);
                double vol = extraVolume(t, c);
                if (m == null || info == null || MediaPaths.anyLength(m.path) || !info.hasAudio() || vol <= 0.0005) continue;
                long d = Math.min(c.durationMs(), total - c.timelineStartMs);
                cmd.addAll(List.of("-vn", "-ss", secs(c.sourceInMs), "-t", secs(c.toSource(d)), "-i", MediaPaths.resolve(projectDir, m.path).toAbsolutePath().toString()));
                String label = "[xa" + extra.size() + "]";
                graph.append(';').append(extraSound("[" + input++ + ":a:0]", c, MediaPaths.resolve(projectDir, m.path), vol, d, label));
                extra.add(label);
            }
        }
        String last = "[aout]";
        if (!extra.isEmpty()) { graph.append(mixAll(extra)); last = "[amix]"; }
        addGraph(cmd, graph.toString(), work, graph.length() > 8000);
        cmd.addAll(List.of("-map", last, "-c:a", "pcm_f32le", "-ar", "48000", "-t", secs(total), out.toAbsolutePath().toString()));
        return cmd;
    }

    /** O som de um item das faixas extras no grafo: velocidade, tamanho, volume, fade e o instante em que entra. */
    private String extraSound(String in, Project.Clip c, Path file, double vol, long d, String label) {
        StringBuilder g = new StringBuilder(in).append("aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo").append(speedAudio(c)).append(voiceFilters(c, file))
                .append(",atrim=duration=").append(secs(d)).append(",asetpts=PTS-STARTPTS").append(VoiceFilters.volume(vol));
        g.append(soundFades(c));
        if (c.timelineStartMs > 0) g.append(",adelay=delays=").append(c.timelineStartMs).append(":all=1");
        return g.append(label).toString();
    }

    /** Efeito no som do trecho (v14), a mesma linha de filtros da prévia; vazio sem efeito. */
    private String voiceFilters(Project.Clip c, Path file) { return VoiceFilters.of(c, file, projectDir.resolve(ProjectStore.CACHE_DIR)); }

    /** Mistura sem baixar o volume de ninguém (como a prévia: cada um no seu volume): [aout] + os outros = [amix]. */
    private static String mixAll(List<String> extra) {
        return ";[aout]" + String.join("", extra) + "amix=inputs=" + (extra.size() + 1) + ":duration=first:dropout_transition=0:normalize=0[amix]";
    }

    // ---------------------------------------------------------------- jeito antigo, em blocos (só quando não dá para dividir em pedaços)

    /** Acima de tantos trechos na faixa principal, a exportação é feita em blocos. */
    static final int CHUNK_THRESHOLD = Integer.parseInt(System.getenv().getOrDefault("NEWZ_EXPORT_BLOCOS_ACIMA", "60")); // variável só para diagnóstico
    /** Trechos por bloco (cada trecho abre um leitor do vídeo original). */
    static final int CHUNK_CLIPS = 30;

    /**
     * Espaço que a exportação em blocos usa no pico: os blocos, o arquivo juntado e o MP4 final, com folga.
     * Medido: bloco quase sem perda a 1080p60 fica perto de 0,15 bit por pixel por quadro.
     */
    static long chunkSpaceBytes(int w, int h, double fps, long totalMs) {
        double perSec = w * (double) h * fps * 0.25 / 8; // com folga sobre os 0,15 medidos
        return (long) (perSec * totalMs / 1000 * 2.2) + 500_000_000L;
    }

    /**
     * Exporta em duas etapas: (1) a faixa principal em blocos de {@link #CHUNK_CLIPS} trechos, juntados num arquivo só;
     * (2) esse arquivo como um único trecho da principal, com as faixas extras, textos e legendas por cima.
     */
    private void exportInChunks(Map<String, MediaInfo> infos, int w, int h, double fps, Path work, Path partial,
                                DoubleConsumer progress) throws IOException {
        Timeline tl = new Timeline(project);
        long total = tl.mainTotalMs();
        // qualidade alta no intermediário (ele ainda vai ser recodificado)
        Settings mid = new Settings(w, h, fps, settings.crf(), settings.preset(), 0, false, settings.encoder(), true);
        List<Path> parts = new ArrayList<>();
        long done = 0;
        for (int from = 0; from < project.clips.size(); from += CHUNK_CLIPS) {
            if (cancelled.get()) return;
            List<Project.Clip> chunk = project.clips.subList(from, Math.min(project.clips.size(), from + CHUNK_CLIPS));
            Project sub = new Project();
            sub.media.addAll(project.media);
            sub.main.volume = project.main.volume;
            sub.main.muted = project.main.muted;
            sub.clips.addAll(chunk);
            long len = new Timeline(sub).mainTotalMs();
            Path part = work.resolve(String.format(Locale.ROOT, "bloco-%03d.mkv", parts.size()));
            Exporter ex = new Exporter(sub, projectDir, mid);
            ex.useGpu = useGpu;
            ex.frameBaseMs = frameBaseMs + done; // a mesma régua de quadros em todos os blocos
            // emenda com o bloco vizinho: fade de 10 ms se ali houver um corte (como entre trechos de um bloco só)
            ex.fadeInFirst = from > 0 && isCut(project.clips.get(from - 1), chunk.get(0));
            int lastIdx = from + chunk.size() - 1;
            ex.fadeOutLast = lastIdx + 1 < project.clips.size() && isCut(project.clips.get(lastIdx), project.clips.get(lastIdx + 1));
            final long base = done;
            runRetrying(ex, () -> fitCommand(ex, infos, w, h, fps, work, part), work, len, p -> progress.accept(0.75 * (base + p * len) / total));
            parts.add(part);
            done += len;
        }
        if (cancelled.get()) return;

        // junta os blocos sem recodificar
        Path list = work.resolve("blocos.txt");
        StringBuilder sb = new StringBuilder();
        for (Path p : parts) sb.append("file '").append(p.toAbsolutePath().toString().replace('\\', '/').replace("'", "'\\''")).append("'\n");
        Files.writeString(list, sb.toString(), StandardCharsets.UTF_8);
        Path joined = work.resolve("principal.mkv");
        run(List.of(ffmpeg(), "-hide_banner", "-nostdin", "-y", "-loglevel", "error", "-progress", "pipe:1", "-nostats",
                "-f", "concat", "-safe", "0", "-i", list.toAbsolutePath().toString(), "-c", "copy", joined.toAbsolutePath().toString()),
                work, total, p -> { });
        if (cancelled.get()) return;
        for (Path p : parts) Files.deleteIfExists(p); // já estão no arquivo juntado: libera o espaço antes da 2ª etapa

        // etapa 2: a principal vira um trecho só; o resto do projeto fica igual
        Project fin = new Project();
        fin.media.addAll(project.media);
        Project.Media pm = new Project.Media();
        pm.id = "__principal";
        pm.path = joined.toAbsolutePath().toString().replace('\\', '/');
        fin.media.add(pm);
        Project.Clip pc = new Project.Clip();
        pc.id = "__principal";
        pc.mediaId = pm.id;
        pc.sourceInMs = 0;
        pc.sourceOutMs = total;
        fin.clips.add(pc);
        fin.tracks.clear();
        for (Project.Track t : project.tracks) fin.tracks.add(t == project.main ? fin.main : t);
        for (Project.Caption c : project.captions) {
            Project.Caption n = new Project.Caption();
            n.id = c.id;
            n.clipId = pc.id;
            n.startMs = tl.captionStartMs(c);
            n.endMs = tl.captionEndMs(c);
            n.text = c.text;
            fin.captions.add(n);
        }
        Map<String, MediaInfo> infos2 = new HashMap<>(infos);
        infos2.put(pm.id, MediaInfo.probe(joined));
        Exporter ex = new Exporter(fin, projectDir, settings).withTextFrames(textFrames);
        ex.useGpu = useGpu;
        runRetrying(ex, () -> fitCommand(ex, infos2, w, h, fps, work, partial), work, total, p -> progress.accept(0.75 + 0.25 * p));
    }

    /** Volume do trecho no MP4: faixa principal muda = 0; senão volume da faixa × do trecho (o trecho vai até +40 dB). */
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
    static String colorFilters(Project.ColorAdjust c, boolean alpha) { return colorFilters(c, alpha, 1080); }

    /**
     * Cores da faixa principal na prévia, já nos quadros que o ffmpeg entrega (as mesmas contas do MP4). A transparência
     * fica de fora (é a opacidade da imagem na prévia). Antes era um efeito do JavaFX por cima da imagem, que não
     * acompanhava os quadros novos: a prévia mostrava pedaços de quadros velhos misturados ("blocos").
     * @param h altura dos quadros da prévia (o desfoque é medido nela)
     */
    public static String previewColorFilters(Project.ColorAdjust c, int h) {
        if (c == null) return "";
        Project.ColorAdjust k = c.copy();
        k.transparency = 0;
        return colorFilters(k, false, Math.max(1, h));
    }

    /** h = altura da imagem já no tamanho do vídeo final (o desfoque é medido nela, como na prévia). */
    static String colorFilters(Project.ColorAdjust c, boolean alpha, int h) {
        if (c == null || c.isNeutral()) return "";
        StringBuilder f = new StringBuilder();
        double s = ColorMath.saturation(c), hue = ColorMath.hueDegrees(c);
        if (Math.abs(s - 1) > 1e-4 || Math.abs(hue) > 1e-4) {
            f.append(",hue=");
            if (Math.abs(hue) > 1e-4) f.append("h=").append(fmt(hue)).append(Math.abs(s - 1) > 1e-4 ? ":" : "");
            if (Math.abs(s - 1) > 1e-4) f.append("s=").append(fmt(s));
        }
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
        if (ColorMath.sepia(c) > 0) { // amarelar (v10): a mesma matriz da prévia
            double[][] sm = ColorMath.sepiaMatrix(c);
            String[] ch = {"r", "g", "b"};
            f.append(",colorchannelmixer=");
            for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) f.append(i + j == 0 ? "" : ":").append(ch[i]).append(ch[j]).append('=').append(fmt(sm[i][j]));
        }
        double sigma = ColorMath.blurSigma(c) * h;
        if (sigma > 0.05) f.append(",gblur=sigma=").append(fmt(sigma)); // desfoque (v10)
        return f.toString();
    }

    /** Monta o comando do ffmpeg. Público para os testes e para conferência. */
    List<String> buildCommand(Map<String, MediaInfo> infos, int w, int h, double fps, Path work, Path out) throws IOException {
        return buildCommand(infos, w, h, fps, work, out, false);
    }

    /** Limite seguro da linha de comando (o do Windows é 32.767 caracteres). */
    static final int MAX_COMMAND_CHARS = 30000;

    static int commandLength(List<String> cmd) {
        int n = 0;
        for (String s : cmd) n += s.length() + 3; // espaço e aspas
        return n;
    }

    /**
     * Uma mídia lida dentro do grafo (filtro movie) em vez de um -i: do instante inMs, por spanMs.
     * Devolve os rótulos {vídeo, som} (null no que a mídia não tem); a parte do grafo vai em pre.
     */
    private static String[] movieSource(StringBuilder pre, String file, long inMs, long spanMs, boolean video, boolean audio, int n, VideoTraits traits) {
        String s = secs(inMs), d = secs(spanMs);
        long lead = traits.lead(inMs);
        String from = secs(inMs - lead);
        String streams = video && audio ? "dv+da" : video ? "dv" : "da";
        String rv = "[mv" + n + "]", ra = "[ma" + n + "]";
        pre.append("movie=filename='").append(escapeFilterPath(file)).append("':seek_point=").append(from)
           .append(":s=").append(streams);
        if (video) pre.append(rv);
        if (audio) pre.append(ra);
        pre.append(';');
        String v = null, a = null;
        if (video) {
            v = "[sv" + n + "]";
            if (traits.steady()) pre.append(rv).append("trim=start=").append(s).append(":duration=").append(d).append(",setpts=PTS-STARTPTS").append(v).append(';');
            else pre.append(rv).append("trim=start=").append(from).append(":duration=").append(secs(spanMs + lead)).append(",setpts=PTS-").append(from).append("/TB,")
                    .append(traits.fill(lead)).append("null").append(v).append(';');
        }
        if (audio) {
            a = "[sa" + n + "]";
            pre.append(ra).append("atrim=start=").append(s).append(":duration=").append(d).append(",asetpts=PTS-STARTPTS").append(a).append(';');
        }
        return new String[] { v, a };
    }

    /** Na exportação em blocos: onde este bloco começa na timeline inteira (ms), para a régua de quadros ser a mesma. */
    long frameBaseMs;

    /**
     * Fim da imagem de um trecho da principal, em quadros inteiros pela régua da timeline inteira: o trecho vai do quadro
     * do seu começo ao quadro do seu fim. Antes cada trecho era cortado no tempo exato (trim=duration), o que guarda
     * sempre um quadro a mais quando o trecho não cabe em quadros inteiros; como os trechos são emendados um atrás do
     * outro, a sobra somava a cada corte e a imagem chegava ao fim do vídeo atrasada em relação ao som e às faixas de
     * cima (no projeto do usuário, ~0,3 s com 58 cortes: o fim de um trecho aparecia onde já devia estar o próximo).
     * O tpad garante quadros suficientes se o arquivo acabar um quadro antes.
     */
    long clipFrames(Timeline grid, int i, double fps) {
        long s = frameBaseMs + grid.clipStartMs(i), e = s + project.clips.get(i).durationMs();
        return Math.max(1, Math.round(e * fps / 1000.0) - Math.round(s * fps / 1000.0));
    }

    String frameEnd(Timeline grid, int i, double fps) {
        return ",tpad=stop_mode=clone:stop=3,trim=end_frame=" + clipFrames(grid, i, fps);
    }

    /**
     * Tamanho do som de um trecho da principal: o mesmo da imagem em quadros inteiros. O concat do ffmpeg só começa o
     * próximo trecho quando o mais comprido dos dois (imagem ou som) acaba; com o som no tempo exato e a imagem em
     * quadros, sobravam alguns ms a cada corte e tudo ia atrasando (0,3 s no fim de um vídeo com 58 cortes, escondido
     * pelo -t do fim, que cortava o último trecho). Assim cada trecho começa no seu quadro da régua (no máximo meio
     * quadro do instante exato), sem somar.
     */
    String audioLen(Timeline grid, int i, double fps) {
        return String.format(Locale.ROOT, "%.6f", clipFrames(grid, i, fps) / fps);
    }

    /** Num pedaço, cada trecho aberto usa poucas threads: com todas, 20 trechos de 1080p ocupavam vários GB de memória. */
    private List<String> decoder() { return piece ? List.of("-threads", "3") : List.of(); }

    /** Repete para sempre o quadro único de uma imagem, na régua de quadros do vídeo. Termina com vírgula. */
    static String stillLoop(String fps) { return "loop=loop=-1:size=1:start=0,setpts=N/(" + fps + ")/TB,fps=" + fps + ","; }

    /** Põe o grafo no comando: direto, ou num arquivo (-/filter_complex) quando as mídias estão dentro dele. */
    private static void addGraph(List<String> cmd, String graph, Path work, boolean inGraph) throws IOException {
        if (!inGraph) { cmd.addAll(List.of("-filter_complex", graph)); return; }
        Path f = work.resolve("grafo.txt");
        Files.writeString(f, graph, StandardCharsets.UTF_8);
        cmd.addAll(List.of("-/filter_complex", f.toAbsolutePath().toString()));
    }

    /** Igual ao de cima; com inGraph, as mídias entram pelo grafo (para projetos com muitos cortes). */
    List<String> buildCommand(Map<String, MediaInfo> infos, int w, int h, double fps, Path work, Path out, boolean inGraph) throws IOException {
        List<String> cmd = new ArrayList<>(List.of(ffmpeg(), "-hide_banner", "-nostdin", "-y",
                "-loglevel", "error", "-progress", "pipe:1", "-nostats"));
        StringBuilder graph = new StringBuilder();
        StringBuilder pre = new StringBuilder(); // fontes (movie) quando inGraph
        int movies = 0;
        String fpsStr = fmt(fps);
        int input = 0;
        StringBuilder concatIn = new StringBuilder();
        Timeline grid = new Timeline(project);
        for (int i = 0; i < project.clips.size(); i++) {
            Project.Clip c = project.clips.get(i);
            MediaInfo info = infos.get(c.mediaId);
            String vEnd = frameEnd(grid, i, fps);
            String file = MediaPaths.resolve(projectDir, project.media(c.mediaId).path).toAbsolutePath().toString();
            String start = secs(c.sourceInMs), dur = secs(c.durationMs()), srcDur = secs(c.sourceSpanMs());

            // cada trecho é uma entrada própria: -ss antes do -i é rápido e, recodificando, exato no quadro
            String v, a;
            String[] mv = null;
            int src = -1;
            VideoTraits traits = VideoTraits.of(Path.of(file));
            long lead = traits.lead(c.sourceInMs); // quadros variáveis: lê um pouco antes do corte
            boolean gif = MediaPaths.isGif(project.media(c.mediaId).path);
            boolean image = gif || MediaPaths.isImage(project.media(c.mediaId).path);
            String hold = ""; // imagem: o filtro que a repete pelo tempo do trecho (o arquivo é lido uma vez só)
            if (image) {
                cmd.addAll(List.of("-i", file));
                src = input++;
                hold = gif ? FrameReader.gifLoop(fpsStr, start) : stillLoop(fpsStr);
            } else if (inGraph) mv = movieSource(pre, file, c.sourceInMs, c.sourceSpanMs(), info.hasVideo(), info.hasAudio(), movies++, traits);
            else {
                cmd.addAll(decoder());
                cmd.addAll(traits.input());
                cmd.addAll(List.of("-ss", secs(c.sourceInMs - lead), "-t", secs(c.sourceSpanMs() + lead), "-i", file));
                src = input++;
            }
            if (info.hasVideo()) {
                v = (inGraph && !image ? mv[0] : "[" + src + ":v:0]" + traits.fill(lead)) + hold;
            } else {
                cmd.addAll(List.of("-f", "lavfi", "-t", srcDur, "-i", "color=c=black:s=" + w + "x" + h + ":r=" + fpsStr));
                v = "[" + input++ + ":v]";
            }
            if (info.hasAudio() && !image) {
                a = inGraph ? mv[1] : "[" + src + ":a:0]" + traits.fillSound(lead);
            } else {
                cmd.addAll(List.of("-f", "lavfi", "-t", srcDur, "-i", "anullsrc=r=48000:cl=stereo"));
                a = "[" + input++ + ":a]";
            }
            if (c.transform != null && !c.transform.isIdentity()) {
                // posição/tamanho (v8): a imagem vai por cima de um fundo preto, no lugar pedido
                graph.append(v).append(speedVideo(c)).append("scale=").append(w).append(':').append(h)
                     .append(":force_original_aspect_ratio=decrease,setsar=1").append(colorFilters(c.color, false, h)).append(",fps=").append(fpsStr)
                     .append(transformFilters(c.transform)).append(",trim=duration=").append(dur).append(",setpts=PTS-STARTPTS[fg").append(i).append("];");
                graph.append("color=c=black:s=").append(w).append('x').append(h).append(":r=").append(fpsStr).append(":d=").append(dur)
                     .append(",setsar=1[bg").append(i).append("];[bg").append(i).append("][fg").append(i).append("]overlay=").append(overlayXY(c.transform))
                     .append(":eof_action=pass,format=yuv420p").append(vEnd).append(",setpts=PTS-STARTPTS")
                     .append(imageFades(c, false)).append("[v").append(i).append("];");
            } else
            graph.append(v).append(speedVideo(c)).append("scale=").append(w).append(':').append(h)
                 .append(":force_original_aspect_ratio=decrease,pad=").append(w).append(':').append(h)
                 .append(":(ow-iw)/2:(oh-ih)/2:black,setsar=1").append(colorFilters(c.color, false, h)).append(",fps=").append(fpsStr)
                 .append(",format=yuv420p").append(vEnd).append(",setpts=PTS-STARTPTS")
                 .append(imageFades(c, false)).append("[v").append(i).append("];");
            graph.append(a).append("aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo").append(speedAudio(c)).append(info.hasAudio() && !image ? voiceFilters(c, Path.of(file)) : "").append(",apad,atrim=duration=")
                 .append(audioLen(grid, i, fps)).append(",asetpts=PTS-STARTPTS").append(VoiceFilters.volume(volumeOf(c)));
            // corte suave: fade de 10 ms no som de cada lado de um corte (evita o "estalo"); juntas contínuas ficam sem fade
            // (na exportação em blocos, a emenda entre um bloco e o próximo também conta como corte: fadeInFirst / fadeOutLast)
            if (c.fadeIn() <= FADE_MS && (i > 0 ? isCut(project.clips.get(i - 1), c) : fadeInFirst)) graph.append(",afade=t=in:st=0:d=").append(secs(FADE_MS));
            if (c.fadeOut() <= FADE_MS && (i < project.clips.size() - 1 ? isCut(c, project.clips.get(i + 1)) : fadeOutLast) && c.durationMs() > 2 * FADE_MS)
                graph.append(",afade=t=out:st=").append(String.format(Locale.ROOT, "%.6f", clipFrames(grid, i, fps) / fps - FADE_MS / 1000.0))
                     .append(":d=").append(secs(FADE_MS));
            graph.append(soundFades(c)); // fade do som pedido no trecho (v7)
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
                boolean gif = MediaPaths.isGif(m.path), still = MediaPaths.isImage(m.path), image = gif || still;
                // faixas livres: cada item diz o que é; faixa abaixo da principal fica atrás dela (só o som aparece)
                boolean video = !project.isBelowMain(t) && !t.hidden && project.kindOf(c) == Project.TrackKind.VIDEO && (image || info.hasVideo());
                double vol = extraVolume(t, c);
                boolean audio = !image && info.hasAudio() && vol > 0.0005;
                if (!video && !audio) continue;
                String file = MediaPaths.resolve(projectDir, m.path).toAbsolutePath().toString();
                String vIn, aIn;
                // fundo transparente de WebM: só entra com o leitor certo, que o grafo (movie) não deixa escolher
                VideoTraits traits = video && !image ? VideoTraits.of(Path.of(file)) : VideoTraits.NONE;
                long lead = traits.lead(c.sourceInMs);
                if (inGraph && !image && traits.decoder() == null) {
                    String[] mv = movieSource(pre, file, c.sourceInMs, c.toSource(d), video, audio, movies++, traits);
                    vIn = mv[0]; aIn = mv[1];
                } else {
                    if (image) cmd.addAll(List.of("-i", file));
                    else { cmd.addAll(decoder()); cmd.addAll(traits.input()); cmd.addAll(List.of("-ss", secs(c.sourceInMs - lead), "-t", secs(c.toSource(d) + lead), "-i", file)); }
                    int src = input++;
                    vIn = "[" + src + ":v:0]" + traits.fill(lead); aIn = "[" + src + ":a:0]" + traits.fillSound(lead);
                }
                if (video) {
                    String layer = "[ov" + ov + "]", out2 = "[vo" + ov + "]";
                    ov++;
                    // igual à prévia: cabe inteiro no quadro, no meio, sem esticar
                    // imagem parada: tamanho, cor e posição são feitos uma vez, e o quadro pronto é que repete
                    graph.append(';').append(vIn).append(gif ? FrameReader.gifLoop(fpsStr, secs(c.sourceInMs)) : "").append(still ? "" : speedVideo(c))
                         .append("scale=").append(w).append(':').append(h)
                         .append(":force_original_aspect_ratio=decrease").append(still ? "" : ",fps=" + fpsStr)
                         .append(",format=").append(image ? "rgba" : "yuva420p").append(colorFilters(c.color, true, h))
                         .append(transformFilters(c.transform))
                         .append(still ? "," + stillLoop(fpsStr).replaceFirst(",$", "") : "")
                         .append(",trim=duration=").append(secs(d))
                         .append(",setpts=PTS-STARTPTS").append(imageFades(c, true)).append(",setpts=PTS+").append(secs(s)).append("/TB").append(layer);
                    graph.append(';').append(last).append(layer)
                         .append("overlay=").append(overlayXY(c.transform)).append(":eof_action=pass:repeatlast=0")
                         .append(":enable='gte(t,").append(secs(s)).append(")*lt(t,").append(secs(s + d)).append(")'").append(out2);
                    last = out2;
                }
                if (audio) {
                    String al = "[xa" + extraAudio.size() + "]";
                    graph.append(';').append(extraSound(aIn, c, MediaPaths.resolve(projectDir, m.path), vol, d, al));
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
                Drawn drawn = textFrames.render(c, w, h, fps, work.resolve("texto-" + c.id));
                cmd.addAll(List.of("-f", "concat", "-safe", "0", "-i", drawn.list().toAbsolutePath().toString()));
                int src = input++;
                String layer = "[ov" + ov + "]", out2 = "[vo" + ov + "]";
                ov++;
                graph.append(";[").append(src).append(":v:0]fps=").append(fpsStr).append(",format=rgba")
                     .append(",trim=duration=").append(secs(d))
                     .append(",setpts=PTS-STARTPTS+").append(secs(s)).append("/TB").append(layer);
                graph.append(';').append(last).append(layer).append("overlay=").append(drawn.x()).append(':').append(drawn.y()).append(":eof_action=pass:repeatlast=0")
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
            graph.append(mixAll(extraAudio));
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
            addGraph(cmd, pre + graph.toString(), work, inGraph);
            cmd.addAll(List.of("-map", audioOut,
                    "-c:a", "aac", "-b:a", "192k", "-ar", "48000",
                    "-movflags", "+faststart", "-t", secs(tl.mainTotalMs()), out.toAbsolutePath().toString()));
            return cmd;
        }
        addGraph(cmd, pre + graph.toString(), work, inGraph);
        cmd.addAll(List.of("-map", last, "-map", audioOut));
        cmd.addAll(videoCodec(settings, useGpu));
        cmd.addAll(List.of("-pix_fmt", "yuv420p", "-r", fpsStr));
        if (piece) {
            long all = tl.mainTotalMs();
            cmd.addAll(List.of("-c:a", "pcm_s16le", "-ar", "48000", "-t", String.format(Locale.ROOT, "%.6f", pieceFrames(fps, all) / fps), out.toAbsolutePath().toString()));
        } else if (settings.intermediate()) // bloco de trabalho (.mkv): som sem perda, para não passar duas vezes pelo AAC
            cmd.addAll(List.of("-c:a", "pcm_s16le", "-ar", "48000", "-t", secs(tl.mainTotalMs()), out.toAbsolutePath().toString()));
        else cmd.addAll(List.of("-c:a", "aac", "-b:a", "192k", "-ar", "48000",
                "-movflags", "+faststart", "-t", secs(tl.mainTotalMs()), out.toAbsolutePath().toString()));
        return cmd;
    }

    interface CommandBuilder { List<String> build() throws IOException; }

    /** O comando de ex, com as mídias pelo grafo se a linha de comando passar do limite do Windows. */
    private static List<String> fitCommand(Exporter ex, Map<String, MediaInfo> infos, int w, int h, double fps, Path work, Path out) throws IOException {
        List<String> cmd = ex.buildCommand(infos, w, h, fps, work, out);
        return commandLength(cmd) > MAX_COMMAND_CHARS ? ex.buildCommand(infos, w, h, fps, work, out, true) : cmd;
    }

    /** O ffmpeg ficou parado (sem avançar no vídeo) e foi encerrado. */
    static final class StalledException extends IOException {
        StalledException(String msg) { super(msg); }
    }

    /** Sem avançar por este tempo, o ffmpeg é considerado travado (visto: 53 min girando sem gravar nada num bloco). */
    static long stallMs = 90_000;

    /** Passos refeitos porque o ffmpeg travou. */
    volatile int retries;

    /**
     * Roda o passo e, se o ffmpeg travar, tenta de novo: a 2ª vez igual, a 3ª sem a placa de vídeo.
     * ex é o Exporter dono do comando (o useGpu dele muda na última tentativa).
     */
    void runRetrying(Exporter ex, CommandBuilder b, Path work, long totalMs, DoubleConsumer progress) throws IOException {
        for (int attempt = 1; ; attempt++) {
            try {
                run(b.build(), work, totalMs, progress);
                return;
            } catch (StalledException e) {
                if (cancelled.get() || attempt >= 3 || (attempt == 2 && !ex.useGpu)) throw new ExportException(e.getMessage());
                if (attempt == 2) ex.useGpu = false; // a 3ª tentativa vai no processador
                retries++;
            }
        }
    }

    /** Máximo de threads do ffmpeg (0 = todas): a prévia feita em segundo plano deixa processador para a janela. */
    public int threads;

    void run(List<String> cmd, Path work, long totalMs, DoubleConsumer progress) throws IOException {
        if (threads > 0 && cmd.size() > 2) {
            cmd = new ArrayList<>(cmd);
            String n = String.valueOf(threads);
            cmd.addAll(1, List.of("-filter_threads", n, "-filter_complex_threads", n));
            cmd.addAll(cmd.size() - 1, List.of("-threads", n)); // o último é o arquivo de saída
        }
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
        // vigia: o ffmpeg manda o progresso a cada meio segundo; se o tempo do vídeo não anda por stallMs, encerra
        long[] lastUs = {-1}, lastMove = {System.nanoTime()};
        java.util.concurrent.atomic.AtomicBoolean stalled = new java.util.concurrent.atomic.AtomicBoolean();
        Thread watch = new Thread(() -> {
            while (p.isAlive()) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                // antes do 1º quadro (abrindo centenas de trechos) espera o triplo
                if ((System.nanoTime() - lastMove[0]) / 1_000_000 > (lastUs[0] < 0 ? 3 * stallMs : stallMs)) { stalled.set(true); p.destroyForcibly(); return; }
            }
        }, "newz-ffmpeg-vigia");
        watch.setDaemon(true);
        watch.start();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("out_time_us=") || line.startsWith("out_time_ms=")) {
                    try {
                        long us = Long.parseLong(line.substring(line.indexOf('=') + 1).trim());
                        if (us != lastUs[0]) { lastUs[0] = us; lastMove[0] = System.nanoTime(); }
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
        watch.interrupt();
        if (stalled.get() && !cancelled.get())
            throw new StalledException("O ffmpeg ficou " + stallMs / 1000 + " s sem avançar e foi encerrado.");
        if (cancelled.get()) throw new ExportException("Exportação cancelada.");
        if (code != 0) throw new ExportException("O ffmpeg falhou (código " + code + "):\n" + err.toString().trim());
    }

    /** Fade do som do trecho (v7): afade de entrada e de saída, contados do começo do trecho na timeline. Vazio sem fade. */
    /**
     * Tamanho, espelho e giro (v8) depois de a imagem caber no quadro; o fundo do giro fica transparente.
     * A ordem é a da prévia (JavaFX): escala e espelho, depois giro em volta do meio. Vazio sem transformação.
     */
    public static String transformFilters(Project.Transform t) {
        if (t == null || t.isIdentity()) return "";
        StringBuilder sb = new StringBuilder(",format=rgba");
        if (t.hasCrop()) sb.append(cropFilters(t.crop));
        if (Math.abs(t.scale - 1) > 1e-6) sb.append(",scale=trunc(iw*").append(fmt(t.scale)).append("):trunc(ih*").append(fmt(t.scale)).append(")");
        if (t.hasCorners()) sb.append(cornerFilters(t.corners));
        if (t.flipH) sb.append(",hflip");
        if (t.flipV) sb.append(",vflip");
        double r = Project.Transform.norm(t.rotation);
        if (Math.abs(r) > 1e-6) {
            String a = fmt(Math.toRadians(r));
            sb.append(",rotate=a=").append(a).append(":ow=rotw(").append(a).append("):oh=roth(").append(a).append("):c=none");
        }
        return sb.toString();
    }

    /**
     * Perspectiva / 4 cantos (v9): aumenta a imagem com borda transparente em volta do meio (cabe o que sai dela) e
     * leva os cantos dessa caixa para onde a distorção manda (perspective do ffmpeg, ordem: em cima à esquerda, em
     * cima à direita, embaixo à esquerda, embaixo à direita). É a mesma conta do PerspectiveTransform da prévia.
     */
    static String cornerFilters(double[] c) {
        double[] hm = Project.Transform.homography(c), hb = Project.Transform.halfBox(c);
        double left = 0.5 - hb[0], top = 0.5 - hb[1];
        // o perspective repete a borda da imagem no que fica fora dela: 1 px transparente na borda faz o resto ficar transparente
        StringBuilder sb = new StringBuilder(",crop=iw-2:ih-2,pad=iw+2:ih+2:1:1:color=black@0,pad=w=ceil(iw*").append(fmt(2 * hb[0])).append("):h=ceil(ih*").append(fmt(2 * hb[1]))
                .append("):x=(ow-iw)/2:y=(oh-ih)/2:color=black@0,perspective=");
        int[][] order = {{-1, -1}, {1, -1}, {-1, 1}, {1, 1}};
        for (int i = 0; i < 4; i++) {
            double[] p = Project.Transform.map(hm, 0.5 + order[i][0] * hb[0], 0.5 + order[i][1] * hb[1]);
            if (p == null) p = new double[]{0.5 + order[i][0] * hb[0], 0.5 + order[i][1] * hb[1]}; // o validador não deixa chegar aqui
            if (i > 0) sb.append(':');
            sb.append("x").append(i).append("=W*").append(fmt((p[0] - left) / (2 * hb[0])))
              .append(":y").append(i).append("=H*").append(fmt((p[1] - top) / (2 * hb[1])));
        }
        return sb.append(":sense=destination:interpolation=linear").toString();
    }

    /**
     * Recorte (v13): corta a parte pedida e põe de volta uma borda transparente do mesmo tamanho, assim a imagem
     * continua do tamanho e no lugar de antes (igual à prévia, que só esconde o resto).
     */
    static String cropFilters(double[] c) {
        double kw = 1 - c[0] - c[2], kh = 1 - c[1] - c[3];
        return ",crop=w=iw*" + fmt(kw) + ":h=ih*" + fmt(kh) + ":x=iw*" + fmt(c[0]) + ":y=ih*" + fmt(c[1])
                + ",pad=w=ceil(iw/" + fmt(kw) + "):h=ceil(ih/" + fmt(kh) + "):x=ow*" + fmt(c[0]) + ":y=oh*" + fmt(c[1]) + ":color=black@0";
    }

    /** Onde a imagem fica no overlay: o meio dela em x/y do quadro (sem transformação, no meio). */
    public static String overlayXY(Project.Transform t) {
        Project.Transform tf = t == null ? Project.Transform.NONE : t;
        return "x=W*" + fmt(tf.x) + "-w/2:y=H*" + fmt(tf.y) + "-h/2";
    }

    /** Fade da imagem do trecho (aba Fade): com alpha, some deixando ver o de baixo; sem, some até o preto. Tempo contado do começo do trecho. */
    public static String imageFades(Project.Clip c, boolean alpha) {
        StringBuilder sb = new StringBuilder();
        long d = c.durationMs(), fi = Math.min(c.fadeIn(), d), fo = Math.min(c.fadeOut(), d);
        String a = alpha ? ":alpha=1" : "";
        if (fi > 0) sb.append(",fade=t=in:st=0:d=").append(secs(fi)).append(a);
        if (fo > 0) sb.append(",fade=t=out:st=").append(secs(d - fo)).append(":d=").append(secs(fo)).append(a);
        return sb.toString();
    }

    public static String soundFades(Project.Clip c) {
        StringBuilder sb = new StringBuilder();
        long d = c.durationMs(), fi = Math.min(c.fadeIn(), d), fo = Math.min(c.fadeOut(), d);
        if (fi > 0) sb.append(",afade=t=in:st=0:d=").append(secs(fi));
        if (fo > 0) sb.append(",afade=t=out:st=").append(secs(d - fo)).append(":d=").append(secs(fo));
        return sb.toString();
    }

    /** Duração do fade de áudio em cada lado de um corte. */
    static final long FADE_MS = 10;

    /** Há corte entre a e b se b não continua exatamente de onde a parou (com efeito no som, cada trecho recomeça o efeito). */
    static boolean isCut(Project.Clip a, Project.Clip b) {
        if (a.voice != null || b.voice != null) return true;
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

    static String ffmpeg() { return AppFolder.ffmpeg(); }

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

    /** Apaga a pasta e o que tem dentro. No Windows o ffmpeg recém-fechado ainda segura arquivos por um instante: tenta de novo. */
    static void deleteTree(Path dir) {
        for (int attempt = 0; attempt < 15 && Files.exists(dir); attempt++) {
            if (attempt > 0) try { Thread.sleep(200); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            try (Stream<Path> s = Files.walk(dir)) {
                s.sorted(Comparator.reverseOrder()).forEach(p -> { try { Files.delete(p); } catch (IOException ignored) { } });
            } catch (IOException ignored) { }
        }
    }

    /** Pastas de trabalho que sobraram de uma exportação interrompida (editor fechado no meio, queda de energia). */
    public static void deleteLeftoverWork(Path folder) {
        try (Stream<Path> s = Files.list(folder)) {
            s.filter(p -> p.getFileName().toString().startsWith(WORK_PREFIX) && Files.isDirectory(p))
             .filter(p -> { try { return Files.getLastModifiedTime(p).toMillis() < System.currentTimeMillis() - 6 * 3600_000L; } catch (IOException e) { return false; } })
             .forEach(Exporter::deleteTree);
        } catch (IOException ignored) { }
    }

    static final String WORK_PREFIX = ".newz-trabalho-";
}
