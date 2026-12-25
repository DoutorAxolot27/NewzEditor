package com.emgn.newzeditor;

import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import com.emgn.newzeditor.ui.EditorApp;
import javafx.application.Application;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Sem argumentos: abre o editor.
 * "validar arquivo.newz.json": confere o projeto no terminal e mostra a timeline.
 * "autoteste arquivo.newz.json": abre a janela, toca, edita, salva, reabre e grava testes/autoteste-resultado.txt.
 * Qualquer outro caminho: abre o editor já com esse projeto.
 */
public final class Main {
    public static void main(String[] args) throws Exception {
        // "--idioma=en" em qualquer posição: usa esse idioma nesta vez (sem mudar a preferência)
        String forced = null;
        java.util.List<String> rest = new java.util.ArrayList<>();
        for (String a : args) {
            if (a.startsWith("--partes=")) com.emgn.newzeditor.ui.EditorApp.autoTestParts(a.substring("--partes=".length()));
            else if (a.startsWith("--idioma=")) forced = a.substring("--idioma=".length());
            else rest.add(a);
        }
        args = rest.toArray(new String[0]);
        // o autoteste confere textos em português: usa português, a não ser que peçam outro
        if (forced != null) Idioma.use(forced);
        else if (args.length >= 1 && args[0].equals("autoteste")) Idioma.use("pt");
        if (args.length >= 1 && (args[0].equals("validar") || args[0].equals("validate"))) {
            System.exit(validate(args.length > 1 ? Path.of(args[1]) : null));
        }
        if (args.length >= 2 && (args[0].equals("exportar") || args[0].equals("export"))) {
            // opções: --cpu (sem placa de vídeo), --teste (720p30 rápido), --sem-nivelar (som como está), --de=1:20 e --ate=1:25.5 (só esse pedaço);
            // o 3º argumento, se houver, é o MP4 de saída
            java.util.List<String> exportArgs = java.util.Arrays.asList(args).subList(2, args.length);
            Path outArg = exportArgs.stream().filter(a -> !a.startsWith("--")).findFirst().map(Path::of).orElse(null);
            System.exit(export(Path.of(args[1]), outArg, exportArgs.contains("--cpu"), exportArgs.contains("--teste"), !exportArgs.contains("--sem-nivelar"), option(exportArgs, "--de="), option(exportArgs, "--ate=")));
        }
        if (args.length >= 2 && args[0].equals("autoteste")) {
            args = new String[] { "--autoteste", args[1], args.length > 2 ? args[2] : "testes" };
        }
        // programa baixado: a pasta dele em Vídeos nasce na primeira vez que ele abre
        if (com.emgn.newzeditor.io.AppFolder.DOWNLOADED) Files.createDirectories(com.emgn.newzeditor.io.AppFolder.dir());
        com.emgn.newzeditor.io.Fonts.warmUp(); // enquanto a janela abre
        Application.launch(EditorApp.class, args);
    }

    static int validate(Path file) throws Exception {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        if (file == null || !Files.isRegularFile(file)) {
            out.println("Uso: validar caminho\\do\\projeto.newz.json");
            return 2;
        }
        ProjectFile.Loaded loaded = ProjectFile.read(file, MediaProbe.ffprobe());
        out.println("Projeto: " + file.toAbsolutePath());
        Project p = loaded.project();
        // a seta não existe na codificação antiga do terminal do Windows (saía "?")
        if (p != null) out.println(describe(p).replace("→", "->"));
        if (loaded.problems().isEmpty()) out.println("OK: nenhum problema encontrado.");
        else loaded.problems().forEach(pr -> out.println(pr));
        return loaded.hasErrors() ? 1 : 0;
    }

    private static String option(java.util.List<String> args, String name) {
        return args.stream().filter(a -> a.startsWith(name)).findFirst().map(a -> a.substring(name.length())).orElse(null);
    }

    static int export(Path file, Path out) throws Exception { return export(file, out, false, false, false, null, null); }

