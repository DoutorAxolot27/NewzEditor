package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Prévia do vídeo inteiro (como sai no MP4), feita em pedaços pequenos em segundo plano.
 *
 * <p>Os pedaços acabam sempre num corte da faixa principal e nunca no meio de um texto, imagem ou vídeo por cima, de
 * uma legenda ou de um fade (assim cada pedaço sai idêntico ao trecho do MP4). Som comprido (música, narração) é
 * cortado na emenda sem diferença. Cada pedaço é um projeto pequeno exportado pelo próprio {@link Exporter}, em 540p
 * rápido, e guardado em {@code .newz-cache/previa/montagem/} com o nome tirado do conteúdo: um pedaço que não mudou é
 * reaproveitado, e ao editar um trecho só o pedaço dele é refeito.
 *
 * <p>O som é nivelado como na exportação: o volume de cada pedaço pronto é medido, a média do vídeo dá o ganho até
 * -16 LUFS, e um limitador segura os picos em -1,5 dB.
 */
public final class FullPreview {
    /** Pedaços a partir deste tamanho podem terminar num corte "sorteado" (pelo ID do trecho, para não mudarem à toa). */
    static final long MIN_MS = 8_000;
    /** Acima disso o pedaço termina no próximo corte livre. */
    static final long MAX_MS = 30_000;
    /** Muda quando o jeito de fazer os pedaços muda (os antigos deixam de valer). */
    static final String RECIPE = "previa-3";

    /** Um pedaço: de startMs a endMs da timeline, os trechos first..last da principal e o projeto pequeno dele. */
    public record Chunk(int index, long startMs, long endMs, int first, int last, Project sub, boolean fadeIn, boolean fadeOut, String key) {
        public long durationMs() { return endMs - startMs; }
    }

    private FullPreview() {}

    /** Pasta dos pedaços. */
    public static Path folder(Path projectDir) {
        return projectDir.resolve(ProjectStore.CACHE_DIR).resolve("previa").resolve("montagem");
    }

    /** Divide o projeto em pedaços. Projeto sem trechos na principal: lista vazia. */
    public static List<Chunk> plan(Project p, Path projectDir) { return plan(p, projectDir, MIN_MS, MAX_MS); }

    public static List<Chunk> plan(Project p, Path projectDir, long minMs, long maxMs) { return plan(p, projectDir, minMs, maxMs, Integer.MAX_VALUE); }

    /** @param maxClips com tantos trechos da principal, o pedaço também termina no próximo corte livre */
    static List<Chunk> plan(Project p, Path projectDir, long minMs, long maxMs, int maxClips) {
        List<Chunk> out = new ArrayList<>();
        int n = p.clips.size();
        if (n == 0) return out;
        Timeline tl = new Timeline(p);
        List<long[]> blocked = blockedSpans(p, tl);
        int first = 0;
        long start = 0;
        for (int i = 0; i < n; i++) {
            long end = tl.clipEndMs(i), len = end - start;
            boolean last = i == n - 1;
            boolean cut = last;
            if (!last && free(blocked, end)) {
                boolean lucky = (p.clips.get(i).id.hashCode() & 3) == 0;
                cut = (len >= minMs && lucky) || len >= maxMs || i - first + 1 >= maxClips;
            }
            if (!cut) continue;
            out.add(chunk(p, projectDir, out.size(), start, end, first, i));
            first = i + 1;
            start = end;
        }
        return out;
    }

    /** Instantes onde um pedaço não pode acabar: dentro de um item por cima, legenda ou fade. */
    private static List<long[]> blockedSpans(Project p, Timeline tl) {
        List<long[]> b = new ArrayList<>();
        for (Project.Track t : p.extraTracks()) {
            boolean soundOnly = p.isBelowMain(t);
            for (Project.Clip c : t.clips) {
                if (c.timelineStartMs == null) continue;
                long s = c.timelineStartMs, e = s + Math.max(0, c.durationMs());
                if (!soundOnly && p.kindOf(c) != Project.TrackKind.AUDIO) b.add(new long[]{s, e});
                else {
                    if (c.fadeIn() > 0) b.add(new long[]{s, s + c.fadeIn()});
                    if (c.fadeOut() > 0) b.add(new long[]{e - c.fadeOut(), e});
                }
            }
        }
        for (Project.Caption c : p.captions) {
            long s = tl.captionStartMs(c), e = tl.captionEndMs(c);
            if (s >= 0) b.add(new long[]{s, e});
        }
        return b;
    }

