package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.Main;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.image.PixelReader;
import javafx.scene.input.KeyCode;
import javafx.scene.image.WritableImage;
import javafx.util.Duration;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Teste da prova, rodando a janela de verdade:
 * A) toca a montagem e mede se pula o trecho removido e quando a legenda aparece;
 * B) edita a legenda, salva, reabre e confere o instante;
 * C) simula o Claude alterando o 2º corte no arquivo e confere se o editor recarrega.
 * Trabalha numa cópia do projeto; o original e a mídia não são tocados.
 */
final class AutoTest {
    static boolean running;

    private final EditorApp app;
    private final Path source;
    private final Path outDir;
    private Path work;
    private final List<PreviewPlayer.Tick> ticks = new ArrayList<>();
    private final List<String> report = new ArrayList<>();
    private final List<Long> pendingShots = new ArrayList<>(List.of(2000L, 4400L, 6500L));
    private int failures;
    private long playStartNanos;
    private boolean jumpInjected;
    private long tlStartOf2nd;

    AutoTest(EditorApp app, Path project, Path outDir) {
        this.app = app;
        this.source = project.toAbsolutePath();
        this.outDir = outDir.toAbsolutePath();
    }

    void start() {
        running = true;
        // mesmas condições em toda execução: faixas na altura normal e janela maximizada (sem gravar nas suas preferências)
        app.timelineView.setRowScale(1.0);
        app.chrome.setMaximized(true);
        try {
            Files.createDirectories(outDir);
            work = outDir.resolve("autoteste-trabalho");
            copyDir(source.getParent(), work);
            // pastas vinculadas: um arquivo só do teste (o seu pastas-vinculadas.json não é lido nem mudado)
            app.folders.linked.useFile(work.resolve(com.emgn.newzeditor.io.LinkedFolders.FILE));
            app.folders.refresh();
        } catch (IOException e) {
            finish("não consegui preparar a cópia: " + e.getMessage());
            return;
        }
        line("NewzEditor — autoteste da prova (" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")) + ")");
        line("Projeto original: " + source);
        line("Cópia de trabalho: " + work);
        app.open(work.resolve(source.getFileName()));
        // outro idioma ("--idioma=en"): só confere a tradução e tira os prints (as outras fases conferem textos em português)
        after(1500, com.emgn.newzeditor.Idioma.code().equals("pt") ? this::phaseA : this::phaseIdioma);
    }

    // ---------------- A: reprodução

    private void phaseA() {
        line("");
        line("A) PRÉVIA COM ÁUDIO: tocar a montagem do início ao fim");
        Project p = app.project;
        Timeline tl = new Timeline(p);
        line("   Montagem esperada: " + Main.fmt(tl.totalMs()));
        tlStartOf2nd = tl.clipStartMs(1);
        app.player.setTickListener(t -> {
            ticks.add(t);
            // imita o defeito visto no player: logo depois do corte, ele pula para o fim do arquivo
            if (!jumpInjected && t.clipIndex() == 1 && t.timelineMs() >= tlStartOf2nd + 300) {
                jumpInjected = true;
                app.player.injectJumpToEndForTest();
            }
            if (!pendingShots.isEmpty() && t.timelineMs() >= pendingShots.get(0)) {
                long at = pendingShots.remove(0);
                shot("prova-" + at + "ms.png");
            }
        });
        app.player.seek(0);
        after(400, () -> {
            playStartNanos = System.nanoTime();
            app.player.play();
            waitEnd(0);
        });
    }

    private void waitEnd(int waited) {
        if (app.player.isPlaying() && waited < 20000) { after(100, () -> waitEnd(waited + 100)); return; }
        long wallMs = (System.nanoTime() - playStartNanos) / 1_000_000;
        app.player.setTickListener(null);
        analyzePlayback(wallMs);
        after(300, this::phaseB);
    }

    private void analyzePlayback(long wallMs) {
        Project p = app.project;
        Timeline tl = new Timeline(p);
        if (app.player.recoveries() > 0) line("   (o player deu erro e foi recriado " + app.player.recoveries() + " vez(es))");
        if (app.player.lastError() != null) fail("erro do player: " + app.player.lastError());
        line("   Leituras do relógio do player: " + ticks.size()
                + (app.player.ignoredReadings() > 0 ? " (" + app.player.ignoredReadings() + " leitura(s) errada(s) logo após o corte, ignorada(s); a última dizia " + app.player.lastIgnoredMs() + " ms no original)" : ""));
        check(ticks.size() > 100, "a prévia tocou (" + ticks.size() + " leituras)");
        if (app.player.standbyFixes() > 0)
            line("   (o player reserva saiu do lugar antes do corte e foi recolocado " + app.player.standbyFixes() + " vez(es))");
        check(jumpInjected && app.player.ignoredReadings() > 0,
                "defeito do player imitado (pulo para o fim do arquivo 0,3 s depois do corte): a prévia percebeu e seguiu tocando");

        // nenhuma leitura dentro do trecho removido (tolerância de 60 ms nas bordas)
        int outside = 0;
        long worst = 0;
        for (PreviewPlayer.Tick t : ticks) {
            Project.Clip c = p.clips.get(t.clipIndex());
            long over = Math.max(c.sourceInMs - t.sourceMs(), t.sourceMs() - c.sourceOutMs);
            if (over > 60) { outside++; worst = Math.max(worst, over); }
        }
        check(outside == 0, "nenhum quadro do trecho removido foi tocado"
                + (outside > 0 ? " (" + outside + " leituras fora, pior " + worst + " ms)" : ""));

        // o pulo
        for (int i = 1; i < ticks.size(); i++) {
            PreviewPlayer.Tick a = ticks.get(i - 1), b = ticks.get(i);
            if (b.clipIndex() != a.clipIndex()) {
                line("   Pulo: timeline " + Main.fmt(b.timelineMs()) + " · original " + Main.fmt(a.sourceMs())
                        + " → " + Main.fmt(b.sourceMs()) + " (trecho " + p.clips.get(a.clipIndex()).id + " → " + p.clips.get(b.clipIndex()).id + ")");
                break;
            }
        }
        // primeira leitura já estável no 2º trecho
        for (PreviewPlayer.Tick t : ticks) {
            if (t.clipIndex() == 1 && t.sourceMs() >= p.clips.get(1).sourceInMs - 60 && t.sourceMs() < p.clips.get(1).sourceInMs + 500) {
                long err = t.sourceMs() - (p.clips.get(1).sourceInMs + (t.timelineMs() - tl.clipStartMs(1)));
                line("   Depois do pulo: timeline " + Main.fmt(t.timelineMs()) + " mostra o original " + Main.fmt(t.sourceMs())
                        + " (diferença " + err + " ms)");
                check(Math.abs(err) <= 60, "timeline e original batem depois do pulo");
                break;
            }
        }
        // legenda
        Project.Caption cap = p.captions.isEmpty() ? null : p.captions.get(0);
        if (cap != null) {
            long expected = tl.captionStartMs(cap);
            PreviewPlayer.Tick firstVisible = null;
            for (PreviewPlayer.Tick t : ticks) if (app.captionTextAt(t.timelineMs()) != null) { firstVisible = t; break; }
            if (firstVisible == null) fail("a legenda não apareceu");
            else {
                long d = firstVisible.timelineMs() - expected;
                line("   Legenda \"" + cap.text + "\": esperada em " + Main.fmt(expected) + ", apareceu em "
                        + Main.fmt(firstVisible.timelineMs()) + " (original " + Main.fmt(firstVisible.sourceMs()) + ", diferença " + d + " ms)");
                check(d >= 0 && d <= 60, "legenda aparece logo após o corte, no instante certo (±1 quadro)");
            }
        }
        for (PreviewPlayer.CutInfo cut : app.player.cuts())
            line("   Corte para " + p.clips.get(cut.toClip()).id + ": " + (cut.preloaded() ? "player pré-carregado" : "busca no arquivo")
                    + ", novo trecho andando em " + cut.gapMs() + " ms" + (cut.preloaded() ? "" : " (" + app.player.cutMiss() + ")"));
        check(!app.player.cuts().isEmpty() && app.player.cuts().stream().allMatch(PreviewPlayer.CutInfo::preloaded),
                "corte suave: o próximo trecho já estava carregado e parado no ponto certo");
        line("   Tempo real tocando: " + wallMs + " ms para " + tl.totalMs() + " ms de montagem (inclui o tempo do pulo)");
        check(Math.abs(wallMs - tl.totalMs()) < 1500, "a duração tocada bate com a montagem");
    }

    // ---------------- B: editar, salvar, reabrir

