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
     * intermediate: a principal de um vídeo com muitos trechos, a caminho do ffmpeg final (quase sem perda), não o vídeo pronto.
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
        /** É o teste rápido (não o vídeo pronto)? */
        public boolean isDraft() { return maxHeight == 720 && fps == 30 && "ultrafast".equals(preset); }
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

    public static class ExportException extends IOException {
        public ExportException(String msg) { super(msg); }
    }

    /** O computador ficou sem memória (do sistema ou da placa de vídeo) para o ffmpeg. */
    static final class MemoryException extends ExportException {
        MemoryException(String log) {
            super(com.emgn.newzeditor.Idioma.t("Faltou memória no computador para exportar. Feche outros programas (jogos e navegador gastam bastante), espere outra exportação acabar e tente de novo.") + "\n\n" + log);
        }
    }

    /** O ffmpeg reclamou de memória? (a placa de vídeo diz do jeito dela) */
    static boolean outOfMemory(String log) {
        String l = log.toLowerCase(Locale.ROOT);
        return l.contains("cannot allocate memory") || l.contains("out of memory") || l.contains("bad_alloc") || l.contains("error code: -12") || l.contains("not enough space");
    }

    /** Depois de faltar memória: um pedaço de cada vez. */
    private boolean light;

    private static final Object ONE_AT_A_TIME = new Object();

    /**
     * Uma exportação de cada vez no computador, mesmo em editores e terminais diferentes: três ao mesmo tempo acabavam com a
     * memória, e em fila levam o mesmo tempo. Se o editor da frente fechar, o Windows solta a vez dele.
     */
    private void queued(Runnable waiting, IOAction export) throws IOException {
        if (System.getenv("NEWZ_SEM_FILA") != null) { export.run(); return; }
        Path f = Path.of(System.getProperty("java.io.tmpdir"), "newzeditor-exportando.lock");
        boolean told = false;
        try (java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(f, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE)) {
            java.nio.channels.FileLock turn = null;
            while (turn == null) {
                if (cancelled.get()) throw new ExportException("Exportação cancelada.");
                try { turn = ch.tryLock(); } catch (java.nio.channels.OverlappingFileLockException mine) { /* outra janela deste mesmo editor */ }
                if (turn != null) break;
                if (!told) { told = true; waiting.run(); }
                try { Thread.sleep(300); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new ExportException("Exportação interrompida."); }
            }
            try { export.run(); } finally { turn.release(); }
        }
    }

    interface IOAction { void run() throws IOException; }

    private Runnable onWait = () -> {};

    /** Avisado (fora da janela) se a exportação precisar esperar outra acabar. */
    public Exporter onWait(Runnable r) { onWait = r; return this; }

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
    /** Os ffmpeg deste Exporter que estão rodando (cancelar encerra todos). */
    private final java.util.Set<Process> live = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile PieceBelt belt, soundBelt;
    /** Os que estão fazendo os pedaços agora (cancelar para todos). */
    private final java.util.Set<Exporter> helpers = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public Exporter(Project project, Path projectDir, Settings settings) {
        this.project = withOwnColors(project);
        this.projectDir = projectDir;
        this.settings = settings;
    }

    /**
     * A cor do vídeo todo (v15) posta em cada trecho que a usa. Vem antes de cortar o vídeo em pedaços: num pedaço, a faixa
     * principal pode não ter a mídia do zoom que está por cima, e ele ficaria sem a cor.
     */
    static Project withOwnColors(Project p) {
        if (p.color == null) return p;
        Project all = ProjectFile.copy(p);
        Map<String, Project.ColorAdjust> colors = new HashMap<>();
        for (Project.Clip c : all.allClips()) colors.put(c.id, all.colorOf(c));
        for (Project.Clip c : all.allClips()) { Project.ColorAdjust a = colors.get(c.id); c.color = a == null ? null : a.copy(); }
        all.color = null;
        return all;
    }

    public void cancel() {
        cancelled.set(true);
        for (PieceBelt b : new PieceBelt[] {belt, soundBelt}) if (b != null) b.stop();
        for (Process p : live) p.destroy();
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
     * O projeto só de from a até to (ms da timeline), para exportar um pedaço: os trechos cortados nas beiradas, e o que cai ali
     * das outras faixas e das legendas. Um texto já no meio não refaz a animação de entrada.
     */
    public static Project section(Project p, long from, long to) {
        Project all = withOwnColors(ProjectFile.copy(p));
        Timeline tl = new Timeline(all);
        long a = Math.max(0, from), b = Math.min(to, tl.mainTotalMs());
        if (b - a < 1) throw new IllegalArgumentException("pedaço vazio");
        int first = -1, last = -1;
        List<long[]> cuts = new ArrayList<>();
        for (int i = 0; i < all.clips.size(); i++) {
            long s = tl.clipStartMs(i), e = tl.clipEndMs(i);
            cuts.add(new long[]{Math.max(0, a - s), Math.max(0, e - b)});
            if (e <= a || s >= b) continue;
            if (first < 0) first = i;
            last = i;
        }
        List<Project.Caption> captions = ExportPieces.captionsIn(all, tl, a, b, all.clips.get(first).id); // antes de cortar os trechos
        for (int i = first; i <= last; i++) {
            Project.Clip c = all.clips.get(i);
            long front = cuts.get(i)[0], back = cuts.get(i)[1], len = c.durationMs() - front - back;
            if (front > 0) { c.sourceInMs += c.toSource(front); c.fadeInMs = null; }
            if (back > 0) { c.sourceOutMs = Math.min(c.sourceOutMs, c.sourceInMs + Math.max(1, c.toSource(len))); c.fadeOutMs = null; }
        }
        for (Project.Track t : all.extraTracks()) for (Project.Clip c : t.clips) {
            if (!c.isText() || c.timelineStartMs == null) continue;
            if (c.timelineStartMs < a) c.animIn = null;
            if (c.timelineStartMs + c.durationMs() > b) c.animOut = null;
        }
        Project out = ExportPieces.piece(all, 0, a, b, first, last).sub();
        out.captions.clear();
        out.captions.addAll(captions);
        return out;
    }

    /**
     * Onde gravar sem ninguém dizer: o teste vai para a pasta exportado/ do projeto, com "-teste" no nome, e nunca para a dos
     * vídeos prontos; um pedaço leva os instantes no nome, para não passar por cima do vídeo inteiro.
     */
    public static Path suggestedOutput(Path projectFile, Path folder, boolean draft, long[] section) {
        Path out = suggestedOutput(projectFile, draft ? null : folder);
        String name = out.getFileName().toString().replaceFirst("\\.mp4$", "");
        if (section != null) name += "-" + stamp(section[0]) + "-a-" + stamp(section[1]);
        return out.resolveSibling(name + (draft ? "-teste" : "") + ".mp4");
    }

    /** 80500 → "1m20s5". */
    private static String stamp(long ms) { return ms / 60000 + "m" + String.format(Locale.ROOT, "%02d", ms / 1000 % 60) + "s" + (ms % 1000 / 100 == 0 ? "" : ms % 1000 / 100); }

    /** "1:20", "1:20.5", "0:01:20" ou "80" (segundos) → ms; -1 se não for um tempo. */
    public static long parseTime(String s) {
        String[] p = s.trim().replace(',', '.').split(":", -1);
        if (p.length > 3) return -1;
        try {
            double total = 0;
            for (int i = 0; i < p.length; i++) {
                if (!p[i].matches(i == p.length - 1 ? "\\d+(\\.\\d*)?" : "\\d+")) return -1;
                total = total * 60 + Double.parseDouble(p[i]);
            }
            return Math.round(total * 1000);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Aviso de pouco espaço: null se no disco da pasta de saída cabe o vídeo com folga. A pasta pode ainda não existir: vale o disco dela. */
    public static String lowSpaceWarning(Path output, long video) {
        Path dir = output.toAbsolutePath().getParent();
        while (dir != null && !Files.exists(dir)) dir = dir.getParent();
        if (dir == null) return null;
        try {
            long free = Files.getFileStore(dir).getUsableSpace();
            if (free / 1.5 >= video) return null;
            return com.emgn.newzeditor.Idioma.t("Pouco espaço em {0}: {1} livres, e o vídeo deve ficar com uns {2}.",
                    dir.getRoot() == null ? dir.toString() : dir.getRoot().toString(), gb(free), gb(video));
        } catch (IOException e) {
            return null;
        }
    }

    static String gb(long bytes) {
        return bytes >= 1e9 ? String.format(Locale.ROOT, "%.1f GB", bytes / 1e9) : String.format(Locale.ROOT, "%d MB", Math.max(1, bytes / 1_000_000));
    }

    /** Tamanho aproximado do arquivo final: uns 0,17 bit por pixel por quadro no vídeo (medido em gravações de jogo) e 192 kbit/s no som. */
    public static long estimatedBytes(Project p, Settings s) {
        int w = p.output != null ? p.output.width : 1920, h = p.output != null ? p.output.height : 1080;
        double fps = p.output != null && p.output.fps > 0 ? p.output.fps : 30;
        if (s.fps() > 0) fps = s.fps();
        int maxH = s.audioOnly() ? 0 : s.maxHeight();
        if (maxH > 0 && h > maxH) { w = (int) Math.round((double) w * maxH / h); h = maxH; }
        long ms = new Timeline(p).mainTotalMs();
        return (long) (ms / 1000.0 * 192_000 / 8) + (s.audioOnly() ? 0 : videoBytes(w, h, fps, ms));
    }

    private static long videoBytes(int w, int h, double fps, long ms) { return (long) (ms / 1000.0 * w * h * fps * BITS_PER_PIXEL / 8); }

    /**
     * Exporta. progress recebe de 0 a 1. Bloqueia até terminar: chame fora da thread da tela.
     */
    public void export(Path output, MediaProbe probe, DoubleConsumer progress) throws IOException {
        queued(onWait, () -> exportNow(output, probe, progress));
    }

    private void exportNow(Path to, MediaProbe probe, DoubleConsumer progress) throws IOException {
        Path output = to;
        Map<String, java.util.concurrent.Future<MediaInfo>> reading = readMedia(probe);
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
        for (Map.Entry<String, java.util.concurrent.Future<MediaInfo>> e : reading.entrySet()) {
            try {
                infos.put(e.getKey(), e.getValue().get());
            } catch (java.util.concurrent.ExecutionException x) {
                throw x.getCause() instanceof IOException io ? io : new IOException(String.valueOf(x.getCause()), x.getCause());
            } catch (InterruptedException x) {
                Thread.currentThread().interrupt();
                throw new ExportException("Exportação interrompida.");
            }
            if (cancelled.get()) throw new ExportException("Exportação cancelada.");
        }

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
        // qualidade escolhida: diminui mantendo a proporção
        int maxH = settings.maxHeight();
        if (maxH > 0 && h > maxH) { w = (int) Math.round((double) w * maxH / h); h = maxH; w -= w % 2; }
        w -= w % 2;
        h -= h % 2;
        if (fps <= 0 || fps > 120) fps = 30;

        Files.createDirectories(output.getParent());
        long total = new Timeline(project).mainTotalMs();
        long need = settings.audioOnly() ? 0 : videoBytes(w, h, fps, total), free = Files.getFileStore(output.getParent()).getUsableSpace();
        if (free < need * 0.6) // a estimativa é de gravação de jogo; um vídeo mais parado ocupa menos
            throw new ExportException(String.format(Locale.ROOT,
                    "Pouco espaço no disco de %s: o vídeo deve ficar com uns %.1f GB e há %.1f GB livres. Libere espaço ou exporte para outro disco.",
                    output.getParent(), need / 1e9, free / 1e9));
        deleteLeftoverWork(output.getParent()); // até 23/12/2026 os arquivos de trabalho ficavam ao lado do MP4
        // na pasta de saída só nasce o próprio vídeo; os quadros dos textos e as legendas ficam na pasta de cache do projeto
        Path cache = Files.createDirectories(WorkFolder.forWriting(WorkFolder.of(projectDir), ".", 300L << 20, WorkFolder.KEEP_FREE_SMALL).normalize());
        deleteLeftoverWork(cache);
        Path work = Files.createTempDirectory(cache, WORK_PREFIX);
        Path partial = output.resolveSibling(output.getFileName() + (settings.audioOnly() ? ".parcial.m4a" : ".parcial.mp4"));
        useGpu = !settings.audioOnly() && settings.gpu();
        try {
            for (int attempt = 1; ; attempt++) {
                try {
                    if (settings.audioOnly()) exportSound(infos, fps, work, partial, total, progress);
                    else exportVideo(infos, w, h, fps, work, partial, total, progress);
                    break;
                } catch (StalledException e) { // travou com parte do vídeo já gravada: recomeça (a 3ª vez, sem a placa de vídeo)
                    if (cancelled.get() || attempt >= 3 || (attempt == 2 && !useGpu)) throw new ExportException(e.getMessage());
                    if (attempt == 2) useGpu = false;
                    retries++;
                } catch (MemoryException e) { // faltou memória: mais uma vez, com um pedaço só de cada vez
                    if (cancelled.get() || light) throw e;
                    light = true;
                    retries++;
                    Files.deleteIfExists(partial);
                    try { Thread.sleep(2000); } catch (InterruptedException x) { Thread.currentThread().interrupt(); throw e; }
                }
            }
            if (cancelled.get()) throw new ExportException("Exportação cancelada.");
            Files.move(partial, output, StandardCopyOption.REPLACE_EXISTING);
            progress.accept(1.0);
        } finally {
            Files.deleteIfExists(partial);
            deleteTree(work);
        }
    }

    /**
     * Lê as mídias usadas, várias ao mesmo tempo (uma por uma, um projeto com 187 arquivos ficava mais de 40 s parado em 0 %):
     * a duração, que o validador vai perguntar, o que tem dentro e o que ela tem de fora do comum. Só as usadas: uma mídia
     * estragada parada na biblioteca não impede o vídeo.
     */
    private Map<String, java.util.concurrent.Future<MediaInfo>> readMedia(MediaProbe probe) {
        java.util.Set<String> used = new java.util.HashSet<>();
        for (Project.Clip c : project.allClips()) if (c.mediaId != null) used.add(c.mediaId);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(Math.max(2, Math.min(8, PerfProfile.cores() / 2)), r -> {
            Thread t = new Thread(r, "newz-exportar-midias");
            t.setDaemon(true);
            return t;
        });
        Map<String, java.util.concurrent.Future<MediaInfo>> all = new java.util.LinkedHashMap<>();
        for (Project.Media m : project.media) {
            if (!used.contains(m.id) || m.path == null) continue;
            Path file = MediaPaths.resolve(projectDir, m.path);
            all.put(m.id, pool.submit(() -> {
                probe.read(file);
                MediaInfo i = MediaInfo.probe(file);
                if (i.hasVideo()) VideoTraits.of(file);
                return i;
            }));
        }
        pool.shutdown(); // termina o que já foi pedido
        return all;
    }

    /**
     * Um ffmpeg só grava o MP4, do começo ao fim e já com o som nivelado: na pasta de saída não nasce pedaço, som separado
     * nem segunda versão. Vídeo comprido é feito em pedaços (dois ao mesmo tempo), que passam pela memória direto para ele.
     */
    private void exportVideo(Map<String, MediaInfo> infos, int w, int h, double fps, Path work, Path partial, long total,
                             DoubleConsumer progress) throws IOException {
        List<ExportPieces.Piece> pieces = longProject(project) ? pieces() : List.of();
        if (!pieces.isEmpty()) { exportInPieces(pieces, infos, w, h, fps, work, partial, total, progress); return; }
        // muitos cortes: abrir centenas de entradas de uma vez esgota a memória do ffmpeg
        if (project.clips.size() > CHUNK_THRESHOLD) { exportInChunks(infos, w, h, fps, work, partial, total, progress); return; }
        level = levelSound ? levelFilter(measureMix(infos, fps, work, total, p -> progress.accept(MEASURE_PART * p))) : null;
        double from = levelSound ? MEASURE_PART : 0;
        runRetrying(this, () -> fitCommand(this, infos, w, h, fps, work, partial), work, total, p -> progress.accept(from + (1 - from) * p));
    }

    /** Quanto da barra é medir o volume do vídeo antes de gravar. */
    private static final double MEASURE_PART = 0.06;

    /** O filtro que nivela o som, posto no fim do grafo (null = o som sai como está). */
    private String level;

    /** Volume medido pelo loudnorm (1ª passada). */
    public record Loudness(double inputI, double inputTp, double inputLra, double inputThresh, double targetOffset) {}

    /** Volume (LUFS integrado e pico) de um arquivo pronto: para os testes e para conferir. */
    public static Loudness loudnessOf(Path file) throws IOException {
        return new Exporter(new Project(), file.toAbsolutePath().getParent(), Settings.auto()).measureLoudness(file);
    }

    private static final String MEASURE = String.format(Locale.ROOT, "loudnorm=I=%s:TP=%s:LRA=11:print_format=json", fmt(LEVEL_LUFS), fmt(LEVEL_TP));

    /** Mede o volume do som de um arquivo pronto (null se não deu para medir). */
    Loudness measureLoudness(Path file) throws IOException {
        return parseLoudness(run(List.of(ffmpeg(), "-hide_banner", "-nostdin", "-progress", "pipe:1", "-nostats", "-i", file.toAbsolutePath().toString(), "-vn",
                "-af", MEASURE, "-f", "null", "-"), file.toAbsolutePath().getParent(), 0, p -> { }));
    }

    /** O que o loudnorm escreveu no fim do registro do ffmpeg (null se não está lá). */
    private static Loudness parseLoudness(String out) {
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

    /** O filtro que nivela, com o que foi medido: fica linear quando dá; senão o próprio loudnorm segura os picos (null = silêncio ou não deu para medir: não mexe). */
    private static String levelFilter(Loudness m) {
        if (m == null || !(m.inputI() > -70)) return null;
        return String.format(Locale.ROOT,
                "loudnorm=I=%s:TP=%s:LRA=11:measured_I=%.2f:measured_TP=%.2f:measured_LRA=%.2f:measured_thresh=%.2f:offset=%.2f:linear=true,aresample=48000",
                fmt(LEVEL_LUFS), fmt(LEVEL_TP), m.inputI(), m.inputTp(), m.inputLra(), m.inputThresh(), m.targetOffset());
    }

    // ---------------------------------------------------------------- o som inteiro, sem a imagem (medir o volume e "só o áudio")

    /** Só o som, em .m4a. */
    private void exportSound(Map<String, MediaInfo> infos, double fps, Path work, Path out, long total, DoubleConsumer progress) throws IOException {
        double from = levelSound ? 0.5 : 0;
        level = levelSound ? levelFilter(measureMix(infos, fps, work, total, p -> progress.accept(from * p))) : null;
        mixDown(infos, fps, work, total, out, p -> progress.accept(from + (1 - from) * p));
    }

    /** Volume do vídeo inteiro antes de gravar: a mesma conta do som que vai no MP4, sem guardar som nenhum (null = não deu para medir). */
    private Loudness measureMix(Map<String, MediaInfo> infos, double fps, Path work, long total, DoubleConsumer progress) throws IOException {
        return parseLoudness(mixDown(infos, fps, work, total, null, progress));
    }

    /** Trechos da principal por ffmpeg na hora de juntar só o som, e quantos deles trabalham ao mesmo tempo. */
    private static final int SOUND_CLIPS = 20, SOUND_WORKERS = 3;

    /**
     * Mistura o som do vídeo inteiro: o da principal vem cru pelo cano, de {@link #SOUND_CLIPS} em {@link #SOUND_CLIPS}
     * trechos (centenas de vídeos abertos de uma vez ocupam memória demais; um bloco por vez deixava a placa de vídeo
     * esperando a medida), e o das faixas extras sai dos arquivos. out null = só mede. Devolve o registro do ffmpeg.
     */
    private String mixDown(Map<String, MediaInfo> infos, double fps, Path work, long total, Path out, DoubleConsumer progress) throws IOException {
        List<String> cmd = mixCommand(infos, total, work, out, false);
        if (commandLength(cmd) > MAX_COMMAND_CHARS) cmd = mixCommand(infos, total, work, out, true);
        int n = (project.clips.size() + SOUND_CLIPS - 1) / SOUND_CLIPS;
        PieceBelt b = soundBelt = new PieceBelt(n, Math.min(48L << 20, Runtime.getRuntime().maxMemory() / 12));
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(SOUND_WORKERS, r -> {
            Thread t = new Thread(r, "newz-exportar-som");
            t.setDaemon(true);
            return t;
        });
        try {
            for (int i = 0; i < n; i++) {
                final int k = i, from = k * SOUND_CLIPS, to = Math.min(project.clips.size(), from + SOUND_CLIPS);
                pool.submit(() -> {
                    try {
                        List<String> c = mainSoundCommand(infos, from, to, fps, work, false);
                        if (commandLength(c) > MAX_COMMAND_CHARS) c = mainSoundCommand(infos, from, to, fps, work, true);
                        run(c, work, 0, p -> { }, null, in -> b.fill(k, in), () -> b.waiting(k));
                        b.finish(k);
                    } catch (IOException e) {
                        b.fail(e instanceof ExportException || e instanceof StalledException ? e : new ExportException(String.valueOf(e.getMessage())));
                    } catch (RuntimeException | Error e) {
                        b.fail(new ExportException(String.valueOf(e)));
                    }
                });
            }
            return run(cmd, work, total, progress, b::writeTo, null, b::starved);
        } finally {
            b.stop(); // quem ainda estiver lendo para, e o ffmpeg dele é encerrado
            pool.shutdown();
            try { pool.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    /** O som dos trechos from a to (fora) da principal, um atrás do outro, cru no cano. */
    private List<String> mainSoundCommand(Map<String, MediaInfo> infos, int from, int to, double fps, Path work, boolean inGraph) throws IOException {
        List<String> cmd = new ArrayList<>(List.of(ffmpeg(), "-hide_banner", "-nostdin", "-y", "-loglevel", "error", "-progress", "pipe:2", "-nostats"));
        StringBuilder pre = new StringBuilder(), graph = new StringBuilder(), all = new StringBuilder();
        Timeline grid = new Timeline(project);
        int input = 0;
        for (int i = from; i < to; i++) {
            Project.Clip c = project.clips.get(i);
            Project.Media m = project.media(c.mediaId);
            Path file = MediaPaths.resolve(projectDir, m.path).toAbsolutePath();
            boolean real = infos.get(c.mediaId).hasAudio() && !MediaPaths.anyLength(m.path) && !c.tooFastForSound();
            String in;
            if (real && inGraph) in = movieSource(pre, file.toString(), c.sourceInMs, c.sourceSpanMs(), false, true, i - from, VideoTraits.NONE)[1];
            else {
                if (real) cmd.addAll(List.of("-vn", "-ss", secs(c.sourceInMs), "-t", secs(c.sourceSpanMs()), "-i", file.toString()));
                else cmd.addAll(List.of("-f", "lavfi", "-t", secs(c.durationMs()), "-i", "anullsrc=r=48000:cl=stereo"));
                in = "[" + input++ + ":a:0]";
            }
            graph.append(in).append(clipSound(grid, i, fps, real, file)).append("[a").append(i).append("];");
            all.append("[a").append(i).append(']');
        }
        graph.append(all).append("concat=n=").append(to - from).append(":v=0:a=1[aout]");
        addGraph(cmd, pre + graph.toString(), work, "grafo-som-" + from + ".txt", inGraph || graph.length() > 8000);
        cmd.addAll(List.of("-map", "[aout]", "-ar", "48000", "-ac", "2", "-f", "f32le", "pipe:1"));
        return cmd;
    }

    /** Junta o som da principal (que chega pelo cano) com o das faixas extras: em .m4a, ou só medido (out null). */
    private List<String> mixCommand(Map<String, MediaInfo> infos, long total, Path work, Path out, boolean inGraph) throws IOException {
        List<String> cmd = new ArrayList<>(List.of(ffmpeg(), "-hide_banner", "-nostdin", "-y", "-loglevel", out == null ? "info" : "error", "-progress", "pipe:1", "-nostats",
                "-f", "f32le", "-ar", "48000", "-ch_layout", "stereo", "-i", "pipe:0"));
        StringBuilder graph = new StringBuilder("[0:a:0]aformat=sample_fmts=fltp:channel_layouts=stereo[aout]");
        String last = addExtraSounds(cmd, graph, infos, total, inGraph);
        graph.append(';').append(last).append(out == null ? MEASURE : level != null ? level : "anull").append("[fim]");
        addGraph(cmd, graph.toString(), work, "grafo-mistura.txt", inGraph || graph.length() > 8000);
        cmd.addAll(List.of("-map", "[fim]", "-t", secs(total)));
        cmd.addAll(out == null ? List.of("-f", "null", "-")
                : List.of("-c:a", "aac", "-b:a", "192k", "-ar", "48000", "-movflags", "+faststart", out.toAbsolutePath().toString()));
        return cmd;
    }

    // ---------------------------------------------------------------- vídeo comprido: pedaços que passam pela memória

    /** Bits por pixel por quadro do MP4 final (medido em gravações de jogo a 1080p60). */
    static final double BITS_PER_PIXEL = 0.17;
    /** Um pedaço termina num corte livre a partir de 30 s, e no próximo corte livre depois de 60 s ou de 20 trechos. */
    static final long PIECE_MIN_MS = 30_000, PIECE_MAX_MS = 60_000;
    static final int PIECE_CLIPS = 20;
    /** Montagem a partir deste tamanho (ou com muitos trechos) é exportada em pedaços. */
    static final long PIECES_FROM_MS = 180_000;

    static boolean longProject(Project p) { return p.clips.size() > CHUNK_THRESHOLD || new Timeline(p).mainTotalMs() > PIECES_FROM_MS; }

    /**
     * Os pedaços da montagem, ou lista vazia se não dá para dividir (um item por cima que atravessa o vídeo todo deixaria
     * um pedaço com trechos demais abertos ao mesmo tempo: aí vale o jeito dos blocos).
     */
    private List<ExportPieces.Piece> pieces() {
        List<ExportPieces.Piece> l = ExportPieces.plan(project, PIECE_MIN_MS, PIECE_MAX_MS, PIECE_CLIPS);
        return l.size() < 2 || l.stream().anyMatch(c -> c.last() - c.first() + 1 > CHUNK_THRESHOLD) ? List.of() : l;
    }

    /** Este Exporter faz um pedaço, que sai pelo cano: som sem perda e o número exato de quadros, no instante certo do vídeo inteiro. */
    private boolean piece;

    private long pieceFrames(double fps, long lenMs) {
        return Math.max(1, Math.round((frameBaseMs + lenMs) * fps / 1000.0) - Math.round(frameBaseMs * fps / 1000.0));
    }

    /** Exporter de um pedaço, a partir do instante baseMs do vídeo inteiro. */
    private Exporter part(Project p, Settings s, long baseMs, boolean fadeIn, boolean fadeOut) {
        Exporter ex = new Exporter(p, projectDir, s).withTextFrames(textFrames);
        ex.useGpu = useGpu;
        ex.piece = true;
        ex.frameBaseMs = baseMs;
        ex.fadeInFirst = fadeIn;
        ex.fadeOutLast = fadeOut;
        return ex;
    }

    /**
     * Exporta um vídeo comprido: cada pedaço (com os seus textos, imagens e legendas) é codificado uma vez só, dois ao
     * mesmo tempo, e o ffmpeg final junta a imagem sem recodificar e mistura o som das faixas extras inteiro (música não
     * tem emenda). Antes eram duas codificações, e na 2ª cada quadro passava por todos os itens do vídeo: 16:47 a 1080p60
     * com 45 itens por cima levavam 16:51.
     */
    private void exportInPieces(List<ExportPieces.Piece> pieces, Map<String, MediaInfo> infos, int w, int h, double fps, Path work,
                                Path partial, long total, DoubleConsumer progress) throws IOException {
        int workers = useGpu && !light ? PerfProfile.current().exportWorkers() : 1; // o x264 sozinho já usa o processador todo
        List<Exporter> parts = new ArrayList<>();
        for (ExportPieces.Piece c : pieces) {
            Project s = c.sub();
            for (Project.Track t : s.extraTracks()) t.muted = true; // o som das faixas extras entra no fim, inteiro
            Exporter ex = part(s, settings, c.startMs(), c.fadeIn(), c.fadeOut());
            ex.threads = workers == 1 ? 0 : Math.max(2, PerfProfile.cores() / workers);
            parts.add(ex);
        }
        throughBelt(parts, workers, infos, w, h, fps, work, total, p -> progress.accept(0.98 * p), () -> {
            List<String> cmd = joinCommand(infos, total, work, partial, false);
            return commandLength(cmd) > MAX_COMMAND_CHARS ? joinCommand(infos, total, work, partial, true) : cmd;
        }, p -> { });
    }

    /** O ffmpeg final dos pedaços: copia a imagem que chega pelo cano e mistura e nivela o som. */
    private List<String> joinCommand(Map<String, MediaInfo> infos, long total, Path work, Path out, boolean inGraph) throws IOException {
        List<String> cmd = new ArrayList<>(List.of(ffmpeg(), "-hide_banner", "-nostdin", "-y", "-loglevel", "error", "-progress", "pipe:1", "-nostats",
                "-f", "mpegts", "-i", "pipe:0"));
        StringBuilder graph = new StringBuilder("[0:a:0]aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo[aout]");
        String last = addExtraSounds(cmd, graph, infos, total, inGraph);
        graph.append(';').append(last).append(level != null ? level : "anull").append("[fim]");
        addGraph(cmd, graph.toString(), work, "grafo.txt", inGraph || graph.length() > 8000);
        cmd.addAll(List.of("-map", "0:v:0", "-map", "[fim]", "-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-ar", "48000",
                "-movflags", "+faststart", "-t", secs(total), out.toAbsolutePath().toString()));
        return cmd;
    }

    /** Memória para os pedaços adiantados: uns 60 s de vídeo a 1080p60 (menos num computador com pouca memória). */
    private static long beltBytes() { return Math.min(160L << 20, Runtime.getRuntime().maxMemory() / 6); }

    /**
     * Faz os pedaços (workers ao mesmo tempo) e os entrega em ordem, pela memória, ao ffmpeg final (sink), que grava o
     * MP4. Enquanto os primeiros são feitos, mede o volume do vídeo inteiro, que o ffmpeg final precisa saber ao começar.
     */
    private void throughBelt(List<Exporter> parts, int workers, Map<String, MediaInfo> infos, int w, int h, double fps, Path work, long total,
                             DoubleConsumer partsDone, CommandBuilder sink, DoubleConsumer sinkDone) throws IOException {
        int n = parts.size();
        double[] doneMs = new double[n];
        PieceBelt b = new PieceBelt(n, beltBytes());
        belt = b;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(workers, r -> {
            Thread t = new Thread(r, "newz-exportar");
            t.setDaemon(true);
            return t;
        });
        try {
            for (int i = 0; i < n; i++) {
                final int k = i;
                Exporter ex = parts.get(k);
                long len = new Timeline(ex.project).mainTotalMs();
                pool.submit(() -> {
                    if (cancelled.get()) return;
                    helpers.add(ex);
                    try {
                        if (cancelled.get()) return;
                        Path own = Files.createDirectories(work.resolve("p" + k)); // textos e legendas de cada um, sem misturar
                        ex.runPiece(b, k, () -> fitCommand(ex, infos, w, h, fps, own, null), own, len, p -> {
                            synchronized (doneMs) {
                                doneMs[k] = p * len;
                                partsDone.accept(java.util.Arrays.stream(doneMs).sum() / total);
                            }
                        });
                        deleteTree(own);
                    } catch (IOException e) {
                        b.fail(e instanceof ExportException || e instanceof StalledException ? e : new ExportException(String.valueOf(e.getMessage())));
                    } catch (RuntimeException | Error e) {
                        b.fail(new ExportException(String.valueOf(e)));
                    } finally {
                        helpers.remove(ex);
                        retries += ex.retries;
                    }
                });
            }
            level = levelSound ? levelFilter(measureMix(infos, fps, work, total, p -> { })) : null;
            if (cancelled.get()) throw new ExportException("Exportação cancelada.");
            run(sink.build(), work, total, sinkDone, b::writeTo, null, b::starved);
        } finally {
            b.stop();
            for (Exporter x : helpers) x.cancel(); // um falhou: os outros não adiantam mais
            pool.shutdownNow();
            try { pool.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    /** Faz o pedaço k e o põe na esteira. Se o ffmpeg travar antes de algo dele ir para o vídeo, tenta de novo, como {@link #runRetrying}. */
    private void runPiece(PieceBelt b, int k, CommandBuilder c, Path own, long len, DoubleConsumer progress) throws IOException {
        for (int attempt = 1; ; attempt++) {
            try {
                run(c.build(), own, len, progress, null, in -> b.fill(k, in), () -> b.waiting(k));
                b.finish(k);
                return;
            } catch (StalledException e) {
                if (cancelled.get() || attempt >= 3 || (attempt == 2 && !useGpu) || !b.restart(k)) throw e;
                if (attempt == 2) useGpu = false; // a 3ª tentativa vai no processador
                retries++;
            }
        }
    }

    /**
     * Põe no comando e no grafo o som de cada item das faixas extras, no instante dele, junto com [aout] (a principal).
     * Devolve o rótulo da mistura. inGraph: os arquivos entram pelo grafo (comando comprido demais para o Windows).
     */
    private String addExtraSounds(List<String> cmd, StringBuilder graph, Map<String, MediaInfo> infos, long total, boolean inGraph) {
        List<String> extra = new ArrayList<>();
        StringBuilder pre = new StringBuilder();
        Lane lane = new Lane(graph, extra);
        int input = 1, movies = 0;
        for (Project.Track t : project.extraTracks()) {
            for (Project.Clip c : inOrder(t)) {
                if (c.timelineStartMs == null || c.isText() || c.timelineStartMs >= total) continue;
                Project.Media m = project.media(c.mediaId);
                MediaInfo info = infos.get(c.mediaId);
                double vol = extraVolume(t, c);
                if (m == null || info == null || MediaPaths.anyLength(m.path) || !info.hasAudio() || vol <= 0.0005) continue;
                long d = Math.min(c.durationMs(), total - c.timelineStartMs);
                Path file = MediaPaths.resolve(projectDir, m.path).toAbsolutePath();
                String in;
                if (inGraph) in = movieSource(pre, file.toString(), c.sourceInMs, c.toSource(d), false, true, movies++, VideoTraits.NONE)[1];
                else {
                    cmd.addAll(List.of("-vn", "-ss", secs(c.sourceInMs), "-t", secs(c.toSource(d)), "-i", file.toString()));
                    in = "[" + input++ + ":a:0]";
                }
                lane.add(in, c, file, vol, d);
            }
            lane.end();
        }
        graph.insert(0, pre);
        if (extra.isEmpty()) return "[aout]";
        graph.append(mixAll(extra));
        return "[amix]";
    }

    /**
     * O som do trecho i da principal no grafo (depois do rótulo de entrada): velocidade, efeito, tamanho, volume e fades.
     * O MP4 e a medida do volume usam esta mesma linha. real = o som é do arquivo (não um silêncio no lugar dele).
     */
    private String clipSound(Timeline grid, int i, double fps, boolean real, Path file) {
        Project.Clip c = project.clips.get(i);
        StringBuilder g = new StringBuilder("aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo").append(real ? speedAudio(c) + voiceFilters(c, file) : "")
                .append(",apad,atrim=duration=").append(audioLen(grid, i, fps)).append(",asetpts=PTS-STARTPTS").append(VoiceFilters.volume(volumeOf(c)));
        // corte suave: fade de 10 ms no som de cada lado de um corte (evita o "estalo"); juntas contínuas ficam sem fade
        // (a emenda entre um pedaço e o próximo também conta como corte: fadeInFirst / fadeOutLast)
        if (c.fadeIn() <= FADE_MS && (i > 0 ? isCut(project.clips.get(i - 1), c) : fadeInFirst)) g.append(",afade=t=in:st=0:d=").append(secs(FADE_MS));
        if (c.fadeOut() <= FADE_MS && (i < project.clips.size() - 1 ? isCut(c, project.clips.get(i + 1)) : fadeOutLast) && c.durationMs() > 2 * FADE_MS)
            g.append(",afade=t=out:st=").append(String.format(Locale.ROOT, "%.6f", clipFrames(grid, i, fps) / fps - FADE_MS / 1000.0))
             .append(":d=").append(secs(FADE_MS));
        return g.append(soundFades(c)).toString(); // fade do som pedido no trecho (v7)
    }

    /**
     * Os sons de uma faixa extra, que nunca se sobrepõem, emendados num só com o silêncio entre eles. Somar cada item do
     * começo ao fim do vídeo (240 sons curtos num vídeo de 17 min) fazia a mistura levar mais de um minuto.
     */
    private final class Lane {
        private final StringBuilder graph;
        private final List<String> lanes;
        private final List<String> items = new ArrayList<>();
        private int count;
        private long at;

        Lane(StringBuilder graph, List<String> lanes) { this.graph = graph; this.lanes = lanes; }

        void add(String in, Project.Clip c, Path file, double vol, long d) {
            if (c.timelineStartMs < at) end(); // por cima do anterior: fica numa emenda separada
            String label = "[xa" + count++ + "]";
            graph.append(';').append(extraSound(in, c, file, vol, d, c.timelineStartMs - at, label));
            items.add(label);
            at = c.timelineStartMs + d;
        }

        /** Fim da faixa. */
        void end() {
            if (items.size() == 1) lanes.add(items.get(0));
            else if (items.size() > 1) {
                String label = "[faixa" + lanes.size() + "]";
                graph.append(';').append(String.join("", items)).append("concat=n=").append(items.size()).append(":v=0:a=1").append(label);
                lanes.add(label);
            }
            items.clear();
            at = 0;
        }
    }

    /** Os itens de uma faixa na ordem em que aparecem. */
    private static List<Project.Clip> inOrder(Project.Track t) {
        return t.clips.stream().sorted(Comparator.comparingLong((Project.Clip c) -> c.timelineStartMs == null ? 0 : c.timelineStartMs)).toList();
    }

    /** O som de um item das faixas extras no grafo: velocidade, tamanho exato, volume, fade e o silêncio antes dele (gap, em ms). */
    private String extraSound(String in, Project.Clip c, Path file, double vol, long d, long gap, String label) {
        StringBuilder g = new StringBuilder(in).append("aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo").append(speedAudio(c)).append(voiceFilters(c, file))
                .append(",atrim=duration=").append(secs(d)).append(",asetpts=PTS-STARTPTS").append(VoiceFilters.volume(vol));
        g.append(soundFades(c));
        SpeechDuck.Envelope duck = c.duck == null ? null : ducks().get(c.id);
        if (duck != null) g.append(duck.filter()); // abaixa sozinho nas falas (v15)
        g.append(",apad,atrim=end_sample=").append(d * 48); // arquivo que acaba antes: silêncio até o fim, senão o próximo da faixa adiantava
        if (gap > 0) g.append(",adelay=delays=").append(gap * 48).append("S:all=1");
        return g.append(label).toString();
    }

    /** As curvas de quem abaixa nas falas, contadas uma vez no projeto inteiro (os pedaços e o ffmpeg final usam as mesmas). */
    private Map<String, SpeechDuck.Envelope> ducks;

    private synchronized Map<String, SpeechDuck.Envelope> ducks() {
        if (ducks != null) return ducks;
        SpeechDuck.Plan plan = SpeechDuck.plan(project, projectDir);
        Map<Path, List<long[]>> found = new HashMap<>();
        if (!plan.duckers().isEmpty()) for (SpeechDuck.Talker k : plan.talkers()) {
            if (found.containsKey(k.file()) || cancelled.get()) continue;
            try {
                found.put(k.file(), SpeechDuck.spans(k.file(), WorkFolder.of(projectDir), false));
            } catch (IOException e) {
                throw new java.io.UncheckedIOException("Não consegui procurar a fala em " + k.file().getFileName(), e);
            }
        }
        return ducks = SpeechDuck.envelopes(plan, found::get);
    }

    /** Efeito no som do trecho (v14), a mesma linha de filtros da prévia; vazio sem efeito. */
    private String voiceFilters(Project.Clip c, Path file) { return VoiceFilters.of(c, file, WorkFolder.of(projectDir)); }

    /** Mistura sem baixar o volume de ninguém (como a prévia: cada um no seu volume): [aout] + os outros = [amix]. */
    private static String mixAll(List<String> extra) {
        return ";[aout]" + String.join("", extra) + "amix=inputs=" + (extra.size() + 1) + ":duration=first:dropout_transition=0:normalize=0[amix]";
    }

    // ---------------------------------------------------------------- muitos trechos e nenhum corte livre: a principal em blocos

    /** Acima de tantos trechos na faixa principal, os trechos não são abertos todos de uma vez. */
    static final int CHUNK_THRESHOLD = Integer.parseInt(System.getenv().getOrDefault("NEWZ_EXPORT_BLOCOS_ACIMA", "60")); // variável só para diagnóstico
    /** Trechos por bloco (cada trecho abre um leitor do vídeo original). */
    static final int CHUNK_CLIPS = 30;

    /**
     * Um item por cima atravessa o vídeo (não há onde cortar em pedaços): a principal é feita em blocos de
     * {@link #CHUNK_CLIPS} trechos, quase sem perda, que passam pela memória para o ffmpeg final; para ele a principal é um
     * trecho só, e as faixas extras, os textos e as legendas entram por cima.
     */
    private void exportInChunks(Map<String, MediaInfo> infos, int w, int h, double fps, Path work, Path partial, long total,
                                DoubleConsumer progress) throws IOException {
        Timeline tl = new Timeline(project);
        Settings mid = new Settings(w, h, fps, settings.crf(), settings.preset(), 0, false, settings.encoder(), true);
        List<Exporter> parts = new ArrayList<>();
        long done = 0;
        for (int from = 0; from < project.clips.size(); from += CHUNK_CLIPS) {
            List<Project.Clip> chunk = project.clips.subList(from, Math.min(project.clips.size(), from + CHUNK_CLIPS));
            Project sub = new Project();
            sub.media.addAll(project.media);
            sub.main.volume = project.main.volume;
            sub.main.muted = project.main.muted;
            sub.clips.addAll(chunk);
            // emenda com o bloco vizinho: fade de 10 ms se ali houver um corte (como entre trechos de um bloco só)
            int lastIdx = from + chunk.size() - 1;
            parts.add(part(sub, mid, done, from > 0 && isCut(project.clips.get(from - 1), chunk.get(0)),
                    lastIdx + 1 < project.clips.size() && isCut(project.clips.get(lastIdx), project.clips.get(lastIdx + 1))));
            done += new Timeline(sub).mainTotalMs();
        }

        Project fin = new Project();
        fin.media.addAll(project.media);
        Project.Media pm = new Project.Media();
        pm.id = "__principal";
        pm.path = "principal.ts"; // não existe: chega pelo cano (mainFromPipe)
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
        infos2.put(pm.id, new MediaInfo(true, true, w, h, fps, List.of("s302m"), List.of("")));
        Exporter ex = new Exporter(fin, projectDir, settings).withTextFrames(textFrames);
        ex.useGpu = useGpu;
        ex.ducks = ducks(); // antes de a principal virar um trecho só
        ex.mainFromPipe = true;
        throughBelt(parts, 1, infos, w, h, fps, work, total, p -> { }, () -> {
            ex.level = level;
            return fitCommand(ex, infos2, w, h, fps, work, partial);
        }, p -> progress.accept(0.98 * p));
    }

    /** A principal (um trecho só) chega pelo cano, já montada: ver {@link #exportInChunks}. */
    private boolean mainFromPipe;

    /** Volume do trecho no MP4: faixa principal muda = 0; senão volume da faixa × do trecho (o trecho vai até +40 dB). */
    double volumeOf(Project.Clip c) {
        Project.Track t = project.main;
        if (t == null) return c.volume == null ? 1 : c.volume;
        if (t.muted) return 0;
        return Math.max(0, (t.volume == null ? 1 : t.volume) * (c.volume == null ? 1 : c.volume));
    }

    /** Volume de um trecho de faixa extra: faixa muda (ou trecho rápido demais para ter som) = 0; senão volume da faixa × do trecho. */
    static double extraVolume(Project.Track t, Project.Clip c) {
        if (t.muted || c.tooFastForSound()) return 0;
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
        double vib = ColorMath.vibrance(c);
        if (Math.abs(vib) > 1e-4) // vibração (v15): com este alternate, dos dois lados ela mexe mais no que está apagado
            f.append(alpha ? ",format=gbrap" : ",format=gbrp").append(",vibrance=intensity=").append(fmt(vib)).append(":alternate=").append(vib > 0 ? 1 : 0)
             .append(alpha ? ",format=rgba" : ",format=rgb24");
        double sh = ColorMath.shadowLift(c), hl = ColorMath.highlightLift(c);
        if (Math.abs(sh) > 1e-4 || Math.abs(hl) > 1e-4) { // sombras e realces (v15): a curva de ColorMath.toneCurve
            String e = "clip(255*(val/255+" + fmt(sh) + "*val/255*pow(1-val/255\\,3)+" + fmt(hl) + "*pow(val/255\\,3)*(1-val/255))\\,0\\,255)";
            f.append(",lutrgb=r=").append(e).append(":g=").append(e).append(":b=").append(e);
        }
        double b = ColorMath.brightness(c), k = ColorMath.contrast(c);
        if (Math.abs(b) > 1e-4 || Math.abs(k - 1) > 1e-4) {
            String v = b >= 0 ? "(val+(255-val)*" + fmt(b) + ")" : "(val*" + fmt(1 + b) + ")";
            String e = "clip((" + v + "-127.5)*" + fmt(k) + "+127.5\\,0\\,255)";
            f.append(",lutrgb=r=").append(e).append(":g=").append(e).append(":b=").append(e);
        }
        double[] m = ColorMath.balance(c);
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
        double sharp = ColorMath.sharpness(c), dark = ColorMath.vignetteAngle(c);
        if (sharp > 1e-4) // nitidez (v15)
            f.append(alpha ? ",format=gbrap" : ",format=gbrp").append(",cas=strength=").append(fmt(sharp)).append(alpha ? ",format=rgba" : ",format=rgb24");
        if (dark > 1e-4) { // vinheta (v15); o filtro não conhece transparência: ela sai antes e volta depois
            String v = "vignette=angle=" + fmt(dark) + ":dither=0";
            if (!alpha) f.append(',').append(v);
            else {
                int id = VIGNETTES.incrementAndGet();
                f.append(",split[vga").append(id).append("][vgb").append(id).append("];[vgb").append(id).append("]alphaextract[vgc").append(id)
                 .append("];[vga").append(id).append("]format=rgb24,").append(v).append(",format=rgba[vgd").append(id)
                 .append("];[vgd").append(id).append("][vgc").append(id).append("]alphamerge");
            }
        }
        double sigma = ColorMath.blurSigma(c) * h;
        if (sigma > 0.05) f.append(",gblur=sigma=").append(fmt(sigma)); // desfoque (v10)
        return f.toString();
    }

    /** Nome diferente para cada vinheta no grafo. */
    private static final java.util.concurrent.atomic.AtomicInteger VIGNETTES = new java.util.concurrent.atomic.AtomicInteger();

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

    /** Num pedaço: onde ele começa na timeline inteira (ms), para a régua de quadros ser a mesma. */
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
    private List<String> decoder(Project.Clip c) {
        // acelerado, quase todo o trabalho é ler o original (1 h a 100× são 216 mil quadros para 36 s de vídeo)
        return piece ? List.of("-threads", c.speed() > Project.Clip.MAX_SPEED_V15 ? "8" : "3") : List.of();
    }

    /** Repete para sempre o quadro único de uma imagem, na régua de quadros do vídeo. Termina com vírgula. */
    static String stillLoop(String fps) { return "loop=loop=-1:size=1:start=0,setpts=N/(" + fps + ")/TB,fps=" + fps + ","; }

    /** Põe o grafo no comando: direto, ou num arquivo (-/filter_complex) quando as mídias estão dentro dele. */
    private static void addGraph(List<String> cmd, String graph, Path work, String name, boolean inFile) throws IOException {
        if (!inFile) { cmd.addAll(List.of("-filter_complex", graph)); return; }
        Path f = work.resolve(name);
        Files.writeString(f, graph, StandardCharsets.UTF_8);
        cmd.addAll(List.of("-/filter_complex", f.toAbsolutePath().toString()));
    }

    /** Igual ao de cima; com inGraph, as mídias entram pelo grafo (para projetos com muitos cortes). */
    List<String> buildCommand(Map<String, MediaInfo> infos, int w, int h, double fps, Path work, Path out, boolean inGraph) throws IOException {
        List<String> cmd = new ArrayList<>(List.of(ffmpeg(), "-hide_banner", "-nostdin", "-y",
                "-loglevel", "error", "-progress", piece ? "pipe:2" : "pipe:1", "-nostats")); // num pedaço, o cano 1 leva o vídeo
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
            VideoTraits traits = mainFromPipe ? VideoTraits.NONE : VideoTraits.of(Path.of(file));
            long lead = traits.lead(c.sourceInMs); // quadros variáveis: lê um pouco antes do corte
            boolean gif = MediaPaths.isGif(project.media(c.mediaId).path);
            boolean image = gif || MediaPaths.isImage(project.media(c.mediaId).path);
            boolean sound = info.hasAudio() && !image && !c.tooFastForSound(); // sem ele, o som do arquivo nem é lido
            String hold = ""; // imagem: o filtro que a repete pelo tempo do trecho (o arquivo é lido uma vez só)
            if (mainFromPipe) {
                cmd.addAll(List.of("-f", "mpegts", "-i", "pipe:0"));
                src = input++;
            } else if (image) {
                cmd.addAll(List.of("-i", file));
                src = input++;
                hold = gif ? FrameReader.gifLoop(fpsStr, start) : stillLoop(fpsStr);
            } else if (inGraph) mv = movieSource(pre, file, c.sourceInMs, c.sourceSpanMs(), info.hasVideo(), sound, movies++, traits);
            else {
                cmd.addAll(decoder(c));
                cmd.addAll(traits.input());
                cmd.addAll(List.of("-ss", secs(c.sourceInMs - lead), "-t", secs(c.sourceSpanMs() + lead), "-i", file));
                src = input++;
            }
            if (info.hasVideo()) {
                v = (mv != null ? mv[0] : "[" + src + ":v:0]" + traits.fill(lead)) + hold;
            } else {
                cmd.addAll(List.of("-f", "lavfi", "-t", srcDur, "-i", "color=c=black:s=" + w + "x" + h + ":r=" + fpsStr));
                v = "[" + input++ + ":v]";
            }
            if (sound) {
                a = mv != null ? mv[1] : "[" + src + ":a:0]" + traits.fillSound(lead);
            } else {
                cmd.addAll(List.of("-f", "lavfi", "-t", dur, "-i", "anullsrc=r=48000:cl=stereo"));
                a = "[" + input++ + ":a]";
            }
            if (c.transform != null && !c.transform.isIdentity()) {
                // posição/tamanho (v8): a imagem vai por cima de um fundo preto, no lugar pedido
                graph.append(v).append(speedVideo(c, fpsStr)).append(fit(c, info, w, h, false)).append(",setsar=1").append(colors(c, info, w, h, false)).append(",fps=").append(fpsStr)
                     .append(transformFilters(c.transform, zoomFilters(c, info, w, h, fps))).append(",trim=duration=").append(dur).append(",setpts=PTS-STARTPTS[fg").append(i).append("];");
                graph.append("color=c=black:s=").append(w).append('x').append(h).append(":r=").append(fpsStr).append(":d=").append(dur)
                     .append(",setsar=1[bg").append(i).append("];[bg").append(i).append("][fg").append(i).append("]overlay=").append(overlayXY(c.transform))
                     .append(":eof_action=pass,format=yuv420p").append(vEnd).append(",setpts=PTS-STARTPTS")
                     .append(imageFades(c, false)).append("[v").append(i).append("];");
            } else {
            // as cores antes da borda preta: ela é do quadro, não da imagem (com exposição ela ficava cinza, e na prévia não)
            String pad = ",pad=" + w + ":" + h + ":(ow-iw)/2:(oh-ih)/2:black", zoom = zoomFilters(c, info, w, h, fps);
            graph.append(v).append(speedVideo(c, fpsStr)).append(fit(c, info, w, h, false)).append(colors(c, info, w, h, false)).append(zoom.isEmpty() ? pad : "")
                 .append(",setsar=1,fps=").append(fpsStr).append(zoom).append(zoom.isEmpty() ? "" : pad)
                 .append(",format=yuv420p").append(vEnd).append(",setpts=PTS-STARTPTS")
                 .append(imageFades(c, false)).append("[v").append(i).append("];");
            }
            graph.append(a).append(clipSound(grid, i, fps, sound, Path.of(file)));
            graph.append("[a").append(i).append("];");
            concatIn.append("[v").append(i).append("][a").append(i).append(']');
        }
        graph.append(concatIn).append("concat=n=").append(project.clips.size()).append(":v=1:a=1[vcat][aout]");

        Timeline tl = new Timeline(project);
        long mainTotal = tl.mainTotalMs();
        String last = "[vcat]";
        List<String> extraAudio = new ArrayList<>();
        int ov = 0;

        Lane lane = new Lane(graph, extraAudio);
        // faixas extras de vídeo/imagem (na ordem: a de depois fica por cima) e o som de todas as faixas extras
        for (Project.Track t : project.extraTracks()) {
            for (Project.Clip c : inOrder(t)) {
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
                    else { cmd.addAll(decoder(c)); cmd.addAll(traits.input()); cmd.addAll(List.of("-ss", secs(c.sourceInMs - lead), "-t", secs(c.toSource(d) + lead), "-i", file)); }
                    int src = input++;
                    vIn = "[" + src + ":v:0]" + traits.fill(lead); aIn = "[" + src + ":a:0]" + traits.fillSound(lead);
                }
                if (video) {
                    String layer = "[ov" + ov + "]", out2 = "[vo" + ov + "]";
                    ov++;
                    // igual à prévia: cabe inteiro no quadro, no meio, sem esticar
                    // imagem parada: tamanho, cor e posição são feitos uma vez, e o quadro pronto é que repete
                    graph.append(';').append(vIn).append(gif ? FrameReader.gifLoop(fpsStr, secs(c.sourceInMs)) : "").append(still ? "" : speedVideo(c, fpsStr))
                         .append(fit(c, info, w, h, false)).append(still ? "" : ",fps=" + fpsStr)
                         .append(",format=").append(image ? "rgba" : "yuva420p").append(colors(c, info, w, h, true));
                    String zoom = zoomFilters(c, info, w, h, fps), repeat = "," + stillLoop(fpsStr).replaceFirst(",$", "");
                    // com zoom, a imagem parada muda a cada quadro: repete antes dele
                    graph.append(still && !zoom.isEmpty() ? repeat : "").append(transformFilters(c.transform, zoom)).append(still && zoom.isEmpty() ? repeat : "")
                         .append(",trim=duration=").append(secs(d))
                         .append(",setpts=PTS-STARTPTS").append(imageFades(c, true)).append(LAST_STAYS).append(",setpts=PTS+").append(secs(s)).append("/TB").append(layer);
                    graph.append(';').append(last).append(layer)
                         .append("overlay=").append(overlayXY(c.transform)).append(":eof_action=pass:repeatlast=0")
                         .append(":enable='gte(t,").append(secs(s)).append(")*lt(t,").append(secs(s + d)).append(")'").append(out2);
                    last = out2;
                }
                if (audio) lane.add(aIn, c, MediaPaths.resolve(projectDir, m.path), vol, d);
            }
            lane.end();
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
                     .append(LAST_STAYS).append(",setpts=PTS-STARTPTS+").append(secs(s)).append("/TB").append(layer);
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
        if (level != null) {
            graph.append(';').append(audioOut).append(level).append("[nivelado]");
            audioOut = "[nivelado]";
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
        addGraph(cmd, pre + graph.toString(), work, "grafo.txt", inGraph);
        cmd.addAll(List.of("-map", last, "-map", audioOut));
        cmd.addAll(videoCodec(settings, useGpu));
        cmd.addAll(List.of("-pix_fmt", "yuv420p", "-r", fpsStr));
        if (piece) { // pelo cano, já no instante dele: o ffmpeg final só emenda (os 10 s são folga para os quadros B do começo)
            long all = tl.mainTotalMs();
            cmd.addAll(List.of("-c:a", "s302m", "-strict", "-2", "-sample_fmt", "s32", "-ar", "48000", "-t", String.format(Locale.ROOT, "%.6f", pieceFrames(fps, all) / fps),
                    "-mpegts_flags", "+initial_discontinuity", "-muxdelay", "0", "-muxpreload", "0",
                    "-output_ts_offset", String.format(Locale.ROOT, "%.6f", 10 + Math.round(frameBaseMs * fps / 1000.0) / fps), "-f", "mpegts", "pipe:1"));
        } else cmd.addAll(List.of("-c:a", "aac", "-b:a", "192k", "-ar", "48000",
                "-movflags", "+faststart", "-t", secs(tl.mainTotalMs()), out.toAbsolutePath().toString()));
        return cmd;
    }

    /**
     * O último quadro de um item por cima fica até o instante em que ele acaba (o enable do overlay é quem o tira da tela). Os
     * quadros dele e os do vídeo não caem no mesmo instante, e sem isto o último quadro do vídeo antes do fim saía sem o
     * item: entre dois itens colados, uma piscada.
     */
    private static final String LAST_STAYS = ",tpad=stop_mode=clone:stop=3";

    /** A imagem cabendo inteira no quadro. Com zoom, um arquivo maior que o quadro é lido maior, para a parte aproximada ter os detalhes dele. */
    private static String fit(Project.Clip c, MediaInfo info, int w, int h, boolean end) {
        double k = end ? 1 : zoomRoom(c, info, w, h);
        return "scale=" + even(w * k) + ":" + even(h * k) + ":force_original_aspect_ratio=decrease";
    }

    private static int even(double v) { return (int) Math.round(v / 2) * 2; }

    private static String colors(Project.Clip c, MediaInfo info, int w, int h, boolean alpha) {
        return colorFilters(c.color, alpha, even(h * zoomRoom(c, info, w, h)));
    }

    /** Quantas vezes maior que no quadro a imagem é lida por causa do zoom (1 = igual; até onde o arquivo tem detalhe e a memória aguenta). */
    private static double zoomRoom(Project.Clip c, MediaInfo info, int w, int h) {
        if (!c.hasZooms() || !info.hasVideo() || info.width() <= 0 || info.height() <= 0) return 1;
        double most = c.zooms.stream().mapToDouble(z -> z.scale).max().orElse(1);
        double k = Math.min(Math.min(most, 3840.0 / w), Math.max(info.width() / (double) w, info.height() / (double) h));
        return k < 1.05 ? 1 : k;
    }

    /**
     * Zoom (v15): o pedaço {@link Project.Clip#zoomAt} esticado para o tamanho da imagem, quadro por quadro. É o filtro
     * perspective, que lê entre um ponto e outro: com crop + scale a imagem anda de ponto em ponto e treme.
     */
    String zoomFilters(Project.Clip c, MediaInfo info, int w, int h, double fps) {
        if (!c.hasZooms()) return "";
        String t = "(on-1)*" + fmt(1000 / fps); // instante do quadro no trecho, em ms
        StringBuilder left = new StringBuilder("0"), right = new StringBuilder("1"), top = new StringBuilder("0"), bottom = new StringBuilder("1"), on = new StringBuilder();
        for (Project.Zoom z : c.zooms) {
            double a = c.zoomStart(z), b = c.zoomEnd(z);
            if (b <= 0 || a >= c.durationMs()) continue;
            double[] r = z.ramps(b - a);
            String in = r[0] > 0 ? "(" + t + "-" + num(a) + ")/" + num(r[0]) : "1", out = r[1] > 0 ? "(" + num(b) + "-" + t + ")/" + num(r[1]) : "1";
            // quanto sobra de fora (1 - 1/tamanho), com a entrada e a saída suaves de Zoom.ease
            String q = "if(gte(" + t + "," + num(a) + ")*lt(" + t + "," + num(b) + "),(st(1,clip(min(" + in + "," + out + "),0,1));1-1/(1+" + num(z.scale - 1) + "*ld(1)*ld(1)*(3-2*ld(1)))),0)";
            left.append('+').append(num(z.pivotX())).append('*').append(q);
            right.append('-').append(num(1 - z.pivotX())).append('*').append(q);
            top.append('+').append(num(z.pivotY())).append('*').append(q);
            bottom.append('-').append(num(1 - z.pivotY())).append('*').append(q);
            on.append(on.isEmpty() ? "" : "+").append("gte(t,").append(num(a / 1000 - 0.002)).append(")*lt(t,").append(num(b / 1000 + 0.002)).append(")");
        }
        if (on.isEmpty()) return "";
        String x0 = "'W*(" + left + ")'", x1 = "'W*(" + right + ")'", y0 = "'H*(" + top + ")'", y1 = "'H*(" + bottom + ")'";
        return ",perspective=x0=" + x0 + ":y0=" + y0 + ":x1=" + x1 + ":y1=" + y0 + ":x2=" + x0 + ":y2=" + y1 + ":x3=" + x1 + ":y3=" + y1
                + ":sense=source:eval=frame:interpolation=" + ("ultrafast".equals(settings.preset()) ? "linear" : "cubic") + ":enable='" + on + "'"
                + (zoomRoom(c, info, w, h) > 1 ? "," + fit(c, info, w, h, true) : "");
    }

    private static String num(double v) { return "(" + String.format(Locale.ROOT, "%.6f", v) + ")"; }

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

    /** Escreve na entrada de um ffmpeg. */
    interface Feed { void to(java.io.OutputStream out) throws IOException; }
    /** Lê o que um ffmpeg produz. */
    interface Drain { void from(InputStream in) throws IOException; }

    /** As linhas de andamento do ffmpeg, quando dividem a saída com os erros. */
    private static final java.util.regex.Pattern PROGRESS_LINE = java.util.regex.Pattern.compile(
            "^(frame|fps|stream_\\d+_\\d+_q|bitrate|total_size|out_time(_us|_ms)?|dup_frames|drop_frames|speed|progress)=.*");

    String run(List<String> cmd, Path work, long totalMs, DoubleConsumer progress) throws IOException {
        return run(cmd, work, totalMs, progress, null, null, null);
    }

    /**
     * Roda um ffmpeg até o fim e devolve o registro dele. feed manda dados para a entrada; drain recebe a saída (o andamento
     * vem então junto com os erros: {@code -progress pipe:2}); waiting diz quando ele está parado só por esperar os outros.
     */
    String run(List<String> cmd, Path work, long totalMs, DoubleConsumer progress, Feed feed, Drain drain,
               java.util.function.BooleanSupplier waiting) throws IOException {
        if (threads > 0 && cmd.size() > 2) {
            cmd = new ArrayList<>(cmd);
            String n = String.valueOf(threads);
            cmd.addAll(1, List.of("-filter_threads", n, "-filter_complex_threads", n));
            cmd.addAll(cmd.size() - 1, List.of("-threads", n)); // o último é o arquivo de saída
        }
        Process p = new ProcessBuilder(cmd).directory(work.toFile()).start();
        live.add(p);
        if (cancelled.get()) p.destroy();
        // vigia: o ffmpeg manda o andamento a cada meio segundo; se o tempo do vídeo não anda por stallMs, encerra
        long[] lastUs = {-1}, lastMove = {System.nanoTime()};
        java.util.function.Consumer<String> onProgress = line -> {
            if (!line.startsWith("out_time_us=") && !line.startsWith("out_time_ms=")) return;
            try {
                long us = Long.parseLong(line.substring(line.indexOf('=') + 1).trim());
                if (us != lastUs[0]) { lastUs[0] = us; lastMove[0] = System.nanoTime(); }
                if (totalMs > 0) progress.accept(Math.max(0, Math.min(0.99, us / 1000.0 / totalMs)));
            } catch (NumberFormatException ignored) { } // "N/A" antes do 1º quadro
        };
        StringBuilder err = new StringBuilder();
        Thread log = daemon("newz-ffmpeg-registro", () -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) {
                    if (drain != null && PROGRESS_LINE.matcher(line).matches()) onProgress.accept(line);
                    else err.append(line).append('\n');
                }
            } catch (IOException ignored) { }
        });
        java.util.concurrent.atomic.AtomicBoolean stalled = new java.util.concurrent.atomic.AtomicBoolean();
        Thread watch = daemon("newz-ffmpeg-vigia", () -> {
            while (p.isAlive()) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                if (waiting != null && waiting.getAsBoolean()) { lastMove[0] = System.nanoTime(); continue; }
                // antes do 1º quadro (abrindo dezenas de trechos) espera o triplo; no fim, o MP4 grande ainda é arrumado no disco
                boolean ending = totalMs > 0 && lastUs[0] / 1000 >= totalMs - 1000;
                if ((System.nanoTime() - lastMove[0]) / 1_000_000 > (lastUs[0] < 0 ? 3 : ending ? 10 : 1) * stallMs) { stalled.set(true); p.destroyForcibly(); return; }
            }
        });
        IOException[] pipe = new IOException[1]; // o cano de entrada falhou
        Thread feeder = feed == null ? null : daemon("newz-ffmpeg-entrada", () -> {
            try (java.io.OutputStream o = p.getOutputStream()) {
                feed.to(o);
            } catch (IOException e) {
                pipe[0] = e;
                if (e instanceof ExportException || e instanceof StalledException) p.destroyForcibly(); // quem fazia os dados falhou: sem o resto, o vídeo não presta
            }
        });
        IOException reading = null;
        if (drain != null) {
            try (InputStream in = p.getInputStream()) {
                drain.from(in);
            } catch (IOException e) {
                reading = e;
                p.destroyForcibly();
            }
        } else {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) onProgress.accept(line);
            }
        }
        int code;
        try {
            code = p.waitFor();
            log.join(2000);
            if (feeder != null) feeder.join(10_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
            throw new ExportException("Exportação interrompida.");
        } finally {
            live.remove(p);
        }
        watch.interrupt();
        if (cancelled.get()) throw new ExportException("Exportação cancelada.");
        if (stalled.get()) throw new StalledException("O ffmpeg ficou " + stallMs / 1000 + " s sem avançar e foi encerrado.");
        if (pipe[0] instanceof ExportException || pipe[0] instanceof StalledException) throw pipe[0];
        if (reading != null) throw reading;
        if (code != 0 && outOfMemory(err.toString())) throw new MemoryException(err.toString().trim());
        if (code != 0) throw new ExportException("O ffmpeg falhou (código " + code + "):\n" + err.toString().trim());
        return err.toString();
    }

    private static Thread daemon(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
        return t;
    }

    /**
     * Tamanho, espelho e giro (v8) depois de a imagem caber no quadro; o fundo do giro fica transparente.
     * A ordem é a da prévia (JavaFX): escala e espelho, depois giro em volta do meio. Vazio sem transformação.
     */
    public static String transformFilters(Project.Transform t) { return transformFilters(t, ""); }

    /** Com os filtros do zoom no lugar deles: depois do recorte (a parte recortada se aproxima junto) e antes do tamanho e do giro. */
    static String transformFilters(Project.Transform t, String zoom) {
        if (t == null || t.isIdentity()) return zoom;
        StringBuilder sb = new StringBuilder(",format=rgba");
        if (t.hasCrop()) sb.append(cropFilters(t.crop));
        sb.append(zoom);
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

    /** Fade do som do trecho (v7): afade de entrada e de saída, contados do começo do trecho na timeline. Vazio sem fade. */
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

    /**
     * Velocidade (v6) no vídeo: os quadros ficam mais perto (rápido) ou mais longe (lento). Vazio em 1×. Acelerado, os que
     * não vão aparecer saem já aqui: a 100×, tamanho, cores e desfoque seriam feitos em cem quadros para usar um.
     */
    public static String speedVideo(Project.Clip c, String fps) {
        if (c.speed == null || c.speed == 1) return "";
        return "setpts=(PTS-STARTPTS)/" + fmt(c.speed()) + "," + (c.speed() > 1 ? "fps=" + fps + "," : "");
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