    private static boolean free(List<long[]> blocked, long t) {
        for (long[] s : blocked) if (s[0] < t && t < s[1]) return false;
        return true;
    }

    /** O projeto pequeno de um pedaço: os trechos da principal e o que cai nele das outras faixas, contado do 0. */
    static Chunk chunk(Project p, Path projectDir, int index, long a, long b, int first, int last) {
        Project s = ProjectFile.copy(p);
        s.markers.clear();
        List<Project.Clip> main = new ArrayList<>(s.clips.subList(first, last + 1));
        s.clips.clear();
        s.clips.addAll(main);
        Set<String> mainIds = new HashSet<>();
        for (Project.Clip c : main) mainIds.add(c.id);
        for (Project.Track t : s.extraTracks()) {
            List<Project.Clip> keep = new ArrayList<>();
            for (Project.Clip c : t.clips) {
                if (c.timelineStartMs == null) continue;
                long cs = c.timelineStartMs, ce = cs + Math.max(0, c.durationMs());
                if (ce <= a || cs >= b) continue;
                if (cs < a) { // som comprido que começou antes: corta a parte de antes (o fade dele já passou)
                    long cut = a - cs;
                    if (c.isText()) c.sourceOutMs -= cut; else c.sourceInMs += c.toSource(cut);
                    c.fadeInMs = null;
                    cs = a;
                }
                if (ce > b) { // e a que passa do fim do pedaço (o fade de saída é depois)
                    long keepMs = b - cs;
                    c.sourceOutMs = c.sourceInMs + (c.isText() ? keepMs : c.toSource(keepMs));
                    c.fadeOutMs = null;
                }
                c.timelineStartMs = cs - a;
                keep.add(c);
            }
            t.clips = keep;
        }
        s.captions.removeIf(c -> !mainIds.contains(c.clipId));
        Set<String> used = new HashSet<>();
        for (Project.Track t : s.tracks) for (Project.Clip c : t.clips) if (c.mediaId != null) used.add(c.mediaId);
        s.media.removeIf(m -> !used.contains(m.id));
        Set<String> groups = new HashSet<>();
        for (Project.Track t : s.tracks) for (Project.Clip c : t.clips) if (c.groupId != null) groups.add(c.groupId);
        s.groups.removeIf(g -> !groups.contains(g.id));
        boolean fadeIn = first > 0 && Exporter.isCut(p.clips.get(first - 1), p.clips.get(first));
        boolean fadeOut = last + 1 < p.clips.size() && Exporter.isCut(p.clips.get(last), p.clips.get(last + 1));
        return new Chunk(index, a, b, first, last, s, fadeIn, fadeOut, key(s, projectDir, fadeIn, fadeOut));
    }