    private void phaseB() {
        line("");
        line("B) EDITAR, SALVAR E REABRIR");
        Project.Caption cap = app.project.captions.get(0);
        app.edit("autoteste: ajustou a legenda", () -> { cap.text = "Ajuste do autoteste"; cap.startMs = 500; cap.endMs = 2800; });
        Project.Clip c1 = app.project.clips.get(0);
        app.edit("autoteste: ajustou o corte", () -> c1.sourceOutMs = 3800);
        boolean saved = app.save();
        check(saved, "salvou sem erro");
        long expected = new Timeline(app.project).captionStartMs(app.project.captions.get(0));
        line("   Legenda ajustada: início em " + Main.fmt(expected) + " da timeline; 1º corte termina em " + Main.fmt(3800));

        // tentativa inválida: tem que ser bloqueada e apontar o trecho
        app.edit("autoteste: corte inválido", () -> app.project.clips.get(1).sourceOutMs = 99999);
        String before;
        try { before = EditorApp.readText(app.file); } catch (IOException e) { before = ""; }
        boolean savedBad = app.save();
        String afterText;
        try { afterText = EditorApp.readText(app.file); } catch (IOException e) { afterText = "?"; }
        check(!savedBad && before.equals(afterText), "corte inválido não é gravado");
        check(app.problems.stream().anyMatch(pr -> pr.isError() && pr.where().contains("(c2)")), "o problema aponta o trecho c2");
        app.undo();

        app.dirty = false; // descarta o desfazer: queremos reabrir do disco
        app.open(app.file);
        Project q = app.project;
        long got = new Timeline(q).captionStartMs(q.captions.get(0));
        line("   Depois de reabrir: legenda \"" + q.captions.get(0).text + "\" em " + Main.fmt(got)
                + ", 1º corte termina em " + Main.fmt(q.clips.get(0).sourceOutMs));
        check(got == expected && q.captions.get(0).text.equals("Ajuste do autoteste") && q.clips.get(0).sourceOutMs == 3800,
                "o ajuste continua no mesmo instante depois de reabrir");
        app.player.seek(expected + 100);
        after(900, () -> { shot("prova-reaberto-legenda.png"); after(300, this::phaseC); });
    }

    // ---------------- C: o Claude muda o arquivo

    private void phaseC() {
        line("");
        line("C) INTEGRAÇÃO: outro programa (o Claude) muda só o 2º corte no arquivo salvo");
        try {
            String text = EditorApp.readText(app.file);
            String changed = text.replace("\"sourceOutMs\": 12000", "\"sourceOutMs\": 11000").replace("\"createdBy\": \"editor\"", "\"createdBy\": \"claude\"");
            check(!changed.equals(text), "o arquivo foi alterado por fora");
            Files.writeString(app.file, changed, StandardCharsets.UTF_8);
        } catch (IOException e) {
            fail("não consegui alterar o arquivo: " + e.getMessage());
        }
        after(2000, () -> {
            Project p = app.project;
            check(p.clips.get(1).sourceOutMs == 11000, "o editor recarregou sozinho com o novo 2º corte");
            check(p.captions.get(0).text.equals("Ajuste do autoteste"), "a legenda ajustada continuou igual");
            boolean logged = app.changeLog.getItems().stream().anyMatch(s -> s.contains("Alterado fora do editor"));
            check(logged, "a aba Mudanças mostra o que mudou");
            app.changeLog.getItems().stream().limit(6).forEach(s -> line("   | " + s.strip()));
            shot("prova-integracao.png");
            after(500, this::phaseClaude);
        });
    }

    // ---------------- Claude: o painel acende quando o Claude avisa que está editando