    static int export(Path file, Path out, boolean cpu, boolean draft, boolean level, String fromText, String toText) throws Exception {
        PrintStream con = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        ProjectFile.Loaded loaded = ProjectFile.read(file, MediaProbe.ffprobe());
        if (loaded.project() == null || loaded.hasErrors()) {
            loaded.problems().forEach(con::println);
            return 1;
        }
        Project project = loaded.project();
        long[] section = null;
        if (fromText != null || toText != null) {
            long total = new Timeline(project).mainTotalMs();
            long from = fromText == null ? 0 : com.emgn.newzeditor.io.Exporter.parseTime(fromText), to = toText == null ? total : Math.min(total, com.emgn.newzeditor.io.Exporter.parseTime(toText));
            if (from < 0 || to <= from) {
                con.println("ERRO  Pedaço inválido: use --de=1:20 --ate=1:25.5 (minutos:segundos), dentro do vídeo, que tem " + fmt(total));
                return 2;
            }
            section = new long[]{from, to};
            project = com.emgn.newzeditor.io.Exporter.section(project, from, to);
            con.println("Só o pedaço de " + fmt(from) + " a " + fmt(to));
        }
        Path target = out != null ? out : com.emgn.newzeditor.io.Exporter.suggestedOutput(file, com.emgn.newzeditor.io.Exporter.exportFolderPref(), draft, section);
        con.println("Exportando para " + target.toAbsolutePath());
        com.emgn.newzeditor.io.Exporter.Settings settings = com.emgn.newzeditor.io.Exporter.Settings.auto().withEncoder(cpu ? "cpu" : "auto");
        if (draft) settings = settings.draft();
        String low = com.emgn.newzeditor.io.Exporter.lowSpaceWarning(target,
                com.emgn.newzeditor.io.Exporter.estimatedBytes(project, settings));
        if (low != null) con.println("AVISO  " + low);
        con.println("Codificador: " + (!cpu && com.emgn.newzeditor.io.Exporter.gpuAvailable() ? "placa de vídeo (h264_nvenc)" : "processador (x264)")
                + (draft ? " · teste rápido 720p30" : "") + (level ? " · som nivelado (-16 LUFS)" : ""));
        long t0 = System.nanoTime();
        int[] last = {-1};
        try {
            new com.emgn.newzeditor.io.Exporter(project, loaded.dir(), settings)
                    .onWait(() -> con.println("Esperando outra exportação acabar..."))
                    .withTextFrames(new com.emgn.newzeditor.ui.TextFramesFx())
                    .withLevelSound(level)
                    .export(target, MediaProbe.ffprobe(), f -> {
                        int pct = (int) (f * 100);
                        if (pct / 10 != last[0] / 10) { con.println("  " + pct + "%"); last[0] = pct; }
                    });
        } catch (java.io.IOException e) {
            con.println("ERRO  " + e.getMessage());
            return 1;
        }
        con.printf("Pronto em %.1f s.%n", (System.nanoTime() - t0) / 1e9);
        return 0;
    }

    /** Texto com a timeline calculada: usado no terminal e na janela. */
    public static String describe(Project p) {
        Timeline tl = new Timeline(p);
        StringBuilder sb = new StringBuilder();
        sb.append("Título: ").append(p.title == null ? "(sem título)" : p.title)
          .append("   Duração da montagem: ").append(fmt(tl.totalMs())).append('\n');
        if (p.output != null)
            sb.append("Saída: ").append(p.output.width).append('×').append(p.output.height).append(", ").append(p.output.fps).append(" fps\n");
        for (Project.Track t : p.tracks) {
            sb.append(String.format("%nFAIXA %s (%s%s)%s%n", t.id, t.kind.json, t.main ? ", principal" : "",
                    t.label == null ? "" : " " + t.label));
            sb.append("  TRECHO MIDIA    no arquivo original          na timeline\n");
            for (Project.Clip c : t.clips) {
                long s = tl.clipStartMs(c.id);
                if (c.isText()) { // texto não tem mídia: mostra o que está escrito
                    sb.append(String.format("  %-6s texto  %-24s    %9s → %-9s%n", c.id, quoted(c.text.content), s < 0 ? "?" : fmt(s), s < 0 ? "?" : fmt(s + c.durationMs())));
                    continue;
                }
                sb.append(String.format("  %-6s %-5s  %9s → %-9s     %9s → %-9s%n", c.id, c.mediaId,
                        fmt(c.sourceInMs), fmt(c.sourceOutMs), s < 0 ? "?" : fmt(s), s < 0 ? "?" : fmt(s + c.durationMs())));
            }
        }
        sb.append("\nLEGENDAS           na timeline\n");
        for (Project.Caption c : p.captions) {
            long s = tl.captionStartMs(c), e = tl.captionEndMs(c);
            sb.append(String.format("  %-6s %-5s  %9s → %-9s  \"%s\"%n", c.id, c.clipId,
                    s < 0 ? "?" : fmt(s), e < 0 ? "?" : fmt(e), c.text));
        }
        if (!p.markers.isEmpty()) {
            sb.append("\nMARCADORES (pedidos)  na timeline\n");
            int n = 1;
            for (Project.Marker m : p.markers) {
                String at = fmt(m.atMs) + (m.durationMs == null ? "" : " → " + fmt(m.atMs + m.durationMs));
                sb.append(String.format("  %d. %-4s %-22s %-8s \"%s\"%n", n++, m.id, at,
                        m.done ? "feito" : "PENDENTE", m.note));
                if (m.reply != null && !m.reply.isBlank())
                    sb.append("       resposta: ").append(m.reply).append('\n');
            }
        }
        return sb.toString();
    }

    /** O texto entre aspas, numa linha só e cortado para caber na coluna. */
    private static String quoted(String s) {
        String one = String.valueOf(s).replace('\n', ' ').trim();
        int n = one.codePointCount(0, one.length());
        return '"' + (n <= 22 ? one : one.substring(0, one.offsetByCodePoints(0, 19)) + "...") + '"';
    }

    /** 4200 → "0:04.200" */
    public static String fmt(long ms) {
        long m = ms / 60000, s = (ms / 1000) % 60, r = ms % 1000;
        return String.format("%d:%02d.%03d", m, s, r);
    }
}