    /** Nome do pedaço tirado do conteúdo (o projeto pequeno, as mídias e como foi feito). */
    static String key(Project sub, Path projectDir, boolean fadeIn, boolean fadeOut) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            md.update((RECIPE + settings() + fadeIn + fadeOut + "\n").getBytes(StandardCharsets.UTF_8));
            Project k = ProjectFile.copy(sub);
            k.title = null;
            k.createdBy = null;
            k.notes = null;
            md.update(ProjectFile.toJson(k).getBytes(StandardCharsets.UTF_8));
            for (Project.Media m : sub.media) {
                Path f = MediaPaths.resolve(projectDir, m.path);
                try {
                    md.update((f.toAbsolutePath() + "|" + Files.size(f) + "|" + Files.getLastModifiedTime(f).toMillis() + "\n").getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    md.update(("faltando " + m.path).getBytes(StandardCharsets.UTF_8));
                }
            }
            StringBuilder sb = new StringBuilder();
            for (byte x : md.digest()) sb.append(String.format("%02x", x));
            return sb.substring(0, 20);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Como a prévia é feita: 540p, 30 fps, o mais rápido possível (placa de vídeo quando tem). */
    public static Exporter.Settings settings() {
        // altura pelo computador (360 a 1080); qualidade boa (crf 20; na placa NVIDIA vira cq 23): a prévia é para conferir o vídeo
        return new Exporter.Settings(0, 0, 30, 20, "ultrafast", PerfProfile.current().previewHeight(), false, "auto", false);
    }

    /** O pedaço já feito (sem o ganho), ou onde ele vai ficar. */
    public static Path rawFile(Path projectDir, Chunk c) { return folder(projectDir).resolve(c.key() + ".mp4"); }

    /** Volume medido do pedaço (LUFS), guardado ao lado. */
    static Path loudFile(Path projectDir, Chunk c) { return folder(projectDir).resolve(c.key() + ".lufs"); }

    /** O pedaço com o som nivelado por um ganho (em décimos de dB, arredondado de 5 em 5). */
    public static Path leveledFile(Path projectDir, Chunk c, int gainTenths) {
        return folder(projectDir).resolve(c.key() + ".g" + gainTenths + ".mp4");
    }

    /** Pedaços já vistos prontos (o arquivo não some sozinho) e os ainda não, com a hora da última olhada: a janela pergunta muitas vezes por segundo, sem ler o disco a cada vez. */
    private static final java.util.Map<Path, Long> READY_SEEN = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<Path, Double> LOUD_SEEN = new java.util.concurrent.ConcurrentHashMap<>();

    public static boolean ready(Path projectDir, Chunk c) {
        Path f = rawFile(projectDir, c);
        Long seen = READY_SEEN.get(f);
        if (seen != null && seen == Long.MAX_VALUE) return true;
        long now = System.nanoTime();
        if (seen != null && now - seen < 1_000_000_000L) return false;
        boolean ok = Files.isRegularFile(f);
        READY_SEEN.put(f, ok ? Long.MAX_VALUE : now);
        return ok;
    }

    /** Esquece o que sabe do pedaço (depois de apagar os arquivos dele). */
    static void forget(Path projectDir, Chunk c) {
        READY_SEEN.remove(rawFile(projectDir, c));
        LOUD_SEEN.remove(loudFile(projectDir, c));
    }

    /** Apaga o pedaço (com os nivelados): um arquivo que o player não abre é feito de novo. */
    public static void discard(Path projectDir, Chunk c) {
        try (Stream<Path> s = Files.list(folder(projectDir))) {
            s.filter(f -> f.getFileName().toString().startsWith(c.key() + ".")).forEach(f -> { try { Files.deleteIfExists(f); } catch (IOException ignored) { } });
        } catch (IOException ignored) { }
        forget(projectDir, c);
    }

    /** Apaga os nivelados do pedaço com outro ganho (menos keep, que pode estar aberto). */
    public static void dropOtherGains(Path projectDir, Chunk c, int gainTenths, java.util.Set<Path> keep) {
        Path want = leveledFile(projectDir, c, gainTenths);
        try (Stream<Path> s = Files.list(folder(projectDir))) {
            s.filter(f -> { String n = f.getFileName().toString(); return n.startsWith(c.key() + ".g") && n.endsWith(".mp4") && !n.contains(".fazendo."); })
                    .filter(f -> !f.equals(want) && !keep.contains(f))
                    .forEach(f -> { try { Files.deleteIfExists(f); } catch (IOException ignored) { } });
        } catch (IOException ignored) { }
    }

    /**
     * Faz o pedaço (bloqueia; chame fora da tela). Depois mede o volume dele. Devolve o tempo gasto em ms.
     * exporter recebe o Exporter, para poder cancelar.
     */
    public static long render(Path projectDir, Chunk c, Exporter.TextFrames text, java.util.function.Consumer<Exporter> exporter) throws IOException {
        long t0 = System.nanoTime();
        Path dir = Files.createDirectories(folder(projectDir));
        Path tmp = dir.resolve(c.key() + ".fazendo.mp4");
        Exporter ex = new Exporter(c.sub(), projectDir, settings()).withTextFrames(text);
        ex.frameBaseMs = c.startMs(); // a mesma régua de quadros da timeline inteira
        ex.fadeInFirst = c.fadeIn();
        ex.fadeOutLast = c.fadeOut();
        ex.threads = PerfProfile.current().backgroundThreads();
        if (exporter != null) exporter.accept(ex);
        try {
            ex.export(tmp, MediaProbe.ffprobe(), x -> { });
            Exporter.Loudness l = Exporter.loudnessOf(tmp);
            Files.writeString(loudFile(projectDir, c), l == null ? "-inf" : String.format(Locale.ROOT, "%.2f", l.inputI()), StandardCharsets.UTF_8);
            Files.move(tmp, rawFile(projectDir, c), StandardCopyOption.REPLACE_EXISTING);
            forget(projectDir, c);
        } finally {
            Files.deleteIfExists(tmp);
        }
        return (System.nanoTime() - t0) / 1_000_000;
    }

    /** Volume medido do pedaço, ou null (silêncio ou ainda não feito). */
    public static Double loudness(Path projectDir, Chunk c) {
        Path lf = loudFile(projectDir, c);
        Double known = LOUD_SEEN.get(lf);
        if (known != null) return known.isNaN() ? null : known;
        try {
            String s = Files.readString(lf, StandardCharsets.UTF_8).trim();
            double v = Double.parseDouble(s);
            LOUD_SEEN.put(lf, v > -70 ? v : Double.NaN);
            return v > -70 ? v : null;
        } catch (NumberFormatException e) {
            LOUD_SEEN.put(lf, Double.NaN); // "-inf": silêncio
            return null;
        } catch (IOException e) {
            return null; // ainda não medido
        }
    }

    /**
     * Ganho para chegar a -16 LUFS, em décimos de dB (de 5 em 5): média da energia dos pedaços já medidos, pesada
     * pela duração (é quase a conta do volume do vídeo inteiro). Sem nenhum medido: 0.
     */
    public static int gainTenths(Path projectDir, List<Chunk> chunks) {
        double energy = 0, ms = 0;
        for (Chunk c : chunks) {
            Double l = loudness(projectDir, c);
            if (l == null) continue;
            energy += c.durationMs() * Math.pow(10, l / 10);
            ms += c.durationMs();
        }
        if (ms <= 0) return 0;
        double g = Exporter.LEVEL_LUFS - 10 * Math.log10(energy / ms);
        g = Math.max(-20, Math.min(20, g));
        return (int) Math.round(g * 2) * 5;
    }

    /** O pedaço com o som nivelado (faz na hora se não existe: só refaz o som, o vídeo é copiado). */
    public static Path leveled(Path projectDir, Chunk c, int gainTenths, boolean level) throws IOException {
        Path raw = rawFile(projectDir, c);
        if (!level || gainTenths == 0 && loudness(projectDir, c) == null) return raw;
        Path out = leveledFile(projectDir, c, gainTenths);
        if (Files.isRegularFile(out)) return out;
        Path tmp = out.resolveSibling(c.key() + ".g" + gainTenths + ".fazendo.mp4");
        String af = String.format(Locale.ROOT, "volume=%.1fdB,alimiter=limit=%.4f:level=false:attack=5:release=50,aresample=48000",
                gainTenths / 10.0, Math.pow(10, Exporter.LEVEL_TP / 20));
        Process p = new ProcessBuilder(Exporter.ffmpeg(), "-hide_banner", "-nostdin", "-y", "-loglevel", "error", "-i", raw.toAbsolutePath().toString(),
                "-map", "0:v?", "-map", "0:a:0", "-c:v", "copy", "-af", af, "-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart",
                tmp.toAbsolutePath().toString()).redirectErrorStream(true).start();
        String log = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        try {
            if (p.waitFor() != 0) throw new IOException("ffmpeg (nivelar a prévia): " + log.trim());
            Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrompido");
        } finally {
            Files.deleteIfExists(tmp);
        }
        return out;
    }

    /** Apaga pedaços que nenhuma prévia usa há uma semana (e sobras de um pedaço interrompido). */
    public static void cleanOld(Path projectDir) {
        Path dir = folder(projectDir);
        if (!Files.isDirectory(dir)) return;
        long old = System.currentTimeMillis() - 7L * 24 * 3600_000;
        try (Stream<Path> s = Files.list(dir)) {
            s.forEach(f -> {
                try {
                    String n = f.getFileName().toString();
                    if (n.contains(".fazendo.") || Files.getLastModifiedTime(f).toMillis() < old) {
                        if (Files.isDirectory(f)) Exporter.deleteTree(f); else Files.deleteIfExists(f);
                    }
                } catch (IOException ignored) { }
            });
        } catch (IOException ignored) { }
    }

    /** Marca o pedaço como usado agora (a limpeza só apaga os esquecidos). */
    public static void touch(Path f) {
        try { Files.setLastModifiedTime(f, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis())); } catch (IOException ignored) { }
    }
}