    private void phaseClaude() {
        line("");
        line("CL) PAINEL CLAUDE");
        Path status = app.file.getParent().resolve(ClaudePanel.STATUS_FILE);
        try {
            Files.writeString(status, "{\"estado\": \"editando\", \"mensagem\": \"Cortando o começo do c1\"}", StandardCharsets.UTF_8);
        } catch (IOException e) {
            fail("não consegui gravar o aviso do Claude: " + e.getMessage());
        }
        after(1600, () -> {
            check(app.claude.active() && app.tabs.getSelectionModel().getSelectedIndex() == 4,
                    "aviso \"editando\": o painel Claude acende e abre sozinho");
            check(app.claude.history().stream().anyMatch(h -> h.contains("Cortando o começo do c1")), "a mensagem entra no histórico");
            after(400, () -> {
                shot("prova-claude.png");
                try {
                    Files.writeString(status, "{\"estado\": \"pronto\", \"mensagem\": \"c1 agora começa em 0,5 s\"}", StandardCharsets.UTF_8);
                    Files.setLastModifiedTime(status, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 1000));
                } catch (IOException e) {
                    fail("não consegui gravar o aviso do Claude: " + e.getMessage());
                }
                after(1600, () -> {
                    check(!app.claude.active() && app.claude.history().get(0).contains("terminou"), "aviso \"pronto\": o painel mostra que o Claude terminou");
                    try { Files.deleteIfExists(status); } catch (IOException ignored) { }
                    app.tabs.getSelectionModel().select(0);
                    after(300, this::phaseK);
                });
            });
        });
    }

    // ---------------- K: janela em 4 áreas e teclas de atalho

    private void phaseK() {
        line("");
        line("K) JANELA EM 4 ÁREAS e TECLAS DE ATALHO");
        check(app.hsplit.getItems().size() == 3 && app.vsplit.getItems().size() == 2,
                "biblioteca, prévia e detalhes lado a lado, timeline embaixo");
        double w = app.stage.getScene().getWidth();
        double lib = ((javafx.scene.layout.Region) app.libraryPane).getWidth(), det = ((javafx.scene.layout.Region) app.detailsPane).getWidth();
        line("   Larguras: biblioteca " + Math.round(lib) + " px, detalhes " + Math.round(det) + " px, janela " + Math.round(w) + " px"
                + " (divisórias " + java.util.Arrays.toString(app.hsplit.getDividerPositions()) + ", painel " + Math.round(app.hsplit.getWidth()) + " px)");
        check(lib >= 0.1 * w && lib <= 0.45 * w && det >= 0.1 * w && det <= 0.45 * w, "biblioteca e detalhes com largura boa (nem espremidos, nem enormes)");
        app.player.pause();
        app.timelineView.requestFocus();
        String start = com.emgn.newzeditor.io.ProjectFile.toJson(app.project);
        Timeline tl = new Timeline(app.project);
        long cut = tl.clipStartMs(1), end = tl.mainTotalMs();

        app.player.seek(0);
        press(KeyCode.DOWN);
        check(app.player.positionMs() == cut, "↓ vai para o próximo corte (" + Main.fmt(app.player.positionMs()) + ")");
        press(KeyCode.DOWN);
        check(app.player.positionMs() == end, "↓ de novo vai para o fim (" + Main.fmt(app.player.positionMs()) + ")");
        press(KeyCode.UP);
        check(app.player.positionMs() == cut, "↑ volta para o corte anterior");
        press(KeyCode.HOME);
        check(app.player.positionMs() == 0, "Home volta ao início");
        press(KeyCode.RIGHT);
        long frame = app.frameMs();
        check(app.player.positionMs() == frame, "→ anda 1 quadro (" + frame + " ms)");
        press(KeyCode.RIGHT, "shift");
        check(app.player.positionMs() == frame + 1000, "Shift+→ anda 1 segundo");

        int clips = app.project.clips.size();
        app.player.seek(2000);
        press(KeyCode.S);
        check(app.project.clips.size() == clips + 1 && new Timeline(app.project).mainTotalMs() == end,
                "S divide o trecho no cursor sem mudar a duração");
        press(KeyCode.Z, "ctrl");
        check(app.project.clips.size() == clips, "Ctrl+Z desfaz a divisão");
        press(KeyCode.Y, "ctrl");
        check(app.project.clips.size() == clips + 1, "Ctrl+Y refaz");
        press(KeyCode.Z, "ctrl", "shift");
        check(app.project.clips.size() == clips + 1, "Ctrl+Shift+Z sem nada para refazer não muda nada");
        press(KeyCode.Z, "ctrl");
        check(app.project.clips.size() == clips, "Ctrl+Z de novo volta ao original");

        app.player.seek(1000);
        press(KeyCode.I);
        check(app.project.clips.get(0).sourceInMs == 1000, "I corta o começo do trecho no cursor");
        press(KeyCode.Z, "ctrl");
        app.player.seek(3000);
        press(KeyCode.O);
        check(app.project.clips.get(0).sourceOutMs == 3000, "O corta o fim do trecho no cursor");
        press(KeyCode.Z, "ctrl");

        int caps = app.project.captions.size();
        app.selectCaption(app.project.captions.get(0).id);
        app.timelineView.requestFocus();
        press(KeyCode.DELETE);
        check(app.project.captions.size() == caps - 1, "Delete apaga a legenda escolhida");
        press(KeyCode.Z, "ctrl");
        check(app.project.captions.size() == caps, "Ctrl+Z traz a legenda de volta");

        app.tabs.getSelectionModel().select(1);
        app.capText.requestFocus();
        check(app.stage.getScene().getFocusOwner() == app.capText, "o cursor está na caixa de texto da legenda");
        press(KeyCode.S);
        press(KeyCode.T);
        check(app.project.clips.size() == clips && app.project.captions.size() == caps,
                "digitando numa caixa de texto, S e T não editam a timeline");
        app.timelineView.requestFocus();

        press(KeyCode.DIGIT1, "ctrl");
        check(app.hsplit.getItems().size() == 2, "Ctrl+1 esconde a biblioteca");
        press(KeyCode.DIGIT1, "ctrl");
        check(app.hsplit.getItems().size() == 3, "Ctrl+1 mostra de novo");

        check(com.emgn.newzeditor.io.ProjectFile.toJson(app.project).equals(start), "depois de desfazer tudo, o projeto voltou a ser o mesmo");

        // teclas configuráveis: trocar "Dividir" para P, conferir, e trocar pela tela F1 (clica e aperta)
        Shortcuts.Item split = app.keys.find("Dividir no cursor");
        app.keys.setKeys(split, List.of("P"));
        app.player.seek(2000);
        press(KeyCode.S);
        check(app.project.clips.size() == clips, "depois da troca, S não divide mais");
        press(KeyCode.P);
        check(app.project.clips.size() == clips + 1, "P (a tecla nova) divide");
        press(KeyCode.Z, "ctrl");
        check(app.keys.find("Dividir no cursor").keys().equals("P"), "a tela e os menus mostram a tecla nova (" + split.keys() + ")");
        app.keys.startCapture(app.keys.find("Tocar"));
        press(KeyCode.G);
        check(app.keys.find("Tocar").keys().equals("G"), "clicar na tecla e apertar G troca \"Tocar\" para G");
        app.keys.startCapture(app.keys.find("Pausar"));
        press(KeyCode.CONTROL, "ctrl");
        check(app.keys.capturing(), "só Ctrl apertado ainda espera a tecla");
        press(KeyCode.ESCAPE);
        check(!app.keys.capturing() && app.keys.find("Pausar").keys().equals("K"), "Esc cancela a troca");
        app.keys.startCapture(app.keys.find("Pausar"));
        press(KeyCode.G);
        check(app.keys.find("Pausar").keys().equals("G") && app.keys.find("Tocar").keys().isEmpty(),
                "G em \"Pausar\" tira o G de \"Tocar\" (sem duas ações na mesma tecla)");
        app.keys.resetAll();
        check(split.keys().equals("S") && app.keys.find("Tocar").keys().equals("L"), "voltar todas ao padrão");
        app.player.seek(4600);
        after(600, () -> {
            // janela sem a barra branca do Windows: a barra do editor tem minimizar, maximizar e fechar
            check(app.stage.getStyle() == javafx.stage.StageStyle.UNDECORATED
                            && WindowChrome.buttonCount(app.editorRoot) == 3,
                    "janela sem a barra do Windows, com os 3 botões na barra do editor");
            boolean wasMax = app.chrome.isMaximized();
            app.chrome.setMaximized(false);
            double w0 = app.stage.getWidth();
            app.chrome.setMaximized(true);
            boolean grew = app.stage.getWidth() >= w0;
            app.chrome.setMaximized(false);
            check(grew && Math.abs(app.stage.getWidth() - w0) < 1, "maximizar e restaurar voltam ao mesmo tamanho");
            app.chrome.setMaximized(wasMax);
            // tudo cabe numa janela de 1280 px (sem cortar os lados nem o botão de fechar)
            javafx.scene.layout.BorderPane er = app.editorRoot;
            double minTop = er.getTop().minWidth(-1), minAll = er.minWidth(-1);
            check(minAll <= 1280, "a janela cabe em 1280 px (mínimo " + Math.round(minAll) + " px; barra de cima " + Math.round(minTop) + " px)");
            shot("prova-janela.png");
            after(400, () -> {
                press(KeyCode.F1);
                check(app.helpOverlay != null, "F1 abre a tela de atalhos");
                after(500, () -> {
                    shot("prova-atalhos.png");
                    after(400, () -> {
                        press(KeyCode.ESCAPE);
                        check(app.helpOverlay == null, "Esc fecha a tela de atalhos");
                        app.dirty = false;
                        after(300, this::phaseF);
                    });
                });
            });
        });
    }

    // ---------------- F: várias faixas (timeline e prévia)

    private String musicClip, overClip;
    private boolean musicJumped;
    private final List<long[]> musicSamples = new ArrayList<>(); // timeline, esperado, lido, tocando(1/0)

    private void phaseF() {
        line("");
        line("F) VÁRIAS FAIXAS: timeline com faixas, música e vídeo por cima tocando junto");
        app.player.pause();
        TimelineView tv = app.timelineView;
        check(tv.rows().size() == 2, "timeline: linha das legendas + faixa principal (" + tv.rows().size() + " linhas)");
        Project.Media m = app.project.media.get(0);

        // música: um arquivo só de áudio (m4a tirado do clipe, como seria um MP3), arrastado/importado com o cursor em 1 s.
        // Depois fica só o pedaço 2 s–7 s do original (toca de 1 s a 6 s).
        Path music = app.file.getParent().resolve("midia").resolve("musica-teste.m4a");
        try {
            Process proc = new ProcessBuilder(com.emgn.newzeditor.io.Exporter.ffmpegCommand(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y",
                    "-i", app.file.getParent().resolve("midia").resolve("clipe-teste.mp4").toString(), "-vn", "-c:a", "copy", music.toString())
                    .redirectErrorStream(true).start();
            proc.getInputStream().transferTo(java.io.OutputStream.nullOutputStream());
            proc.waitFor();
        } catch (IOException | InterruptedException e) {
            fail("não consegui gerar o áudio de teste: " + e.getMessage());
        }
        app.player.seek(1000);
        app.addMediaFiles(List.of(music));
        Project.Track a1t = app.project.track("a1");
        musicClip = a1t == null || a1t.clips.isEmpty() ? null : a1t.clips.get(0).id;
        Project.Clip mc = musicClip == null ? null : app.project.clip(musicClip);
        check(mc != null && mc.timelineStartMs == 1000, "arquivo só de áudio (m4a) entra como música: faixa A1, a partir do cursor (1 s)");
        check(app.problems.stream().anyMatch(x -> x.message().contains("passa do fim")), "aviso: a música inteira passa do fim do vídeo principal");
        app.edit("teste: música de 2 s a 7 s do original", () -> { mc.sourceInMs = 2000; mc.sourceOutMs = 7000; });
        check(app.problems.stream().noneMatch(com.emgn.newzeditor.model.Problem::isError)
                && app.problems.stream().noneMatch(x -> x.message().contains("passa do fim")), "sem erro e sem aviso de passar do fim");
        check(tv.rows().size() == 3, "timeline mostra a faixa de áudio (3 linhas)");

        // tocar de 0 a ~7 s e medir a sincronia da música com o relógio da prévia
        musicSamples.clear();
        app.player.setTickListener(t -> {
            javafx.scene.media.MediaPlayer mp = app.layers.playerOf(musicClip);
            if (mp == null) return;
            long tlMs = t.timelineMs();
            if (!musicJumped && tlMs >= 3000) { musicJumped = true; app.layers.injectJumpToEndForTest(musicClip); }
            long expected = mc.sourceInMs + (tlMs - mc.timelineStartMs);
            musicSamples.add(new long[]{tlMs, expected, Math.round(mp.getCurrentTime().toMillis()),
                    mp.getStatus() == javafx.scene.media.MediaPlayer.Status.PLAYING ? 1 : 0});
        });
        app.player.seek(0);
        after(600, () -> {
            app.player.play();
            after(7300, () -> {
                app.player.pause();
                app.player.setTickListener(null);
                analyzeMusic();
                phaseF2();
            });
        });
    }

    private void analyzeMusic() {
        int inside = 0, playing = 0, worst = 0, sum = 0, outsidePlaying = 0;
        List<Integer> diffs = new ArrayList<>();
        for (long[] s : musicSamples) {
            long tl = s[0];
            if (tl >= 1600 && tl <= 5800) { // longe das bordas (o player leva ~0,3 s para começar)
                inside++;
                boolean recovering = tl > 2950 && tl < 4500; // defeito imitado em 3 s: ali o player é trocado
                if (s[3] == 1 || recovering) playing++;
                int d = (int) Math.abs(s[2] - s[1]);
                diffs.add(d);
                sum += d;
                worst = Math.max(worst, d);
            }
            if ((tl < 900 || tl > 6300) && s[3] == 1) outsidePlaying++;
        }
        // onde a música não estava tocando (trechos de tempo da timeline), para entender falhas
        StringBuilder gaps = new StringBuilder();
        long gapStart = -1, prevTl = -1;
        for (long[] s : musicSamples) {
            if (s[0] < 1000 || s[0] > 6000) continue;
            if (s[3] == 0 && gapStart < 0) gapStart = s[0];
            if (s[3] == 1 && gapStart >= 0) { gaps.append(" ").append(gapStart).append("–").append(prevTl); gapStart = -1; }
            prevTl = s[0];
        }
        if (gapStart >= 0) gaps.append(" ").append(gapStart).append("–").append(prevTl);
        if (gaps.length() > 0) line("   Música sem tocar (ms da timeline):" + gaps);
        diffs.sort(Integer::compare);
        int median = diffs.isEmpty() ? -1 : diffs.get(diffs.size() / 2);
        line("   Música: " + inside + " leituras dentro do trecho; diferença para o relógio: mediana " + median + " ms, média "
                + (inside == 0 ? "-" : sum / inside) + " ms, pior " + worst + " ms; recolocada " + app.layers.resyncs() + " vez(es), ajuste fino " + app.layers.fineFixes() + " vez(es)" + (app.layers.reopened() > 0 ? "; o player deu erro ao abrir e foi reaberto " + app.layers.reopened() + " vez(es)" : ""));
        check(inside > 50 && playing >= inside * 0.95, "a música tocou junto dentro do trecho, fora a troca de player depois do defeito (" + playing + "/" + inside + ")");
        check(median >= 0 && median <= 150, "música sincronizada com a prévia (mediana até 150 ms)");
        int lateBad = 0, late = 0;
        for (long[] s : musicSamples) if (s[0] >= 4500 && s[0] <= 5800) { late++; if (Math.abs(s[2] - s[1]) > 250) lateBad++; }
        check(musicJumped && late > 20 && lateBad == 0, "defeito imitado na música em 3 s (pulo para o fim do arquivo): voltou à sincronia antes de 4,5 s ("
                + lateBad + "/" + late + " leituras fora depois; player trocado " + app.layers.replacements() + " vez(es))");
        check(outsidePlaying == 0, "a música fica parada fora do trecho (" + outsidePlaying + " leituras tocando fora)");
        if (app.layers.lastError() != null) fail("erro no player da música: " + app.layers.lastError());
    }

    private void phaseF2() {
        TimelineView tv = app.timelineView;
        Project.Track a1 = app.project.track("a1");
        Project.Clip mc = app.project.clip(musicClip);
        // mudo e solo pelo teclado na faixa escolhida
        tv.selectTrack("a1");
        tv.requestFocus();
        press(KeyCode.M);
        a1 = app.project.track("a1");
        check(a1.muted && app.layers.volumeOf(a1, app.project.clip(musicClip)) == 0, "M deixa a faixa A1 muda (volume 0 na prévia)");
        press(KeyCode.Z, "ctrl");
        a1 = app.project.track("a1");
        check(!a1.muted, "Ctrl+Z tira o mudo");
        press(KeyCode.S, "shift");
        check(app.soloTracks.contains("a1") && app.mainVolume(app.project.clips.get(0)) == 0
                && app.layers.volumeOf(a1, app.project.clip(musicClip)) == 1, "Shift+S: solo na A1 cala o vídeo principal");
        press(KeyCode.S, "shift");
        check(app.soloTracks.isEmpty() && app.mainVolume(app.project.clips.get(0)) == 1, "Shift+S de novo tira o solo");
        app.setTrackVolume(a1, 50);
        a1 = app.project.track("a1");
        check(a1.volume != null && Math.abs(a1.volume - 0.5) < 0.001
                && Math.abs(app.layers.volumeOf(a1, app.project.clip(musicClip)) - 0.5) < 0.001, "volume da faixa em 50 %");

        // vídeo por cima, de 2 s em diante
        app.player.seek(2000);
        overClip = app.placeOnTrack(app.project.media.get(0), Project.TrackKind.VIDEO);
        Project.Clip oc = app.project.clip(overClip);
        app.edit("teste: vídeo por cima de 2 s a 4 s", () -> { oc.sourceInMs = 8000; oc.sourceOutMs = 10000; });
        check(app.project.track("v2") != null && tv.rows().size() == 4, "\"Por cima\" cria a faixa V2 (4 linhas na timeline)");
        app.player.seek(3000);
        long waitStart = System.nanoTime();
        waitOverlay(0, () -> {
            line("   (vídeo por cima no ponto certo depois de " + (System.nanoTime() - waitStart) / 1_000_000 + " ms)");
            check(app.layers.layerVisible("v2"), "em 3 s o vídeo por cima aparece na prévia");
            javafx.scene.media.MediaPlayer op = app.layers.playerOf(overClip);
            long cur = op == null ? -1 : Math.round(op.getCurrentTime().toMillis());
            check(op != null && Math.abs(cur - 9000) <= 120, "e mostra o ponto certo do original (9 s; leu " + cur + " ms" + (op == null ? "" : ", player " + op.getStatus()) + (app.layers.reopened() > 0 ? ", reaberto " + app.layers.reopened() + "x" : "") + ")");
            app.toggleTrack("v2", "escondida");
            after(200, () -> {
                check(!app.layers.layerVisible("v2"), "olho fechado: a faixa V2 some da prévia");
                press(KeyCode.Z, "ctrl");
                app.player.seek(5000);
                after(300, () -> {
                    check(!app.layers.layerVisible("v2"), "em 5 s (fora do trecho) o vídeo por cima não aparece");
                    mkvOverlayTest(this::phaseF3);
                });
            });
        });
    }

    /** Vídeo em MKV por cima (o JavaFX não toca MKV): a prévia faz uma cópia em .newz-cache/previa e mostra o vídeo. */
    private void mkvOverlayTest(Runnable then) {
        Path mkv = app.file.getParent().resolve("midia").resolve("por-cima.mkv");
        try {
            Process proc = new ProcessBuilder(com.emgn.newzeditor.io.Exporter.ffmpegCommand(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y",
                    "-i", mkv.resolveSibling("clipe-teste.mp4").toString(), "-c", "copy", mkv.toString())
                    .redirectErrorStream(true).start();
            proc.getInputStream().transferTo(java.io.OutputStream.nullOutputStream());
            proc.waitFor();
        } catch (IOException | InterruptedException e) {
            fail("não consegui gerar o MKV: " + e.getMessage());
        }
        long size;
        try { size = Files.size(mkv); } catch (IOException e) { size = -1; }
        long sizeBefore = size;
        Path key = com.emgn.newzeditor.io.MediaPaths.resolve(app.file.getParent(), "midia/por-cima.mkv");
        String start = ProjectFile.toJson(app.project);
        app.edit("teste: mídia MKV", () -> {
            Project.Media m = new Project.Media();
            m.id = "mkv1"; m.path = "midia/por-cima.mkv"; m.durationMs = 12000L;
            app.project.media.add(m);
        });
        app.player.seek(6000);
        String cid = app.placeOnTrack(app.project.media("mkv1"), Project.TrackKind.VIDEO);
        Project.Clip mc = app.project.clip(cid);
        if (mc == null) { fail("o MKV não entrou na timeline"); return; }
        app.edit("teste: MKV de 6 s a 8 s", () -> { mc.sourceInMs = 1000; mc.sourceOutMs = 3000; });
        String track = app.project.trackOf(app.project.clip(cid)).id;
        app.player.seek(7000);
        long t0 = System.nanoTime();
        waitMkv(track, 0, () -> {
            long ms = (System.nanoTime() - t0) / 1_000_000;
            check(app.copies.hasCopy(key), "MKV: a prévia fez uma cópia em .newz-cache/previa");
            check(app.layers.layerVisible(track), "o MKV por cima aparece na prévia (em " + ms + " ms)");
            long after;
            try { after = Files.size(mkv); } catch (IOException e) { after = -2; }
            check(after == sizeBefore, "o arquivo MKV original não mudou");
            after(600, () -> {
                shot("prova-mkv-por-cima.png");
                after(200, () -> {
                    for (int i = 0; i < 4 && !ProjectFile.toJson(app.project).equals(start); i++) press(KeyCode.Z, "ctrl");
                    check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z tira o MKV de novo");
                    then.run();
                });
            });
        });
    }

    private void waitMkv(String track, int waited, Runnable then) {
        if (app.layers.layerVisible(track) || waited >= 20000) { then.run(); return; }
        after(200, () -> waitMkv(track, waited + 200, then));
    }

    /** Espera (até 3 s) o player do vídeo por cima chegar ao ponto certo; ele pode precisar ser reaberto. */
    private void waitOverlay(int waited, Runnable then) {
        javafx.scene.media.MediaPlayer op = app.layers.playerOf(overClip);
        boolean ok = op != null && Math.abs(op.getCurrentTime().toMillis() - 9000) <= 120;
        if (ok || waited >= 3000) { then.run(); return; }
        after(100, () -> waitOverlay(waited + 100, then));
    }

    private void phaseF3() {
        TimelineView tv = app.timelineView;
        // S divide todas as faixas debaixo do cursor (vídeo e música); faixa travada fica inteira
        int clips = app.project.clips.size();
        int all = app.project.allClips().size();
        app.toggleTrack("v1", "travada");
        app.player.seek(2000);
        tv.requestFocus();
        press(KeyCode.S);
        int cut = app.project.allClips().size() - all;
        check(app.project.clips.size() == clips && cut >= 1,
                "faixa principal travada: S não divide ela, mas divide as outras debaixo do cursor (" + cut + ")");
        press(KeyCode.Z, "ctrl");
        check(app.project.allClips().size() == all, "Ctrl+Z junta de novo");
        app.toggleTrack("v1", "travada");
        int extrasUnder = 0;
        for (Project.Track t : app.project.extraTracks())
            for (Project.Clip c : t.clips)
                if (c.timelineStartMs != null && c.timelineStartMs < 2000 && c.timelineStartMs + c.durationMs() > 2000) extrasUnder++;
        press(KeyCode.S);
        check(app.project.clips.size() == clips + 1 && app.project.allClips().size() == all + 1 + extrasUnder,
                "S corta o vídeo e também a música / vídeo por cima no cursor (" + (1 + extrasUnder) + " trechos)");
        press(KeyCode.Z, "ctrl");
        check(app.project.allClips().size() == all, "um Ctrl+Z desfaz o corte em todas as faixas");

        // zoom
        tv.fit();
        double px0 = tv.pxPerMs();
        press(KeyCode.EQUALS);
        check(!tv.isFit() && Math.abs(tv.pxPerMs() - px0 * 1.5) < px0 * 0.01, "= aproxima a timeline (1,5×)");
        press(KeyCode.MINUS);
        press(KeyCode.MINUS);
        check(tv.isFit(), "− afasta até mostrar tudo (não passa disso)");
        press(KeyCode.EQUALS);
        press(KeyCode.EQUALS);
        press(KeyCode.Z, "shift");
        check(tv.isFit(), "Shift+Z ajusta à tela");

        // print com música, vídeo por cima, miniaturas e forma de onda (espera o cache)
        app.player.seek(3000);
        Project.Clip mc = app.project.clip(musicClip);
        app.selectClip(musicClip);
        after(2500, () -> {
            shot("prova-faixas.png");
            after(500, () -> tv.zoom(3));
            after(1100, () -> {
                shot("prova-faixas-zoom.png");
                after(400, () -> {
                    check(mc != null, "trechos da música e do vídeo por cima continuam no projeto");
                    phaseG();
                });
            });
        });
    }

    // ---------------- G: arrastar na timeline com o mouse

    private void phaseG() {
        line("");
        line("G) ARRASTAR NA TIMELINE (mouse)");
        TimelineView tv = app.timelineView;
        tv.fit();
        app.player.seek(0);
        String start = ProjectFile.toJson(app.project);
        Timeline tl = new Timeline(app.project);

        // música (A1): pegar no meio e arrastar 1 s para a direita (Alt: sem grudar)
        Project.Clip mc = app.project.clip(musicClip);
        long ms0 = mc.timelineStartMs, dur = mc.durationMs();
        double y = tv.yOf("a1");

        // velocidade: cada quadro do arrasto (e o layout da janela depois dele) tem que caber folgado em 16 ms
        double[] v1 = tv.benchDragForTest(tv.xOf(tl.clipStartMs(0) + 300), tv.xOf(tl.clipStartMs(0) + 300) + 400, tv.yOf("v1"), 120);
        double[] a1 = tv.benchDragForTest(tv.xOf(ms0 + dur / 2), tv.xOf(ms0 + dur / 2) + 400, y, 120);
        line(String.format(java.util.Locale.ROOT, "   medida do arrasto (ms por quadro: regra+desenho / layout da janela / pintura): V1 %.2f / %.2f / %.2f · A1 %.2f / %.2f / %.2f",
                v1[0], v1[1], v1[2], a1[0], a1[1], a1[2]) + String.format(java.util.Locale.ROOT, " (tirado o custo do print: %.2f)", v1[3]));
        check(v1[0] + v1[1] + v1[2] < 10 && a1[0] + a1[1] + a1[2] < 10, "arrasto leve (menos de 10 ms por quadro, a tela tem 16 ms)");
        check(ProjectFile.toJson(app.project).equals(start), "medir o arrasto não mudou o projeto");

        // agulha arrastada na régua com mouse rápido (8 eventos por quadro)
        double sx0 = tv.xOf(200), sx1 = tv.xOf(tl.mainTotalMs() - 500);
        double[] sc = tv.benchScrubForTest(sx0, sx1, 60);
        line(String.format(java.util.Locale.ROOT, "   medida da agulha: %.2f ms por quadro (8 eventos do mouse)", sc[0]));
        check(sc[0] < 10, "arrastar a agulha é leve (menos de 10 ms por quadro)");
        check(Math.abs(tv.xOf((long) sc[1]) - sx1) < 2, "ao soltar, a agulha fica onde o mouse soltou (" + Main.fmt((long) sc[1]) + ")");
        app.player.seek(0);

        tv.dragForTest(tv.xOf(ms0 + dur / 2), y, tv.xOf(ms0 + dur / 2 + 1000), y, true);
        check(app.project.clip(musicClip).timelineStartMs == ms0 + 1000,
                "arrastar a música 1 s para a direita: começa em " + Main.fmt(app.project.clip(musicClip).timelineStartMs));
        press(KeyCode.Z, "ctrl");
        check(app.project.clip(musicClip).timelineStartMs == ms0, "Ctrl+Z desfaz o arrasto");

        // gruda: soltar 3 px depois do começo do vídeo por cima → começa junto com ele
        long over = app.project.clip(overClip).timelineStartMs;
        tv.dragForTest(tv.xOf(ms0 + dur / 2), y, tv.xOf(ms0 + dur / 2 + (over - ms0)) + 3, y, false);
        check(app.project.clip(musicClip).timelineStartMs == over,
                "gruda no começo do vídeo por cima (" + Main.fmt(over) + "; ficou em " + Main.fmt(app.project.clip(musicClip).timelineStartMs) + ")");
        press(KeyCode.Z, "ctrl");

        // borda direita: puxar 1 s para a esquerda corta o fim
        long out = mc.sourceOutMs;
        double xe = tv.xOf(ms0 + dur) - 2;
        tv.dragForTest(xe, y, xe - 1000 * tv.pxPerMs(), y, true);
        check(Math.abs(app.project.clip(musicClip).sourceOutMs - (out - 1000)) <= 20,
                "puxar a borda direita corta o fim da música (original " + Main.fmt(out) + " → " + Main.fmt(app.project.clip(musicClip).sourceOutMs) + ")");
        press(KeyCode.Z, "ctrl");

        // levar para outra faixa de áudio (A2)
        String a2 = app.addTrack(Project.TrackKind.AUDIO);
        double x = tv.xOf(ms0 + dur / 2);
        tv.dragForTest(x, tv.yOf("a1"), x, tv.yOf(a2), true);
        check(app.project.track(a2).clips.stream().anyMatch(c -> c.id.equals(musicClip)) && app.project.clip(musicClip).timelineStartMs == ms0,
                "arrastar para baixo leva a música para a faixa " + a2.toUpperCase() + ", no mesmo instante");
        press(KeyCode.Z, "ctrl");
        press(KeyCode.Z, "ctrl");
        check(app.project.track(a2) == null && app.project.track("a1").clips.stream().anyMatch(c -> c.id.equals(musicClip)), "Ctrl+Z 2× volta tudo");

        // faixa principal: arrastar o 2º trecho para o começo troca a ordem
        tl = new Timeline(app.project);
        String first = app.project.clips.get(0).id, second = app.project.clips.get(1).id;
        double yv = tv.yOf("v1");
        long mid2 = tl.clipStartMs(1) + app.project.clips.get(1).durationMs() / 2;
        tv.dragForTest(tv.xOf(mid2), yv, tv.xOf(100), yv, true);
        check(app.project.clips.get(0).id.equals(second) && app.project.clips.get(1).id.equals(first),
                "arrastar o trecho " + second + " para o começo troca a ordem (" + app.project.clips.get(0).id + ", " + app.project.clips.get(1).id + ")");
        press(KeyCode.Z, "ctrl");

        // faixa principal: borda esquerda do 1º trecho +500 ms corta o começo
        long in = app.project.clips.get(0).sourceInMs;
        double xs = tv.xOf(0) + 2;
        tv.dragForTest(xs, yv, xs + 500 * tv.pxPerMs(), yv, true);
        check(Math.abs(app.project.clips.get(0).sourceInMs - (in + 500)) <= 20,
                "puxar a borda esquerda do " + first + " corta o começo (original " + Main.fmt(in) + " → " + Main.fmt(app.project.clips.get(0).sourceInMs) + ")");
        press(KeyCode.Z, "ctrl");

        // legenda: arrastar 300 ms
        Project.Caption cap = app.project.captions.get(0);
        tl = new Timeline(app.project);
        long cs = tl.captionStartMs(cap), ce = tl.captionEndMs(cap);
        double yc = tv.yOf(null);
        tv.dragForTest(tv.xOf((cs + ce) / 2), yc, tv.xOf((cs + ce) / 2 + 300), yc, true);
        long cs2 = new Timeline(app.project).captionStartMs(app.project.captions.get(0));
        check(cs2 == cs + 300, "arrastar a legenda 300 ms (" + Main.fmt(cs) + " → " + Main.fmt(cs2) + ")");
        press(KeyCode.Z, "ctrl");

        // clique sem arrastar: só leva o cursor, não muda o projeto
        String before = ProjectFile.toJson(app.project);
        tv.dragForTest(tv.xOf(ms0 + 500), y, tv.xOf(ms0 + 500) + 1, y, false);
        check(ProjectFile.toJson(app.project).equals(before) && Math.abs(app.player.positionMs() - (ms0 + 500)) <= 40,
                "clique num trecho só leva o cursor (" + Main.fmt(app.player.positionMs()) + ")");

        // faixa travada: arrastar não muda nada
        app.toggleTrack("a1", "travada");
        String locked = ProjectFile.toJson(app.project);
        tv.dragForTest(tv.xOf(ms0 + dur / 2), y, tv.xOf(ms0 + dur / 2 + 1000), y, true);
        check(ProjectFile.toJson(app.project).equals(locked), "faixa travada: arrastar não mexe");
        app.toggleTrack("a1", "travada");

        check(ProjectFile.toJson(app.project).equals(start), "depois de desfazer, o projeto é o mesmo de antes dos arrastos");

        // print no meio de um arrasto (a música sendo levada 1,5 s para a direita)
        tv.pressDragForTest(tv.xOf(ms0 + dur / 2), y, tv.xOf(ms0 + dur / 2 + 1500), y, true);
        after(400, () -> {
            shot("prova-arrastar.png");
            after(300, () -> {
                tv.releaseForTest(tv.xOf(ms0 + dur / 2 + 1500), y, true);
                check(app.project.clip(musicClip).timelineStartMs == ms0 + 1500, "soltar depois do print grava a nova posição");
                press(KeyCode.Z, "ctrl");
                phaseG2();
            });
        });
    }

    /** Mover entre faixas como num editor livre: sair e entrar na principal, faixa nova sozinha, vídeo com 2 áudios. */
    private void phaseG2() {
        TimelineView tv = app.timelineView;
        tv.fit();
        String start = ProjectFile.toJson(app.project);
        int tracks = app.project.tracks.size();

        // 1º trecho da principal arrastado para a linha das legendas: sai da principal para uma faixa de vídeo nova, em cima de todas
        Project.Clip c1 = app.project.clips.get(0);
        String c1id = c1.id;
        long mid = c1.durationMs() / 2;
        tv.dragForTest(tv.xOf(mid), tv.yOf("v1"), tv.xOf(mid), tv.yOf(null), true);
        Project.Track nt = app.project.trackOf(app.project.clip(c1id));
        check(nt != null && !nt.main && nt.kind == Project.TrackKind.VIDEO && app.project.tracks.size() == tracks + 1
                        && app.project.tracks.get(app.project.tracks.size() - 1) == nt && app.project.clip(c1id).timelineStartMs == 0,
                "arrastar o " + c1id + " para cima cria a faixa de vídeo " + (nt == null ? "?" : nt.id.toUpperCase()) + " em cima de todas, no mesmo instante");
        check(app.project.clips.size() == 1, "e ele sai da faixa principal (que fica com " + app.project.clips.size() + " trecho)");
        after(600, () -> {
            shot("prova-faixa-nova.png");
            after(300, () -> {
                press(KeyCode.Z, "ctrl");
                check(app.project.clips.get(0).id.equals(c1id) && app.project.tracks.size() == tracks, "Ctrl+Z volta o trecho para a principal");

                // música arrastada para baixo de todas as faixas: cria uma faixa de áudio nova
                Project.Clip mc = app.project.clip(musicClip);
                long mm = mc.timelineStartMs + mc.durationMs() / 2;
                double ya = tv.yOf("a1");
                tv.dragForTest(tv.xOf(mm), ya, tv.xOf(mm), ya + TimelineView.AUDIO_H * 1.5, true);
                Project.Track at = app.project.trackOf(app.project.clip(musicClip));
                check(at != null && !at.id.equals("a1") && at.kind == Project.TrackKind.AUDIO
                        && app.project.tracks.get(app.project.tracks.size() - 1) == at, "arrastar a música para baixo de tudo cria a faixa " + (at == null ? "?" : at.id.toUpperCase()));
                press(KeyCode.Z, "ctrl");

                // vídeo por cima arrastado para dentro da principal, no começo
                Project.Clip oc = app.project.clip(overClip);
                long om = oc.timelineStartMs + oc.durationMs() / 2;
                tv.dragForTest(tv.xOf(om), tv.yOf("v2"), tv.xOf(100), tv.yOf("v1"), true);
                check(app.project.clips.get(0).id.equals(overClip) && app.project.clip(overClip).timelineStartMs == null,
                        "arrastar o vídeo por cima para a principal: entra no começo (" + app.project.clips.stream().map(c -> c.id).toList() + ")");
                press(KeyCode.Z, "ctrl");
                check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z volta tudo como estava");
                linkedFoldersTest(this::splitAudioTest);
            });
        });
    }

    /** Pasta vinculada com subpasta: aparece na biblioteca, e a música entra pelo caminho completo, sem cópia. */
    private void linkedFoldersTest(Runnable then) {
        line("");
        line("P) PASTAS VINCULADAS (valem para todos os projetos)");
        Path folder = work.resolveSibling("autoteste-pasta-vinculada"); // fora da pasta do projeto, como uma pasta de Músicas
        Path song = folder.resolve("Calmas").resolve("piano.m4a");
        try {
            Files.createDirectories(song.getParent());
            Files.copy(app.file.getParent().resolve("midia").resolve("musica-teste.m4a"), song, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            fail("não consegui preparar a pasta: " + e.getMessage());
            then.run();
            return;
        }
        String start = ProjectFile.toJson(app.project);
        check(app.folders.link(folder), "vincular a pasta grava em pastas-vinculadas.json");
        check(new com.emgn.newzeditor.io.LinkedFolders(app.folders.linked.file()).folders().size() == 1, "o arquivo tem a pasta (o Claude lê o mesmo arquivo)");
        var top = app.folders.tree.getRoot().getChildren();
        javafx.scene.control.TreeItem<Path> rootItem = top.isEmpty() ? null : top.get(0);
        check(rootItem != null, "a pasta aparece na biblioteca");
        if (rootItem != null) {
            rootItem.setExpanded(true);
            javafx.scene.control.TreeItem<Path> sub = rootItem.getChildren().isEmpty() ? null : rootItem.getChildren().get(0);
            check(sub != null && sub.getValue().getFileName().toString().equals("Calmas"), "a subpasta Calmas aparece dentro dela");
            if (sub != null) {
                sub.setExpanded(true);
                app.folders.tree.getSelectionModel().select(sub.getChildren().isEmpty() ? sub : sub.getChildren().get(0));
            }
        }
        String cat = app.folders.linked.catalog(50);
        check(cat.contains("Calmas/") && cat.contains("piano.m4a"), "o pedido para a IA lista a pasta, a subpasta e a música");
        app.player.seek(1000);
        app.useFromFolder(song, null);
        Project.Media m = app.project.media.stream().filter(x -> x.path.endsWith("Calmas/piano.m4a")).findFirst().orElse(null);
        check(m != null && com.emgn.newzeditor.io.MediaPaths.isAbsolute(m.path) && !m.path.contains("\\"),
                "a música entra pelo caminho completo, com / (" + (m == null ? "?" : m.path) + ")");
        check(!Files.exists(app.file.getParent().resolve("midia").resolve("piano.m4a")), "sem cópia em midia/");
        Project.Clip pc = m == null ? null : app.project.allClips().stream().filter(c -> c.mediaId.equals(m.id)).findFirst().orElse(null);
        Project.Track pt = pc == null ? null : app.project.trackOf(pc);
        check(pt != null && pt.kind == Project.TrackKind.AUDIO && pc.timelineStartMs != null && pc.timelineStartMs == 1000,
                "clique duplo numa música: vai para uma faixa de áudio, no cursor (1 s)");
        after(700, () -> {
            shot("prova-pastas.png");
            after(200, () -> {
                for (int i = 0; i < 4 && !ProjectFile.toJson(app.project).equals(start); i++) press(KeyCode.Z, "ctrl");
                check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z tira a música de novo");
                then.run();
            });
        });
    }

    /** Vídeo com 2 áudios (o 2º com nome "Microfone"): separado em uma faixa de áudio, alinhada ao trecho. */
    private void splitAudioTest() {
        Path midia = app.file.getParent().resolve("midia");
        Path two = midia.resolve("dois-audios.mp4");
        try {
            Process proc = new ProcessBuilder(com.emgn.newzeditor.io.Exporter.ffmpegCommand(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y",
                    "-i", midia.resolve("clipe-teste.mp4").toString(), "-f", "lavfi", "-i", "sine=frequency=440:duration=12",
                    "-map", "0:v", "-map", "0:a", "-map", "1:a", "-c:v", "copy", "-c:a", "aac", "-shortest",
                    "-metadata:s:a:1", "title=Microfone", two.toString())
                    .redirectErrorStream(true).start();
            proc.getInputStream().transferTo(java.io.OutputStream.nullOutputStream());
            proc.waitFor();
        } catch (IOException | InterruptedException e) {
            fail("não consegui gerar o vídeo com 2 áudios: " + e.getMessage());
        }
        String start = ProjectFile.toJson(app.project);
        long mainEnd = new Timeline(app.project).mainTotalMs();
        EditorApp.testSplitAnswer = true;
        app.addMediaFiles(List.of(two));
        waitSplit(0, () -> {
            Project.Track mic = app.project.tracks.stream().filter(t -> "Microfone".equals(t.label)).findFirst().orElse(null);
            Project.Clip mc = mic == null || mic.clips.isEmpty() ? null : mic.clips.get(0);
            check(mic != null && mic.kind == Project.TrackKind.AUDIO, "vídeo com 2 áudios: o 2º vira a faixa de áudio \"Microfone\"");
            check(mc != null && mc.timelineStartMs == mainEnd && mc.sourceInMs == 0,
                    "alinhado ao trecho do vídeo (começa em " + (mc == null ? "?" : Main.fmt(mc.timelineStartMs)) + ", o vídeo entrou em " + Main.fmt(mainEnd) + ")");
            check(Files.isRegularFile(midia.resolve("dois-audios (áudio 2).m4a")), "o áudio separado está em midia/ e o vídeo original continua lá");
            after(800, () -> {
                shot("prova-dois-audios.png");
                after(300, () -> {
                    press(KeyCode.Z, "ctrl");
                    press(KeyCode.Z, "ctrl");
                    check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z 2× tira o vídeo e o áudio separado");
                    EditorApp.testSplitAnswer = null;
                    // volta ao arquivo do disco (nada disso foi salvo)
                    app.dirty = false;
                    app.open(app.file);
                    app.timelineView.fit();
                    check(app.project.tracks.size() == 1, "reaberto do disco: só a faixa principal (as faixas do teste não foram salvas)");
                    after(300, this::phaseE);
                });
            });
        });
    }

    private void waitSplit(int waited, Runnable then) {
        boolean done = app.project.tracks.stream().anyMatch(t -> "Microfone".equals(t.label));
        if (done || waited >= 20000) { then.run(); return; }
        after(200, () -> waitSplit(waited + 200, then));
    }

    /** Simula uma tecla na janela (passa pelo mesmo caminho do teclado de verdade). */
    private void press(KeyCode code, String... mods) {
        List<String> m = List.of(mods);
        javafx.scene.Node target = app.stage.getScene().getFocusOwner();
        if (target == null) target = app.stage.getScene().getRoot();
        javafx.event.Event.fireEvent(target, new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED,
                "", "", code, m.contains("shift"), m.contains("ctrl"), m.contains("alt"), false));
    }

    // ---------------- E: tema claro e cores (antes da exportação: depois de uma janela modal o snapshot do JavaFX fica velho)

    private void phaseE() {
        line("");
        line("E) VISUAL: tema claro e cor de destaque");
        boolean wasDark = app.theme.dark();
        Theme.Accent wasAccent = app.theme.accent();
        Theme.Style wasStyle = app.theme.style();
        app.theme.setStyle(Theme.STYLES.get(0));
        app.player.seek(4600);
        app.theme.setDark(false);
        app.theme.setAccent(Theme.ACCENTS.get(4));
        app.applyTheme();
        app.tabs.getSelectionModel().select(1);
        after(700, () -> {
            check(background().equals(javafx.scene.paint.Color.web("#f4f4f4")), "tema claro aplicado (fundo " + background() + ")");
            shot("visual-claro-roxo.png");
            after(400, () -> {
                app.theme.setDark(true);
                app.theme.setAccent(Theme.ACCENTS.get(0));
                app.applyTheme();
                app.tabs.getSelectionModel().select(0);
                after(700, () -> {
                    check(background().equals(javafx.scene.paint.Color.web("#141619")), "tema escuro aplicado (fundo " + background() + ")");
                    shot("visual-escuro-azul.png");
                    after(400, () -> {
                        // estilo pronto "Estúdio roxo": muda fundo, painéis e destaque juntos
                        app.theme.setStyle(Theme.STYLES.get(1));
                        app.applyTheme();
                        after(700, () -> {
                            check(background().equals(javafx.scene.paint.Color.web("#1a1a20")) && app.theme.accent().hex().equals("#8675e0"),
                                    "estilo Estúdio roxo aplicado (fundo " + background() + ", destaque " + app.theme.accent().hex() + ")");
                            shot("visual-estudio-roxo.png");
                            after(400, () -> {
                                // estilos APSO (amarelo + ciano) e EMGN (verde + azul sobre preto)
                                app.theme.setStyle(Theme.STYLES.get(2));
                                app.applyTheme();
                                after(700, () -> {
                                    check(app.theme.accent().hex().equals("#e2c15f") && app.theme.caption().equals(javafx.scene.paint.Color.web("#5bbcc4")),
                                            "estilo APSO: amarelo com legendas em ciano");
                                    shot("visual-apso.png");
                                    after(400, () -> {
                                        app.theme.setStyle(Theme.STYLES.get(3));
                                        app.applyTheme();
                                        after(700, () -> {
                                            check(background().equals(javafx.scene.paint.Color.web("#0e0f10")) && app.theme.accent().hex().equals("#4c9a5f"),
                                                    "estilo EMGN: verde sobre preto");
                                            shot("visual-emgn.png");
                                            after(400, () -> {
                                                app.theme.setDark(false);
                                                app.applyTheme();
                                                after(700, () -> {
                                                    shot("visual-emgn-claro.png");
                                                    restoreTheme(wasStyle, wasDark, wasAccent);
                                                });
                                            });
                                        });
                                    });
                                });
                            });
                        });
                    });
                });
            });
        });
    }

    private void restoreTheme(Theme.Style wasStyle, boolean wasDark, Theme.Accent wasAccent) {
        after(400, () -> {
            app.theme.setStyle(wasStyle);
            app.theme.setDark(wasDark);
            app.theme.setAccent(wasAccent);
            app.applyTheme();
            line("   Sua escolha de tema foi restaurada.");
            // C1: painel Áudio do trecho (ícone da direita, como no Clipchamp)
            String cid = app.project.clips.get(0).id;
            Double volStart = app.project.clips.get(0).volume;
            app.tabs.getSelectionModel().select(EditorApp.AUDIO_TAB);
            app.selectClip(cid);
            check(app.audioRailB != null && !app.audioRailB.isDisabled(), "com um trecho escolhido, o ícone Áudio fica aceso");
            app.audioPanel.volume.setValue(50);
            check(Double.valueOf(0.5).equals(app.project.clip(cid).volume), "régua de volume em 50 % grava 0.5 no trecho " + cid);
            app.audioPanel.mute.fire();
            boolean muted = Double.valueOf(0.0).equals(app.project.clip(cid).volume);
            app.audioPanel.mute.fire();
            check(muted && Double.valueOf(0.5).equals(app.project.clip(cid).volume), "mudo zera e o 2º clique volta para 50 %");
            shot("prova-painel-audio.png");
            press(KeyCode.Z, "ctrl"); press(KeyCode.Z, "ctrl"); press(KeyCode.Z, "ctrl");
            check(java.util.Objects.equals(volStart, app.project.clip(cid).volume), "Ctrl+Z 3× volta o volume de antes");

            // tocar no meio da linha da timeline, com voltar/avançar 5 s dos lados
            javafx.scene.layout.Region transport = (javafx.scene.layout.Region) app.playButton.getParent();
            javafx.scene.layout.Region head = (javafx.scene.layout.Region) transport.getParent();
            double tc = transport.localToScene(transport.getWidth() / 2, 0).getX(), hc = head.localToScene(head.getWidth() / 2, 0).getX();
            check(Math.abs(tc - hc) < 40, "tocar/pausar no meio da linha (" + Math.round(tc - hc) + " px do centro)");
            long tot = new Timeline(app.project).mainTotalMs();
            app.player.seek(Math.min(6000, tot - 100));
            long p0 = app.player.positionMs();
            app.back5.fire();
            long p1 = app.player.positionMs();
            app.fwd5.fire();
            check(p1 == Math.max(0, p0 - 5000) && Math.abs(app.player.positionMs() - Math.min(tot, p1 + 5000)) <= 50,
                    "voltar 5 s e avançar 5 s (" + Main.fmt(p0) + " → " + Main.fmt(p1) + " → " + Main.fmt(app.player.positionMs()) + ")");
            // faixas mais altas: régua/atalho dobra a altura e a timeline cresce para caber
            TimelineView tv = app.timelineView;
            double wasScale = tv.rowScale(), h0 = tv.getHeight();
            tv.setRowScale(1.0);
            double normal = tv.mainRowHeightForTest();
            tv.setRowScale(2.0);
            tv.zoom(4); // com zoom aparece a barra de rolagem (trilho visível desde o começo dos trechos)
            after(700, () -> {
                check(tv.mainRowHeightForTest() >= normal * 1.9 && app.rowHeight.getValue() == 2.0,
                        "faixas no dobro da altura (" + Math.round(normal) + " → " + Math.round(tv.mainRowHeightForTest()) + " px, régua " + app.rowHeight.getValue() + ")");
                check(tv.getHeight() >= h0, "a timeline não encolheu (" + Math.round(h0) + " → " + Math.round(tv.getHeight()) + " px)");
                shot("visual-faixas-altas.png");
                after(400, () -> {
                    tv.setRowScale(wasScale);
                    tv.fit();
                    phaseH();
                });
            });
        });
    }

    private javafx.scene.paint.Paint background() {
        javafx.scene.layout.Region r = (javafx.scene.layout.Region) app.stage.getScene().getRoot();
        r.applyCss();
        return r.getBackground() == null ? javafx.scene.paint.Color.TRANSPARENT : r.getBackground().getFills().get(0).getFill();
    }

    // ---------------- H: menu inicial e mídia de outra pasta/disco

    private void phaseH() {
        line("");
        line("H) MENU INICIAL e MÍDIA DE OUTRA PASTA");
        Path original = work.resolve(source.getFileName());
        Path newProject;
        Path outsideClip;
        try {
            Path folder = work.resolve("projetos-teste");
            Files.createDirectories(folder);
            app.projectsFolderOverride = folder;
            newProject = com.emgn.newzeditor.io.ProjectStore.create(folder, "Projeto do autoteste");
            Path outside = Files.createTempDirectory("newz-fora-");
            outsideClip = outside.resolve("clipe de fora.mp4");
            Files.copy(source.getParent().resolve("midia/clipe-teste.mp4"), outsideClip);
            line("   Mídia de fora: " + outsideClip.getRoot() + "… (projeto em " + folder.getRoot() + "…)");
        } catch (IOException e) {
            finish("não consegui preparar a fase H: " + e.getMessage());
            return;
        }
        app.dirty = false;
        app.showHome();
        after(1500, () -> {
            check(app.shell.getChildren().contains(app.home), "o menu inicial aparece");
            check(app.home.cardCount() >= 1, "o projeto novo aparece como cartão (" + app.home.cardCount() + ")");
            shot("prova-inicio.png");
            after(400, () -> app.open(newProject));
            after(1200, () -> {
                check(app.project != null && app.project.clips.isEmpty() && app.problems.stream().noneMatch(com.emgn.newzeditor.model.Problem::isError), "projeto vazio abre sem erro");
                app.addMediaFiles(List.of(outsideClip));
                after(2500, () -> {
                    Project p = app.project;
                    boolean ok = p.media.size() == 1 && "midia/clipe de fora.mp4".equals(p.media.get(0).path);
                    check(ok, "mídia de outro disco foi copiada para midia/ (" + (p.media.isEmpty() ? "nada" : p.media.get(0).path) + ")");
                    check(Files.isRegularFile(newProject.getParent().resolve("midia/clipe de fora.mp4")), "a cópia existe na pasta do projeto");
                    check(Files.isRegularFile(outsideClip), "o arquivo original continua onde estava");
                    check(p.clips.size() == 1 && p.clips.get(0).sourceOutMs == 12000, "virou um trecho inteiro de 12 s na timeline");
                    check(app.save(), "salvou o projeto novo");
                    shot("prova-midia-de-fora.png");
                    try { Files.deleteIfExists(outsideClip); Files.deleteIfExists(outsideClip.getParent()); } catch (IOException ignored) { }
                    after(400, () -> {
                        app.projectsFolderOverride = null;
                        app.open(original);
                        after(1200, this::phaseD);
                    });
                });
            });
        });
    }

    // ---------------- D: exportar MP4 pela janela

    private void phaseD() {
        line("");
        line("D) EXPORTAR MP4 (pela janela de exportação)");
        Path out = work.resolve("exportado").resolve("autoteste.mp4");
        long expected = new Timeline(app.project).mainTotalMs();
        ExportDialog.export(app, out, err -> {
            check(err == null, "exportou sem erro" + (err == null ? "" : ": " + err));
            if (err == null) {
                long got = com.emgn.newzeditor.io.MediaProbe.ffprobe().durationMs(out).orElse(-1);
                line("   MP4: " + got + " ms; montagem na prévia: " + expected + " ms");
                check(Math.abs(got - expected) <= 50, "a duração do MP4 é igual à da prévia");
            }
            after(300, () -> {
                shotOf(app.exportStage, "prova-exportar.png");
                after(500, () -> { app.exportStage.close(); finish(null); });
            });
        });
    }

    // ---------------- I: janela em outro idioma

    private void phaseIdioma() {
        String code = com.emgn.newzeditor.Idioma.code();
        line("");
        line("I) IDIOMA: " + code);
        java.util.Set<String> texts = new java.util.HashSet<>();
        collectTexts(app.stage.getScene().getRoot(), texts);
        String clips = com.emgn.newzeditor.Idioma.t("Trechos");
        check(!clips.equals("Trechos"), "o idioma tem tradução (Trechos → " + clips + ")");
        check(texts.contains(clips), "a janela mostra \"" + clips + "\" (barra da direita)");
        check(!texts.contains("Trechos") && !texts.contains("Legendas"), "não sobrou \"Trechos\" nem \"Legendas\" em português na janela");
        shot("idioma-" + code + "-janela.png");
        app.showSettings();
        after(600, () -> {
            check(app.tabs.getSelectionModel().getSelectedIndex() == EditorApp.SETTINGS_TAB, "o ícone de configurações abre a aba Configurações");
            check(app.settings.language.getValue() != null, "a caixa de idioma mostra o idioma escolhido");
            shot("idioma-" + code + "-configuracoes.png");
            // "Reabrir agora": o comando montado abre o editor? Roda o mesmo comando com "validar" (sem janela)
            List<String> cmd = SettingsPanel.javaCommand(List.of("validar", work.resolve(source.getFileName()).toString()));
            String all = String.join(" ", cmd);
            check(all.contains("javafx"), "o comando de reabrir leva o JavaFX junto");
            try {
                Process pr = new ProcessBuilder(cmd).redirectErrorStream(true).start();
                String out = new String(pr.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                boolean done = pr.waitFor(60, java.util.concurrent.TimeUnit.SECONDS);
                check(done && pr.exitValue() == 0 && out.contains("OK"), "o comando de reabrir roda o editor (validar saiu " + (done ? pr.exitValue() : "sem terminar") + ")");
            } catch (Exception e) {
                fail("o comando de reabrir não rodou: " + e.getMessage());
            }
            after(800, () -> finish(null));
        });
    }

    private static void collectTexts(javafx.scene.Node n, java.util.Set<String> out) {
        if (n instanceof javafx.scene.control.Labeled l && l.getText() != null) out.add(l.getText());
        if (n instanceof javafx.scene.Parent p) for (javafx.scene.Node c : p.getChildrenUnmodifiable()) collectTexts(c, out);
    }

    // ---------------- utilidades

    private void finish(String fatal) {
        if (fatal != null) fail(fatal);
        line("");
        line(failures == 0 ? "RESULTADO: PASSOU" : "RESULTADO: FALHOU (" + failures + " item(ns))");
        try {
            Files.writeString(outDir.resolve(com.emgn.newzeditor.Idioma.code().equals("pt") ? "autoteste-resultado.txt" : "autoteste-resultado-" + com.emgn.newzeditor.Idioma.code() + ".txt"), String.join(System.lineSeparator(), report) + System.lineSeparator(), StandardCharsets.UTF_8);
        } catch (IOException ignored) { }
        java.io.PrintStream out = new java.io.PrintStream(System.out, true, StandardCharsets.UTF_8);
        report.forEach(out::println);
        running = false;
        app.shutdown();
        int code = failures == 0 ? 0 : 1;
        Platform.exit();
        System.exit(code);
    }

    private void check(boolean ok, String what) {
        line("   [" + (ok ? "OK" : "FALHOU") + "] " + what);
        if (!ok) failures++;
    }

    private void fail(String what) { check(false, what); }

    private void line(String s) { report.add(s); }

    /** Próximo passo depois de ms. Um erro no passo encerra o autoteste com o motivo (em vez de ficar parado para sempre). */
    private void after(long ms, Runnable r) {
        PauseTransition t = new PauseTransition(Duration.millis(ms));
        t.setOnFinished(e -> {
            try {
                r.run();
            } catch (Throwable ex) {
                java.io.StringWriter sw = new java.io.StringWriter();
                ex.printStackTrace(new java.io.PrintWriter(sw));
                String[] st = sw.toString().split("\\R");
                line("   erro: " + String.join(" | ", java.util.Arrays.copyOf(st, Math.min(6, st.length))));
                finish("o autoteste parou com um erro inesperado");
            }
        });
        t.play();
    }

    private void shot(String name) { shotOf(app.stage, name); }


    private void shotOf(javafx.stage.Stage st, String name) {
        Platform.runLater(() -> {
            try {
                WritableImage img = st.getScene().snapshot(null);
                int w = (int) img.getWidth(), h = (int) img.getHeight();
                BufferedImage bi = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
                PixelReader r = img.getPixelReader();
                for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) bi.setRGB(x, y, r.getArgb(x, y));
                ImageIO.write(bi, "png", outDir.resolve(name).toFile());
                line("   (print salvo: testes/" + name + ")");
            } catch (IOException | RuntimeException e) {
                line("   (não consegui salvar o print " + name + ": " + e.getMessage() + ")");
            }
        });
    }

    private static void copyDir(Path from, Path to) throws IOException {
        if (Files.exists(to)) {
            try (Stream<Path> s = Files.walk(to)) {
                for (Path p : s.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        try (Stream<Path> s = Files.walk(from)) {
            for (Path p : s.toList()) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) Files.createDirectories(target);
                else Files.copy(p, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }
}
