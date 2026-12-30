package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.Main;
import com.emgn.newzeditor.io.Models;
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
 * <p>
 * É dividido em <b>partes</b> ({@link #PARTS}): cada uma começa com a cópia limpa e pode rodar sozinha
 * ({@code autoteste projeto --partes=desfoque,visual}). Sem {@code --partes}, roda todas. O tempo de cada uma sai no fim.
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

    /** As partes, na ordem em que rodam. */
    static final List<String> PARTS = List.of("tocar", "ia", "marcadores", "som", "posicao", "desfoque", "visual", "telacheia", "velocidade",
            "faixas", "montar", "tamanho", "camadas", "biblioteca", "varios", "blocos", "diferente", "cores", "zoom", "fala", "modelos", "texto", "audios", "projeto", "espaco", "exportar", "janelas", "telapequena");
    /** Pedidas em --partes= (vazio = todas). */
    static List<String> only = List.of();
    private final java.util.ArrayDeque<String> todo = new java.util.ArrayDeque<>();
    private final List<String> times = new ArrayList<>();
    private String part;
    private long partNanos;

    /** Fecha a parte atual e começa a próxima com o projeto limpo; sem mais nenhuma, termina. */
    private void nextPart() {
        if (part != null) times.add(String.format(java.util.Locale.ROOT, "%s %.0f s", part, (System.nanoTime() - partNanos) / 1e9));
        part = todo.poll();
        partNanos = System.nanoTime();
        if (part == null) { line(""); line("TEMPO DE CADA PARTE: " + String.join(" · ", times)); finish(null); return; }
        app.player.pause();
        app.player.setTickListener(null);
        try {
            Files.copy(source, work.resolve(source.getFileName()), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) { finish("não consegui voltar a cópia ao começo: " + e.getMessage()); return; }
        app.dirty = false;
        app.open(work.resolve(source.getFileName()));
        after(1200, startOf(part));
    }

    private Runnable startOf(String p) {
        return switch (p) {
            case "tocar" -> this::phaseA;
            case "ia" -> this::phaseClaude;
            case "marcadores" -> this::phaseMarkers;
            case "som" -> this::phaseFrozen;
            case "posicao" -> this::phasePosition;
            case "desfoque" -> () -> blurRegionTest(() -> blurStretchTest(this::nextPart));
            case "visual" -> () -> lookTest(this::phaseE);
            case "telacheia" -> this::phaseFullScreen;
            case "velocidade" -> this::phaseSpeed;
            case "faixas" -> this::phaseF;
            case "montar" -> this::assembleTest;
            case "tamanho" -> this::sizeTest;
            case "camadas" -> () -> layersTest(this::nextPart);
            case "biblioteca" -> () -> { testMusic(); namesTest(); linkedFoldersTest(() -> libraryDropTest(() -> gifTest(() -> previewBeforeTest(this::nextPart)))); };
            case "varios" -> this::manyFilesTest;
            case "blocos" -> () -> blocksTest(() -> shiftVolumeTest(this::nextPart));
            case "diferente" -> this::differentTest;
            case "cores" -> this::videoColorTest;
            case "zoom" -> this::zoomTest;
            case "fala" -> this::duckTest;
            case "modelos" -> () -> modelsTest(this::nextPart);
            case "texto" -> () -> textTrackTest(() -> textPreviewTest(this::nextPart));
            case "audios" -> this::splitAudioTest;
            case "projeto" -> this::phaseH;
            case "espaco" -> this::spaceTest;
            case "exportar" -> this::phaseD;
            case "janelas" -> () -> readableTest(0, app.theme.look(), app.theme.dark());
            case "telapequena" -> () -> smallScreenTest(this::nextPart);
            default -> throw new IllegalArgumentException(p);
        };
    }

    /** Autoteste quieto (NEWZ_AUTOTESTE_QUIETO=1): fora da tela e sem som, e o seu mouse não mexe no teste. */
    static final boolean HIDDEN = System.getenv("NEWZ_AUTOTESTE_QUIETO") != null;
    private static final double AWAY = -20000;

    /** Toda janela que abrir (o editor, tela cheia, avisos, menus, dicas) nasce fora da tela e não sai de lá. */
    static void keepWindowsAway() {
        javafx.collections.ListChangeListener<javafx.stage.Window> each = c -> { while (c.next()) c.getAddedSubList().forEach(AutoTest::sendAway); };
        javafx.stage.Window.getWindows().addListener(each);
        javafx.stage.Window.getWindows().forEach(AutoTest::sendAway);
    }

    private static void sendAway(javafx.stage.Window w) {
        if (w.getProperties().putIfAbsent("newz.fora", true) == null) {
            if (w instanceof javafx.stage.PopupWindow p) p.setAutoFix(false); // senão o menu volta sozinho para dentro da tela
            w.xProperty().addListener((o, a, b) -> { if (b.doubleValue() > AWAY / 2) w.setX(AWAY); });
        }
        if (!(w.getX() < AWAY / 2)) w.setX(AWAY);
    }

    AutoTest(EditorApp app, Path project, Path outDir) {
        this.app = app;
        this.source = project.toAbsolutePath();
        this.outDir = outDir.toAbsolutePath();
    }

    void start() {
        running = true;
        EditorApp.autoTestAudioFollows = true; // a escolha do usuário não muda o teste
        // mesmas condições em toda execução: faixas na altura normal e janela maximizada (sem gravar nas suas preferências)
        app.timelineView.setRowScale(1.0);
        app.chrome.setMaximized(true);
        com.emgn.newzeditor.io.WorkFolder.useForTest(null); // a pasta de trabalho que você escolheu não entra no teste
        try {
            Files.createDirectories(outDir);
            work = outDir.resolve("autoteste-trabalho");
            copyDir(source.getParent(), work);
            // pastas vinculadas: um arquivo só do teste (o seu pastas-vinculadas.json não é lido nem mudado)
            app.folders.linked.useFile(work.resolve(com.emgn.newzeditor.io.LinkedFolders.FILE));
            app.folders.refresh();
            app.savedColors.useFile(work.resolve(com.emgn.newzeditor.io.SavedColors.FILE));
            app.colorPanel.refreshSaved();
            // modelos: uma pasta só do teste (a sua pasta modelos/ não é lida nem mudada)
            Path models = outDir.resolve("autoteste-modelos");
            deleteTree(models);
            app.modelBrowser.models.useDir(models);
            app.modelBrowser.refresh();
        } catch (IOException e) {
            finish("não consegui preparar a cópia: " + e.getMessage());
            return;
        }
        line("NewzEditor — autoteste da prova (" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")) + ")");
        line("Projeto original: " + source);
        line("Cópia de trabalho: " + work);
        app.open(work.resolve(source.getFileName()));
        // outro idioma ("--idioma=en"): só confere a tradução e tira os prints (as outras fases conferem textos em português)
        // só a medida do arrasto tocando (para rodar numa cópia de um projeto de verdade): $env:NEWZ_AUTOTESTE_FASE="arrastar"
        if ("arrastar".equals(System.getenv("NEWZ_AUTOTESTE_FASE"))) { after(3000, () -> dragWhilePlayingTest(() -> finish(null))); return; }
        if ("cores".equals(System.getenv("NEWZ_AUTOTESTE_FASE"))) { after(3000, () -> colorPlayTest(() -> finish(null))); return; }
        if ("velocidade".equals(System.getenv("NEWZ_AUTOTESTE_FASE"))) { after(3000, () -> speedPlayTest(() -> finish(null))); return; }
        if ("desempenho".equals(System.getenv("NEWZ_AUTOTESTE_FASE"))) { after(Long.parseLong(System.getenv().getOrDefault("NEWZ_AUTOTESTE_ESPERA", "8000")), () -> perfTest(() -> finish(null))); return; }
        if ("fimdetrecho".equals(System.getenv("NEWZ_AUTOTESTE_FASE"))) { after(3000, () -> waitCopies(120, () -> endOfClipTest(() -> finish(null)))); return; }
        if ("congela".equals(System.getenv("NEWZ_AUTOTESTE_FASE"))) { after(4000, () -> waitCopies(240, () -> freezeTest(() -> finish(null)))); return; }
        if ("primeiravez".equals(System.getenv("NEWZ_AUTOTESTE_FASE"))) { after(1500, () -> firstPlayTest(() -> finish(null))); return; }
        if ("tocar".equals(System.getenv("NEWZ_AUTOTESTE_FASE"))) { after(Long.parseLong(System.getenv().getOrDefault("NEWZ_AUTOTESTE_ESPERA", "3000")), () -> playStallTest(() -> finish(null))); return; }
        if (!com.emgn.newzeditor.Idioma.code().equals("pt")) { after(1500, this::phaseIdioma); return; }
        for (String p : only) if (!PARTS.contains(p)) { finish("não existe a parte \"" + p + "\"; as partes são: " + String.join(", ", PARTS)); return; }
        for (String p : PARTS) if (only.isEmpty() || only.contains(p)) todo.add(p);
        nextPart();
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
            if (EditorApp.PREFS.getBoolean(com.emgn.newzeditor.io.PcVolume.PREF_ON, true)) check(app.pcVolume.lastOrder().startsWith("baixa "), "deu play: a música do PC abaixa (" + app.pcVolume.lastOrder() + ")");
            waitEnd(0);
        });
    }

    private void waitEnd(int waited) {
        if (app.player.isPlaying() && waited < 20000) { after(100, () -> waitEnd(waited + 100)); return; }
        long wallMs = (System.nanoTime() - playStartNanos) / 1_000_000;
        app.player.setTickListener(null);
        check(app.pcVolume.lastOrder().equals("volta"), "o vídeo parou: a música do PC volta");
        analyzePlayback(wallMs);
        after(300, () -> sharpTest(this::phaseB));
    }

    private void analyzePlayback(long wallMs) {
        Project p = app.project;
        Timeline tl = new Timeline(p);
        if (app.player.recoveries() > 0) line("   (leitor de quadros recomeçado " + app.player.recoveries() + " vez(es))");
        if (app.player.lastError() != null) fail("erro do player: " + app.player.lastError());
        line("   Leituras do relógio do player: " + ticks.size()
                + (app.player.ignoredReadings() > 0 ? " (" + app.player.ignoredReadings() + " leitura(s) errada(s) logo após o corte, ignorada(s); a última dizia " + app.player.lastIgnoredMs() + " ms no original)" : ""));
        check(ticks.size() > 100, "a prévia tocou (" + ticks.size() + " leituras)");
        if (app.player.standbyFixes() > 0)
            line("   (o player reserva saiu do lugar antes do corte e foi recolocado " + app.player.standbyFixes() + " vez(es))");
        check(jumpInjected && app.player.recoveries() > 0,
                "defeito imitado (o leitor de quadros para de mandar imagem 0,3 s depois do corte): a prévia percebeu e recomeçou a leitura");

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
            if (t.clipIndex() == 1 && t.sourceMs() >= p.clips.get(1).sourceInMs + 700 && t.sourceMs() < p.clips.get(1).sourceInMs + 1400) { // o relógio é o do som: a imagem alcança ele em menos de 1 s
                long err = t.sourceMs() - (p.clips.get(1).sourceInMs + (t.timelineMs() - tl.clipStartMs(1)));
                line("   Depois do pulo: timeline " + Main.fmt(t.timelineMs()) + " mostra o original " + Main.fmt(t.sourceMs())
                        + " (diferença " + err + " ms)");
                check(Math.abs(err) <= 250, "timeline e original batem depois do pulo e do defeito imitado (até 0,25 s: o relógio é o do som)");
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

    /** Parado, o visor mostra o quadro do arquivo original (nítido, no tamanho da tela); tocando, volta para a cópia leve. */
    private void sharpTest(Runnable then) {
        app.player.pause();
        app.player.seek(2000);
        long t0 = System.nanoTime();
        waitFor(() -> app.player.sharpForTest() > 0, t0, 10, ok -> {
            int px = (int) Math.round(app.mediaView.getLayoutBounds().getWidth() * app.stage.getOutputScaleX());
            check(ok && app.player.sharpForTest() >= Math.min(px, 1280) - 2,
                    String.format(java.util.Locale.ROOT, "parado, o visor mostra o quadro do original no tamanho da tela (%d px para %d px, em %.1f s)", app.player.sharpForTest(), px, (System.nanoTime() - t0) / 1e9));
            int asked = app.player.sharpAsksForTest();
            long normal = PreviewPlayer.sleepNanos;
            PreviewPlayer.sleepNanos = 300_000_000L; // na vida real são 2 minutos
            after(900, () -> {
                check(app.player.sharpAsksForTest() == asked, "parado no mesmo ponto, o quadro nítido é lido uma vez só");
                check(app.player.asleepForTest() && app.player.sharpForTest() > 0, "parado há um tempo, o ffmpeg da prévia é fechado e a imagem continua na tela");
                PreviewPlayer.sleepNanos = normal;
                app.player.play();
                long p0 = System.nanoTime();
                waitFor(() -> app.player.isPlaying() && !app.player.asleepForTest() && app.player.sharpForTest() == 0 && app.player.mediaMsForTest() > 2100
                        && Math.abs(app.player.lagForTest()) < 100, p0, 3, synced -> {
                    double took = (System.nanoTime() - p0) / 1e9;
                    after(400, () -> { // e continua junto
                        check(synced && Math.abs(app.player.lagForTest()) < 100, String.format(java.util.Locale.ROOT,
                                "tocar de novo segue normal dali (a imagem alcançou o som em %.1f s e ficou a %d ms dele)", took, app.player.lagForTest()));
                        app.player.pause();
                        then.run();
                    });
                });
            });
        });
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
            // ao vivo: o trecho mudado pisca, a agulha vai até ele e a prévia diz o que mudou
            String c2 = p.clips.get(1).id;
            check(app.timelineView.flashing().contains(c2) && app.timelineView.flashing().size() == 1,
                    "ao vivo: só o trecho mudado (" + c2 + ") pisca na timeline " + app.timelineView.flashing());
            check(app.player.positionMs() == new Timeline(p).clipStartMs(c2), "ao vivo: a agulha foi até o trecho mudado (" + Main.fmt(app.player.positionMs()) + ")");
            check(app.liveBanner.isVisible() && app.liveBanner.getText().contains(com.emgn.newzeditor.Idioma.t("A IA mudou: {0}", "").trim()), "ao vivo: a prévia mostra \"" + app.liveBanner.getText() + "\"");
            app.changeLog.getItems().stream().limit(6).forEach(s -> line("   | " + s.strip()));
            shot("prova-integracao.png");
            after(3200, this::nextPart);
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
            check(app.liveBanner.isVisible() && app.liveBanner.getText().contains("Cortando o começo do c1"), "ao vivo: a prévia mostra o que o Claude está fazendo");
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
                    check(!app.liveBanner.isVisible(), "terminou: a faixa da prévia some");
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
            double tall = app.stage.getHeight(), screen = javafx.stage.Screen.getPrimary().getBounds().getHeight();
            check(tall < screen, "maximizada, a janela não cobre a tela inteira: a barra de tarefas e as notificações aparecem (" + tall + " de " + screen + ")");
            app.chrome.setMaximized(false);
            check(grew && Math.abs(app.stage.getWidth() - w0) < 1, "maximizar e restaurar voltam ao mesmo tamanho");
            app.chrome.setMaximized(wasMax);
            // tudo cabe numa janela de 1280 px (sem cortar os lados nem o botão de fechar)
            javafx.scene.layout.BorderPane er = app.editorRoot;
            double minTop = er.getTop().minWidth(-1), minAll = er.minWidth(-1);
            check(minAll <= 1280, "a janela cabe em 1280 px (mínimo " + Math.round(minAll) + " px; barra de cima " + Math.round(minTop) + " px)");
            boolean whole = app.editorRoot.lookupAll(".menu-button").stream().filter(b -> b.isVisible() && b instanceof javafx.scene.control.MenuButton)
                    .allMatch(b -> ((javafx.scene.control.MenuButton) b).getWidth() >= ((javafx.scene.control.MenuButton) b).prefWidth(-1) - 1);
            check(whole, "nenhum botão com menu tem o nome cortado (\"Faixa\", \"Temas\")");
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
                        after(300, this::nextPart);
                    });
                });
            });
        });
    }

    // ---------------- Marcadores (pedidos para o Claude)

    private void phaseMarkers() {
        line("");
        line("MARCADORES");
        TimelineView tv = app.timelineView;
        String start = com.emgn.newzeditor.io.ProjectFile.toJson(app.project);
        int n0 = app.project.markers.size();
        app.addMarkerAtCursor();
        Project.Marker pm = app.project.markers.get(app.project.markers.size() - 1);
        check(app.project.markers.size() == n0 + 1 && pm.personal && !app.markerPanel.forAi.isSelected(),
                "a tecla do marcador marca na hora uma anotação sua, sem perguntar (\"" + pm.note + "\")");
        app.markerPanel.forAi.fire();
        check(!app.project.marker(pm.id).personal && com.emgn.newzeditor.io.ProjectFile.toJson(app.project).contains("\"note\""),
                "ligar \"Pedido para a IA\" transforma a anotação em pedido");
        app.undo();
        check(app.project.marker(pm.id).personal && com.emgn.newzeditor.io.ProjectFile.toJson(app.project).contains("\"personal\": true"), "Ctrl+Z volta a ser anotação (o JSON leva \"personal\": true)");
        app.undo();
        int before = app.project.markers.size();
        String k1 = app.addMarker(1000, "coloque um efeito aqui");
        String k2 = app.addMarker(3000, "rebaixe o som para virar meme");
        check(app.project.markers.size() == before + 2 && app.project.marker(k1).atMs == 1000 && !k1.equals(k2),
                "dois marcadores novos (" + k1 + " em 0:01, " + k2 + " em 0:03)");
        app.showDetails(EditorApp.MARKER_TAB);
        app.markerPanel.refresh();
        check(app.markerPanel.list.getItems().size() == before + 2, "o painel Marcadores lista os dois");
        after(300, () -> {
            double x = tv.markerXForTest(k2);
            check(x >= 0, "a bandeirinha do 2º marcador aparece na régua (x=" + Math.round(x) + ")");
            tv.dragMarkerForTest(x, x); // só um clique
            check(k2.equals(app.markerPanel.current()) && k2.equals(tv.selectedMarker)
                    && app.tabs.getSelectionModel().getSelectedIndex() == EditorApp.MARKER_TAB,
                    "clicar na bandeirinha escolhe o marcador e abre o painel");
            long target = 4000;
            double dx = 1000 * tv.pxPerMs();
            tv.dragMarkerForTest(x, x + dx);
            long at = app.project.marker(k2).atMs;
            check(Math.abs(at - target) <= 60, "arrastar a bandeirinha muda o instante (" + Main.fmt(at) + ")");
            app.undo();
            check(app.project.marker(k2).atMs == 3000, "Ctrl+Z volta o instante");
            app.markerPanel.select(k1);
            app.markerPanel.note.setText("coloque um efeito de zoom aqui");
            app.markerPanel.applyNote();
            check(app.project.marker(k1).note.equals("coloque um efeito de zoom aqui"), "o pedido é editado no painel");
            app.markerPanel.note.setText("   ");
            app.markerPanel.applyNote();
            check(app.project.marker(k1).note.equals("coloque um efeito de zoom aqui"), "pedido vazio é recusado");
            app.markerPanel.done.setSelected(false);
            app.markerPanel.done.fire(); // fire troca para marcado e avisa o painel
            check(app.project.marker(k1).done, "\"Feito\" marca o marcador como feito (bandeirinha verde)");
            String desc = Main.describe(app.project);
            check(desc.contains("MARCADORES") && desc.contains("PENDENTE") && desc.contains("rebaixe o som"),
                    "o validar mostra os marcadores pendentes");
            after(300, () -> {
                shot("prova-marcadores.png");
                after(800, () -> {
                app.removeMarker(k2);
                check(app.project.marker(k2) == null, "Apagar marcador tira da lista");
                for (int i = 0; i < 20 && !com.emgn.newzeditor.io.ProjectFile.toJson(app.project).equals(start); i++) app.undo();
                check(com.emgn.newzeditor.io.ProjectFile.toJson(app.project).equals(start), "desfazer tudo tira os marcadores");
                app.dirty = false;
                after(300, this::nextPart);
                });
            });
        });
    }

    // ---------------- Imagem da prévia congelada (o vídeo anda, a imagem não)

    private void phaseFrozen() {
        line("");
        line("IMAGEM CONGELADA");
        app.player.seek(500);
        after(1200, () -> {
            int rev0 = app.player.videoRevives();
            app.player.play();
            after(1000, () -> {
                app.player.injectFrozenViewForTest();
                line("   imitei o defeito em " + Main.fmt(app.player.positionMs()) + ": " + app.player.currentForTest());
                after(2600, () -> {
                    String now = app.player.currentForTest();
                    app.player.pause();
                    line("   depois: " + now);
                    check(app.player.videoRevives() > rev0, "a prévia percebe a imagem parada com o vídeo andando e troca o player");
                    check(!now.contains("VIEW MOSTRA OUTRO"), "a prévia volta a mostrar o player que está tocando");
                    after(300, this::phaseSound);
                });
            });
        });
    }

    // ---------------- Motor de som (um misturador, um relógio)

    private void phaseSound() {
        line("");
        line("MOTOR DE SOM (UM RELÓGIO SÓ)");
        line("   placa de som: " + (app.audio.hasOutput() ? "sim" : "não (relógio do computador)") + "; trechos que soam: " + app.audio.voiceCount());
        waitSound(System.nanoTime());
    }

    private void waitSound(long t0) {
        double s = (System.nanoTime() - t0) / 1e9;
        if (app.audio.pendingCount() > 0 && s < 60) { after(250, () -> waitSound(t0)); return; }
        check(app.audio.pendingCount() == 0, String.format(java.util.Locale.ROOT, "os sons do projeto ficam prontos para a prévia (%.1f s)", s));
        app.player.pause();
        app.player.seek(500);
        app.player.play();
        List<String> lags = new ArrayList<>();
        long[] last = { -1 };
        int[] back = { 0 };
        long w0 = System.nanoTime();
        long p0 = app.player.positionMs();
        long[] began = { 0, 0 }; // quando a agulha saiu do lugar, e onde
        javafx.animation.AnimationTimer watch = new javafx.animation.AnimationTimer() {
            @Override public void handle(long now) {
                long p = app.audio.positionMs();
                if (lags.size() < 400) lags.add(app.player.lagForTest() + "@" + String.format(java.util.Locale.ROOT, "%.2f", app.player.rateForTest()));
                if (last[0] >= 0 && p < last[0]) back[0]++;
                last[0] = p;
                if (began[0] == 0 && app.player.positionMs() > p0 + 5) { began[0] = System.nanoTime(); began[1] = app.player.positionMs(); }
            }
        };
        watch.start();
        after(2000, () -> {
            watch.stop();
            double wall = (System.nanoTime() - w0) / 1e6;
            long moved = app.player.positionMs() - p0;
            app.player.pause();
            StringBuilder lg = new StringBuilder();
            for (int k = 0; k < lags.size(); k += Math.max(1, lags.size() / 16)) lg.append(" ").append(lags.get(k));
            line("   atraso da imagem (ms) e ritmo do vídeo ao longo de 2 s:" + lg);
            line(String.format(java.util.Locale.ROOT, "   em %.0f ms de relógio a agulha andou %d ms; voltas para trás: %d; imagem recolocada: %d", wall, moved, back[0], app.player.videoResyncs()));
            // a partida depende de quanto o PC demora para abrir o vídeo; o ritmo, não
            double start = began[0] == 0 ? wall : (began[0] - w0) / 1e6, playing = wall - start;
            long played = began[0] == 0 ? 0 : p0 + moved - began[1];
            check(back[0] == 0, "o relógio do som nunca volta para trás tocando");
            check(start < 1500, String.format(java.util.Locale.ROOT, "o play começa logo (%.0f ms)", start));
            check(playing > 400 && Math.abs(played - playing) < 100,
                    String.format(java.util.Locale.ROOT, "a agulha anda no ritmo do relógio (%d ms de vídeo em %.0f ms)", played, playing));
            after(300, this::phaseFade);
        });
    }

    // ---------------- Fade do som (v7)

    private void phaseFade() {
        line("");
        line("FADE (ABA FADE)");
        String start = ProjectFile.toJson(app.project);
        String c1 = app.project.clips.get(0).id;
        app.selectClip(c1);
        app.showDetails(EditorApp.FADE_TAB);
        after(300, () -> {
            app.fadePanel.fadeIn.setValue(1.5); // régua "Fade de entrada" da aba Fade: 1,5 s
            Project.Clip c = app.project.clip(c1);
            check(c.fadeInMs != null && c.fadeInMs == 1500, "a régua Fade de entrada da aba Fade põe 1,5 s de fade no " + c1);
            String json = ProjectFile.toJson(app.project);
            check(json.contains("\"fadeInMs\": 1500") && json.contains("\"formatVersion\": " + Project.FORMAT_VERSION),
                    "o JSON guarda o fade (v" + Project.FORMAT_VERSION + ")");
            app.player.seek(new Timeline(app.project).clipStartMs(c1) + 150);
            app.player.play();
            after(250, () -> {
                double low = app.player.volumeForTest();
                double lowImg = app.player.imageOpacityForTest();
                after(1700, () -> {
                    double full = app.player.volumeForTest();
                    double fullImg = app.player.imageOpacityForTest();
                    app.player.pause();
                    line(String.format(java.util.Locale.ROOT, "   volume da prévia no começo do fade: %.2f; depois dele: %.2f", low, full));
                    check(low >= 0 && low < 0.5 && full > 0.9, "a prévia toca baixo no começo do fade e cheio depois");
                    line(String.format(java.util.Locale.ROOT, "   imagem da prévia no começo do fade: %.2f; depois dele: %.2f", lowImg, fullImg));
                    check(lowImg < 0.5 && fullImg > 0.99, "a imagem vem do preto no começo do fade e fica inteira depois");
                    Project.Clip tx = TextRenderer.newTextClip("tx-fade", 0, 2000, "oi");
                    check(tx.fadeIn() == 300 && tx.animIn == null && TextRenderer.state(tx, 0, 2000).alpha() < 0.01
                            && Math.abs(TextRenderer.state(tx, 150, 2000).alpha() - 0.5) < 0.01 && TextRenderer.state(tx, 1000, 2000).alpha() > 0.99,
                            "texto novo entra com fade de 0,3 s da aba Fade (meio do fade = meia transparência)");
                    check(!TextPanel.TYPES.contains("fade"), "o painel Texto não tem mais o Esmaecer");
                    app.player.seek(new Timeline(app.project).clipStartMs(c1) + 500);
                    after(500, () -> {
                        shot("prova-fade.png");
                        app.timelineView.requestFocus();
                        press(KeyCode.Z, "ctrl");
                        check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z tira o fade");
                        // botões Música e Por cima: a biblioteca filtrada (só sons / só vídeos e imagens)
                        app.libraryMode(Project.TrackKind.AUDIO);
                        boolean onlySound = app.mediaList.getItems().stream().allMatch(id -> EditorApp.isAudioOnly(app.project.media(id).path));
                        app.libraryMode(Project.TrackKind.VIDEO);
                        boolean onlyVisual = !app.mediaList.getItems().isEmpty()
                                && app.mediaList.getItems().stream().noneMatch(id -> EditorApp.isAudioOnly(app.project.media(id).path));
                        app.libraryMode(null);
                        check(onlySound && onlyVisual && app.mediaList.getItems().size() == app.project.media.size() && app.libKind == null,
                                "Música mostra só sons, Por cima só vídeos e imagens, e Mídia volta a mostrar tudo");
                        after(300, this::nextPart);
                    });
                });
            });
        });
    }

    // ---------------- Posição e tamanho (v8)

    private void phasePosition() {
        line("");
        line("POSIÇÃO E TAMANHO (v8)");
        String start = ProjectFile.toJson(app.project);
        String c1 = app.project.clips.get(0).id;
        app.player.pause();
        app.player.seek(new Timeline(app.project).clipStartMs(c1) + 500);
        app.selectClip(c1);
        app.showDetails(EditorApp.POSITION_TAB);
        after(600, () -> {
            check(app.handles.shownForTest(), "as alças aparecem em volta do vídeo escolhido");
            app.positionPanel.size.setValue(50); // régua Tamanho: 50 %
            Project.Clip c = app.project.clip(c1);
            check(c.transform != null && Math.abs(c.transform.scale - 0.5) < 1e-6, "a régua Tamanho põe 50% no " + c1);
            String json = ProjectFile.toJson(app.project);
            check(json.contains("\"transform\"") && json.contains("\"formatVersion\": " + Project.FORMAT_VERSION), "o JSON guarda a posição (v" + Project.FORMAT_VERSION + ")");
            check(Math.abs(app.mediaView.getScaleX() - 0.5) < 1e-6, "a prévia mostra o vídeo com metade do tamanho");
            // alça: arrastar por dentro 10 % do quadro para a direita
            javafx.geometry.Point2D ctr = app.handles.centerForTest();
            Project.Transform moved = app.handles.dragForTest("MOVE", ctr, ctr.add(app.frame.width() * 0.1, 0));
            check(Math.abs(moved.x - 0.6) < 0.01 && Math.abs(moved.y - 0.5) < 0.01, "arrastar a imagem 10% para a direita põe x em 0,6 (veio " + moved.x + ")");
            app.setClipTransform(c1, moved);
            after(300, () -> {
                double shift = app.mediaView.getTranslateX() / app.frame.width();
                check(Math.abs(shift - 0.1) < 0.01, "a prévia andou junto (10% do quadro)");
                javafx.geometry.Point2D mid = app.handles.centerForTest(), corner = app.handles.cornerForTest(2);
                Project.Transform big = app.handles.dragForTest("SCALE", corner, mid.add(corner.subtract(mid).multiply(2)));
                check(Math.abs(big.scale - 1.0) < 0.02, "puxar o canto para o dobro da distância dobra o tamanho (" + big.scale + ")");
                javafx.geometry.Point2D knob = app.handles.rotatorForTest();
                Project.Transform turned = app.handles.dragForTest("ROTATE", knob, mid.add(knob.distance(mid), 0));
                check(Math.abs(turned.rotation - 90) < 0.5, "levar a bolinha de cima para a direita gira 90° (" + turned.rotation + ")");
                app.positionPanel.flipV.fire();
                check(app.project.clip(c1).tf().flipV && app.mediaView.getScaleY() < 0, "De cabeça para baixo vira a imagem na prévia");
                String clicked = app.visualClipAt(app.mediaView.localToScene(app.mediaView.getLayoutBounds().getCenterX(), app.mediaView.getLayoutBounds().getCenterY()).getX(),
                        app.mediaView.localToScene(app.mediaView.getLayoutBounds().getCenterX(), app.mediaView.getLayoutBounds().getCenterY()).getY());
                check(c1.equals(clicked), "clicar na imagem da prévia acha o trecho dela");
                // perspectiva (v9): puxar o canto de cima à direita para baixo = "de lado"
                app.positionPanel.cornerPerspective.fire();
                after(300, () -> {
                    javafx.geometry.Point2D tr = app.handles.cornerForTest(1), br = app.handles.cornerForTest(2);
                    Project.Transform side = app.handles.dragForTest("CORNER1", tr, tr.add(br.subtract(tr).multiply(0.15)));
                    check(side.hasCorners() && Math.abs(side.cy(1) - 0.15) < 0.02 && Math.abs(side.cy(2) - 0.85) < 0.02 && side.cy(0) == 0,
                            "Perspectiva: puxar o canto de cima à direita para baixo deixa a imagem de lado (" + side + ")");
                    app.setClipTransform(c1, side);
                    check(app.mediaView.getEffect() instanceof javafx.scene.effect.PerspectiveTransform, "a prévia mostra a perspectiva");
                    check(ProjectFile.toJson(app.project).contains("\"corners\""), "o JSON guarda os cantos (v" + Project.FORMAT_VERSION + ")");
                    app.positionPanel.cornerSize.fire();
                after(300, () -> {
                    shot("prova-posicao.png");
                    after(400, () -> {
                        app.timelineView.requestFocus();
                        press(KeyCode.Z, "ctrl");
                        press(KeyCode.Z, "ctrl");
                        press(KeyCode.Z, "ctrl");
                        press(KeyCode.Z, "ctrl");
                        check(ProjectFile.toJson(app.project).equals(start), "4 × Ctrl+Z voltam a imagem ao normal");
                        check(app.mediaView.getEffect() == null, "sem distorção, a prévia fica sem efeito");
                        after(400, () -> {
                            double off = app.handles.offsetForTest();
                            check(off >= 0 && off < 3, String.format(java.util.Locale.ROOT, "depois do Ctrl+Z as alças voltam para cima da imagem (%.1f px fora)", off));
                            // a janela muda de tamanho com a agulha parada: as alças vão junto
                            double w0 = app.stage.getWidth();
                            app.stage.setWidth(w0 - 160);
                            after(500, () -> {
                                double off2 = app.handles.offsetForTest();
                                check(off2 >= 0 && off2 < 3, String.format(java.util.Locale.ROOT, "a janela muda de tamanho e as alças acompanham a imagem (%.1f px fora)", off2));
                                app.stage.setWidth(w0);
                                after(400, () -> squashTest(c1, start));
                            });
                        });
                    });
                });
                });
            });
        });
    }

    /** Distorcer na própria foto: puxar um lado achata ou estica (sem cortar), e a barrinha troca o que os cantos fazem. */
    private void squashTest(String c1, String start) {
        app.handles.barAlways = true;
        app.selectClip(c1);
        app.positionPanel.size.setValue(60);
        after(400, () -> {
            TransformHandles h = app.handles;
            javafx.geometry.Point2D top = h.sideForTest(0), bottom = h.sideForTest(2), left = h.sideForTest(3), right = h.sideForTest(1);
            Project.Transform low = h.dragForTest("SIDE0", top, top.add(bottom.subtract(top).multiply(0.3)));
            check(low.hasCorners() && !low.hasCrop() && Math.abs(low.cy(0) - 0.3) < 0.01 && low.cy(0) == low.cy(1) && low.cy(2) == 1 && low.cx(0) == 0 && low.cx(1) == 1,
                    "puxar o lado de cima para baixo achata a foto 30%, sem cortar (" + java.util.Arrays.toString(low.corners) + ")");
            Project.Transform wide = h.dragForTest("SIDE1", right, right.add(right.subtract(left).multiply(0.5)));
            check(wide.hasCorners() && Math.abs(wide.cx(1) - 1.5) < 0.01 && Math.abs(wide.cx(2) - 1.5) < 0.01 && wide.cx(0) == 0, "puxar o lado direito para fora estica 50% (" + wide.cx(1) + ")");
            Project.Transform thin = h.dragForTest("SIDE0", top, top.add(bottom.subtract(top).multiply(1.8)));
            check(thin.cy(3) - thin.cy(0) >= 0.049 && Project.Transform.cornersOk(thin.corners), "passar do outro lado não vira a foto do avesso (sobra " + Math.round((thin.cy(3) - thin.cy(0)) * 100) + "%)");
            app.setClipTransform(c1, low);
            after(300, () -> {
                check(app.mediaView.getEffect() instanceof javafx.scene.effect.PerspectiveTransform, "a prévia mostra a foto achatada");
                javafx.geometry.Bounds b = h.barForTest().getBoundsInParent();
                check(h.barForTest().isVisible() && b.getMinX() >= 0 && b.getMinY() >= 0 && b.getMaxX() <= h.pane.getWidth() && b.getMaxY() <= h.pane.getHeight(),
                        "a barrinha aparece inteira perto da foto (" + Math.round(b.getMinX()) + "," + Math.round(b.getMinY()) + ")");
                h.barModeForTest(TransformHandles.CornerMode.FREE).fire();
                check(h.cornerMode() == TransformHandles.CornerMode.FREE && app.positionPanel.cornerFree.isSelected(), "Distorcer na barrinha liga também no painel Posição");
                shot("prova-distorcer.png");
                after(400, () -> {
                    h.undistortForTest().fire();
                    check(!app.project.clip(c1).tf().hasCorners() && app.project.clip(c1).tf().scale == 0.6, "Tirar distorção volta a foto, e o tamanho fica");
                    Adjust.resetOf(app.positionPanel.size).fire();
                    check(app.project.clip(c1).transform == null, "o ↺ do Tamanho volta só ele para 100%");
                    app.positionPanel.cornerSize.fire();
                    check(h.cornerMode() == TransformHandles.CornerMode.SIZE && h.barModeForTest(TransformHandles.CornerMode.SIZE).isSelected(), "o painel também muda a barrinha");
                    h.barAlways = false;
                    for (int i = 0; i < 6 && !ProjectFile.toJson(app.project).equals(start); i++) app.undo();
                    check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z volta tudo");
                    after(200, this::nextPart);
                });
            });
        });
    }

    // ---------------------------------------------------------------- v15: cor do vídeo todo, zoom e abaixar na fala

    /** O quanto a imagem da prévia tem de cor (0 = cinza), na média. */
    private double colorOnScreen() {
        WritableImage img = app.frame.node().snapshot(null, null);
        javafx.scene.image.PixelReader r = img.getPixelReader();
        double sum = 0; int n = 0;
        for (int y = 4; y < img.getHeight() - 4; y += 7) for (int x = 4; x < img.getWidth() - 4; x += 7) { sum += r.getColor(x, y).getSaturation() * r.getColor(x, y).getBrightness(); n++; }
        return n == 0 ? 0 : sum / n;
    }

    private static void drag(javafx.scene.control.Slider s, double to) {
        s.setValueChanging(true);
        s.setValue((s.getValue() + to) / 2);
        s.setValue(to);
        s.setValueChanging(false);
    }

    /** Cor do vídeo todo, trecho com cor própria, copiar e colar, minhas cores e "ver sem a cor". */
    private void videoColorTest() {
        line("");
        line("COR DO VÍDEO TODO, COPIAR, SALVAR E VER SEM A COR");
        ColorPanel cp = app.colorPanel;
        app.player.pause();
        String a = app.project.clips.get(0).id, b = app.project.clips.get(1).id, z = nextFreeId("z");
        // um "zoom" feito com cópia do vídeo por cima, que era fácil de esquecer
        app.edit("teste: cópia por cima", () -> com.emgn.newzeditor.model.ClipEdit.placeOnFreeTrack(app.project, layerClip(z, app.project.clip(a).mediaId, 1000, 1000, 2000), Project.TrackKind.VIDEO));
        app.project.clip(z).transform = new Project.Transform();
        app.project.clip(z).transform.scale = 0.4;
        String start = ProjectFile.toJson(app.project);
        app.selectClip(a);
        app.showDetails(EditorApp.COLOR_TAB);
        app.seekTo(1500);
        after(900, () -> {
            double plain = colorOnScreen();
            check(plain > 0.02, "a imagem do teste tem cor (" + String.format(java.util.Locale.ROOT, "%.3f", plain) + ")");
            check(cp.oneClip.isSelected() && !cp.inherit.isVisible(), "abre no trecho escolhido, sem a opção da cor do vídeo (ainda não há)");
            cp.wholeVideo.fire();
            check(cp.whole() && !cp.transparency.getParent().isVisible() && !cp.blur.getParent().isVisible(), "Vídeo todo: sem transparência nem desfoque, que são de cada trecho");
            drag(cp.saturation, -100);
            check(app.project.color != null && app.project.color.saturation == -100 && app.project.clip(a).color == null, "a saturação do vídeo todo foi para o projeto, e nenhum trecho ganhou cor própria");
            after(900, () -> {
                double gray = colorOnScreen();
                check(gray < plain * 0.25, "na prévia tudo ficou cinza, com a cópia por cima (" + String.format(java.util.Locale.ROOT, "%.3f", gray) + ")");
                shot("prova-cor-video-todo.png");
                app.hideColors(true);
                after(900, () -> {
                    double without = colorOnScreen();
                    check(Math.abs(without - plain) < plain * 0.15, "segurando Ver sem a cor, a cor original volta (" + String.format(java.util.Locale.ROOT, "%.3f", without) + ")");
                    app.hideColors(false);
                    app.selectClip(b);
                    check(cp.oneClip.isSelected() && cp.inherit.isVisible() && cp.inherit.isSelected() && cp.saturation.getValue() == -100, "outro trecho: volta para Este trecho, mostrando a cor que ele herda");
                    check(!Adjust.resetOf(cp.saturation).isVisible(), "igual à do vídeo não é ajuste para voltar");
                    drag(cp.saturation, 20);
                    Project.Clip cb = app.project.clip(b);
                    check(cb.color != null && cb.color.saturation == 20 && !cp.inherit.isSelected() && app.project.color.saturation == -100, "mexer cria a cor própria do trecho; a do vídeo fica");
                    Adjust.resetOf(cp.saturation).fire();
                    check(cb == app.project.clip(b) && app.project.clip(b).color == null, "o ↺ volta para a cor do vídeo (o trecho segue ela de novo)");
                    drag(cp.saturation, 0);
                    check(app.project.clip(b).color == null && Boolean.TRUE.equals(app.project.clip(b).skipVideoColor), "zerar tudo num trecho = ele fica sem a cor do vídeo");
                    cp.inherit.fire();
                    check(app.project.clip(b).skipVideoColor == null && app.project.takesVideoColor(app.project.clip(b)), "marcar Usar a cor do vídeo todo volta a seguir");
                    after(300, () -> {
                        // copiar, colar e salvar
                        drag(cp.vibrance, 40);
                        drag(cp.saturation, 10);
                        cp.copy.fire();
                        app.selectClip(a);
                        check(!cp.paste.isDisable(), "copiou: dá para colar");
                        cp.paste.fire();
                        check(app.project.clip(a).color != null && app.project.clip(a).color.vibrance == 40 && app.project.clip(a).color.saturation == 10, "colou só a cor no outro trecho");
                        app.saveColor("Teste do canal", app.project.colorOf(app.project.clip(a)));
                        check(app.savedColors.all().size() == 1 && cp.saved.getChildren().size() == 2, "Minhas cores: a cor salva virou botão");
                        app.undo(); // a colada
                        cp.wholeVideo.fire();
                        ((javafx.scene.control.Button) ((javafx.scene.layout.HBox) cp.saved.getChildren().get(0)).getChildren().get(0)).fire();
                        check(app.project.color.vibrance == 40 && app.project.color.saturation == 10, "um clique põe a cor salva no vídeo todo");
                        // trechos com a mesma cor gravada um a um viram a do vídeo
                        app.edit("teste: a mesma cor em cada trecho", () -> { app.project.color = null; for (Project.Clip c : app.project.clips) { c.color = new Project.ColorAdjust(); c.color.saturation = 15; c.color.contrast = 5; } });
                        app.selectClip(a);
                        cp.oneClip.fire();
                        check(cp.spread.isVisible(), "trecho com cor: aparece Usar esta cor no vídeo todo");
                        cp.spread.fire();
                        check(app.project.color != null && app.project.color.saturation == 15 && app.project.clip(a).color == null && app.project.clip(b).color == null, "a cor repetida nos trechos virou uma só, a do vídeo");
                        cp.wholeVideo.fire();
                        cp.reset.fire();
                        check(app.project.color == null, "Redefinir tudo no vídeo todo tira a cor");
                        after(300, () -> {
                            shot("prova-cores-painel.png");
                            for (int i = 0; i < 40 && !ProjectFile.toJson(app.project).equals(start); i++) app.undo();
                            check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z volta tudo");
                            after(300, this::nextPart);
                        });
                    });
                });
            });
        });
    }

    private javafx.geometry.Rectangle2D view(String clip) { return app.visualNodeFor(clip) instanceof javafx.scene.image.ImageView v ? v.getViewport() : null; }

    /** A prévia mostra o pedaço que a conta manda agora? */
    private boolean zoomedRight(String id) {
        Project.Clip c = app.project.clip(id);
        double[] z = c.zoomAt(app.player.positionMs() - new Timeline(app.project).clipStartMs(id));
        javafx.geometry.Rectangle2D v = view(id);
        if (z == null || v == null) return z == null && v == null;
        javafx.scene.image.Image img = ((javafx.scene.image.ImageView) app.visualNodeFor(id)).getImage();
        return Math.abs(v.getWidth() * z[0] - img.getWidth()) < 1 && Math.abs(v.getMinX() - z[1] * img.getWidth()) < 1 && Math.abs(v.getMinY() - z[2] * img.getHeight()) < 1;
    }

    /** Zoom no trecho: pôr, escolher onde, cortar sem ele sair do lugar, janelinha de desfoque junto, e a emenda por cima sem piscar. */
    private void zoomTest() {
        line("");
        line("ZOOM NO TRECHO E EMENDA ENTRE DOIS VÍDEOS POR CIMA");
        ZoomPanel zp = app.zoomPanel;
        app.player.pause();
        String a = app.project.clips.get(0).id;
        String start = ProjectFile.toJson(app.project);
        app.selectClip(a);
        app.showDetails(EditorApp.ZOOM_TAB);
        app.seekTo(1000);
        after(800, () -> {
            check(!app.zoomRailB.isDisable() && zp.current() == null, "painel Zoom aberto, sem zoom ainda");
            zp.add.fire();
            Project.Zoom z = zp.current();
            check(z != null && z.fromMs == 1000 && z.toMs == 3000 && z.scale == 1.5, "zoom de 2 s a partir da agulha (" + z + ")");
            after(800, () -> {
                check(app.player.positionMs() >= 1400 && app.player.positionMs() < 2600, "a agulha foi para a parte já aproximada (" + app.player.positionMs() + " ms)");
                check(view(a) != null && zoomedRight(a), "a prévia mostra o pedaço certo: " + view(a));
                zp.dragForTest(0.8, 0.2);
                drag(zp.scale, 2.5);
                Project.Zoom now = zp.current();
                check(now.scale == 2.5 && now.x > 0.6 && now.y < 0.4, "arrastar no quadrinho e a régua mudam onde e quanto (" + now.x + ", " + now.y + ")");
                after(700, () -> {
                    check(zoomedRight(a), "e a prévia acompanha");
                    shot("prova-zoom.png");
                    // o corte muda e o zoom continua no mesmo pedaço do vídeo
                    app.dragEdit(new com.emgn.newzeditor.model.ClipEdit.Op(com.emgn.newzeditor.model.ClipEdit.Kind.TRIM_IN, a, 700, null, -1));
                    Project.Clip ca = app.project.clip(a);
                    check(ca.sourceInMs == 700 && ca.zooms.get(0).fromMs == 1000 && Math.round(ca.zoomStart(ca.zooms.get(0))) == 300, "cortar o começo em 0,7 s: o zoom continua na mesma cena, e agora começa em 0,3 s");
                    app.undo();
                    // janelinha de desfoque: anda junto com a imagem aproximada
                    app.blurPart(a);
                    Project.Clip r = com.emgn.newzeditor.model.BlurRegion.regionsOf(app.project, app.project.clip(a)).get(0);
                    check(r.zooms != null && r.zooms.equals(app.project.clip(a).zooms), "a parte desfocada se aproxima junto");
                    app.selectClip(a);
                    app.showDetails(EditorApp.ZOOM_TAB);
                    zp.remove.fire();
                    check(app.project.clip(a).zooms == null && app.project.clip(r.id).zooms == null, "tirar o zoom tira dos dois");
                    app.undo();
                    app.seekTo(600);
                    after(700, () -> {
                        int[] frames = {0, 0};
                        java.util.Set<Long> widths = new java.util.TreeSet<>();
                        app.player.play();
                        new javafx.animation.AnimationTimer() {
                            @Override public void handle(long t) {
                                if (app.player.positionMs() > 3300 || !app.player.isPlaying() && frames[0] > 30) {
                                    stop();
                                    app.player.pause();
                                    check(frames[1] <= frames[0] / 20 && widths.size() > 10, "tocando, a imagem se aproxima e volta aos poucos (" + widths.size() + " tamanhos, " + frames[1] + " de " + frames[0] + " quadros fora da conta)");
                                    for (int i = 0; i < 20 && !ProjectFile.toJson(app.project).equals(start); i++) app.undo();
                                    check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z volta tudo");
                                    after(300, () -> joinTest(AutoTest.this::nextPart));
                                    return;
                                }
                                frames[0]++;
                                if (view(a) != null) widths.add(Math.round(view(a).getWidth()));
                                if (!zoomedRight(a)) frames[1]++;
                            }
                        }.start();
                    });
                });
            });
        });
    }

    /** Seis pedaços colados por cima da principal: em nenhum quadro ela aparece no meio. */
    private void joinTest(Runnable then) {
        String media = app.project.clips.get(0).mediaId, track = "emenda";
        app.edit("teste: itens colados por cima", () -> {
            Project.Track t = new Project.Track();
            t.id = track; t.kind = Project.TrackKind.ANY;
            long at = 500;
            for (int i = 0; i < 6; i++) { t.clips.add(layerClip("j" + i, media, at, 7000 + 300 * i, 7000 + 300 * i + 431)); at += 431; }
            app.project.tracks.add(t);
        });
        app.seekTo(0);
        after(2500, () -> {
            int[] n = {0, 0};
            app.player.play();
            new javafx.animation.AnimationTimer() {
                @Override public void handle(long t) {
                    long pos = app.player.positionMs();
                    if (pos > 3300 || !app.player.isPlaying() && n[0] > 30) {
                        stop();
                        app.player.pause();
                        check(n[0] > 60 && n[1] == 0, "itens colados por cima: nenhuma piscada na prévia (" + n[1] + " de " + n[0] + " quadros sem imagem)");
                        app.undo();
                        after(300, then);
                        return;
                    }
                    if (pos < 700 || pos > 500 + 6 * 431 - 40) return;
                    n[0]++;
                    boolean seen = false;
                    for (int i = 0; i < 6; i++) if (app.layers.nodeFor("j" + i) instanceof javafx.scene.image.ImageView v && v.getImage() != null && v.getOpacity() > 0.99) seen = true;
                    if (!seen) n[1]++;
                }
            }.start();
        });
    }

    /** A música abaixa sozinha quando alguém fala no vídeo. */
    private void duckTest() {
        line("");
        line("ABAIXAR QUANDO ALGUÉM FALA");
        Path mid = app.file.getParent().resolve("midia");
        String voice = "(between(t,1,3)+between(t,6,7))*(0.35+0.65*pow(sin(PI*4*t),2))*(0.22*sin((2*PI*140*t+20*sin(2*PI*1.5*t)))+0.16*sin(2*(2*PI*140*t+20*sin(2*PI*1.5*t)))+0.12*sin(3*(2*PI*140*t+20*sin(2*PI*1.5*t))))+0.004*(random(0)-0.5)";
        try {
            ffmpegForTest("-f", "lavfi", "-i", "aevalsrc=" + voice.replace(",", "\\,") + ":s=48000:d=9", mid.resolve("narracao.wav").toString());
            ffmpegForTest("-f", "lavfi", "-i", "sine=f=2000:d=12", mid.resolve("musica-teste.wav").toString());
        } catch (IOException e) { fail("não consegui gerar os sons: " + e.getMessage()); nextPart(); return; }
        app.edit("teste: narração e música", () -> {
            for (String[] m : new String[][]{{"nar", "midia/narracao.wav"}, {"mus", "midia/musica-teste.wav"}}) {
                Project.Media x = new Project.Media();
                x.id = m[0]; x.path = m[1]; x.durationMs = m[0].equals("nar") ? 9000L : 12000L;
                app.project.media.add(x);
                Project.Track t = new Project.Track();
                t.id = "faixa-" + m[0]; t.kind = Project.TrackKind.ANY;
                t.clips.add(layerClip("som-" + m[0], m[0], 0, 0, 9000));
                app.project.tracks.add(0, t);
            }
            app.project.main.muted = true; // só a narração fala
        });
        String start = ProjectFile.toJson(app.project);
        app.selectClip("som-mus");
        app.showDetails(EditorApp.AUDIO_TAB);
        after(600, () -> {
            AudioPanel ap = app.audioPanel;
            check(ap.duck.isVisible() && !ap.duck.isSelected(), "no painel Áudio da música aparece Abaixar quando alguém fala");
            ap.duck.fire();
            check(app.project.clip("som-mus").duck != null && app.project.clip("som-mus").duck == 12, "ligar abaixa 12 dB");
            drag(ap.duckBy, 18);
            check(app.project.clip("som-mus").duck == 18, "a régua muda quanto abaixa");
            waitFor(() -> !app.audio.listening() && app.audio.pendingCount() == 0, System.nanoTime(), 20, ok -> {
                double talk = com.emgn.newzeditor.model.Decibels.of(app.audio.gainAt("som-mus", 2000)), pause = com.emgn.newzeditor.model.Decibels.of(app.audio.gainAt("som-mus", 4900)), voiceNow = com.emgn.newzeditor.model.Decibels.of(app.audio.gainAt("som-nar", 2000));
                check(ok && Math.abs(talk + 18) < 0.1 && Math.abs(pause) < 0.1 && Math.abs(voiceNow) < 0.1,
                        String.format(java.util.Locale.ROOT, "na fala a música fica %.1f dB, na pausa %.1f dB, e a voz não muda (%.1f dB)", talk, pause, voiceNow));
                shot("prova-abaixar-na-fala.png");
                after(400, () -> {
                    app.selectClip(app.project.clips.get(0).id);
                    check(!ap.duck.getParent().isVisible(), "no vídeo principal a opção não aparece (é ele que fala)");
                    for (int i = 0; i < 10 && !ProjectFile.toJson(app.project).equals(start); i++) app.undo();
                    check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z volta tudo");
                    after(200, this::nextPart);
                });
            });
        });
    }

    /** Dois trechos escolhidos com valores diferentes: o ≠ aparece, cada régua muda só o ajuste dela, e o ↺ volta só um. */
    private void differentTest() {
        line("");
        line("VALORES DIFERENTES (≠) E VOLTAR SÓ UM AJUSTE (↺)");
        TimelineView tv = app.timelineView;
        app.player.pause();
        String a = app.project.clips.get(0).id, b = app.project.clips.get(1).id, x = nextFreeId("x");
        app.edit("teste: ajustes diferentes", () -> {
            Project.Clip ca = app.project.clip(a), cb = app.project.clip(b);
            ca.color = new Project.ColorAdjust(); ca.color.saturation = 15; ca.color.exposure = 10;
            cb.color = new Project.ColorAdjust(); cb.color.saturation = 20; cb.color.blur = 30;
            ca.volume = com.emgn.newzeditor.model.Decibels.toVolume(-8);
            ca.speed = 2.0; ca.fadeInMs = 200L; ca.fadeOutMs = 100L;
            ca.voice = new Project.VoiceFx("robot", null);
            com.emgn.newzeditor.model.ClipEdit.placeOnFreeTrack(app.project, TextRenderer.newTextClip(x, 0, 2000, "oi"), Project.TrackKind.TEXT);
        });
        String start = ProjectFile.toJson(app.project);
        app.selectClip(x);
        tv.select(java.util.List.of(x, a, b));
        check(!app.colorRailB.isDisable() && app.colorPanel.current() != null, "escolha que começa num texto: o painel Cores mostra o vídeo que veio junto");
        tv.select(java.util.List.of(a, b));
        app.selectClip(a);
        app.showDetails(EditorApp.COLOR_TAB);
        after(500, () -> {
            ColorPanel cp = app.colorPanel;
            check(cp.valueForTest(cp.saturation).equals(com.emgn.newzeditor.Idioma.t("≠ {0} e {1}", "15", "20")) && Adjust.isDifferent(cp.saturation),
                    "saturação 15 num trecho e 20 no outro: a régua mostra \"" + cp.valueForTest(cp.saturation) + "\"");
            check(cp.valueForTest(cp.contrast).equals("0") && !Adjust.isDifferent(cp.contrast), "o que é igual nos dois continua normal (contraste " + cp.valueForTest(cp.contrast) + ")");
            shot("prova-diferente-cores.png");
            cp.saturation.setValueChanging(true);
            cp.saturation.setValueChanging(false);
            check(ProjectFile.toJson(app.project).equals(start), "só encostar na régua, sem arrastar, não muda nada");
            after(500, () -> {
                cp.saturation.setValueChanging(true);
                cp.saturation.setValue(35);
                cp.saturation.setValue(50);
                Project.ColorAdjust la = app.project.clip(a).color, lb = app.project.clip(b).color;
                check(la.saturation == 50 && lb.saturation == 50 && lb.blur == 30 && la.blur == 0, "arrastando, os dois mudam na hora");
                cp.saturation.setValueChanging(false);
                Project.ColorAdjust ga = app.project.clip(a).color, gb = app.project.clip(b).color;
                check(ga.saturation == 50 && gb.saturation == 50, "mexer na saturação deixa os dois com 50");
                check(ga.exposure == 10 && ga.blur == 0 && gb.exposure == 0 && gb.blur == 30, "e as outras cores de cada um ficam como estavam (antes uma copiava todas da outra)");
                check(cp.valueForTest(cp.saturation).equals("50") && Adjust.isDifferent(cp.exposure), "o ≠ sai da saturação e continua na exposição (" + cp.valueForTest(cp.exposure) + ")");
                app.undo();
                check(ProjectFile.toJson(app.project).equals(start), "um Ctrl+Z volta 15 e 20");
                // arrastar e voltar ao valor de um deles também iguala
                cp.saturation.setValueChanging(true);
                cp.saturation.setValue(40);
                cp.saturation.setValue(15);
                cp.saturation.setValueChanging(false);
                check(app.project.clip(b).color.saturation == 15, "arrastar e parar no 15 deixa os dois com 15");
                app.undo();
                javafx.scene.control.Button one = Adjust.resetOf(cp.saturation);
                check(one.isVisible() && !Adjust.resetOf(cp.contrast).isVisible(), "o ↺ só aparece no ajuste que saiu do normal");
                one.fire();
                check(app.project.clip(a).color.saturation == 0 && app.project.clip(a).color.exposure == 10 && app.project.clip(b).color.blur == 30, "o ↺ da saturação volta só ela");
                app.undo();
                // som
                app.showDetails(EditorApp.AUDIO_TAB);
                AudioPanel ap = app.audioPanel;
                check(ap.number.getText().equals("≠") && Adjust.isDifferent(ap.volume), "volumes diferentes: o campo mostra ≠");
                after(400, () -> {
                    shot("prova-diferente-som.png");
                    after(400, () -> {
                        app.stepClipVolume(a, 1);
                        check(com.emgn.newzeditor.model.Decibels.of(app.project.clip(a).volume) == -7 && com.emgn.newzeditor.model.Decibels.of(app.project.clip(b).volume) == 1,
                                "o botão + sobe 1 dB em cada um (−7 e +1), sem igualar");
                        app.undo();
                        ap.reset.fire();
                        check(app.project.clip(a).volume == null && app.project.clip(a).voice == null, "Redefinir som: volume original e sem efeito");
                        app.undo();
                        check(ProjectFile.toJson(app.project).equals(start), "e um Ctrl+Z traz o som de volta");
                        // fade e velocidade
                        app.fadePanel.fadeIn.setValue(0.3);
                        Project.Clip ca = app.project.clip(a), cb = app.project.clip(b);
                        check(ca.fadeIn() == 300 && cb.fadeIn() == 300 && ca.fadeOut() == 100 && cb.fadeOut() == 0, "mudar o fade de entrada não mexe no de saída de cada um");
                        app.undo();
                        check(Adjust.isDifferent(app.speedPanel.slider), "velocidades diferentes também mostram ≠");
                        Adjust.resetOf(app.speedPanel.slider).fire();
                        check(app.project.clip(a).speed == null && app.project.clip(b).speed == null, "o ↺ da velocidade volta os dois para 1×");
                        app.undo();
                        tv.select(java.util.List.of(a));
                        check(!Adjust.isDifferent(cp.saturation) && cp.valueForTest(cp.saturation).equals("15"), "com um trecho só, não há ≠");
                        app.undo();
                        after(200, this::nextPart);
                    });
                });
            });
        });
    }

    /** "Desfocar uma parte": arrastar leva só a janelinha (a imagem da cópia fica em cima do original), e o original a leva junto. */
    /**
     * Notebook de 1366x768, o mesmo com o Windows em 125 % (sobram 1093x566) e o menor tamanho da janela: nenhum botão sai
     * da tela e todo painel rola até o último controle.
     */
    private void smallScreenTest(Runnable then) {
        line("");
        line("TELA PEQUENA");
        app.chrome.setMaximized(false);
        app.selectClip(app.project.clips.get(0).id);
        java.util.ArrayDeque<double[]> sizes = new java.util.ArrayDeque<>(List.of(new double[]{1366, 720}, new double[]{1093, 566}, new double[]{900, 520}));
        smallScreen(sizes, () -> {
            app.dirty = false;
            app.showHome(); // o menu inicial, ainda no menor tamanho
            after(500, () -> {
                List<String> out = new ArrayList<>();
                for (javafx.scene.Node n : app.stage.getScene().getRoot().lookupAll(".button")) if (shown(n) && !inside(n, ".scroll-pane") && !inWindow(n)) out.add(tip(n));
                check(out.isEmpty(), "menu inicial em 900x520: os botões de cima cabem" + (out.isEmpty() ? "" : " — " + out));
                app.chrome.setMaximized(true);
                after(600, then);
            });
        });
    }

    private void smallScreen(java.util.ArrayDeque<double[]> sizes, Runnable then) {
        double[] s = sizes.poll();
        if (s == null) { then.run(); return; }
        app.stage.setWidth(s[0]);
        app.stage.setHeight(s[1]);
        String size = (int) s[0] + "x" + (int) s[1];
        after(700, () -> {
            javafx.scene.Parent root = app.stage.getScene().getRoot();
            check(Math.abs(root.getScene().getWidth() - s[0]) < 2 && Math.abs(root.getScene().getHeight() - s[1]) < 2, size + ": a janela aceita este tamanho (ficou " + (int) root.getScene().getWidth() + "x" + (int) root.getScene().getHeight() + ")");
            List<String> out = cutButtons(root);
            check(out.isEmpty(), size + ": todos os botões das barras cabem" + (out.isEmpty() ? "" : " — " + out));
            check(app.previewForTest().getWidth() >= 250 && inWindow(app.previewForTest()), size + ": a prévia continua à vista (" + Math.round(app.previewForTest().getWidth()) + " px)");
            shot("prova-tela-" + size + ".png");
            java.util.ArrayDeque<Integer> tabs = new java.util.ArrayDeque<>(List.of(1, 4, EditorApp.SETTINGS_TAB, EditorApp.AUDIO_TAB, EditorApp.COLOR_TAB, EditorApp.MARKER_TAB, EditorApp.SPEED_TAB, EditorApp.FADE_TAB, EditorApp.TEXT_TAB, EditorApp.POSITION_TAB));
            after(250, () -> smallPanels(size, tabs, new ArrayList<>(), () -> {
                List<String> late = cutButtons(root);
                check(late.isEmpty(), size + ": e continuam cabendo depois de abrir os painéis" + (late.isEmpty() ? "" : " — " + late));
                smallScreen(sizes, then);
            }));
        });
    }

    /** Botões das barras, dos ícones e da biblioteca que aparecem cortados ou fora do lugar. */
    private static List<String> cutButtons(javafx.scene.Parent root) {
        List<String> out = new ArrayList<>();
        for (javafx.scene.Node n : root.lookupAll(".button")) if (shown(n) && inside(n, ".trilho") && !inWindow(n)) out.add("ícone " + tip(n));
        for (String bar : List.of(".barra", ".area-timeline"))
            for (javafx.scene.Node b : root.lookupAll(bar))
                for (javafx.scene.Node n : b.lookupAll(".button")) if (shown(n)) {
                    if (!inWindow(n)) out.add("fora da janela: " + tip(n));
                    else if (n instanceof javafx.scene.control.Labeled l && l.getText() != null && !l.getText().isEmpty() && l.getWidth() < l.prefWidth(-1) - 1) out.add("nome cortado: " + tip(n));
                }
        for (javafx.scene.Node cell : root.lookupAll(".list-cell")) {
            javafx.scene.Node name = cell.lookup(".nome-midia");
            if (name == null || !shown(cell)) continue;
            if (name.getLayoutBounds().getWidth() < 48) out.add("biblioteca: sem lugar para o nome (" + Math.round(name.getLayoutBounds().getWidth()) + " px)");
            javafx.geometry.Bounds c = cell.localToScene(cell.getLayoutBounds());
            for (javafx.scene.Node n : cell.lookupAll(".button")) if (shown(n) && n.localToScene(n.getLayoutBounds()).getMaxX() > c.getMaxX() + 1) out.add("biblioteca: " + tip(n) + " cortado");
        }
        return out;
    }

    private void smallPanels(String size, java.util.ArrayDeque<Integer> tabs, List<String> bad, Runnable then) {
        Integer tab = tabs.poll();
        if (tab == null) {
            check(bad.isEmpty(), size + ": todos os painéis da direita rolam até o fim" + (bad.isEmpty() ? "" : " — " + bad));
            javafx.scene.control.Button b = app.positionPanel.blurPart;
            for (javafx.scene.Node n = b; n != null; n = n.getParent()) if (n instanceof javafx.scene.control.ScrollPane sp) {
                double all = sp.getContent().getLayoutBounds().getHeight(), view = sp.getViewportBounds().getHeight();
                double y = sp.getContent().sceneToLocal(b.localToScene(b.getLayoutBounds())).getMinY();
                sp.setVvalue(all <= view ? 0 : Math.max(0, Math.min(1, (y - view / 2) / (all - view))));
                break;
            }
            after(150, () -> {
                javafx.geometry.Bounds at = b.localToScene(b.getLayoutBounds());
                javafx.scene.Node hit = pickAt(at.getCenterX(), at.getCenterY());
                check(shown(b) && inWindow(b) && inside(hit, b), size + ": dá para rolar até \"Desfocar uma parte\" e clicar nele");
                shot("prova-tela-" + size + "-posicao.png");
                after(200, then);
            });
            return;
        }
        app.showDetails(tab);
        after(140, () -> {
            javafx.scene.control.Tab t = app.tabsForTest().getTabs().get(tab);
            javafx.scene.control.ScrollPane sp = (javafx.scene.control.ScrollPane) firstScroll(t.getContent());
            if (sp == null) { bad.add(t.getText() + ": não rola"); after(1, () -> smallPanels(size, tabs, bad, then)); return; }
            sp.setVvalue(1);
            after(90, () -> {
                javafx.geometry.Bounds view = sp.localToScene(sp.getLayoutBounds()), c = sp.getContent().localToScene(sp.getContent().getLayoutBounds());
                if (!inWindow(sp)) bad.add(t.getText() + ": sai da janela");
                if (c.getMaxY() > view.getMaxY() + 2) bad.add(t.getText() + ": sobra " + Math.round(c.getMaxY() - view.getMaxY()) + " px embaixo");
                if (c.getMaxX() > view.getMaxX() + 2) bad.add(t.getText() + ": sobra " + Math.round(c.getMaxX() - view.getMaxX()) + " px do lado");
                for (javafx.scene.Node n : sp.getContent().lookupAll(".button")) if (shown(n) && n.localToScene(n.getLayoutBounds()).getMaxX() > view.getMaxX() + 2) bad.add(t.getText() + ": " + tip(n) + " cortado");
                smallPanels(size, tabs, bad, then);
            });
        });
    }

    private static javafx.scene.Node firstScroll(javafx.scene.Node n) {
        if (n instanceof javafx.scene.control.ScrollPane) return n;
        if (n instanceof javafx.scene.Parent p) for (javafx.scene.Node c : p.getChildrenUnmodifiable()) { javafx.scene.Node f = firstScroll(c); if (f != null) return f; }
        return null;
    }

    private static boolean shown(javafx.scene.Node n) {
        for (javafx.scene.Node p = n; p != null; p = p.getParent()) if (!p.isVisible() || !p.isManaged() && p instanceof javafx.scene.control.Button) return false;
        return n != null && n.getScene() != null;
    }

    private static boolean inside(javafx.scene.Node n, String style) {
        for (javafx.scene.Node p = n; p != null; p = p.getParent()) if (p.getStyleClass().contains(style.substring(1))) return true;
        return false;
    }

    private static boolean inside(javafx.scene.Node n, javafx.scene.Node parent) {
        for (javafx.scene.Node p = n; p != null; p = p.getParent()) if (p == parent) return true;
        return false;
    }

    /** Inteiro dentro da janela e de tudo o que corta em volta dele. */
    private static boolean inWindow(javafx.scene.Node n) {
        javafx.geometry.Bounds b = n.localToScene(n.getLayoutBounds());
        if (b.getMinX() < -1 || b.getMinY() < -1 || b.getMaxX() > n.getScene().getWidth() + 1 || b.getMaxY() > n.getScene().getHeight() + 1) return false;
        for (javafx.scene.Node p = n.getParent(); p != null; p = p.getParent()) {
            if (p.getClip() == null && !(p instanceof javafx.scene.control.ScrollPane)) continue;
            javafx.geometry.Bounds a = p.localToScene(p.getLayoutBounds());
            if (b.getMinX() < a.getMinX() - 1 || b.getMaxX() > a.getMaxX() + 1 || b.getMinY() < a.getMinY() - 1 || b.getMaxY() > a.getMaxY() + 1) return false;
        }
        return true;
    }

    private static String tip(javafx.scene.Node n) {
        String t = n instanceof javafx.scene.control.Labeled l && l.getText() != null && !l.getText().isEmpty() ? l.getText()
                : n instanceof javafx.scene.control.Control c && c.getTooltip() != null ? c.getTooltip().getText() : n.toString();
        return t.split("\n")[0].replaceFirst("[:(].*", "").strip();
    }

    /** O que o mouse acertaria neste ponto da janela. */
    private javafx.scene.Node pickAt(double x, double y) {
        return deepest(app.stage.getScene().getRoot(), x, y);
    }

    private static javafx.scene.Node deepest(javafx.scene.Node n, double x, double y) {
        if (!n.isVisible() || n.isMouseTransparent()) return null;
        javafx.geometry.Point2D p = n.sceneToLocal(x, y);
        if (n.getClip() != null && !n.getClip().contains(p)) return null;
        if (n instanceof javafx.scene.Parent q) {
            List<javafx.scene.Node> kids = q.getChildrenUnmodifiable();
            for (int i = kids.size() - 1; i >= 0; i--) { javafx.scene.Node f = deepest(kids.get(i), x, y); if (f != null) return f; }
        }
        return n.contains(p) ? n : null;
    }

    /** Ver ou ouvir um arquivo da biblioteca antes de pôr na timeline: som, vídeo, GIF e imagem. */
    private void previewBeforeTest(Runnable then) {
        line("");
        line("PRÉVIA ANTES DE PÔR NA TIMELINE");
        Path midia = app.file.getParent().resolve("midia");
        Path sound = midia.resolve("musica-teste.m4a"), video = midia.resolve("clipe-teste.mp4"), gif = midia.resolve("cores.gif"), photo = midia.resolve("foto.jfif"), fake = midia.resolve("azul.png");
        String before = ProjectFile.toJson(app.project);
        app.player.play();
        MediaPreview.toggle(app, sound, app.mediaList);
        check(!app.player.isPlaying(), "abrir a prévia de um som pausa o vídeo (um som de cada vez)");
        waitFor(() -> MediaPreview.currentForTest() != null && MediaPreview.currentForTest().positionForTest() > 700 && MediaPreview.currentForTest().waveForTest(), System.nanoTime(), 8, ok -> {
            check(ok, "som: toca e mostra a onda");
            shotNode("prova-previa-som.png", MediaPreview.currentForTest().cardForTest());
            MediaPreview.toggleOpen();
            check(!MediaPreview.currentForTest().playingForTest(), "a tecla de tocar pausa a prévia aberta");
            MediaPreview.currentForTest().seekTo(5000);
            after(600, () -> {
                long at = MediaPreview.currentForTest().positionForTest();
                check(at >= 5000 && at < 6200, "clicar na onda pula para o ponto (" + at + " ms)");
                previewPicture(video, "vídeo", () -> previewPicture(gif, "GIF", () -> previewPicture(photo, "foto .jfif", () -> previewPicture(fake, "WebP com nome de .png", () -> {
                    check(before.equals(ProjectFile.toJson(app.project)), "ver e ouvir não muda nada no projeto");
                    int n = app.project.allClips().size();
                    MediaPreview.toggle(app, sound, app.mediaList);
                    ((javafx.scene.control.Button) MediaPreview.currentForTest().cardForTest().lookup("#previa-por")).fire();
                    waitFor(() -> app.project.allClips().size() == n + 1, System.nanoTime(), 5, put -> {
                        check(put && MediaPreview.playing() == null, "\"Pôr na timeline\" põe o arquivo e fecha a prévia");
                        then.run();
                    });
                }))));
            });
        });
    }

    private void previewPicture(Path f, String what, Runnable then) {
        MediaPreview.stop();
        MediaPreview.toggle(app, f, app.mediaList);
        waitFor(() -> MediaPreview.currentForTest() != null && MediaPreview.currentForTest().pictureForTest(), System.nanoTime(), 8, ok -> after(400, () -> {
            check(ok, what + ": aparece na prévia");
            if (what.equals("vídeo") || what.equals("GIF")) shotNode("prova-previa-" + (what.equals("GIF") ? "gif" : "video") + ".png", MediaPreview.currentForTest().cardForTest());
            MediaPreview.toggle(app, f, app.mediaList);
            check(MediaPreview.playing() == null, what + ": clicar de novo fecha");
            then.run();
        }));
    }

    /** A timeline e os painéis dizem o nome do arquivo, e a biblioteca marca a mídia do que está escolhido. */
    private void namesTest() {
        line("");
        line("NOMES E MÍDIA MARCADA NA BIBLIOTECA");
        Project.Clip c = app.project.clips.get(0);
        app.timelineView.select(List.of(c.id));
        app.selectClip(c.id);
        app.stage.getScene().getRoot().layout();
        String file = Project.fileName(app.project.media(c.mediaId).path);
        check(app.project.titleOf(c).endsWith(file), "o trecho aparece com o nome do arquivo (" + app.project.titleOf(c) + ")");
        check(app.isUsed(c.mediaId) && c.mediaId.equals(app.mediaList.getSelectionModel().getSelectedItem()), "a mídia dele fica marcada na biblioteca");
        long marked = app.mediaList.lookupAll(".list-cell").stream().filter(n -> n.getPseudoClassStates().contains(javafx.css.PseudoClass.getPseudoClass("na-timeline"))).count();
        check(marked == 1, "só a mídia dele ganha o contorno (" + marked + ")");
    }

    private void blurRegionTest(Runnable then) {
        line("");
        line("DESFOCAR UMA PARTE");
        String start = ProjectFile.toJson(app.project);
        String c1 = app.project.clips.get(0).id;
        app.player.pause();
        app.player.seek(new Timeline(app.project).clipStartMs(c1) + 500);
        app.selectClip(c1);
        app.blurPart(c1);
        Project.Clip b = app.selectedClip();
        boolean made = b != null && !b.id.equals(c1) && com.emgn.newzeditor.model.BlurRegion.is(app.project, b);
        check(made, "o botão põe a parte desfocada por cima e ela fica escolhida");
        if (!made) { then.run(); return; }
        String id = b.id;
        long t0 = System.nanoTime();
        waitFor(() -> app.visualNodeFor(id) != null && app.handles.shownForTest(), t0, 6, came -> {
            line("   a parte desfocada apareceu na prévia em " + (System.nanoTime() - t0) / 1_000_000 + " ms");
            check(app.handles.shownForTest() && !app.handles.rotatorShownForTest(), "as alças ficam em volta da parte desfocada (sem girar), mesmo quando a imagem chega depois");
            javafx.scene.Node n = app.visualNodeFor(id);
            check(n != null, "a parte desfocada aparece na prévia");
            if (n == null) { app.undo(); then.run(); return; }
            javafx.geometry.Point2D a = app.handles.cornerForTest(0), z = app.handles.cornerForTest(2), mid = app.handles.centerForTest();
            double wide = n.getLayoutBounds().getWidth();
            check(Math.abs((z.getX() - a.getX()) / wide - 0.4) < 0.02, "a caixa tem 40% da imagem, como o recorte");
            Project.Transform moved = app.handles.dragForTest("MOVE", mid, mid.add(wide * 0.2, 0));
            check(Math.abs(moved.crop[0] - 0.5) < 0.01 && Math.abs(moved.crop[2] - 0.1) < 0.01 && moved.x == 0.5 && moved.y == 0.5,
                    "arrastar 20% para a direita leva só a caixa: a imagem dela não sai de cima do original (" + moved + ")");
            app.setClipTransform(id, moved);
            after(400, () -> {
                check(Math.abs(app.handles.cornerForTest(0).getX() - a.getX() - wide * 0.2) < 3, "a caixa está onde foi solta");
                check(Math.abs(n.getTranslateX() - app.mediaView.getTranslateX()) < 1.5, "o que ela borra é o que está embaixo dela");
                Project.Transform big = app.handles.dragForTest("SCALE", app.handles.cornerForTest(0), app.handles.cornerForTest(0).add(-wide * 0.1, 0));
                check(Math.abs(big.crop[0] - 0.4) < 0.01 && Math.abs(big.crop[2] - 0.1) < 0.01, "puxar um canto aumenta a caixa e o outro lado fica parado");
                app.positionPanel.winX.setValue(30);
                check(Math.abs(com.emgn.newzeditor.model.BlurRegion.window(app.project.clip(id).tf())[0] - 0.3) < 0.01, "a régua Horizontal leva a caixa para 30%");
                Project.Transform half = app.project.clip(c1).tf().copy();
                half.scale = 0.5; half.x = 0.4;
                app.setClipTransform(c1, half);
                Project.Transform now = app.project.clip(id).tf();
                check(now.scale == 0.5 && now.x == 0.4 && now.hasCrop(), "mudou o tamanho do original: a parte desfocada vai junto");
                check(app.problems.stream().noneMatch(p -> p.isError()), "sem erro de validação");
                for (int i = 0; i < 6 && !ProjectFile.toJson(app.project).equals(start); i++) app.undo();
                check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z volta tudo");
                after(300, then);
            });
        });
    }

    /** Desfoque na timeline: puxar as bordas com o mouse por cima dos cortes, como um item só; azul e com o nome. */
    private void blurStretchTest(Runnable then) {
        line("");
        line("ESTICAR O DESFOQUE NA TIMELINE");
        String start = ProjectFile.toJson(app.project);
        app.edit("um corte a mais", () -> { // três trechos, com um pulo no vídeo em cada corte
            Project.Clip c2 = app.project.clips.get(1), c3 = ProjectFile.copy(app.project).clip(c2.id);
            c3.id = "corte3";
            c2.sourceOutMs = c2.sourceInMs + c2.sourceSpanMs() / 2;
            c3.sourceInMs = c2.sourceOutMs + 400;
            app.project.clips.add(2, c3);
        });
        Timeline tl = new Timeline(app.project);
        String c1 = app.project.clips.get(0).id;
        long cut1 = tl.clipEndMs(0), cut2 = tl.clipEndMs(1), total = tl.totalMs();
        app.player.pause();
        app.selectClip(c1);
        app.blurPart(c1);
        String id = app.selectedClip().id;
        app.timelineView.fit();
        TimelineView v = app.timelineView;
        java.util.function.Supplier<long[]> span = () -> {
            List<Project.Clip> r = com.emgn.newzeditor.model.BlurRegion.run(app.project, app.selectedClip());
            return r.isEmpty() ? new long[]{-1, -1, 0} : new long[]{r.get(0).timelineStartMs, r.get(r.size() - 1).timelineStartMs + r.get(r.size() - 1).durationMs(), r.size()};
        };
        after(500, () -> {
            String track = app.project.trackOf(app.project.clip(id)).id;
            long to = cut2 + (tl.clipEndMs(2) - cut2) / 2;
            double y = v.yOf(track);
            v.pressDragForTest(v.xOf(cut1) - 3, y, v.xOf(to) - 3, y, true);
            after(300, () -> {
                double shown = v.blurEndXForTest(track);
                v.releaseForTest(v.xOf(to) - 3, y, true);
                after(400, () -> {
                    long[] s = span.get();
                    line("   cortes em " + cut1 + " e " + cut2 + " ms; puxei o fim até " + to + ": o desfoque foi de " + s[0] + " a " + s[1] + " ms, em " + s[2] + " cópia(s)");
                    check(Math.abs(s[1] - to) < 40 && s[2] == 3, "puxar a borda passa por cima de dois cortes e fica onde foi solta");
                    check(Math.abs(shown - v.xOf(s[1])) < 3, "arrastando já aparece do tamanho que vai ficar");
                    check(v.selectedItems() == 1 && v.selection().size() == 3, "é um item só: fica escolhido inteiro");
                    check(app.project.titleOf(app.selectedClip()).equals(com.emgn.newzeditor.Idioma.t("Desfoque")), "o nome dele é Desfoque");
                    javafx.scene.paint.Color c = v.colorForTest(v.xOf((s[0] + s[1]) / 2) + 40, y + 6), over = v.colorForTest(v.xOf(cut1 / 2), v.yOf(app.project.main.id));
                    check(near(c, TimelineView.BLUR, 0.06) && !near(over, TimelineView.BLUR, 0.2), "na timeline ele é azul (" + c + ") e o vídeo não");
                    shot("prova-desfoque-timeline.png");
                    // na agulha, a cópia do trecho seguinte: alças e janelinha valem para o desfoque inteiro
                    app.player.seek(cut1 + 300);
                    Project.Clip second = com.emgn.newzeditor.model.BlurRegion.run(app.project, app.project.clip(id)).get(1);
                    long t0 = System.nanoTime();
                    waitFor(() -> app.visualNodeFor(second.id) != null && app.handles.shownForTest(), t0, 6, came -> {
                        line("   depois do corte ela apareceu em " + (System.nanoTime() - t0) / 1_000_000 + " ms");
                        check(second.id.equals(app.handles.clipId()) && app.handles.shownForTest(), "depois do corte as alças continuam em volta da parte desfocada");
                        check(app.visualNodeFor(second.id) != null, "e ela aparece borrando na prévia");
                        blurOverCut(id, cut1, () -> {
                        Project.Transform tf = app.project.clip(second.id).tf().copy();
                        tf.crop = new double[]{0.1, 0.2, 0.5, 0.4};
                        app.setClipTransform(second.id, tf);
                        app.changeColorOf(app.project.clip(second.id), a -> a.blur = 85);
                        app.changeClipFades(second.id, 200L, 300L);
                        List<Project.Clip> r = com.emgn.newzeditor.model.BlurRegion.run(app.project, app.project.clip(id));
                        check(r.size() == 3 && r.stream().allMatch(x -> x.tf().crop[0] == 0.1 && x.color.blur == 85), "mudar o lugar, o tamanho e a força vale por cima de todos os trechos");
                        check(r.size() == 3 && r.get(0).fadeIn() == 200 && r.get(2).fadeOut() == 300 && r.get(0).fadeOut() + r.get(1).fadeIn() + r.get(1).fadeOut() + r.get(2).fadeIn() == 0, "o fade fica só nas pontas: no corte ele não some");
                        // encurtar pelo começo e pelo fim
                        long[] b = span.get();
                        v.dragForTest(v.xOf(b[0]) + 3, y, v.xOf(cut1 / 2) + 3, y, true);
                        after(300, () -> {
                            long[] in = span.get();
                            check(Math.abs(in[0] - cut1 / 2) < 40 && in[1] == b[1], "puxar o começo encurta e o fim fica parado (" + in[0] + " a " + in[1] + ")");
                            v.dragForTest(v.xOf(in[1]) - 3, y, v.xOf(cut1 + 200) - 3, y, true);
                            after(300, () -> {
                                long[] out = span.get();
                                check(Math.abs(out[1] - cut1 - 200) < 40 && out[0] == in[0] && out[2] == 2, "puxar o fim de volta encurta (" + out[0] + " a " + out[1] + ")");
                                double mid = v.xOf((out[0] + out[1]) / 2);
                                v.dragForTest(mid, y, mid + v.xOf(cut2) - v.xOf(cut1), v.yOf(app.project.main.id), true);
                                after(300, () -> {
                                    long[] m = span.get();
                                    check(Math.abs(m[0] - out[0] - (cut2 - cut1)) < 40 && Math.abs(m[1] - m[0] - (out[1] - out[0])) < 5, "levar para outro lugar não muda o tamanho (" + m[0] + " a " + m[1] + ")");
                                    check(track.equals(app.project.trackOf(app.selectedClip()).id), "solto em cima do vídeo, continua na faixa dele");
                                    check(app.problems.stream().noneMatch(p -> p.isError()), "sem erro de validação");
                                    v.dragForTest(v.xOf(m[1]) - 3, y, v.xOf(total) + 200, y, false);
                                    check(span.get()[1] <= new Timeline(app.project).mainTotalMs(), "não passa do fim do vídeo (" + span.get()[1] + ")");
                                    Theme.Look was = app.theme.look();
                                    app.theme.setLook(Theme.Look.PELICULA);
                                    app.applyTheme();
                                    after(500, () -> {
                                        shot("prova-desfoque-timeline-pelicula.png");
                                        after(500, () -> {
                                        app.theme.setLook(Theme.Look.CLASSICO);
                                        app.applyTheme();
                                        after(500, () -> {
                                            shot("prova-desfoque-timeline-classico.png");
                                            after(500, () -> {
                                            app.theme.setLook(was);
                                            app.applyTheme();
                                            app.deleteSelected();
                                            check(app.project.allClips().stream().noneMatch(x -> com.emgn.newzeditor.model.BlurRegion.is(app.project, x)), "Delete apaga o desfoque inteiro");
                                            for (int i = 0; i < 14 && !ProjectFile.toJson(app.project).equals(start); i++) app.undo();
                                            check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z volta tudo");
                                            after(300, then);
                                        }); });
                                    }); });
                                });
                            });
                        });
                        });
                    });
                });
            });
        });
    }

    /** Tocando por cima de um corte: em nenhum momento a parte desfocada fica à mostra. */
    private void blurOverCut(String id, long cut, Runnable then) {
        app.player.seek(cut - 900);
        waitFor(() -> app.visualNodeFor(id) != null, System.nanoTime(), 6, came -> {
            int[] seen = {0, 0};
            javafx.animation.AnimationTimer t = new javafx.animation.AnimationTimer() {
                @Override public void handle(long now) {
                    seen[0]++;
                    if (com.emgn.newzeditor.model.BlurRegion.run(app.project, app.project.clip(id)).stream().noneMatch(c -> app.layers.nodeFor(c.id) != null)) seen[1]++;
                }
            };
            app.player.play();
            t.start();
            after(2000, () -> {
                t.stop();
                app.player.pause();
                long at = app.player.positionMs();
                check(at > cut + 300 && seen[0] > 30 && seen[1] == 0, "tocando por cima do corte o desfoque não some (" + seen[1] + " de " + seen[0] + " quadros sem ele, até " + at + " ms)");
                app.player.seek(cut + 300);
                after(400, then);
            });
        });
    }

    private static boolean near(javafx.scene.paint.Color a, javafx.scene.paint.Color b, double d) {
        return Math.abs(a.getRed() - b.getRed()) < d && Math.abs(a.getGreen() - b.getGreen()) < d && Math.abs(a.getBlue() - b.getBlue()) < d;
    }

    /** Visual novo e clássico: troca nos dois sentidos, sem perder o estilo e a cor de cada um. */
    private void lookTest(Runnable then) {
        line("");
        line("VISUAL NOVO E CLÁSSICO");
        Theme.Look was = app.theme.look();
        app.theme.setLook(Theme.Look.ORIGINAL);
        app.applyTheme();
        Theme.Style novo = app.theme.style();
        app.showDetails(EditorApp.POSITION_TAB);
        app.selectClip(app.project.clips.get(0).id);
        after(500, () -> {
            var root = app.stage.getScene().getRoot();
            check(root.getStyleClass().contains("visual-novo") && app.positionPanel.size.getSkin() instanceof FillSliderSkin, "visual novo: réguas com a parte andada na cor de destaque");
            int gradients = 0, seen = 0;
            for (javafx.scene.Node n : root.lookupAll("*"))
                if (n instanceof javafx.scene.control.Control c && c.getBackground() != null && (n instanceof javafx.scene.control.ButtonBase || n instanceof javafx.scene.control.ComboBoxBase<?>)) {
                    seen++;
                    if (c.getBackground().getFills().stream().anyMatch(f -> f.getFill() instanceof javafx.scene.paint.LinearGradient)) { gradients++; line("   degradê em " + n); }
                }
            check(seen > 20 && gradients == 0, "visual novo: nenhum botão ou caixa com degradê (" + seen + " conferidos)");
            app.theme.setLook(Theme.Look.CLASSICO);
            app.applyTheme();
            after(500, () -> {
                check(!root.getStyleClass().contains("visual-novo") && !(app.positionPanel.size.getSkin() instanceof FillSliderSkin), "visual clássico: volta como era antes");
                app.theme.setLook(Theme.Look.ORIGINAL);
                check(app.theme.style() == novo, "o visual novo lembra o estilo dele (" + novo.name() + ")");
                app.applyTheme();
                app.showDetails(EditorApp.SETTINGS_TAB);
                after(400, () -> {
                    // pela caixa das Configurações, como o usuário: ir ao clássico e voltar não perde a cor escolhida
                    Theme.Accent mine = app.theme.accent(), other = Theme.ACCENTS.stream().filter(x -> !x.equals(mine)).findFirst().orElseThrow();
                    app.theme.setAccent(other);
                    boolean kept = false;
                    if (root.lookup("#config-visual") instanceof javafx.scene.control.ComboBox<?> box) {
                        box.getSelectionModel().select(0);
                        box.getSelectionModel().select(2);
                        boolean classic = !app.theme.modern();
                        box.getSelectionModel().select(0);
                        kept = classic && app.theme.modern() && app.theme.accent().equals(other);
                    }
                    check(kept, "trocar o visual nas Configurações e voltar não perde a cor escolhida");
                    app.theme.setAccent(mine);
                    app.applyTheme();
                    filmTest(() -> {
                        app.theme.setLook(was);
                        app.applyTheme();
                        after(300, then);
                    });
                });
            });
        });
    }

    /** Tema Película: nos dois modos, com a fita e a claquete; ir e voltar não muda o Original. */
    private void filmTest(Runnable then) {
        line("");
        line("TEMA PELÍCULA E BOTÃO TEMAS");
        boolean wasDark = app.theme.dark();
        var root = app.stage.getScene().getRoot();
        String main = app.project.main.id;
        double rowBefore = app.timelineView.rowHeightForTest(main);
        String before = ProjectFile.toJson(app.project);
        ThemeMenu menu = (ThemeMenu) root.lookup("#botao-temas");
        check(menu != null && menu.cards.size() == 3, "o botão Temas está na barra de cima, com 3 temas");
        if (menu == null) { then.run(); return; }
        menu.show();
        after(500, () -> {
            var pop = menu.getItems().get(0).getParentPopup();
            check(pop != null && pop.isShowing(), "o botão abre a janelinha dos temas");
            menu.cards.get(Theme.Look.PELICULA).fire();
            menu.dark.fire();
            after(500, () -> {
                check(pop != null && pop.isShowing(), "escolher um tema não fecha a janelinha (dá para experimentar)");
                check(app.theme.film() && app.theme.dark() && root.getStyleClass().contains("visual-pelicula"), "Película escura ligada pelo botão");
                check(app.theme.accent().hex().equals(app.theme.accentOf(Theme.Look.PELICULA).hex()), "cor de destaque do tema: " + app.theme.accent().name());
                double row = app.timelineView.rowHeightForTest(main);
                check(row > rowBefore + 10, String.format(java.util.Locale.ROOT, "a faixa principal cresceu para caber os furinhos (%.0f para %.0f px)", rowBefore, row));
                if (pop != null) shotOf(pop, "prova-temas-menu.png");
                after(400, () -> {
                    menu.hide();
                    app.showDetails(EditorApp.POSITION_TAB);
                    app.player.seek(new com.emgn.newzeditor.model.Timeline(app.project).clipStartMs(1) + 900);
                    after(600, () -> {
                        shot("prova-pelicula-escuro.png");
                        after(400, () -> {
                            menu.light.fire();
                            after(600, () -> {
                                check(!app.theme.dark() && background().equals(javafx.scene.paint.Color.web(app.theme.style().light().fundo())), "Película clara: fundo de papel (" + background() + ")");
                                shot("prova-pelicula-claro.png");
                                after(400, () -> {
                                    menu.cards.get(Theme.Look.ORIGINAL).fire();
                                    if (wasDark) menu.dark.fire(); else menu.light.fire();
                                    after(400, () -> {
                                        check(app.theme.look() == Theme.Look.ORIGINAL && !root.getStyleClass().contains("visual-pelicula")
                                                && app.timelineView.rowHeightForTest(main) == rowBefore, "voltar para o Original deixa tudo como era");
                                        check(ProjectFile.toJson(app.project).equals(before), "trocar de tema não mexe no projeto");
                                        edgeRollTest(then);
                                    });
                                });
                            });
                        });
                    });
                });
            });
        });
    }

    /** A timeline passa do fim do vídeo: o fim fica no meio da tela, dá para soltar mais coisa ali, e a agulha para no fim. */
    private void pastEndTest(Runnable then) {
        TimelineView tv = app.timelineView;
        long total = new Timeline(app.project).totalMs();
        double middle = (TimelineView.HEAD_W + tv.rightEdgeForTest()) / 2;
        tv.scrollByForTest(1e9);
        check(!tv.isFit() && Math.abs(tv.endXForTest() - middle) < 3, String.format(java.util.Locale.ROOT,
                "rolar além do fim: o fim do vídeo fica no meio da timeline (x %.0f, meio %.0f)", tv.endXForTest(), middle));
        double past = tv.endXForTest() + 80;
        // um vídeo solto de verdade por cima, 1 s ou mais depois do fim: fica onde caiu e o vídeo passa a ir até ele
        String was = ProjectFile.toJson(app.project);
        Project.Media clip = app.project.media.get(0);
        TimelineView.Drop free = tv.dropAt(past, tv.yOf(null), Project.TrackKind.VIDEO, false, 12000);
        String put = app.dropMedia(new EditorApp.Dragged(clip, List.of(), false, Project.TrackKind.VIDEO, false, 12000, "t"), free);
        Project.Clip there = put == null ? null : app.project.clip(put);
        check(free != null && free.startMs() > total && there != null && there.timelineStartMs == free.startMs()
                && new Timeline(app.project).totalMs() == there.timelineStartMs + there.durationMs(),
                "soltar um vídeo por cima depois do fim: ele fica onde caiu (" + (there == null ? "não entrou" : there.timelineStartMs + " ms") + ") e a timeline cresce até ele");
        app.undo();
        check(ProjectFile.toJson(app.project).equals(was), "Ctrl+Z tira o vídeo solto depois do fim");
        tv.scrollByForTest(1e9);
        past = tv.endXForTest() + 80;
        TimelineView.Drop main = tv.dropAt(past, tv.yOf(app.project.main.id), Project.TrackKind.VIDEO, false, 1000);
        check(main != null && main.mainIndex() == app.project.clips.size(), "soltar depois do fim na principal: entra no fim dela (" + main + ")");
        tv.clickForTest(past, 6, false, false, 1);
        check(app.player.positionMs() <= total, "clicar no vazio depois do fim leva a agulha até o fim, e não além (" + app.player.positionMs() + " de " + total + ")");
        after(300, () -> {
            shot("prova-depois-do-fim.png");
            after(400, () -> {
                tv.scrollByForTest(-1e9);
                check(tv.isFit(), "rolar de volta até o começo mostra tudo de novo");
                then.run();
            });
        });
    }

    /** Agulha arrastada até a beirada com zoom: a timeline rola sozinha para a frente e para trás. */
    private void edgeRollTest(Runnable then) {
        line("");
        line("AGULHA NA BEIRADA");
        TimelineView tv = app.timelineView;
        app.player.pause();
        app.player.seek(0);
        for (int i = 0; i < 6; i++) tv.zoom(1.5);
        after(400, () -> {
            double right = tv.rightEdgeForTest(), s0 = tv.scrollForTest();
            tv.holdCursorForTest(right - 200, right - 4); // segura quase na beirada, sem mexer o mouse
            after(900, () -> {
                double s1 = tv.scrollForTest(), x = tv.cursorXForTest();
                check(s1 > s0 + 50, String.format(java.util.Locale.ROOT, "segurar na beirada direita: a timeline anda sozinha (%.0f para %.0f ms)", s0, s1));
                check(x <= right + 1 && x > right - 40, String.format(java.util.Locale.ROOT, "a agulha fica junto do mouse (x %.0f, beirada %.0f)", x, right));
                tv.dropCursorForTest(right - 4);
                after(500, () -> {
                    double s2 = tv.scrollForTest();
                    after(500, () -> {
                        check(tv.scrollForTest() == s2, "soltou: para de andar e a tela não pula");
                        tv.holdCursorForTest(right - 200, TimelineView.HEAD_W + 4);
                        after(900, () -> {
                            double s3 = tv.scrollForTest();
                            check(s3 < s2 - 50, String.format(java.util.Locale.ROOT, "segurar na beirada esquerda: anda para trás (%.0f para %.0f ms)", s2, s3));
                            tv.dropCursorForTest(right - 200);
                            tv.fit();
                            pastEndTest(() -> {
                                app.player.seek(0);
                                after(300, then);
                            });
                        });
                    });
                });
            });
        });
    }

    /** Preferências só na memória: o autoteste troca de tema à vontade e as do usuário ficam como estão, mesmo se ele parar no meio. */
    static final class MemoryPrefs extends java.util.prefs.AbstractPreferences {
        private final java.util.Map<String, String> map = new java.util.HashMap<>();
        MemoryPrefs() { super(null, ""); }
        @Override protected void putSpi(String k, String v) { map.put(k, v); }
        @Override protected String getSpi(String k) { return map.get(k); }
        @Override protected void removeSpi(String k) { map.remove(k); }
        @Override protected void removeNodeSpi() { map.clear(); }
        @Override protected String[] keysSpi() { return map.keySet().toArray(String[]::new); }
        @Override protected String[] childrenNamesSpi() { return new String[0]; }
        @Override protected java.util.prefs.AbstractPreferences childSpi(String name) { return new MemoryPrefs(); }
        @Override protected void syncSpi() { }
        @Override protected void flushSpi() { }
    }

    // ---------------- Ver em tela cheia: o próprio visor ocupando a tela

    private void phaseFullScreen() {
        line("");
        line("VER EM TELA CHEIA");
        app.player.pause();
        app.player.seek(0);
        long total = new com.emgn.newzeditor.model.Timeline(app.project).mainTotalMs();
        javafx.scene.Parent root = app.stage.getScene().getRoot();
        double small = app.screen.getWidth();
        long t0 = System.nanoTime();
        if (root.lookup("#tela-cheia") instanceof javafx.scene.control.Button b) b.fire();
        FullScreen w = app.fullScreen;
        check(w != null, "o botão de tela cheia (ao lado do tempo) abre o vídeo");
        if (w == null) { after(300, this::nextPart); return; }
        waitFor(() -> app.player.isPlaying() && app.player.positionMs() > 100, t0, 10, ok -> {
            check(ok, String.format(java.util.Locale.ROOT, "já começa a tocar, sem preparar nada (%.1f s)", (System.nanoTime() - t0) / 1e9));
            check(w.fullScreenForTest() && app.screen.getScene() == w.stageForTest().getScene(), "abre direto em tela cheia, com o visor do editor");
            check(app.screen.getWidth() >= w.stageForTest().getWidth() - 2 && app.screen.getHeight() >= w.stageForTest().getHeight() - 2 && app.screen.getWidth() > small,
                    String.format(java.util.Locale.ROOT, "o vídeo ocupa a tela toda (%.0f × %.0f; no editor, %.0f de largura)", app.screen.getWidth(), app.screen.getHeight(), small));
            check(!w.stageForTest().isFullScreen() && !w.stageForTest().isAlwaysOnTop(), "e deixa outro programa passar na frente (Alt+Tab)");
            check(!app.handles.pane.isVisible(), "as alças de edição não aparecem");
            check(Math.abs(app.captionOverlay.getFont().getSize() - app.frame.height() * 0.05) < 1, String.format(java.util.Locale.ROOT, "a legenda cresce junto, do tamanho que sai no MP4 (letra de %.0f px)", app.captionOverlay.getFont().getSize()));
            long from = app.player.positionMs(), at = System.nanoTime();
            List<Long> lags = new ArrayList<>();
            java.util.Set<Long> frames = new java.util.HashSet<>();
            for (int k = 1; k <= 30; k++) after(k * 50L, () -> { lags.add(Math.abs(app.player.lagForTest())); frames.add(app.player.mediaMsForTest()); });
            after(1600, () -> {
                long moved = app.player.positionMs() - from, real = (System.nanoTime() - at) / 1_000_000;
                java.util.Collections.sort(lags);
                check(Math.abs(moved - real) < 250, "o tempo anda junto com o relógio (" + moved + " ms em " + real + " ms)");
                check(frames.size() >= 15 && lags.get(26) <= 100, "a imagem anda junto com o som (" + frames.size() + " quadros diferentes em 30 olhadas; 90 % até " + lags.get(26) + " ms)");
                check(app.player.readWidthForTest() >= Math.min(960, app.screen.getWidth()), "os quadros são lidos no tamanho da tela (" + app.player.readWidthForTest() + " px)");
                check(w.controlsForTest(), "os botões aparecem com o mouse mexendo");
                w.mouseIdleForTest();
                app.player.seek(5000);
                after(800, () -> {
                    check(app.player.positionMs() >= 5000 && app.player.positionMs() < 7000 && app.player.isPlaying(), "pular para 0:05 continua dali (" + app.player.positionMs() + " ms)");
                    check(!w.controlsForTest(), "os botões somem com o mouse parado");
                    shotOf(w.stageForTest(), "prova-tela-cheia.png");
                    app.player.seek(total - 300);
                    waitFor(() -> !app.player.isPlaying(), System.nanoTime(), 4, end -> {
                        check(end && app.player.positionMs() >= total - 100, "no fim do vídeo para sozinho (" + app.player.positionMs() + " de " + total + " ms)");
                        after(150, () -> {
                            check(w.controlsForTest(), "parado, os botões voltam");
                            press(KeyCode.SPACE);
                            waitFor(() -> app.player.isPlaying() && app.player.positionMs() > 300, System.nanoTime(), 5, again -> {
                                check(again && app.player.positionMs() < 3000, "Espaço no fim toca de novo do começo (" + app.player.positionMs() + " ms)");
                                long stopAt = app.player.positionMs();
                                press(KeyCode.ESCAPE);
                                check(app.fullScreen == null && !w.fullScreenForTest() && !app.player.isPlaying() && Math.abs(app.player.positionMs() - stopAt) < 300,
                                        "Esc volta a editar, parado onde estava (" + app.player.positionMs() + " ms)");
                                after(400, () -> {
                                    check(app.screen.getScene() == app.stage.getScene() && Math.abs(app.screen.getWidth() - small) < 2 && app.handles.pane.isVisible(), "o visor volta para o lugar dele");
                                    check(!Files.exists(app.file.getParent().resolve(".newz-cache/previa/montagem")), "nenhum vídeo foi preparado nem gravado no disco");
                                    nextPart();
                                });
                            });
                        });
                    });
                });
            });
        });
    }

    private void waitFor(java.util.function.BooleanSupplier cond, long t0, int maxS, java.util.function.Consumer<Boolean> done) {
        if (cond.getAsBoolean()) { done.accept(true); return; }
        if (System.nanoTime() - t0 > maxS * 1_000_000_000L) { done.accept(false); return; }
        after(250, () -> waitFor(cond, t0, maxS, done));
    }

    // ---------------- Desempenho (medida, não falha): $env:NEWZ_AUTOTESTE_FASE="desempenho"

    private static double cpuLoad() {
        java.lang.management.OperatingSystemMXBean b = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
        return b instanceof com.sun.management.OperatingSystemMXBean s ? s.getProcessCpuTime() / 1e6 : -1; // ms de CPU do processo
    }

    private String drawStats(int n) {
        TimelineView tv = app.timelineView;
        long[] t = new long[n];
        for (int i = 0; i < n; i++) { long a = System.nanoTime(); tv.redraw(); t[i] = System.nanoTime() - a; }
        java.util.Arrays.sort(t);
        double sum = 0; for (long x : t) sum += x;
        return String.format(java.util.Locale.ROOT, "média %.2f ms, pior %.2f ms", sum / n / 1e6, t[n - 1] / 1e6);
    }

    private void perfTest(Runnable then) {
        line("");
        Project p = app.project;
        int clips = p.tracks.stream().mapToInt(tr -> tr.clips.size()).sum();
        line("D) DESEMPENHO (" + clips + " itens, " + Main.fmt(new Timeline(p).totalMs()) + ", " + Runtime.getRuntime().availableProcessors() + " núcleos, " + com.emgn.newzeditor.io.PerfProfile.current().name() + ")");
        app.timelineView.fit();
        line("   timeline inteira: " + drawStats(40));
        app.timelineView.zoom(12);
        line("   timeline com zoom: " + drawStats(40));
        app.timelineView.fit();
        long from = Long.parseLong(System.getenv().getOrDefault("NEWZ_AUTOTESTE_DE", "60000"));
        app.player.seek(from);
        after(1500, () -> {
            long[] gaps = new long[1]; int[] frames = new int[1], slow = new int[1];
            long[] last = {0};
            javafx.animation.AnimationTimer fps = new javafx.animation.AnimationTimer() {
                @Override public void handle(long now) {
                    if (last[0] != 0) { long g = now - last[0]; gaps[0] = Math.max(gaps[0], g); if (g > 50_000_000L) slow[0]++; }
                    last[0] = now; frames[0]++;
                }
            };
            TimelineView tv = app.timelineView;
            long drawNs0 = tv.drawNsForTest, draws0 = tv.drawsForTest;
            double cpu0 = cpuLoad(); long w0 = System.nanoTime();
            java.lang.management.ThreadMXBean tmx = java.lang.management.ManagementFactory.getThreadMXBean();
            java.util.Map<Long, Long> t0 = new java.util.HashMap<>();
            for (long id : tmx.getAllThreadIds()) t0.put(id, tmx.getThreadCpuTime(id));
            fps.start();
            app.player.play();
            after(10_000, () -> {
                fps.stop();
                app.player.pause();
                double secs = (System.nanoTime() - w0) / 1e9, cpu = (cpuLoad() - cpu0) / 1000 / secs;
                long dn = tv.drawNsForTest - drawNs0, dc = tv.drawsForTest - draws0;
                line(String.format(java.util.Locale.ROOT, "   tocando 10 s: %.0f quadros/s, %d quadros lentos (>50 ms), pior %.0f ms", frames[0] / secs, slow[0], gaps[0] / 1e6));
                line(String.format(java.util.Locale.ROOT, "   CPU do editor: %.0f%% de 1 núcleo; timeline: %d desenhos, %.1f ms/s", cpu * 100, dc, dn / 1e6 / secs));
                java.util.List<String> top = new java.util.ArrayList<>();
                for (long id : tmx.getAllThreadIds()) {
                    java.lang.management.ThreadInfo ti = tmx.getThreadInfo(id);
                    long c = tmx.getThreadCpuTime(id) - t0.getOrDefault(id, 0L);
                    if (ti != null && c > 200_000_000L) top.add(String.format(java.util.Locale.ROOT, "%06d %s %.0f%%", c / 1_000_000, ti.getThreadName(), c / 1e7 / secs));
                }
                top.sort(java.util.Comparator.reverseOrder());
                for (int i = 0; i < Math.min(6, top.size()); i++) line("     " + top.get(i).substring(7));
                System.gc();
                Runtime r = Runtime.getRuntime();
                line("   memória: " + (r.totalMemory() - r.freeMemory()) / (1 << 20) + " MB usados de " + r.maxMemory() / (1 << 20) + " MB");
                then.run();
            });
        });
    }

    // ---------------- Velocidade do trecho (v6)

    private void phaseSpeed() {
        line("");
        line("VELOCIDADE");
        String start = ProjectFile.toJson(app.project);
        String c1 = app.project.clips.get(0).id;
        long span = app.project.clips.get(0).sourceSpanMs();
        long total0 = new Timeline(app.project).mainTotalMs();
        app.selectClip(c1);
        app.setClipSpeed(c1, 2);
        Project.Clip c = app.project.clip(c1);
        check(c.speed != null && c.speed == 2 && c.durationMs() == span / 2
                        && new Timeline(app.project).mainTotalMs() == total0 - span / 2,
                "2× deixa o " + c1 + " com metade do tempo na timeline (" + Main.fmt(c.durationMs()) + ")");
        check(app.speedPanel.slider.getValue() == 1 && !app.speedRailB.isDisable(), "o painel Velocidade mostra 2×");
        check(ProjectFile.toJson(app.project).contains("\"speed\": 2"), "o JSON grava \"speed\": 2");
        app.showDetails(EditorApp.SPEED_TAB);
        app.player.seek(0);
        after(600, () -> {
            app.player.play();
            long[] at = new long[2];
            after(400, () -> {
                at[0] = System.nanoTime(); at[1] = app.player.positionMs();
                after(1000, () -> {
                    long wall = (System.nanoTime() - at[0]) / 1_000_000, moved = app.player.positionMs() - at[1];
                    app.player.pause();
                    check(Math.abs(moved - wall) < 250, "tocando a 2×: a agulha anda junto com o relógio (" + moved + " ms em " + wall + " ms)");
                    shot("prova-velocidade.png");
                    after(500, () -> {
                        app.undo();
                        check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z volta a velocidade normal");
                        fastSpeed(c1, start);
                    });
                });
            });
        });
    }

    /** Até 100× (v16): o trecho curto não some, fica mudo acima de 10×, e o corte depois dele mostra a imagem certa. */
    private void fastSpeed(String c1, String start) {
        app.selectClip(c1);
        app.setClipSpeed(c1, 20);
        Project.Clip c = app.project.clip(c1);
        check(c.speed() == 20 && c.durationMs() == 200 && Math.abs(app.speedPanel.slider.getValue() - 3) < 1e-9, "20×: 4 s viram " + c.durationMs() + " ms, e a régua vai para a marca de 20×");
        check(app.speedPanel.silent.isVisible() && app.audio.gainAt(c1, 100) <= 0, "acima de 10× o painel avisa que fica sem som, e fica");
        app.setClipSpeed(c1, 100);
        check(c.speed() == 40 && c.durationMs() == com.emgn.newzeditor.model.ClipEdit.MIN_MS && app.statusLabel.getText().contains(TimelineView.speedLabel(40)),
                "100× num trecho de 4 s: vai só até 40×, para não sumir da timeline, e avisa (" + app.statusLabel.getText() + ")");
        String c2 = app.project.clips.get(1).id;
        app.timelineView.select(List.of(c1, c2));
        app.setClipSpeed(c1, 10);
        check(app.project.clip(c1).speed() == 10 && app.project.clip(c2).speed() == 10 && !app.speedPanel.silent.isVisible(), "dois escolhidos: os dois a 10×, ainda com som");
        app.undo();
        app.timelineView.select(List.of(c1));
        app.selectClip(c1);
        app.player.seek(0);
        after(900, () -> {
            app.player.play();
            after(1100, () -> {
                app.player.pause();
                long at = app.player.positionMs(), shown = app.player.mediaMsForTest();
                Timeline.Position pos = new Timeline(app.project).locate(at);
                check(pos.clipIndex() == 1 && Math.abs(shown - pos.sourceMs()) < 150, "tocou o trecho a 40× e o corte: a imagem é a do trecho seguinte (" + app.player.currentForTest() + ", esperado " + pos.sourceMs() + ")");
                shot("prova-velocidade-rapida.png");
                after(500, () -> {
                    for (int i = 0; i < 5 && !ProjectFile.toJson(app.project).equals(start); i++) app.undo();
                    check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z desfaz tudo");
                    app.dirty = false;
                    after(300, this::nextPart);
                });
            });
        });
    }

    // ---------------- F: várias faixas (timeline e prévia)

    private String musicClip, overClip;
    /** IDs das faixas da música e do vídeo por cima (faixas livres: "f1", "f2"... na v4). */
    private String A1 = "a1", V2 = "v2";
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
        Path music = testMusic();
        app.player.seek(1000);
        app.addMediaFiles(List.of(music), true); // como soltar na timeline
        Project.Track a1t = app.project.extraTracks().stream().filter(t -> !t.clips.isEmpty()).findFirst().orElse(null);
        if (a1t != null) A1 = a1t.id;
        musicClip = a1t == null || a1t.clips.isEmpty() ? null : a1t.clips.get(0).id;
        Project.Clip mc = musicClip == null ? null : app.project.clip(musicClip);
        check(mc != null && mc.timelineStartMs == 1000 && app.project.isBelowMain(a1t),
                "arquivo só de áudio (m4a) entra como música: faixa " + A1.toUpperCase() + " embaixo da principal, a partir do cursor (1 s)");
        check(app.problems.stream().anyMatch(x -> x.message().contains("passa do fim")), "aviso: a música inteira passa do fim do vídeo principal");
        app.edit("teste: música de 2 s a 7 s do original", () -> { mc.sourceInMs = 2000; mc.sourceOutMs = 7000; });
        check(app.problems.stream().noneMatch(com.emgn.newzeditor.model.Problem::isError)
                && app.problems.stream().noneMatch(x -> x.message().contains("passa do fim")), "sem erro e sem aviso de passar do fim");
        check(tv.rows().size() == 3, "timeline mostra a faixa de áudio (3 linhas)");

        // tocar de 0 a ~7 s: a música toca pelo motor de som (um relógio só), sem player próprio para correr atrás
        musicSamples.clear();
        app.player.setTickListener(t -> musicSamples.add(new long[]{t.timelineMs(), Math.round(app.audio.gainAt(musicClip, t.timelineMs()) * 1000),
                app.layers.shownMsForTest(musicClip) < 0 && app.layers.openReadersForTest() == 0 ? 0 : 1}));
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
        int inside = 0, loud = 0, outsideLoud = 0, withPlayer = 0;
        for (long[] s : musicSamples) {
            long tl = s[0];
            if (tl >= 1100 && tl <= 5900) { inside++; if (s[1] > 0) loud++; }
            if ((tl < 950 || tl > 6050) && s[1] > 0) outsideLoud++;
            if (s[2] == 1) withPlayer++;
        }
        line("   Música pelo motor de som: " + loud + "/" + inside + " leituras soando dentro do trecho; " + outsideLoud + " fora; leituras com player próprio: " + withPlayer);
        check(inside > 50 && loud == inside, "a música soa em todo o trecho (" + loud + "/" + inside + ")");
        check(outsideLoud == 0, "a música fica calada fora do trecho");
        check(withPlayer == 0, "a música não tem player próprio (nada corre atrás do relógio)");
        check(app.audio.pendingCount() == 0, "o som da música ficou pronto");
    }

    private void phaseF2() {
        TimelineView tv = app.timelineView;
        Project.Track a1 = app.project.track(A1);
        Project.Clip mc = app.project.clip(musicClip);
        // mudo e solo pelo teclado na faixa escolhida
        tv.selectTrack(A1);
        tv.requestFocus();
        press(KeyCode.M);
        a1 = app.project.track(A1);
        check(a1.muted && app.layers.volumeOf(a1, app.project.clip(musicClip)) == 0, "M deixa a faixa A1 muda (volume 0 na prévia)");
        press(KeyCode.Z, "ctrl");
        a1 = app.project.track(A1);
        check(!a1.muted, "Ctrl+Z tira o mudo");
        press(KeyCode.S, "shift");
        check(app.soloTracks.contains(A1) && app.mainVolume(app.project.clips.get(0)) == 0
                && app.layers.volumeOf(a1, app.project.clip(musicClip)) == 1, "Shift+S: solo na A1 cala o vídeo principal");
        press(KeyCode.S, "shift");
        check(app.soloTracks.isEmpty() && app.mainVolume(app.project.clips.get(0)) == 1, "Shift+S de novo tira o solo");
        app.setTrackVolume(a1, 50);
        a1 = app.project.track(A1);
        check(a1.volume != null && Math.abs(a1.volume - 0.5) < 0.001
                && Math.abs(app.layers.volumeOf(a1, app.project.clip(musicClip)) - 0.5) < 0.001, "volume da faixa em 50 %");

        // vídeo por cima, de 2 s em diante
        app.player.seek(2000);
        overClip = app.placeOnTrack(app.project.media.get(0), Project.TrackKind.VIDEO);
        Project.Clip oc = app.project.clip(overClip);
        app.edit("teste: vídeo por cima de 2 s a 4 s", () -> { oc.sourceInMs = 8000; oc.sourceOutMs = 10000; });
        V2 = app.project.trackOf(oc).id;
        check(!V2.equals(A1) && !app.project.isBelowMain(app.project.track(V2)) && tv.rows().size() == 4,
                "\"Por cima\" cria a faixa " + V2.toUpperCase() + " acima da principal (4 linhas na timeline)");
        app.player.seek(3000);
        long waitStart = System.nanoTime();
        waitOverlay(0, () -> {
            line("   (vídeo por cima no ponto certo depois de " + (System.nanoTime() - waitStart) / 1_000_000 + " ms)");
            check(app.layers.layerVisible(V2), "em 3 s o vídeo por cima aparece na prévia");
            long cur = app.layers.shownMsForTest(overClip);
            check(Math.abs(cur - 9000) <= 40, "e mostra o ponto certo do original (9 s; mostra " + cur + " ms)");
            app.toggleTrack(V2, "escondida");
            after(200, () -> {
                check(!app.layers.layerVisible(V2), "olho fechado: a faixa V2 some da prévia");
                press(KeyCode.Z, "ctrl");
                app.player.seek(5000);
                after(300, () -> {
                    check(!app.layers.layerVisible(V2), "em 5 s (fora do trecho) o vídeo por cima não aparece");
                    mkvOverlayTest(this::phaseF3);
                });
            });
        });
    }

    /** GIF (0,6 s: 6 quadros) por cima durante 4 s e uma foto .jfif: os dois aparecem na prévia, e o GIF repete no relógio dela. */
    private void gifTest(Runnable then) {
        Path midia = app.file.getParent().resolve("midia"), gif = midia.resolve("cores.gif"), jpg = midia.resolve("foto.jpg"), photo = midia.resolve("foto.jfif");
        Path webp = midia.resolve("azul.webp"), fake = midia.resolve("azul.png"); // WebP com nome de .png, como a logo que derrubava a exportação
        try {
            ffmpegForTest("-f", "lavfi", "-i", "testsrc=s=160x90:r=10:d=0.6", gif.toString());
            ffmpegForTest("-f", "lavfi", "-i", "color=c=red:s=160x90", "-frames:v", "1", jpg.toString());
            Files.move(jpg, photo, StandardCopyOption.REPLACE_EXISTING);
            ffmpegForTest("-f", "lavfi", "-i", "color=c=blue:s=160x90", "-frames:v", "1", webp.toString());
            Files.move(webp, fake, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) { fail("não consegui gerar o GIF: " + e.getMessage()); then.run(); return; }
        check(EditorApp.isMediaFile(photo) && EditorApp.isMediaFile(gif), "a biblioteca aceita .jfif e .gif");
        app.edit("teste: GIF e .jfif por cima", () -> {
            for (Path f : List.of(gif, photo, fake)) {
                Project.Media m = new Project.Media();
                m.id = f == gif ? "gif1" : f == photo ? "jfif1" : "falsa1";
                m.path = "midia/" + f.getFileName();
                if (f == gif) m.durationMs = 600L;
                app.project.media.add(m);
                Project.Clip c = new Project.Clip();
                c.id = f == gif ? "cg1" : f == photo ? "cj1" : "cw1";
                c.mediaId = m.id;
                c.sourceInMs = 0;
                c.sourceOutMs = f == gif ? 4000 : 1000;
                c.timelineStartMs = f == gif ? 1000L : 5500L;
                com.emgn.newzeditor.model.ClipEdit.placeOnFreeTrack(app.project, c, Project.TrackKind.VIDEO);
            }
        });
        check(app.problems.stream().noneMatch(com.emgn.newzeditor.model.Problem::isError), "GIF mais comprido que o arquivo não é erro (ele repete)");
        String gt = app.project.trackOf(app.project.clip("cg1")).id, jt = app.project.trackOf(app.project.clip("cj1")).id, wt = app.project.trackOf(app.project.clip("cw1")).id;
        List<Integer> seen = new ArrayList<>();
        long[] at = {1050, 1250, 1650, 1850, 4650, 4850}; // o 1º e o 3º desenho (quadros 1 e 7, a 30 por segundo), em três voltas
        app.player.seek(at[0]);
        after(1200, () -> gifStep(at, 0, seen, () -> {
            check(seen.equals(List.of(1, 7, 1, 7, 1, 7)) && app.layers.layerVisible(gt), "o GIF anda e repete na prévia até o fim do trecho: quadros " + seen);
            app.player.seek(6000);
            after(500, () -> {
                check(app.layers.layerVisible(jt), "a foto .jfif aparece por cima na prévia");
                waitFor(() -> blueImage(wt), System.nanoTime(), 6, ok -> {
                    check(ok, "um WebP com nome de .png aparece por cima na prévia");
                    check(!com.emgn.newzeditor.io.MediaPaths.fxShows(fake.toString()), "e a timeline e a biblioteca usam a miniatura do ffmpeg para ele");
                    then.run();
                });
            });
        }));
    }

    private boolean blueImage(String track) {
        javafx.scene.image.Image i = app.layers.layerImageForTest(track);
        if (i == null || i.isError() || i.getProgress() < 1 || i.getWidth() < 1) return false;
        javafx.scene.paint.Color c = i.getPixelReader().getColor((int) i.getWidth() / 2, (int) i.getHeight() / 2);
        return c.getBlue() > 0.8 && c.getRed() < 0.2;
    }

    private void gifStep(long[] at, int i, List<Integer> seen, Runnable then) {
        if (i == at.length) { then.run(); return; }
        app.player.seek(at[i]);
        after(150, () -> { seen.add(app.layers.gifFrameForTest("cg1")); gifStep(at, i + 1, seen, then); });
    }

    private static void ffmpegForTest(String... args) throws IOException {
        List<String> cmd = new ArrayList<>(List.of(com.emgn.newzeditor.io.Exporter.ffmpegCommand(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String log = new String(p.getInputStream().readAllBytes());
        try { if (p.waitFor() != 0) throw new IOException(log); } catch (InterruptedException e) { throw new IOException(e); }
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
            check(app.layers.layerVisible(track) && ms < 3000, "o MKV por cima aparece na prévia sem esperar a cópia leve (em " + ms + " ms)");
            waitCopies(30, () -> {
            check(app.copies.hasCopy(key), "MKV: a prévia fez uma cópia em .newz-cache/previa");
            check(app.layers.layerVisible(track), "e continua na tela quando a cópia entra no lugar");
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
        });
    }

    private void waitMkv(String track, int waited, Runnable then) {
        if (app.layers.layerVisible(track) || waited >= 20000) { then.run(); return; }
        after(200, () -> waitMkv(track, waited + 200, then));
    }

    /** Espera (até 3 s) o vídeo por cima chegar ao ponto certo. */
    private void waitOverlay(int waited, Runnable then) {
        boolean ok = Math.abs(app.layers.shownMsForTest(overClip) - 9000) <= 40;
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
        check(tv.isFit(), "− afasta e para em tudo na tela");
        press(KeyCode.MINUS);
        check(!tv.isFit() && tv.pxPerMs() < px0 * 0.7, "− de novo afasta mais que isso");
        tv.fit();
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
        double y = tv.yOf(A1);

        // velocidade: cada quadro do arrasto (e o layout da janela depois dele) tem que caber folgado em 16 ms
        double[] v1 = tv.benchDragForTest(tv.xOf(tl.clipStartMs(0) + 300), tv.xOf(tl.clipStartMs(0) + 300) + 400, tv.yOf("v1"), 120);
        double[] a1 = tv.benchDragForTest(tv.xOf(ms0 + dur / 2), tv.xOf(ms0 + dur / 2) + 400, y, 120);
        line(String.format(java.util.Locale.ROOT, "   medida do arrasto (mediana em ms por quadro: regra+desenho / layout da janela / pintura): V1 %.2f / %.2f / %.2f · A1 %.2f / %.2f / %.2f",
                v1[0], v1[1], v1[2], a1[0], a1[1], a1[2]) + String.format(java.util.Locale.ROOT, " (tirado o custo do print: %.2f)", v1[3]));
        check(v1[0] + v1[1] + v1[2] < 10 && a1[0] + a1[1] + a1[2] < 10, "arrasto leve (mediana abaixo de 10 ms por quadro, a tela tem 16 ms)");
        check(ProjectFile.toJson(app.project).equals(start), "medir o arrasto não mudou o projeto");

        // agulha arrastada na régua com mouse rápido (8 eventos por quadro)
        double sx0 = tv.xOf(200), sx1 = tv.xOf(tl.mainTotalMs() - 500);
        double[] sc = tv.benchScrubForTest(sx0, sx1, 60);
        line(String.format(java.util.Locale.ROOT, "   medida da agulha (8 eventos do mouse por quadro, 60 quadros): mediana %.2f ms, média %.2f ms, pior quadro %.2f ms",
                sc[0], sc[2], sc[3]));
        check(sc[0] < 10, "arrastar a agulha é leve (mediana abaixo de 10 ms por quadro)");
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
        tv.dragForTest(x, tv.yOf(A1), x, tv.yOf(a2), true);
        check(app.project.track(a2).clips.stream().anyMatch(c -> c.id.equals(musicClip)) && app.project.clip(musicClip).timelineStartMs == ms0,
                "arrastar para baixo leva a música para a faixa " + a2.toUpperCase() + ", no mesmo instante");
        press(KeyCode.Z, "ctrl");
        press(KeyCode.Z, "ctrl");
        check(app.project.track(a2) == null && app.project.track(A1).clips.stream().anyMatch(c -> c.id.equals(musicClip)), "Ctrl+Z 2× volta tudo");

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
        app.toggleTrack(A1, "travada");
        String locked = ProjectFile.toJson(app.project);
        tv.dragForTest(tv.xOf(ms0 + dur / 2), y, tv.xOf(ms0 + dur / 2 + 1000), y, true);
        check(ProjectFile.toJson(app.project).equals(locked), "faixa travada: arrastar não mexe");
        app.toggleTrack(A1, "travada");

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
        check(nt != null && !nt.main && !app.project.isBelowMain(nt) && app.project.tracks.size() == tracks + 1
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
                double ya = tv.yOf(A1);
                tv.dragForTest(tv.xOf(mm), ya, tv.xOf(mm), ya + TimelineView.AUDIO_H * 1.5, true);
                Project.Track at = app.project.trackOf(app.project.clip(musicClip));
                check(at != null && !at.id.equals(A1) && app.project.isBelowMain(at)
                        && app.project.tracks.get(0) == at, "arrastar a música para baixo de tudo cria a faixa " + (at == null ? "?" : at.id.toUpperCase()));
                press(KeyCode.Z, "ctrl");

                // vídeo por cima arrastado para dentro da principal, no começo
                Project.Clip oc = app.project.clip(overClip);
                long om = oc.timelineStartMs + oc.durationMs() / 2;
                tv.dragForTest(tv.xOf(om), tv.yOf(V2), tv.xOf(100), tv.yOf("v1"), true);
                check(app.project.clips.get(0).id.equals(overClip) && app.project.clip(overClip).timelineStartMs == null,
                        "arrastar o vídeo por cima para a principal: entra no começo (" + app.project.clips.stream().map(c -> c.id).toList() + ")");
                press(KeyCode.Z, "ctrl");
                check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z volta tudo como estava");
                dragWhilePlayingTest(this::nextPart);
            });
        });
    }

    /** Shift+clique escolhe do primeiro ao último, o volume muda em todos os escolhidos e a barra de rolar as faixas anda. */
    private void shiftVolumeTest(Runnable then) {
        line("");
        line("SHIFT+CLIQUE, VOLUME DE VÁRIOS E BARRA DAS FAIXAS");
        TimelineView tv = app.timelineView;
        String start = ProjectFile.toJson(app.project);
        String a = nextFreeId("c");
        String[] ids = {a, "", ""};
        app.edit("teste: 3 itens na mesma faixa", () -> {
            Project.Clip first = null;
            for (int i = 0; i < 3; i++) {
                Project.Clip o = new Project.Clip();
                o.id = i == 0 ? a : nextFreeId("c");
                ids[i] = o.id;
                o.mediaId = "m1"; o.timelineStartMs = 1000L + i * 1500L; o.sourceInMs = 0; o.sourceOutMs = 1000;
                if (i == 0) { com.emgn.newzeditor.model.ClipEdit.placeOnFreeTrack(app.project, o, Project.TrackKind.VIDEO); first = o; }
                else app.project.trackOf(first).clips.add(o);
            }
        });
        String tr = app.project.trackOf(app.project.clip(a)).id;
        tv.redraw();
        tv.clickForTest(tv.xOf(1500), tv.yOf(tr), false, false, 1);
        tv.clickForTest(tv.xOf(4500), tv.yOf(tr), true, false, 1);
        // escolhe os 3 e o que mais estiver na mesma faixa entre eles
        boolean range = tv.selection().containsAll(java.util.List.of(ids)) && tv.selection().stream().allMatch(id -> {
            Project.Clip o = app.project.clip(id);
            return app.project.trackOf(o).id.equals(tr) && o.timelineStartMs != null && o.timelineStartMs >= 1000 && o.timelineStartMs < 5000;
        });
        check(range, "clique no 1º e Shift+clique no 3º escolhe do 1º ao 3º (" + tv.selection() + ")");
        app.previewClipVolume(ids[1], 0.3); // arrastando a régua do painel Áudio
        app.setClipVolume(ids[1], 0.4);      // soltou
        boolean all = java.util.Arrays.stream(ids).allMatch(id -> Double.valueOf(0.4).equals(app.project.clip(id).volume));
        check(all, "o volume vale para os 3 escolhidos (-8 dB)");
        String beforeVoice = ProjectFile.toJson(app.project);
        app.selectClip(ids[1]);
        app.audioPanel.effects.get("robot").fire();
        check(java.util.Arrays.stream(ids).allMatch(id -> new Project.VoiceFx("robot", null).equals(app.project.clip(id).voice)), "o efeito na voz vale para os 3 escolhidos");
        app.undo();
        check(ProjectFile.toJson(app.project).equals(beforeVoice), "e um Ctrl+Z tira dos 3");
        // fade, cores e velocidade também valem para os 3 (cada um é um passo do desfazer)
        String afterVol = ProjectFile.toJson(app.project);
        app.setClipFades(ids[1], 300, 200);
        check(java.util.Arrays.stream(ids).allMatch(id -> Long.valueOf(300).equals(app.project.clip(id).fadeInMs) && Long.valueOf(200).equals(app.project.clip(id).fadeOutMs)),
                "o fade vale para os 3 escolhidos");
        Project.ColorAdjust warm = new Project.ColorAdjust();
        warm.temperature = 40;
        app.previewClipColor(ids[1], x -> x.temperature = 40); // arrastando a régua
        app.setClipColor(ids[1], warm);     // soltou
        check(java.util.Arrays.stream(ids).allMatch(id -> app.project.clip(id).color != null && app.project.clip(id).color.temperature == 40),
                "as cores valem para os 3 escolhidos");
        app.setClipSpeed(ids[1], 2.0);
        check(java.util.Arrays.stream(ids).allMatch(id -> Double.valueOf(2.0).equals(app.project.clip(id).speed)), "a velocidade vale para os 3 escolhidos");
        app.timelineView.requestFocus();
        press(KeyCode.Z, "ctrl");
        press(KeyCode.Z, "ctrl");
        press(KeyCode.Z, "ctrl");
        check(ProjectFile.toJson(app.project).equals(afterVol), "3 Ctrl+Z tiram velocidade, cores e fade dos 3");
        app.timelineView.requestFocus();
        press(KeyCode.Z, "ctrl");
        check(java.util.Arrays.stream(ids).allMatch(id -> app.project.clip(id).volume == null), "um Ctrl+Z volta o volume dos 3");
        press(KeyCode.Z, "ctrl");
        check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z tira os 3 itens");
        // Apagar tudo neste pedaço (Shift+Delete): sai o 1º trecho da principal e o texto depois dele anda junto
        String first = app.project.clips.get(0).id;
        long d = app.project.clips.get(0).durationMs();
        String tx = nextFreeId("x");
        app.edit("teste: texto depois do 1º trecho", () -> com.emgn.newzeditor.model.ClipEdit.placeOnFreeTrack(app.project,
                TextRenderer.newTextClip(tx, d + 500, 1000, "depois"), Project.TrackKind.TEXT));
        String withText = ProjectFile.toJson(app.project);
        app.selectClip(first);
        app.timelineView.requestFocus();
        press(KeyCode.DELETE, "shift");
        check(app.project.clip(first) == null && Long.valueOf(500).equals(app.project.clip(tx).timelineStartMs),
                "Shift+Delete apaga o pedaço do " + first + " em todas as faixas e o texto de depois anda junto (agora em " + app.project.clip(tx).timelineStartMs + " ms)");
        press(KeyCode.Z, "ctrl");
        check(ProjectFile.toJson(app.project).equals(withText), "Ctrl+Z volta o pedaço apagado");
        press(KeyCode.Z, "ctrl");
        check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z tira o texto do teste");
        // muitas faixas bem altas: aparece a barra de subir e descer, e arrastar ela rola as faixas
        String before = ProjectFile.toJson(app.project);
        app.edit("teste: 8 textos um em cima do outro", () -> {
            for (int i = 0; i < 8; i++) com.emgn.newzeditor.model.ClipEdit.placeOnFreeTrack(app.project,
                    TextRenderer.newTextClip(nextFreeId("x"), 1000, 2000, "faixa " + i), Project.TrackKind.TEXT);
        });
        tv.setRowScale(3.0);
        after(400, () -> {
            javafx.scene.control.ScrollBar vb = tv.vbarForTest();
            boolean shown = vb.isVisible() && vb.getWidth() >= 12;
            vb.setValue(vb.getMax());
            double y = tv.scrollYForTest();
            tv.setRowScale(1.0);
            app.timelineView.requestFocus();
            press(KeyCode.Z, "ctrl");
            check(ProjectFile.toJson(app.project).equals(before), "Ctrl+Z tira os 8 textos");
            check(shown && y > 0, "faixas que não cabem: barra de rolar com " + Math.round(vb.getWidth()) + " px, e arrastar ela desce as faixas (" + Math.round(y) + " px)");
            after(300, then);
        });
    }

    /** M4: escolher vários itens, juntar num bloco, arrastar junto, entrar no bloco, desfazer e apagar. */
    private void blocksTest(Runnable then) {
        line("");
        line("M4) BLOCOS NA TIMELINE");
        TimelineView tv = app.timelineView;
        String start = ProjectFile.toJson(app.project);
        String xid = nextFreeId("x"), oid = nextFreeId("c");
        app.edit("teste: texto e vídeo por cima", () -> {
            Project.Clip x = TextRenderer.newTextClip(xid, 1000, 2000, "BLOCO");
            com.emgn.newzeditor.model.ClipEdit.placeOnFreeTrack(app.project, x, Project.TrackKind.TEXT);
            Project.Clip o = new Project.Clip();
            o.id = oid; o.mediaId = "m1"; o.timelineStartMs = 1000L; o.sourceInMs = 0; o.sourceOutMs = 2000;
            com.emgn.newzeditor.model.ClipEdit.placeOnFreeTrack(app.project, o, Project.TrackKind.VIDEO);
        });
        String tx = app.project.trackOf(app.project.clip(xid)).id, vo = app.project.trackOf(app.project.clip(oid)).id;
        tv.redraw();
        // clique no texto e Ctrl+clique no vídeo por cima
        tv.clickForTest(tv.xOf(2000), tv.yOf(tx), false, false, 1);
        tv.clickForTest(tv.xOf(2000), tv.yOf(vo), false, true, 1);
        check(tv.selection().equals(java.util.Set.of(xid, oid)), "Ctrl+clique escolhe os dois (" + tv.selection() + ")");
        app.groupSelected();
        String g = app.project.clip(xid).groupId;
        check(g != null && g.equals(app.project.clip(oid).groupId) && app.project.group(g) != null, "Ctrl+G junta os dois num bloco (" + g + ")");
        // clique no vazio limpa; clique num item do bloco escolhe o bloco todo
        tv.clickForTest(tv.xOf(6000), tv.yOf(tx), false, false, 1);
        check(tv.selection().isEmpty(), "clique no vazio limpa a escolha");
        tv.clickForTest(tv.xOf(2000), tv.yOf(tx), false, false, 1);
        check(tv.selection().size() == 2, "clique num item do bloco escolhe o bloco todo");
        // arrastar o texto: o vídeo do bloco vai junto
        tv.dragForTest(tv.xOf(2000), tv.yOf(tx), tv.xOf(3000), tv.yOf(tx), true);
        long xs = app.project.clip(xid).timelineStartMs, os = app.project.clip(oid).timelineStartMs;
        check(Math.abs(xs - 2000) < 60 && xs == os, "arrastar um item do bloco leva os dois (texto " + xs + ", vídeo " + os + ")");
        check(app.project.trackOf(app.project.clip(xid)).id.equals(tx) && app.project.trackOf(app.project.clip(oid)).id.equals(vo),
                "cada item fica na sua faixa");
        after(500, () -> {
            shot("prova-blocos.png");
            after(300, () -> {
            // clique duplo: entra no bloco e o item anda sozinho
            tv.clickForTest(tv.xOf(xs + 1000), tv.yOf(tx), false, false, 2);
            check(g.equals(tv.insideGroup()), "clique duplo entra no bloco");
            tv.dragForTest(tv.xOf(xs + 1000), tv.yOf(tx), tv.xOf(xs + 1500), tv.yOf(tx), true);
            long xs2 = app.project.clip(xid).timelineStartMs, os2 = app.project.clip(oid).timelineStartMs;
            check(Math.abs(xs2 - (xs + 500)) < 60 && os2 == os, "dentro do bloco, o texto anda sozinho (texto " + xs2 + ", vídeo " + os2 + ")");
            check(g.equals(app.project.clip(xid).groupId), "e continua no bloco");
            tv.clickForTest(tv.xOf(7000), tv.yOf(tx), false, false, 1);
            check(tv.insideGroup() == null, "clique fora do bloco sai dele");
            // Ctrl+Shift+G desfaz o bloco
            tv.clickForTest(tv.xOf(xs2 + 1000), tv.yOf(tx), false, false, 1);
            app.ungroupSelected();
            check(app.project.groups.isEmpty() && app.project.clip(xid).groupId == null, "Ctrl+Shift+G desfaz o bloco; os itens ficam no lugar");
            // Shift + arrastar no vazio: caixa que pega os dois; Delete apaga os dois
            double top = Math.min(tv.yOf(tx), tv.yOf(vo)) - 15, bottom = Math.max(tv.yOf(tx), tv.yOf(vo)) + 15;
            tv.shiftBoxForTest(tv.xOf(200), top, tv.xOf(xs2 + 3000), bottom);
            check(tv.selection().equals(java.util.Set.of(xid, oid)), "Shift + arrastar faz uma caixa que escolhe os dois (" + tv.selection() + ")");
            // sem tecla: clicar no vazio tira a escolha; arrastar no vazio faz a caixa
            tv.clickForTest(tv.xOf(200), top, false, false, 1);
            check(tv.selection().isEmpty(), "clicar no vazio da faixa tira a escolha (" + tv.selection() + ")");
            tv.boxForTest(tv.xOf(200), top, tv.xOf(xs2 + 3000), bottom);
            check(tv.selection().equals(java.util.Set.of(xid, oid)), "arrastar no vazio (sem tecla) faz a caixa que escolhe os dois (" + tv.selection() + ")");
            // botão Selecionar: a caixa começa até em cima de um trecho, o clique põe e tira, e nada sai do lugar
            tv.clickForTest(tv.xOf(200), top, false, false, 1);
            String beforeSelect = ProjectFile.toJson(app.project);
            app.selectButton.fire();
            check(tv.selectMode() && app.selectButton.isSelected(), "botão Selecionar liga o modo de escolher área");
            tv.boxForTest(tv.xOf(xs2 + 2000), tv.yOf(tx), tv.xOf(os2 + 200), tv.yOf(vo));
            check(tv.selection().containsAll(java.util.Set.of(xid, oid)) && ProjectFile.toJson(app.project).equals(beforeSelect),
                    "arrastar começando em cima do texto escolhe os dois e não move nada (" + tv.selection() + ")");
            shot("prova-selecionar.png");
            tv.clickForTest(tv.xOf(xs2 + 1000), tv.yOf(tx), false, false, 1);
            boolean out = !tv.selection().contains(xid) && tv.selection().contains(oid);
            tv.clickForTest(tv.xOf(xs2 + 1000), tv.yOf(tx), false, false, 1);
            check(out && tv.selection().containsAll(java.util.Set.of(xid, oid)), "clicar no texto tira ele da escolha, e de novo põe (" + tv.selection() + ")");
            tv.dragForTest(tv.xOf(xs2 + 1000), tv.yOf(tx), tv.xOf(xs2 + 1500), tv.yOf(tx), true);
            long dx = app.project.clip(xid).timelineStartMs - xs2, dov = app.project.clip(oid).timelineStartMs - os2;
            check(dx > 300 && dx == dov, "arrastar um dos escolhidos leva os dois juntos (" + dx + " e " + dov + " ms)");
            app.undo();
            app.stage.getScene().getRoot().fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE, false, false, false, false));
            check(!tv.selectMode() && !app.selectButton.isSelected(), "Esc desliga o Selecionar");
            tv.boxForTest(tv.xOf(200), top, tv.xOf(xs2 + 3000), bottom);
            app.deleteSelected();
            check(app.project.clip(xid) == null && app.project.clip(oid) == null, "Delete apaga os itens escolhidos");
            check(app.project.track(tx) == null && app.project.track(vo) == null, "e as faixas que ficaram vazias somem");
            for (int i = 0; i < 10 && !ProjectFile.toJson(app.project).equals(start); i++) app.undo();
            check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z volta tudo");
            then.run();
            });
        });
    }

    /** M5: item fininho dá para pegar (e a timeline aproxima num item novo fino); salvar como modelo e pôr o modelo. */
    private void modelsTest(Runnable then) {
        line("");
        line("M5) MODELOS E ITEM FININHO");
        app.showLibraryTab(EditorApp.LIB_MODELS);
        TimelineView tv = app.timelineView;
        String start = ProjectFile.toJson(app.project);

        // item fininho: com a timeline afastada, 40 ms viram poucos pixels; mesmo assim dá para pegar
        tv.fit();
        String thin = nextFreeId("x");
        app.edit("teste: texto fininho", () -> com.emgn.newzeditor.model.ClipEdit.placeOnFreeTrack(app.project,
                TextRenderer.newTextClip(thin, 3000, 40, "FINO"), Project.TrackKind.TEXT));
        String ttx = app.project.trackOf(app.project.clip(thin)).id;
        tv.redraw();
        double w0 = tv.xOf(3040) - tv.xOf(3000);
        tv.clickForTest(tv.xOf(3020) + 4, tv.yOf(ttx), false, false, 1);
        check(w0 < 10 && tv.selection().contains(thin), "item de " + Math.round(w0 * 10) / 10.0 + " px dá para pegar com o mouse");
        boolean zoomed = tv.reveal(thin);
        double w1 = tv.xOf(3040) - tv.xOf(3000), cx = tv.xOf(3020);
        check(zoomed && w1 >= TimelineView.REVEAL_MIN_PX && cx > 0 && cx < tv.getWidth(),
                "item novo fininho: a timeline aproxima nele (" + Math.round(w1) + " px)");
        tv.fit();
        app.undo();
        check(app.project.clip(thin) == null, "Ctrl+Z tira o item fininho");

        // texto + vídeo por cima num bloco → salvar como modelo
        String xid = nextFreeId("x"), oid = nextFreeId("c");
        app.edit("teste: itens do modelo", () -> {
            Project.Clip x = TextRenderer.newTextClip(xid, 1000, 2000, "MODELO");
            com.emgn.newzeditor.model.ClipEdit.placeOnFreeTrack(app.project, x, Project.TrackKind.TEXT);
            Project.Clip o = new Project.Clip();
            o.id = oid; o.mediaId = "m1"; o.timelineStartMs = 1000L; o.sourceInMs = 0; o.sourceOutMs = 2000;
            com.emgn.newzeditor.model.ClipEdit.placeOnFreeTrack(app.project, o, Project.TrackKind.VIDEO);
        });
        tv.select(List.of(xid, oid));
        app.groupSelected();
        check(new java.util.HashSet<>(app.modelCandidates()).equals(java.util.Set.of(xid, oid)), "os itens escolhidos vão para o modelo");
        app.saveModel("Abertura teste", app.modelCandidates(), m -> {
            check(m != null && m.items() == 2 && m.durationMs() == 2000, "salvou o modelo com 2 itens de 2 s"
                    + (m == null ? "" : " (" + m.items() + ", " + m.durationMs() + " ms)"));
            if (m == null) { then.run(); return; }
            check(Files.isRegularFile(m.dir().resolve("midia").resolve("clipe-teste.mp4")) && Files.isRegularFile(m.file()),
                    "a mídia foi copiada para a pasta do modelo");
            Models.Model listed = app.modelBrowser.list.getItems().stream().filter(x -> x.name().equals("Abertura teste")).findFirst().orElse(null);
            check(listed != null && listed == app.modelBrowser.selected(), "aparece escolhido na seção MODELOS");
            // soltar o modelo na timeline: começa onde o mouse está
            TimelineView.Drop d = tv.dropAt(tv.xOf(6000), tv.yOf("v1"), Project.TrackKind.TEXT, true, m.durationMs());
            check(d != null && !d.main() && Math.abs(d.startMs() - 6000) < 200, "arrastar o modelo: entra no ponto do mouse (" + (d == null ? "-" : d.startMs()) + ")");
            int tracks = app.project.tracks.size();
            app.insertModel(listed, 6000, made -> {
                check(made.size() == 2, "o modelo entrou com 2 itens (" + made + ")");
                Project.Clip a = made.isEmpty() ? null : app.project.clip(made.get(0));
                check(a != null && a.timelineStartMs == 6000, "a partir do instante escolhido (6 s)");
                String g = a == null ? null : a.groupId;
                check(g != null && app.project.group(g) != null && "Abertura teste".equals(app.project.group(g).label)
                        && made.stream().allMatch(id -> g.equals(app.project.clip(id).groupId)), "num bloco com o nome do modelo");
                check(app.project.tracks.size() == tracks, "cabe nas faixas que já existem (livres ali)");
                check(new java.util.HashSet<>(tv.selection()).equals(new java.util.HashSet<>(made)), "o bloco novo fica escolhido");
                after(400, () -> {
                    shot("prova-modelos.png");
                    after(300, () -> {
                        for (int i = 0; i < 10 && !ProjectFile.toJson(app.project).equals(start); i++) app.undo();
                        check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z volta tudo");
                        try { app.modelBrowser.models.delete(listed); } catch (IOException e) { fail("não apagou o modelo: " + e.getMessage()); }
                        app.modelBrowser.refresh();
                        check(app.modelBrowser.list.getItems().isEmpty() && !Files.exists(listed.dir()), "apagar o modelo tira a pasta dele");
                        app.showLibraryTab(EditorApp.LIB_MEDIA);
                        then.run();
                    });
                });
            });
        });
    }

    /** Onde cada item das faixas extras está, para comparar: "x1@1000+1000 ". */
    private String places() {
        StringBuilder s = new StringBuilder();
        for (Project.Track t : app.project.extraTracks()) for (Project.Clip c : t.clips) s.append(c.id).append('@').append(c.timelineStartMs).append('+').append(c.durationMs()).append(' ');
        return s.toString().trim();
    }

    /** Montar o vídeo: tesoura só no escolhido, tela que não volta sozinha, mover entre faixas, inserir e apagar puxando tudo. */
    private void assembleTest() {
        line("");
        line("MONTAR: cortar o escolhido, mover entre faixas, inserir e apagar com tudo andando junto");
        TimelineView tv = app.timelineView;
        testMusic();
        app.edit("teste: música, efeito e textos", () -> {
            Project.Media s = new Project.Media();
            s.id = "mus"; s.path = "midia/musica-teste.m4a"; s.durationMs = app.probe.durationMs(app.file.getParent().resolve("midia/musica-teste.m4a")).orElse(12000);
            app.project.media.add(s);
            Project.Track low = new Project.Track(), fx = new Project.Track(), tx = new Project.Track(), top = new Project.Track();
            low.id = "musica"; fx.id = "efeito"; tx.id = "textos"; top.id = "topo";
            for (Project.Track t : List.of(low, fx, tx, top)) t.kind = Project.TrackKind.ANY;
            Project.Clip k = new Project.Clip(), e = new Project.Clip();
            k.id = "k1"; k.mediaId = "mus"; k.timelineStartMs = 0L; k.sourceInMs = 1000; k.sourceOutMs = 9000; // fora do ponto do vídeo: é música, não o áudio dele
            e.id = "e1"; e.mediaId = "mus"; e.timelineStartMs = 6000L; e.sourceOutMs = 700;
            low.clips.add(k);
            fx.clips.add(e);
            tx.clips.add(TextRenderer.newTextClip("x1", 1000, 1000, "um"));
            tx.clips.add(TextRenderer.newTextClip("x2", 5000, 1500, "dois"));
            top.clips.add(TextRenderer.newTextClip("y1", 7000, 800, "alto"));
            app.project.tracks.add(0, low);
            app.project.tracks.add(0, fx);
            app.project.tracks.add(tx);
            app.project.tracks.add(top);
        });
        String start = ProjectFile.toJson(app.project), at0 = places();
        int n0 = app.project.allClips().size(), rows0 = app.project.tracks.size();
        // tesoura
        tv.select(List.of());
        app.player.seek(1500);
        press(KeyCode.S);
        check(app.project.allClips().size() == n0 + 3, "S sem nada escolhido corta tudo debaixo da agulha: vídeo, música e texto (" + (app.project.allClips().size() - n0) + " cortes)");
        press(KeyCode.Z, "ctrl");
        tv.clickForTest(tv.xOf(1400), tv.yOf("textos"), false, false, 1);
        check(tv.selection().equals(java.util.Set.of("x1")), "um clique escolhe o texto (" + tv.selection() + ")");
        app.player.seek(1500);
        press(KeyCode.S);
        check(app.project.allClips().size() == n0 + 1 && app.project.track("textos").clips.size() == 3 && app.project.clips.size() == 2,
                "S com o texto escolhido corta só ele (" + (app.project.allClips().size() - n0) + " corte)");
        press(KeyCode.Z, "ctrl");
        tv.select(List.of("x1"));
        app.player.seek(3000);
        press(KeyCode.S);
        check(ProjectFile.toJson(app.project).equals(start) && app.statusLabel.getText().contains("Esc"), "escolhido fora da agulha: não corta nada e avisa (" + app.statusLabel.getText() + ")");
        press(KeyCode.ESCAPE);
        check(tv.selection().isEmpty(), "Esc tira a escolha");
        // mover entre faixas: o y1 desce até a faixa dos textos, em cima do x2
        double gx = tv.xOf(7300), ty = tv.yOf("textos"), dx = tv.xOf(6300) - tv.xOf(7300);
        tv.pressDragForTest(gx, tv.yOf("topo"), gx + dx, ty, true);
        after(200, () -> {
            check("textos".equals(tv.dragTrackForTest()), "durante o arrasto, a faixa debaixo do mouse fica marcada (" + tv.dragTrackForTest() + ")");
            check(tv.rows().stream().filter(r -> r.track() != null).count() == rows0, "nenhuma faixa nova nasce no caminho");
            shot("prova-mover-faixa.png");
            tv.releaseForTest(gx + dx, ty, true);
            Project.Clip y = app.project.clip("y1");
            check("textos".equals(app.project.trackOf(y).id) && y.timelineStartMs == 6500, "solto em cima do x2 (5–6,5 s): encosta nele, na mesma faixa (" + app.project.trackOf(y).id + " " + y.timelineStartMs + ")");
            press(KeyCode.Z, "ctrl");
            check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z desfaz o arrasto");
            // a música por cima da principal não pula para outra faixa nem cria uma
            double mx = tv.xOf(4000);
            tv.pressDragForTest(mx, tv.yOf("musica"), mx, tv.yOf("v1") + 4, true);
            after(200, () -> {
                check("musica".equals(tv.dragTrackForTest()), "música passando na metade de baixo da principal: fica na faixa vizinha (" + tv.dragTrackForTest() + ")");
                tv.releaseForTest(mx, tv.yOf("musica"), true);
                check(ProjectFile.toJson(app.project).equals(start), "voltou para onde estava: nada mudou");
                insertTest(start, at0);
            });
        });
    }

    private void insertTest(String start, String at0) {
        TimelineView tv = app.timelineView;
        Project.Media video = app.project.media("m1");
        int tracks = app.project.tracks.size();
        // inserir no corte entre os dois trechos (4 s)
        TimelineView.Drop d = tv.dropAt(tv.xOf(4100), tv.yOf("v1"), Project.TrackKind.VIDEO, false, video.durationMs);
        app.dropMedia(new EditorApp.Dragged(video, List.of(), false, Project.TrackKind.VIDEO, false, video.durationMs, "t"), d);
        long len = video.durationMs;
        String want = "e1@" + (6000 + len) + "+700 k1@0+8000 x1@1000+1000 x2@" + (5000 + len) + "+1500 y1@" + (7000 + len) + "+800";
        check(places().equals(want), "vídeo posto no meio da principal: o que vem depois anda junto e a música que atravessa fica inteira (" + places() + ")");
        check(app.project.tracks.size() == tracks, "nenhuma faixa nova");
        after(500, () -> {
            shot("prova-inserir.png");
            press(KeyCode.Z, "ctrl");
            check(ProjectFile.toJson(app.project).equals(start), "um Ctrl+Z desfaz tudo junto");
            // apagar o 1º trecho (4 s) com Delete
            tv.clickForTest(tv.xOf(2500), tv.yOf("v1"), false, false, 1);
            press(KeyCode.DELETE);
            check(app.project.clips.size() == 1 && app.project.clip("x2").timelineStartMs == 1000 && app.project.clip("y1").timelineStartMs == 3000
                    && app.project.clip("e1").timelineStartMs == 2000 && app.project.clip("k1").timelineStartMs == 0,
                    "Delete na principal: o que vem depois volta 4 s junto (" + places() + ")");
            check(app.project.clip("x1") != null && app.project.clip("x1").timelineStartMs == 1000, "o texto que estava em cima não é apagado");
            press(KeyCode.Z, "ctrl");
            check(places().equals(at0), "Ctrl+Z volta tudo");
            // a tela não volta sozinha para a agulha
            app.player.seek(0);
            for (int i = 0; i < 4; i++) tv.zoom(1.6);
            tv.scrollByForTest(5000);
            double there = tv.scrollForTest();
            check(there > 1000 && tv.cursorXForTest() < 0, "com zoom, andei até " + Main.fmt(Math.round(there)) + " e a agulha ficou para trás");
            app.edit("teste: mudar um texto longe da agulha", () -> app.project.clip("x2").text.content = "outro");
            app.refreshAll(app.lastParse);
            after(500, () -> {
                check(Math.abs(tv.scrollForTest() - there) < 1, "depois de editar com o vídeo parado, a tela fica onde eu deixei (" + Math.round(tv.scrollForTest()) + ")");
                app.seekTo(300);
                check(tv.scrollForTest() < there, "mandar a agulha para outro lugar leva a tela até ela");
                press(KeyCode.Z, "ctrl");
                tv.scrollByForTest(5000);
                app.player.play();
                after(900, () -> {
                    check(tv.cursorXForTest() > 0, "tocando, a tela acompanha a agulha");
                    app.player.pause();
                    tv.fit();
                    pastEndTest(start);
                });
            });
        });
    }

    /** Tamanho e zoom: afastar além de "tudo na tela", área que cresce com as faixas e volta, divisórias fáceis de pegar. */
    private void sizeTest() {
        line("");
        line("TAMANHO: zoom além de tudo na tela, altura da timeline e divisórias");
        TimelineView tv = app.timelineView;
        tv.fit();
        double fit = tv.pxPerMs(), right = tv.rightEdgeForTest(), wide = right - TimelineView.HEAD_W, x = TimelineView.HEAD_W + wide / 2;
        tv.wheelForTest(x, -2, true);
        double part = (tv.endXForTest() - TimelineView.HEAD_W) / wide;
        check(part < 0.7 && !tv.isFit() && tv.scrollForTest() == 0, String.format(java.util.Locale.ROOT, "Ctrl+roda para trás, com tudo na tela: o vídeo fica menor que a timeline (%.0f%% da largura)", part * 100));
        after(300, () -> {
            shot("prova-zoom-afastado.png");
            after(300, () -> {
                tv.wheelForTest(x, -1, false);
                tv.wheelForTest(x, 1, false);
                check(Math.abs(tv.pxPerMs() - fit * 0.64) < fit * 0.001, "rolar para os lados não muda o zoom");
                String kept = tv.zoomState();
                tv.fit();
                tv.restoreZoom(kept);
                check(Math.abs(tv.pxPerMs() - fit * 0.64) < fit * 0.001, "o zoom afastado volta igual quando o projeto abre de novo (" + kept + ")");
                // solta um vídeo no vazio que sobrou à direita
                Project.Media m = app.project.media.get(0);
                double free = right - 200;
                TimelineView.Drop d = tv.dropAt(free, tv.yOf(null), Project.TrackKind.VIDEO, false, 12000);
                String put = app.dropMedia(new EditorApp.Dragged(m, List.of(), false, Project.TrackKind.VIDEO, false, 12000, "t"), d);
                Project.Clip there = put == null ? null : app.project.clip(put);
                check(there != null && Math.abs(tv.xOf(there.timelineStartMs) - free) < 2 && Math.abs(tv.pxPerMs() - fit * 0.64) < fit * 0.001,
                        "vídeo solto no espaço vazio: fica onde caiu e a tela não muda (" + (there == null ? "não entrou" : Math.round(tv.xOf(there.timelineStartMs)) + " de " + Math.round(free)) + " px)");
                app.undo();
                tv.wheelForTest(x, -40, true);
                double least = (tv.endXForTest() - TimelineView.HEAD_W) / wide;
                check(least > 0.05 && least < 0.15, String.format(java.util.Locale.ROOT, "rodando muito, para em um décimo da largura (%.0f%%)", least * 100));
                int steps = 0;
                while (!tv.isFit() && steps++ < 40) tv.wheelForTest(x, 1, true);
                check(tv.isFit() && Math.abs(tv.pxPerMs() - fit) < fit * 0.001, "voltando, para em tudo na tela (" + steps + " voltas da roda)");
                tv.wheelForTest(x, 1, true);
                check(tv.pxPerMs() > fit * 1.2, "e mais uma volta aproxima");
                tv.wheelForTest(x, -1, true);
                check(tv.isFit(), "afastando de perto, também para em tudo na tela");
                sizeAreaTest();
            });
        });
    }

    private double areaHeight() { return app.vsplit.getItems().get(1).getBoundsInParent().getHeight(); }

    /** Segura a divisória e arrasta dy (ou dx) pixels, como o mouse. */
    private void dragDivider(javafx.scene.Node divider, double dx, double dy) {
        javafx.geometry.Bounds b = divider.localToScene(divider.getLayoutBounds());
        double x = b.getCenterX(), y = b.getCenterY();
        for (int i = 0; i <= 7; i++) {
            var type = i == 0 ? javafx.scene.input.MouseEvent.MOUSE_PRESSED : i == 7 ? javafx.scene.input.MouseEvent.MOUSE_RELEASED : javafx.scene.input.MouseEvent.MOUSE_DRAGGED;
            double at = Math.min(i, 6) / 6.0, px = x + dx * at, py = y + dy * at;
            javafx.event.Event.fireEvent(divider, new javafx.scene.input.MouseEvent(type, px, py, px, py, javafx.scene.input.MouseButton.PRIMARY, 1,
                    false, false, false, false, i != 7, false, false, true, false, i == 0, new javafx.scene.input.PickResult(divider, px, py)));
        }
    }

    private static List<javafx.scene.Node> dividers(javafx.scene.control.SplitPane sp) {
        return sp.getChildrenUnmodifiable().stream().filter(n -> n.getStyleClass().contains("split-pane-divider")).toList();
    }

    private void sizeAreaTest() {
        TimelineView tv = app.timelineView;
        app.edit("teste: muitas faixas", () -> {
            for (int i = 0; i < 6; i++) {
                Project.Track t = new Project.Track();
                t.id = "cheia" + i;
                t.kind = Project.TrackKind.ANY;
                t.clips.add(TextRenderer.newTextClip("tx" + i, 500, 2000, "texto " + i));
                app.project.tracks.add(t);
            }
        });
        after(400, () -> {
            double h0 = areaHeight();
            tv.setRowScale(1.1);
            after(400, () -> {
                double little = areaHeight();
                check(little - h0 < 60, "8 faixas que não cabem, 10% mais altas: a área cresce só um pouco (" + Math.round(h0) + " → " + Math.round(little) + " px)");
                for (int i = 0; i < 20; i++) tv.setRowScale(1.1 + i * 0.1); // puxando a régua depressa
                after(500, () -> {
                    double tall = areaHeight(), all = app.vsplit.getHeight();
                    check(tall > h0 + 30 && tall <= all * 0.76, "faixas no máximo: a área cresce até três quartos (" + Math.round(h0) + " → " + Math.round(tall) + " de " + Math.round(all) + " px)");
                    double wh = app.stage.getHeight();
                    app.chrome.setMaximized(false);
                    after(500, () -> {
                        app.chrome.setMaximized(true);
                        after(700, () -> {
                            check(Math.abs(app.stage.getHeight() - wh) < 2 && Math.abs(areaHeight() - tall) < 3, "a janela mudou de tamanho e voltou: a área continua igual (" + Math.round(areaHeight()) + " px)");
                            for (int i = 20; i >= 0; i--) tv.setRowScale(1.0 + i * 0.1);
                            after(500, () -> {
                                check(Math.abs(areaHeight() - h0) < 2, "faixas de volta à altura normal: a área volta sozinha (" + Math.round(areaHeight()) + " px, era " + Math.round(h0) + ")");
                                sizeChosenTest();
                            });
                        });
                    });
                });
            });
        });
    }

    /** O tamanho que você escolheu na divisória manda. */
    private void sizeChosenTest() {
        TimelineView tv = app.timelineView;
        double before = areaHeight();
        javafx.scene.Node bar = dividers(app.vsplit).get(0);
        dragDivider(bar, 0, 70);
        after(400, () -> {
            double mine = areaHeight();
            check(Math.abs(before - mine - 70) < 3, "puxar a divisória 70 px para baixo (" + Math.round(before) + " → " + Math.round(mine) + " px)");
            tv.setRowScale(1.5);
            after(400, () -> {
                double grown = areaHeight();
                dragDivider(bar, 0, 0); // só um clique nela
                after(200, () -> {
                    tv.setRowScale(1.0);
                    after(400, () -> {
                        check(grown > mine + 10 && Math.abs(areaHeight() - mine) < 2, "faixas altas e de volta: a área volta ao tamanho que eu escolhi, mesmo com um clique na divisória no meio ("
                                + Math.round(mine) + " → " + Math.round(grown) + " → " + Math.round(areaHeight()) + " px)");
                        app.chrome.setMaximized(false);
                        after(500, () -> {
                            app.chrome.setMaximized(true);
                            after(700, () -> {
                                check(Math.abs(areaHeight() - mine) < 3, "a janela mudou de tamanho: continua o que eu escolhi (" + Math.round(areaHeight()) + " px)");
                                tv.setRowScale(2.0);
                                after(400, () -> {
                                    dragDivider(bar, 0, 60);
                                    after(300, () -> {
                                        double last = areaHeight();
                                        tv.setRowScale(1.0);
                                        after(400, () -> {
                                            check(Math.abs(areaHeight() - last) < 2, "escolhi o tamanho com as faixas altas: baixar as faixas não mexe nele (" + Math.round(last) + " → " + Math.round(areaHeight()) + " px)");
                                            dragDivider(bar, 0, -2000);
                                            after(300, () -> biggestTest(bar, areaHeight(), before));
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

    /** A maior timeline que a divisória deixa: também fica quando a janela muda de tamanho. */
    private void biggestTest(javafx.scene.Node bar, double most, double before) {
        app.chrome.setMaximized(false);
        after(500, () -> {
            app.chrome.setMaximized(true);
            after(700, () -> {
                check(Math.abs(areaHeight() - most) < 3, "a maior timeline possível (" + Math.round(most) + " de " + Math.round(app.vsplit.getHeight()) + " px) fica igual quando a janela muda e volta (" + Math.round(areaHeight()) + ")");
                dragDivider(bar, 0, areaHeight() - before);
                after(300, () -> dividerTest(new java.util.ArrayDeque<>(List.of(Theme.Look.values())), app.theme.look(), app.theme.dark()));
            });
        });
    }

    /** As divisórias em cada tema, claro e escuro: grossas o bastante, com a marquinha à vista e o cursor de puxar. */
    private void dividerTest(java.util.ArrayDeque<Theme.Look> looks, Theme.Look was, boolean wasDark) {
        Theme.Look look = looks.poll();
        if (look == null) {
            app.theme.setLook(was);
            if (app.theme.dark() != wasDark) app.theme.setDark(wasDark);
            app.applyTheme();
            after(300, this::nextPart);
            return;
        }
        app.theme.setLook(look);
        app.theme.setDark(true);
        app.applyTheme();
        after(500, () -> {
            checkDividers(look + " escuro");
            shot("prova-divisorias-" + look.name().toLowerCase(java.util.Locale.ROOT) + "-escuro.png");
            after(400, () -> {
                app.theme.setDark(false);
                app.applyTheme();
                after(500, () -> {
                    checkDividers(look + " claro");
                    shot("prova-divisorias-" + look.name().toLowerCase(java.util.Locale.ROOT) + "-claro.png");
                    after(400, () -> dividerTest(looks, was, wasDark));
                });
            });
        });
    }

    private void checkDividers(String theme) {
        List<String> bad = new ArrayList<>(), sizes = new ArrayList<>();
        for (javafx.scene.control.SplitPane sp : List.of(app.hsplit, app.vsplit)) {
            boolean side = sp == app.hsplit;
            List<javafx.scene.Node> all = dividers(sp);
            if (all.size() != (side ? 2 : 1)) bad.add("faltam divisórias");
            for (javafx.scene.Node n : all) {
                double thick = side ? n.getLayoutBounds().getWidth() : n.getLayoutBounds().getHeight();
                sizes.add(Math.round(thick) + " px");
                if (thick < 10) bad.add((side ? "lateral" : "da timeline") + " com " + Math.round(thick) + " px");
                // na beirada dela ainda é ela que o mouse pega
                javafx.geometry.Bounds b = n.localToScene(n.getLayoutBounds());
                for (double at : new double[]{1.5, thick - 1.5}) {
                    javafx.scene.Node hit = side ? pickAt(b.getMinX() + at, b.getCenterY() + 60) : pickAt(b.getCenterX() + 120, b.getMinY() + at);
                    if (!inside(hit, n)) bad.add("o mouse não pega a " + (side ? "lateral" : "da timeline") + " a " + at + " px");
                }
                if (n.getCursor() != (side ? javafx.scene.Cursor.H_RESIZE : javafx.scene.Cursor.V_RESIZE)) bad.add("cursor " + n.getCursor());
                javafx.scene.layout.Region mark = (javafx.scene.layout.Region) ((javafx.scene.Parent) n).getChildrenUnmodifiable().get(0);
                double w = mark.getWidth(), h = mark.getHeight();
                if (Math.max(w, h) < 20 || Math.min(w, h) < 2 || mark.getBackground() == null) { bad.add("sem marquinha"); continue; }
                var ink = (javafx.scene.paint.Color) mark.getBackground().getFills().get(0).getFill();
                var back = (javafx.scene.paint.Color) ((javafx.scene.layout.Region) n).getBackground().getFills().get(0).getFill();
                double c = contrast(back.interpolate(ink, mark.getOpacity()), back);
                sizes.set(sizes.size() - 1, sizes.get(sizes.size() - 1) + String.format(java.util.Locale.ROOT, " (contraste %.1f)", c));
                if (c < 2) bad.add(String.format(java.util.Locale.ROOT, "marquinha apagada: contraste %.1f", c));
            }
        }
        check(bad.isEmpty(), theme + ": divisórias " + String.join(", ", sizes) + (bad.isEmpty() ? "" : " — " + bad));
    }

    /** Vídeo que passa do fim do arquivo, vindo de fora (como uma IA que errou a conta). */
    private void pastEndTest(String start) {
        Project p = ProjectFile.copy(app.project);
        p.media("m1").durationMs = 20000L;
        p.clip("c2").sourceOutMs = 20000;
        app.dirty = false;
        try { Files.writeString(app.file, ProjectFile.toJson(p)); } catch (IOException e) { fail("não consegui gravar: " + e.getMessage()); nextPart(); return; }
        after(3500, () -> {
            Project.Clip c = app.project.clip("c2");
            check(c.sourceOutMs == 12000, "trecho até 20 s num arquivo de 12 s: encurtado sozinho até o fim dele (" + c.sourceOutMs + ")");
            check(app.problems.stream().noneMatch(com.emgn.newzeditor.model.Problem::isError), "sem erro na lista de problemas");
            check(app.statusLabel.getText().contains("passava do fim"), "avisa na barra (" + app.statusLabel.getText() + ")");
            check(!app.dirty, "não conta como mudança minha: a próxima mudança de fora não abre pergunta");
            press(KeyCode.Z, "ctrl");
            check(app.project.clip("c2").sourceOutMs == 20000, "Ctrl+Z volta o que era");
            app.dirty = false;
            nextPart();
        });
    }

    /** Um arquivo só de áudio (m4a tirado do clipe, como seria um MP3), na midia/ da cópia de trabalho. */
    private Path testMusic() {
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
        return music;
    }

    /** A prévia de soltar foi desenhada começando em startMs, com a largura de lenMs? */
    private static boolean ghost(TimelineView tv, long startMs, long lenMs) {
        double[] g = tv.ghostForTest;
        return g != null && Math.abs(g[0] - tv.xOf(startMs)) < 3 && Math.abs(g[2] - (tv.xOf(startMs + lenMs) - tv.xOf(startMs))) < 3 && g[3] > 10;
    }

    /** Soltar uma mídia da biblioteca na timeline: vai para o ponto e a faixa do mouse (como no Clipchamp). */
    private void libraryDropTest(Runnable then) {
        line("");
        line("B) ARRASTAR DA BIBLIOTECA PARA A TIMELINE");
        TimelineView tv = app.timelineView;
        String start = ProjectFile.toJson(app.project);
        app.player.seek(0);
        Project.Media video = app.project.media("m1");
        long vlen = video.durationMs;
        // 1) em cima da principal, perto do começo: entra no corte do começo
        TimelineView.Drop d = tv.dropAt(tv.xOf(1000), tv.yOf("v1"), Project.TrackKind.VIDEO, false, vlen);
        check(d != null && d.main() && d.mainIndex() == 0, "vídeo solto na principal em 0:01: entra no corte do começo (" + d + ")");
        String c1 = app.dropMedia(new EditorApp.Dragged(video, List.of(), false, Project.TrackKind.VIDEO, false, vlen, "t"), d);
        check(c1 != null && app.project.clips.get(0).id.equals(c1) && app.project.clip(c1).sourceOutMs == vlen,
                "entrou inteiro como 1º trecho da principal");
        // 2) depois do meio do último trecho: entra no fim
        long total = new com.emgn.newzeditor.model.Timeline(app.project).mainTotalMs();
        d = tv.dropAt(tv.xOf(total - 300), tv.yOf("v1"), Project.TrackKind.VIDEO, false, vlen);
        check(d != null && d.main() && d.mainIndex() == app.project.clips.size(), "solto perto do fim: entra no fim (" + d + ")");
        press(KeyCode.Z, "ctrl");
        check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z tira o trecho solto");
        // 3) na linha das legendas: faixa nova de vídeo por cima, começando no mouse
        tv.redraw();
        d = tv.dropAt(tv.xOf(2000), tv.yOf(null), Project.TrackKind.VIDEO, false, vlen);
        String c2 = app.dropMedia(new EditorApp.Dragged(video, List.of(), false, Project.TrackKind.VIDEO, false, vlen, "t"), d);
        Project.Clip over = c2 == null ? null : app.project.clip(c2);
        Project.Track ot = over == null ? null : app.project.trackOf(over);
        check(ot != null && !ot.main && !app.project.isBelowMain(ot) && Math.abs(over.timelineStartMs - 2000) < 80,
                "solto em cima das legendas em 0:02: faixa nova de vídeo, começando em 0:02 (" + (over == null ? "?" : ot.id + " " + over.timelineStartMs) + ")");
        // 4) numa faixa ocupada nesse tempo: faixa nova logo acima dela
        tv.redraw();
        String otId = ot == null ? V2 : ot.id;
        d = tv.dropAt(tv.xOf(3000), tv.yOf(otId), Project.TrackKind.VIDEO, false, vlen);
        check(d != null && d.trackId() == null && otId.equals(d.nearId()), "em cima de um trecho ocupado: mostra faixa nova acima (" + d + ")");
        String c3 = app.dropMedia(new EditorApp.Dragged(video, List.of(), false, Project.TrackKind.VIDEO, false, vlen, "t"), d);
        Project.Track nt = c3 == null ? null : app.project.trackOf(app.project.clip(c3));
        check(nt != null && nt != ot && app.project.tracks.indexOf(nt) == app.project.tracks.indexOf(ot) + 1,
                "entrou numa faixa nova logo acima (" + (nt == null ? "?" : nt.id) + ")");
        // 5) numa faixa livre nesse tempo: entra nela mesma
        tv.redraw();
        long free = over == null ? 0 : over.timelineStartMs + over.durationMs() + 1000;
        d = tv.dropAt(tv.xOf(free), tv.yOf(otId), Project.TrackKind.VIDEO, false, 1000);
        check(d != null && otId.equals(d.trackId()), "num espaço livre da faixa: entra nela (" + d + ")");
        // 6) música solta em cima da principal: faixa de áudio nova, no mouse
        Path song = app.file.getParent().resolve("midia").resolve("musica-teste.m4a");
        long slen = app.probe.durationMs(song).orElse(3000);
        String mid = "m" + (app.project.media.size() + 10);
        app.edit("teste: música", () -> {
            Project.Media m = new Project.Media();
            m.id = mid; m.path = "midia/musica-teste.m4a"; m.durationMs = slen;
            app.project.media.add(m);
        });
        tv.redraw();
        d = tv.dropAt(tv.xOf(1500), tv.yOf("v1"), Project.TrackKind.AUDIO, false, slen);
        String c4 = app.dropMedia(new EditorApp.Dragged(app.project.media(mid), List.of(), false, Project.TrackKind.AUDIO, false, slen, "t"), d);
        Project.Clip mc = c4 == null ? null : app.project.clip(c4);
        check(mc != null && app.project.isBelowMain(app.project.trackOf(mc)) && Math.abs(mc.timelineStartMs - 1500) < 80,
                "música solta em 0:01,5: faixa de áudio, começando no mouse (" + (mc == null ? "?" : mc.timelineStartMs) + ")");
        check(app.problems.stream().noneMatch(p -> p.isError()), "sem erro de validação depois de soltar");
        // a dica na tela enquanto arrasta
        tv.redraw();
        Path vf = com.emgn.newzeditor.io.MediaPaths.resolve(app.file.getParent(), video.path);
        tv.showDrop(tv.xOf(5000), tv.yOf(otId), Project.TrackKind.VIDEO, false, 2000, "clipe-teste.mp4", vf);
        check(tv.shownDrop() != null, "enquanto arrasta, a timeline mostra onde vai cair");
        after(500, () -> {
            check(ghost(tv, 5000, 2000), "o item já aparece na faixa, no lugar e do tamanho que vai ter");
            shot("prova-soltar-biblioteca.png");
            // faixa nova (soltar nas legendas): faixa tracejada roxa com "+", como no Clipchamp
            TimelineView.Drop nd = tv.showDrop(tv.xOf(3000), tv.yOf(null), Project.TrackKind.VIDEO, false, 2000, "clipe-teste.mp4", vf);
            check(nd != null && nd.trackId() == null && !nd.main(), "soltar nas legendas mostra a faixa nova");
            after(400, () -> {
                shot("prova-soltar-faixa-nova.png");
                check(ghost(tv, 3000, 2000), "faixa nova: o espaço dela abre e o item aparece nele");
                tv.showDrop(tv.xOf(4100), tv.yOf("v1"), Project.TrackKind.VIDEO, false, 2000, "clipe-teste.mp4", vf);
                after(400, () -> {
                    shot("prova-soltar-principal.png");
                    check(ghost(tv, tv.shownDrop() == null ? -1 : tv.shownDrop().startMs(), 2000), "na principal: o item aparece no corte, com os trechos seguintes empurrados");
                    tv.clearDrop();
                    after(200, () -> {
                        for (int i = 0; i < 8 && !ProjectFile.toJson(app.project).equals(start); i++) app.undo();
                        check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z volta tudo");
                        // tirar mídia da biblioteca: sai da lista e da timeline; o arquivo fica no disco
                        Path real = com.emgn.newzeditor.io.MediaPaths.resolve(app.file.getParent(), video.path);
                        app.edit("teste: mídia sem uso", () -> {
                            Project.Media spare = new Project.Media();
                            spare.id = "sobra"; spare.path = "midia/musica-teste.m4a"; spare.durationMs = slen;
                            app.project.media.add(spare);
                        });
                        int items = app.project.allClips().size();
                        check(app.removeMedia("sobra", false) && app.project.media("sobra") == null && app.project.allClips().size() == items,
                                "mídia sem uso sai da biblioteca direto, sem mexer na timeline");
                        app.undo();
                        app.undo();
                        app.edit("teste: item extra", () -> {
                            Project.Track t = com.emgn.newzeditor.model.ClipEdit.newTrack(app.project, Project.TrackKind.AUDIO, null);
                            Project.Media s = new Project.Media();
                            s.id = "usada"; s.path = "midia/musica-teste.m4a"; s.durationMs = slen;
                            app.project.media.add(s);
                            Project.Clip x = new Project.Clip();
                            x.id = "xusada"; x.mediaId = "usada"; x.timelineStartMs = 0L; x.sourceOutMs = Math.min(1000, slen);
                            t.clips.add(x);
                        });
                        check(app.removeMedia("usada", true) && app.project.clip("xusada") == null && app.problems.stream().noneMatch(p -> p.isError()),
                                "mídia em uso: os itens dela saem junto, sem erro");
                        check(Files.isRegularFile(real) && Files.isRegularFile(song), "os arquivos continuam no disco");
                        app.undo();
                        check(app.project.media("usada") != null && app.project.clip("xusada") != null, "Ctrl+Z traz a mídia e o item de volta");
                        app.undo();
                        check(ProjectFile.toJson(app.project).equals(start), "projeto igual ao do começo");
                        // tira a música só para o print (Ctrl+Z volta)
                        app.edit("teste: sem música", () -> app.project.tracks.removeAll(app.project.tracks.stream().filter(app.project::isBelowMain).toList()));
                        check(tv.addAudioRect() != null, "nada embaixo da principal: aparece \"+ Adicionar áudio\"");
                        boolean hadText = app.project.extraTracks().stream().anyMatch(t -> !app.project.isBelowMain(t));
                        if (hadText) app.edit("teste: sem faixas em cima", () -> app.project.tracks.removeIf(t -> !t.main));
                        double[] at = tv.addTextRect();
                        check(at != null && at[1] + at[3] <= tv.yOf("v1"), "sem faixa de texto: aparece \"+ Adicionar texto\" acima dos vídeos");
                        if (at != null) {
                            int before = app.project.allClips().size();
                            double cx = at[0] + at[2] * 0.6, cy = at[1] + at[3] / 2;
                            tv.pressForTest(cx, cy, false);
                            tv.releaseForTest(cx, cy, false);
                            long sought = app.player.positionMs();
                            check(app.project.allClips().size() == before && tv.addTextRect() != null,
                                    "clicar no meio da linha \"+ Adicionar texto\" não cria texto (só move a agulha: " + Main.fmt(sought) + ")");
                        }
                        after(300, () -> {
                            shot("prova-adicionar-audio.png");
                            after(200, () -> {
                                app.undo();
                                if (hadText) app.undo();
                                check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z traz a música (e o texto) de volta");
                                then.run();
                            });
                        });
                    });
                });
            });
        });
    }

    /** Formato v3 (M1): um texto animado numa faixa de texto aparece na timeline e passa na validação. */
    private void textTrackTest(Runnable then) {
        line("");
        line("M1) TEXTO ANIMADO NO FORMATO v3");
        String start = ProjectFile.toJson(app.project);
        app.edit("teste: texto", () -> {
            Project.Track t = com.emgn.newzeditor.model.ClipEdit.newTrack(app.project, Project.TrackKind.TEXT, null);
            Project.Clip x = new Project.Clip();
            x.id = "x1"; x.timelineStartMs = 500L; x.sourceInMs = 0; x.sourceOutMs = 2500;
            x.text = new Project.Text();
            x.text.content = "Olá, NewzEditor!"; x.text.sizePct = 10.0; x.text.color = "#ffcc00"; x.text.y = 0.8;
            x.animIn = new Project.Anim(); x.animIn.type = "slide-up"; x.animIn.durationMs = 400;
            t.clips.add(x);
        });
        Project.Track tt = app.project.trackOf(app.project.clip("x1"));
        check(tt != null && !tt.main && tt.kind == Project.TrackKind.ANY && !app.project.isBelowMain(tt),
                "faixa nova para o texto: " + (tt == null ? "?" : tt.id.toUpperCase()) + ", livre (\"any\"), acima da principal");
        check(app.timelineView.rows().stream().anyMatch(r -> r.track() == tt), "a faixa de texto aparece na timeline");
        check(app.problems.stream().noneMatch(p -> p.isError()), "o texto passa na validação (" + app.problems.stream().filter(p -> p.isError()).map(Object::toString).toList() + ")");
        String json = ProjectFile.toJson(app.project);
        check(json.contains("\"formatVersion\": " + Project.FORMAT_VERSION) && json.contains("\"kind\": \"any\"") && json.contains("\"slide-up\""), "o JSON sai na versão atual com a faixa livre e a animação");
        after(600, () -> {
            shot("prova-texto-timeline.png");
            after(200, () -> {
                press(KeyCode.Z, "ctrl");
                check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z tira o texto");
                then.run();
            });
        });
    }

    /**
     * Toca NEWZ_AUTOTESTE_SEG segundos (padrão 30) a partir de NEWZ_AUTOTESTE_DE e confere de 100 em 100 ms se a
     * imagem da prévia muda: mede o maior tempo com a imagem parada enquanto a agulha anda ("travou a prévia").
     */
    /** Espera as cópias leves da prévia ficarem prontas (vídeo 1080p vira 720p), até {@code secs} segundos. */
    private void waitCopies(int secs, Runnable then) {
        if (!app.copies.busy() || secs <= 0) {
            if (secs < 240) line("   cópia leve da prévia " + (app.copies.busy() ? "AINDA NÃO FICOU PRONTA" : "pronta"));
            after(secs < 240 ? 3000 : 0, then);
            return;
        }
        after(1000, () -> waitCopies(secs - 1, then));
    }

    /**
     * O primeiro play de um projeto novo, com a cópia leve ainda sendo feita (é assim que a pessoa conhece o editor):
     * $env:NEWZ_AUTOTESTE_FASE="primeiravez", num projeto sem .newz-cache. Para imitar um computador fraco, prenda o
     * programa a 2 threads (start /affinity 3) e ponha NEWZ_SEM_PLACA=1.
     */
    private void firstPlayTest(Runnable then) {
        line("");
        long secs = Long.parseLong(System.getenv().getOrDefault("NEWZ_AUTOTESTE_SEG", "25"));
        line("W2) PRIMEIRO PLAY, sem cópia leve: " + secs + " s · " + com.emgn.newzeditor.io.PerfProfile.cores() + " threads, perfil " + com.emgn.newzeditor.io.PerfProfile.current()
                + ", placa " + (com.emgn.newzeditor.io.Exporter.gpuAvailable() ? "sim" : "não") + " · imagem antes do play: " + (app.player.mediaMsForTest() >= 0 ? "sim" : "não"));
        boolean busy = app.copies.busy();
        long t0 = System.nanoTime();
        long[] st = {Long.MIN_VALUE, t0, 0, 0, -1, 0}; // último quadro, desde quando, maior parada, soma das paradas > 0,3 s, 1º quadro, quadros
        List<String> stops = new ArrayList<>();
        app.player.play();
        javafx.animation.AnimationTimer probe = new javafx.animation.AnimationTimer() {
            @Override public void handle(long now) {
                long m = app.player.mediaMsForTest();
                now = System.nanoTime();
                if (m == st[0] || m < 0) return;
                long still = (now - st[1]) / 1_000_000;
                if (st[4] < 0) st[4] = (now - t0) / 1_000_000; // o primeiro quadro: conta à parte, o relógio espera por ele
                else {
                    if (still > st[2]) st[2] = still;
                    if (still > 300) { st[3] += still; stops.add(still + " ms em " + Main.fmt(app.player.positionMs())); }
                }
                st[0] = m; st[1] = now; st[5]++;
            }
        };
        probe.start();
        after(secs * 1000, () -> {
            probe.stop();
            long wall = (System.nanoTime() - t0) / 1_000_000, walked = app.player.positionMs(), p90 = app.player.lagP90();
            st[2] = Math.max(st[2], (System.nanoTime() - st[1]) / 1_000_000);
            String lag = app.player.lagStats();
            boolean on = app.player.isPlaying();
            app.player.pause();
            line("   fazendo a cópia: no começo " + (busy ? "sim" : "não") + ", no fim " + (app.copies.busy() ? "sim" : "não"));
            line("   do play ao primeiro quadro: " + st[4] + " ms · abrir um leitor: " + app.player.openDelay() + " ms · paradas: " + stops);
            line("   agulha andou " + walked + " ms em " + wall + " ms · quadros diferentes na tela: " + String.format(java.util.Locale.ROOT, "%.1f", st[5] * 1000.0 / wall) + " por segundo");
            line("   maior parada da imagem " + st[2] + " ms · parada no total " + st[3] + " ms · recomeços " + app.player.videoRevives() + "+" + app.player.catchUps());
            line("   som × imagem: " + lag);
            check(st[4] >= 0 && st[4] < 4000, "a imagem chega em menos de 4 s no primeiro play (deu " + st[4] + " ms)");
            check(on && walked > (wall - Math.max(0, st[4])) * 0.9, "o play anda no tempo certo logo no primeiro uso");
            check(st[2] < 1000 && st[3] < wall * 0.05, "a imagem não fica parada no primeiro uso");
            check(p90 >= 0 && p90 <= 250, "a imagem acompanha o som no primeiro uso (90 % até 250 ms: deu " + p90 + " ms)");
            then.run();
        });
    }

    private void freezeTest(Runnable then) {
        line("");
        long from = Long.parseLong(System.getenv().getOrDefault("NEWZ_AUTOTESTE_DE", "100000"));
        long secs = Long.parseLong(System.getenv().getOrDefault("NEWZ_AUTOTESTE_SEG", "30"));
        line("W) PRÉVIA CONGELANDO? toca " + secs + " s a partir de " + Main.fmt(from));
        javafx.scene.image.ImageView mv = app.player.viewForTest();
        app.player.seek(from);
        after(2500, () -> {
            javafx.scene.SnapshotParameters sp = new javafx.scene.SnapshotParameters();
            sp.setTransform(javafx.scene.transform.Transform.scale(0.08, 0.08));
            long t0 = System.nanoTime();
            long[] st = {0, -1, 0, 0, 0}; // [0] hash anterior, [1] desde (ns) a imagem parada, [2] agulha nesse início, [3] maior parada (ms), [4] paradas > 500 ms
            String[] worst = {""};
            String[] startInfo = {""};
            List<String> events = new ArrayList<>();
            app.player.play();
            javafx.animation.Timeline probe = new javafx.animation.Timeline(new javafx.animation.KeyFrame(javafx.util.Duration.millis(100), e -> {
                long now = System.nanoTime();
                // quadro novo = o instante do original mostrado mudou (comparar a imagem dava parada falsa em gravação de tela parada)
                long h = app.player.mediaMsForTest() * 31 + app.player.viewForTest().getImage().hashCode();
                long pos = app.player.positionMs();
                if (h != st[0] || st[1] < 0) {
                    if (st[1] >= 0) {
                        long frozen = (now - st[1]) / 1_000_000, walked = pos - st[2];
                        if (walked > 300 && frozen > st[3]) { st[3] = frozen; worst[0] = Main.fmt(st[2]) + " → " + Main.fmt(pos); }
                        if (walked > 300 && frozen > 500) { st[4]++; events.add("   imagem parada " + frozen + " ms enquanto a agulha foi de " + Main.fmt(st[2]) + " a " + Main.fmt(pos) + " | no começo: " + startInfo[0] + " | no fim: " + app.player.currentForTest()); }
                    }
                    st[0] = h; st[1] = now; st[2] = pos;
                    startInfo[0] = app.player.currentForTest();
                }
            }));
            probe.setCycleCount(javafx.animation.Animation.INDEFINITE);
            probe.play();
            after(secs * 1000, () -> {
                probe.stop();
                String lagNow = app.player.lagStats();
                long p90 = app.player.lagP90();
                app.player.pause();
                events.stream().limit(30).forEach(this::line);
                line("   som × imagem: " + lagNow + "; imagem recolocada no relógio do som: " + app.player.videoResyncs() + " vez(es), adiantada por atraso: " + app.player.catchUps());
                line("   maior parada da imagem com a agulha andando: " + st[3] + " ms (" + worst[0] + "); paradas acima de 0,5 s: " + st[4]
                        + "; agulha andou " + Main.fmt(app.player.positionMs() - from) + " em " + (System.nanoTime() - t0) / 1_000_000 / 1000 + " s" + "; players trocados pelo vigia: " + app.player.videoRevives());
                check(st[4] == 0, "a imagem da prévia não congela com a agulha andando");
                check(p90 >= 0 && p90 <= 200, "a imagem acompanha o som (90 % das leituras até 200 ms: deu " + p90 + " ms)");
                then.run();
            });
        });
    }

    // ---------------- vídeos por cima: a imagem de cada um no relógio do som

    private static final int BARS = 11;

    /** O número do quadro escrito em barras na imagem (cada barra é um bit); -1 = sem imagem. */
    private static long barsOf(javafx.scene.Node n) {
        javafx.scene.image.Image img = n instanceof javafx.scene.image.ImageView iv ? iv.getImage() : null;
        if (n != null && img == null) {
            javafx.scene.SnapshotParameters sp = new javafx.scene.SnapshotParameters();
            sp.setTransform(javafx.scene.transform.Transform.scale(0.2, 0.2));
            img = n.snapshot(sp, null);
        }
        if (img == null || img.getWidth() < BARS || img.getPixelReader() == null) return -1;
        long v = 0;
        for (int i = 0; i < BARS; i++) {
            javafx.scene.paint.Color c = img.getPixelReader().getColor((int) ((i + 0.5) * img.getWidth() / BARS), (int) (img.getHeight() * 0.6));
            if (c.getOpacity() > 0.5 && c.getGreen() > 0.5) v |= 1L << i;
        }
        return v;
    }

    private Project.Clip layerClip(String id, String media, long at, long in, long out) {
        Project.Clip c = new Project.Clip();
        c.id = id; c.mediaId = media; c.timelineStartMs = at; c.sourceInMs = in; c.sourceOutMs = out;
        return c;
    }

    /**
     * Três faixas de vídeo por cima ao mesmo tempo (um corte seguido no mesmo arquivo, um pulo, um trecho 2x sem cor e um
     * desfocado). Tocando e parado, o quadro na tela, lido na própria imagem, tem de ser o do relógio do som.
     */
    private void layersTest(Runnable then) {
        line("");
        line("L) VÍDEOS POR CIMA: o quadro na tela é o do relógio do som?");
        Path bars = app.file.getParent().resolve("midia").resolve("barras.mp4");
        try {
            ffmpegForTest("-f", "lavfi", "-i", "color=c=black:s=22x12:r=30:d=60", "-f", "lavfi", "-i", "sine=300:d=60", "-vf",
                    "geq=lum='if(mod(floor(N/pow(2,floor(X/2))),2),235,16)':cb=128:cr=128,scale=1408:792:flags=neighbor,format=yuv420p",
                    "-c:v", "libx264", "-preset", "ultrafast", "-c:a", "aac", "-shortest", bars.toString());
        } catch (IOException e) { fail("não consegui gerar o vídeo das barras: " + e.getMessage()); then.run(); return; }
        app.edit("teste: três faixas de vídeo por cima", () -> {
            Project.Media m = new Project.Media();
            m.id = "barras"; m.path = "midia/barras.mp4"; m.durationMs = 60000L;
            app.project.media.add(m);
            Project.Clip o4 = layerClip("o4", "barras", 1000, 20000, 32000), o5 = layerClip("o5", "barras", 2000, 40000, 46000);
            o4.speed = 2.0;
            o4.color = new Project.ColorAdjust(); o4.color.saturation = -50;
            o5.color = new Project.ColorAdjust(); o5.color.blur = 30;
            List<List<Project.Clip>> tracks = List.of(
                    List.of(layerClip("o1", "barras", 500, 10000, 12500), layerClip("o2", "barras", 3000, 12500, 15000), layerClip("o3", "barras", 5500, 30000, 32500)),
                    List.of(o4), List.of(o5));
            for (int i = 0; i < tracks.size(); i++) {
                Project.Track t = new Project.Track();
                t.id = "camada" + i; t.kind = Project.TrackKind.ANY;
                t.clips.addAll(tracks.get(i));
                app.project.tracks.add(t);
            }
            for (int i = 0; i < 3; i++) for (Project.Clip c : app.project.track("camada" + i).clips) {
                c.transform = new Project.Transform();
                c.transform.scale = 0.45; c.transform.x = 0.25 + 0.25 * i; c.transform.y = 0.3 + 0.2 * i;
            }
        });
        check(app.problems.stream().noneMatch(com.emgn.newzeditor.model.Problem::isError), "o projeto com as três faixas está certo");
        after(2500, () -> waitCopies(60, () -> layersPlay(false, () -> layersPlay(true, then))));
    }

    /** @param full mede em tela cheia (os quadros são lidos e desenhados bem maiores) */
    private void layersPlay(boolean full, Runnable then) {
        app.player.seek(0);
        after(800, () -> {
            if (!full) { app.player.play(); layersMeasure("tocando", then); return; }
            FullScreen.open(app);
            waitFor(app.player::isPlaying, System.nanoTime(), 5, ok -> layersMeasure(String.format(java.util.Locale.ROOT, "em tela cheia (%.0f × %.0f)", app.screen.getWidth(), app.screen.getHeight()), then));
        });
    }

    private void layersMeasure(String how, Runnable then) {
        line("   " + how + ":");
        java.util.Map<String, List<Long>> late = new java.util.TreeMap<>();
        java.util.Map<String, Long> firstAt = new java.util.TreeMap<>();
        long[] missing = {0, 0, 0};
        GapMeter gap = new GapMeter();
        gap.start();
        new javafx.animation.AnimationTimer() {
            @Override public void handle(long now) {
                long pos = app.player.positionMs();
                if (now - missing[1] > 90_000_000L) {
                    missing[1] = now;
                    for (int i = 0; i < 3; i++) for (Project.Clip c : app.project.track("camada" + i).clips) {
                        long in = pos - c.timelineStartMs;
                        if (in < 0 || in >= c.durationMs()) continue;
                        long n = barsOf(app.layers.nodeFor(c.id));
                        if (n < 0) { if (in > 100) missing[0]++; continue; }
                        long shown = Math.round(n * 1000 / 30.0), want = c.sourceInMs + c.toSource(in);
                        long d = Math.round((want - shown) / c.speed());
                        if (Math.abs(d) <= 120) firstAt.putIfAbsent(c.id, in);
                        late.computeIfAbsent(c.id, k -> new ArrayList<>()).add(d);
                    }
                }
                if (pos < 8200 && app.player.isPlaying()) return;
                stop();
                app.player.pause();
                gap.stop();
                long worst90 = 0;
                for (var e : late.entrySet()) {
                    List<Long> a = new ArrayList<>(e.getValue().stream().map(Math::abs).sorted().toList());
                    long p90 = a.get(a.size() * 9 / 10);
                    worst90 = Math.max(worst90, p90);
                    line("   " + e.getKey() + ": " + a.size() + " olhadas; diferença do som: metade até " + a.get(a.size() / 2) + " ms, 90 % até " + p90
                            + " ms, pior " + a.get(a.size() - 1) + " ms; certo a partir de " + firstAt.getOrDefault(e.getKey(), -1L) + " ms do trecho");
                }
                line(String.format(java.util.Locale.ROOT, "   sem imagem na hora de aparecer: %d olhadas; maior parada da janela: %.0f ms", missing[0], gap.maxMs()));
                check(late.size() == 5 && worst90 <= 50, how + ", os 5 vídeos por cima mostram o quadro do som (90 % até 50 ms: deu " + worst90 + " ms)");
                check(missing[0] == 0, how + ", nenhum vídeo por cima some ou demora a aparecer");
                if (app.fullScreen != null) { app.fullScreen.close(); after(300, then); return; }
                layersStill(new long[]{500, 2990, 3010, 5490, 5510, 7990, 1010, 4000}, 0, new ArrayList<>(), then);
            }
        }.start();
    }

    /** Parado em vários instantes (o começo e o fim de cada trecho): o quadro é o certo? */
    private void layersStill(long[] at, int i, List<String> wrong, Runnable then) {
        if (i == at.length) {
            check(wrong.isEmpty(), "parado em " + at.length + " pontos (também no começo e no fim dos trechos), cada vídeo por cima mostra o quadro certo" + (wrong.isEmpty() ? "" : ": " + wrong));
            then.run();
            return;
        }
        app.player.seek(at[i]);
        after(900, () -> {
            for (int k = 0; k < 3; k++) for (Project.Clip c : app.project.track("camada" + k).clips) {
                long in = at[i] - c.timelineStartMs;
                if (in < 0 || in >= c.durationMs()) continue;
                long n = barsOf(app.layers.nodeFor(c.id)), shown = Math.round(n * 1000 / 30.0), want = c.sourceInMs + c.toSource(in);
                if (n < 0 || Math.abs(want - shown) > 34) wrong.add(c.id + " em " + at[i] + " ms (devia " + want + ", mostra " + (n < 0 ? "nada" : shown) + ")");
            }
            layersStill(at, i + 1, wrong, then);
        });
    }

    /**
     * Fim de trecho (projeto testes/fim-de-trecho): toca atravessando o fim do vídeo por cima (que vai até o fim do
     * arquivo) e o corte da principal, conferindo a cada quadro da janela se a imagem é do pedaço certo do trecho
     * ("quadro do começo aparecendo no fim", quadro voltando para trás, quadro de outro trecho).
     */
    private void endOfClipTest(Runnable then) {
        line("");
        line("Z) FIM DE TRECHO: a imagem é sempre do pedaço certo?");
        String over = System.getenv().getOrDefault("NEWZ_AUTOTESTE_POR_CIMA", "o1");
        Project.Clip oc = app.project.clip(over);
        if (oc == null || oc.timelineStartMs == null) { check(false, "o projeto de teste tem o trecho o1 por cima"); then.run(); return; }
        long oStart = oc.timelineStartMs, oEnd = oStart + oc.durationMs();
        long from = Long.parseLong(System.getenv().getOrDefault("NEWZ_AUTOTESTE_DE", String.valueOf(oStart - 1000)));
        long until = Math.min(new Timeline(app.project).mainTotalMs() - 20, Math.max(oEnd, new Timeline(app.project).clipEndMs(0)) + 2000);
        String overTrack = app.project.trackOf(oc).id;
        boolean overImage = app.project.media(oc.mediaId) != null && com.emgn.newzeditor.io.MediaPaths.anyLength(app.project.media(oc.mediaId).path);
        app.player.seek(from);
        after(3000, () -> {
            long[] n = {0, 0, 0, 0, 0}; // [0] olhadas do por cima, [1] fora do lugar, [2] pior diferença (ms), [3] principal fora do trecho, [4] principal voltou
            long[] lastMain = {-1, -1};
            String[] worst = {""};
            boolean[] hiddenAfter = {true};
            app.player.play();
            new javafx.animation.AnimationTimer() {
                @Override public void handle(long now) {
                    long pos = app.player.positionMs();
                    // por cima: o ponto do arquivo mostrado tem de seguir a agulha até o último quadro
                    if (pos >= oStart + 400 && pos < oEnd - 60 && !overImage) {
                        long expected = oc.sourceInMs + (pos - oStart), cur = app.layers.shownMsForTest(over);
                        n[0]++;
                        long d = Math.abs(cur - expected);
                        if (d > 120) {
                            n[1]++;
                            if (d > n[2]) { n[2] = d; worst[0] = "agulha " + Main.fmt(pos) + ": devia mostrar " + Main.fmt(expected) + " do arquivo, mostrava " + (cur < 0 ? "nada" : Main.fmt(cur)); }
                        }
                    }
                    if (pos >= oEnd + 150 && app.layers.layerVisible(overTrack)) hiddenAfter[0] = false;
                    // principal: o quadro mostrado é do trecho da agulha e nunca volta para trás no mesmo trecho
                    Timeline.Position p = new Timeline(app.project).locate(Math.min(pos, new Timeline(app.project).mainTotalMs() - 1));
                    long shown = app.player.mediaMsForTest();
                    if (p != null && shown >= 0) {
                        Project.Clip mc = app.project.clips.get(p.clipIndex());
                        long inClip = pos - new Timeline(app.project).clipStartMs(p.clipIndex());
                        if (inClip > 300 && (shown < mc.sourceInMs - 50 || shown > mc.sourceOutMs + 50 || Math.abs(shown - p.sourceMs()) > 500)) {
                            n[3]++;
                            if (n[3] <= 3) line("      agulha " + pos + " ms (" + inClip + " ms depois do corte do " + mc.id + "): devia mostrar " + p.sourceMs() + " do arquivo, mostrava " + shown + " · " + app.player.readerForTest());
                        }
                        if (lastMain[0] == p.clipIndex() && shown < lastMain[1] - 50 && inClip > 300) n[4]++;
                        lastMain[0] = p.clipIndex();
                        lastMain[1] = shown;
                    }
                    if (pos < until && app.player.isPlaying()) return;
                    stop();
                    app.player.pause();
                    line("   por cima: " + n[0] + " olhadas, " + n[1] + " fora do lugar (mais de 0,12 s)" + (worst[0].isEmpty() ? "" : "; pior: " + worst[0]));
                    if (!overImage) check(n[0] > 50 && n[1] == 0, "o vídeo por cima segue a agulha até o fim do arquivo (sem voltar ao começo)");
                    check(hiddenAfter[0], "depois do fim, o vídeo por cima some");
                    check(n[3] == 0, "a principal mostra sempre o pedaço do trecho da agulha (" + n[3] + " vezes fora)");
                    check(n[4] == 0, "a principal nunca volta para trás dentro do trecho (" + n[4] + " vezes)");
                    then.run();
                }
            }.start();
        });
    }

    /** Toca 10 s e mede se a agulha (o relógio do vídeo) empaca, e quantas buscas a prévia fez sozinha. */
    private void playStallTest(Runnable then) {
        line("");
        line("Y) TOCAR 10 s: a agulha anda sem empacar?");
        long from = Long.parseLong(System.getenv().getOrDefault("NEWZ_AUTOTESTE_DE", "20000"));
        if (System.getenv("NEWZ_AUTOTESTE_TEXTO") != null) {
            // um texto entrando 3 s depois de começar a tocar (como no projeto do usuário)
            app.player.seek(from + 3000);
            app.addTextAtCursor();
            app.timelineView.requestFocus();
            line("   texto novo entra em " + Main.fmt(from + 3000));
        }
        long t0open = System.nanoTime();
        app.player.seek(from);
        int fix0 = app.player.standbyFixes(), rec0 = app.player.recoveries(), ign0 = app.player.ignoredReadings();
        GapMeter gap = new GapMeter();
        line(String.format(java.util.Locale.ROOT, "   buscar o ponto ao entrar: %.0f ms", (System.nanoTime() - t0open) / 1e6));
        after(Long.parseLong(System.getenv().getOrDefault("NEWZ_AUTOTESTE_ESPERA", "800")) > 500 ? 800 : 50, () -> {
            app.player.play();
            gap.start();
            long[] st = {System.nanoTime(), app.player.positionMs(), System.nanoTime(), 0};
            new javafx.animation.AnimationTimer() {
                @Override public void handle(long now) {
                    long pos = app.player.positionMs();
                    if (pos != st[1]) { st[3] = Math.max(st[3], now - st[2]); st[1] = pos; st[2] = now; }
                    if (now - st[0] < 10_000_000_000L) return;
                    stop();
                    st[3] = Math.max(st[3], now - st[2]);
                    long walked = pos - from;
                    app.player.pause();
                    gap.stop();
                    line(String.format(java.util.Locale.ROOT, "   andou %.1f s em 10 s; maior tempo com a agulha parada: %d ms; maior parada da janela: %.0f ms",
                            walked / 1000.0, st[3] / 1_000_000, gap.maxMs()));
                    line("   buscas do reserva: " + (app.player.standbyFixes() - fix0) + " · recuperações: " + (app.player.recoveries() - rec0)
                            + " · leituras ignoradas: " + (app.player.ignoredReadings() - ign0) + " · vídeos por cima recomeçados: " + app.layers.restarts());
                    check(st[3] / 1_000_000 < 400, "a agulha não empaca tocando (menos de 400 ms parada)");
                    check(app.player.standbyFixes() - fix0 <= 3, "o reserva do próximo corte não fica sendo buscado sem parar");
                    then.run();
                }
            }.start();
        });
    }

    /**
     * Toca 8 s com o trecho do ponto de partida em outra velocidade (NEWZ_AUTOTESTE_VEL, padrão 4): mede se a agulha
     * anda junto com o relógio, se volta para trás e quanto o player anda no original. Para rodar numa cópia de um
     * projeto de verdade: $env:NEWZ_AUTOTESTE_FASE="velocidade".
     */
    private void speedPlayTest(Runnable then) {
        line("");
        double speed = Double.parseDouble(System.getenv().getOrDefault("NEWZ_AUTOTESTE_VEL", "4"));
        long from = Long.parseLong(System.getenv().getOrDefault("NEWZ_AUTOTESTE_DE", "0"));
        Project.Clip c = app.project.clips.get(new Timeline(app.project).locate(from).clipIndex());
        app.setClipSpeed(c.id, speed);
        line("V) TOCAR COM " + speed + "× NO " + c.id + " (" + Main.fmt(c.durationMs()) + " na timeline)");
        List<PreviewPlayer.Tick> ticks = new ArrayList<>();
        app.player.seek(from);
        after(2500, () -> {
            app.player.setTickListener(ticks::add);
            int ign0 = app.player.ignoredReadings();
            long t0 = System.nanoTime(), p0 = app.player.positionMs();
            app.player.play();
            after(8000, () -> {
                app.player.pause();
                app.player.setTickListener(null);
                long wall = (System.nanoTime() - t0) / 1_000_000, walked = app.player.positionMs() - p0;
                int back = 0; long maxJump = 0, lastPos = -1; long lastLine = 0;
                for (PreviewPlayer.Tick k : ticks) {
                    if (lastPos >= 0 && k.timelineMs() < lastPos - 5) back++;
                    if (lastPos >= 0) maxJump = Math.max(maxJump, k.timelineMs() - lastPos);
                    lastPos = k.timelineMs();
                    if ((k.wallNanos() - t0) / 1_000_000 - lastLine >= 250) {
                        lastLine = (k.wallNanos() - t0) / 1_000_000;
                        Project.Clip kc = app.project.clips.get(k.clipIndex());
                        line(String.format(java.util.Locale.ROOT, "   %5d ms  agulha %s  %s (%s×)  original %s", lastLine,
                                Main.fmt(k.timelineMs()), kc.id, kc.speed(), Main.fmt(k.sourceMs())));
                    }
                }
                line("   andou " + Main.fmt(walked) + " em " + wall + " ms; voltou para trás " + back + " vez(es); maior salto " + maxJump
                        + " ms; leituras ignoradas " + (app.player.ignoredReadings() - ign0));
                check(Math.abs(walked - wall) < wall * 0.15, "a agulha anda junto com o relógio com " + speed + "×");
                check(back == 0, "a agulha não volta para trás tocando");
                // pausado: clicar num ponto do trecho rápido e ver se a imagem vai junto
                app.timelineView.fit();
                app.timelineView.zoom(new Timeline(app.project).totalMs() / 8000.0); // uns 8 s na tela, como no print do usuário
                long[] spots = {236, 500, 3000, 236};
                int[] i = {0};
                Runnable[] next = new Runnable[1];
                next[0] = () -> {
                    if (i[0] >= spots.length) { then.run(); return; }
                    long at = spots[i[0]++];
                    app.player.seek(at);
                    Timeline.Position pos = new Timeline(app.project).locate(at);
                    after(4000, () -> {
                        long got = app.player.mediaMsForTest();
                        line("   pausado em " + Main.fmt(at) + ": o player está em " + Main.fmt(got) + " do original (esperado " + Main.fmt(pos.sourceMs()) + ")");
                        // acelerado, o quadro lido pode ser o vizinho (meio quadro de tela); a imagem parada, no instante exato, vem logo depois
                        check(Math.abs(got - pos.sourceMs()) < Math.max(150, 1000 * speed / com.emgn.newzeditor.io.FrameReader.FPS / 2), "pausado: a imagem vai para o ponto clicado (" + Main.fmt(at) + ")");
                        shot("prova-vel-busca-" + i[0] + ".png");
                        after(400, next[0]);
                    });
                };
                next[0].run();
            });
        });
    }

    /** Toca 6 s sem cor e 6 s com cores fortes no trecho principal: mede quadros da janela e se a agulha empaca. */
    private void colorPlayTest(Runnable then) {
        line("");
        line("X) TOCAR COM \"AJUSTAR CORES\": fica leve?");
        // toca 6 s: num vídeo curto, começa cedo o bastante para não chegar no fim
        long from = Math.max(0, Math.min(Long.parseLong(System.getenv().getOrDefault("NEWZ_AUTOTESTE_DE", "20000")), new Timeline(app.project).totalMs() / 3));
        Project.Clip c = app.project.clips.get(new Timeline(app.project).locate(from).clipIndex());
        Project.ColorAdjust heavy = new Project.ColorAdjust();
        heavy.exposure = 30; heavy.contrast = 100; heavy.saturation = 40; heavy.temperature = 50;
        double[][] res = new double[2][];
        Runnable[] run = new Runnable[1];
        int[] round = {0};
        long[] pokesLast = {0};
        boolean[] colorSeen = {false};
        double[] bright = {-1, -1};
        java.util.List<java.util.List<Integer>> samples = new java.util.ArrayList<>(java.util.Arrays.asList(null, null));
        run[0] = () -> {
            int r = round[0];
            app.setClipColor(c.id, r == 0 ? null : heavy);
            long pokes0 = ColorEffect.pokesForTest();
            app.player.seek(from);
            after(2500, () -> {
                long[] st = {System.nanoTime(), app.player.positionMs(), System.nanoTime(), 0, 0, 0, 0, 0, 0, 0};
                javafx.scene.SnapshotParameters sp = new javafx.scene.SnapshotParameters();
                new javafx.animation.AnimationTimer() {
                    @Override public void handle(long now) {
                        if (!app.player.isPlaying() && bright[r] < 0) { /* mede o quadro parado primeiro (o mesmo nas duas voltas) */ }
                        else if (!app.player.isPlaying()) { app.player.play(); st[0] = now; st[1] = app.player.positionMs(); st[2] = now; }
                        if (st[5] != 0) st[6] = Math.max(st[6], now - st[5]);
                        st[5] = now;
                        st[4]++;
                        long pos = app.player.positionMs();
                        if (pos != st[1]) { st[3] = Math.max(st[3], now - st[2]); st[1] = pos; st[2] = now; }
                        // quadro do vídeo que a prévia tem agora (com o efeito): conta quantas vezes ele muda
                        if (now - st[9] > 90_000_000L) {
                            st[9] = now;
                            WritableImage im = app.player.viewForTest().snapshot(sp, null);
                            long h = 0;
                            PixelReader pr = im.getPixelReader();
                            for (int yy = 0; yy < (int) im.getHeight(); yy += 7) for (int xx = 0; xx < (int) im.getWidth(); xx += 7) h = h * 31 + pr.getArgb(xx, yy);
                            if (h != st[8]) st[7]++;
                            st[8] = h;
                        }
                        if (bright[r] < 0) {
                            WritableImage im = app.player.viewForTest().snapshot(sp, null);
                            PixelReader pr = im.getPixelReader();
                            java.util.List<Integer> px = new java.util.ArrayList<>();
                            for (int yy = 0; yy < (int) im.getHeight(); yy += 5) for (int xx = 0; xx < (int) im.getWidth(); xx += 5) px.add(pr.getArgb(xx, yy));
                            samples.set(r, px);
                            { double mr = 0, mg = 0, mb = 0; for (int q : px) { mr += q >> 16 & 0xff; mg += q >> 8 & 0xff; mb += q & 0xff; }
                              int nq = Math.max(1, px.size());
                              line(String.format(java.util.Locale.ROOT, "   quadro parado (%s): média R %.0f G %.0f B %.0f, %dx%d, filtros: %s", r == 0 ? "sem cor" : "com cores", mr / nq, mg / nq, mb / nq, (int) im.getWidth(), (int) im.getHeight(), app.player.filtersForTest().isEmpty() ? "nenhum" : "sim")); }
                            double blue = 0;
                            for (int q : px) blue += q & 0xff;
                            bright[r] = blue / Math.max(1, px.size()); // média do azul: a temperatura +50 multiplica o azul por 0,85
                        }
                        if (r == 1 && now - st[0] > 800_000_000L && !colorSeen[0]) {
                            colorSeen[0] = true;
                            check(bright[1] < bright[0] * 0.92, String.format(java.util.Locale.ROOT,
                                    "a cor aparece na imagem da prévia (azul médio %.0f sem cor, %.0f com temperatura +50)", bright[0], bright[1]));
                            check(app.mediaView.getEffect() == null && app.player.filtersForTest().contains("hue="),
                                    "tocando com cores: sem efeito do JavaFX na principal, cores nos quadros (" + app.player.filtersForTest() + ")");
                        }
                        if (now - st[0] < 6_000_000_000L) return;
                        stop();
                        app.player.pause();
                        if (r == 1) pokesLast[0] = ColorEffect.pokesForTest() - pokes0;
                        res[r] = new double[]{st[4] / ((now - st[0]) / 1e9), st[6] / 1e6, st[3] / 1e6, (pos - from) / 1000.0, st[7]};
                        line(String.format(java.util.Locale.ROOT, "   %s: %.0f quadros/s na janela, maior parada %.0f ms, agulha parada no máximo %.0f ms, andou %.1f s em 6 s, imagem do vídeo mudou %.0f vezes (de ~66 olhadas)",
                                r == 0 ? "sem cor" : "com cores", res[r][0], res[r][1], res[r][2], res[r][3], res[r][4]));
                        if (r == 0) { round[0] = 1; run[0].run(); return; }
                        app.setClipColor(c.id, null);
                        check(res[1][0] >= res[0][0] * 0.8 && res[1][1] < 200, "com cores a janela fica quase tão leve quanto sem");
                        check(res[1][2] < 400, "com cores a agulha não empaca");
                        check(res[1][4] >= res[0][4] * 0.8, "com cores a imagem do vídeo anda como sem cor");
                        then.run();
                    }
                }.start();
            });
        };
        run[0].run();
    }

    /** Maior intervalo entre dois quadros da janela (ms), para ver se ela parou. */
    private final class GapMeter extends javafx.animation.AnimationTimer {
        long last, max;
        @Override public void handle(long now) { if (last != 0) max = Math.max(max, now - last); last = now; }
        void reset() { last = 0; max = 0; }
        double maxMs() { return max / 1e6; }
    }

    /** Arrastar texto, vídeo por cima e trecho principal com o vídeo tocando: a janela não pode parar. */
    private void dragWhilePlayingTest(Runnable then) {
        line("");
        line("Z) ARRASTAR COM O VÍDEO TOCANDO");
        TimelineView tv = app.timelineView;
        tv.fit();
        String zenv = System.getenv("NEWZ_AUTOTESTE_ZOOM");
        if (zenv != null) { tv.zoom(Double.parseDouble(zenv)); line("   (com zoom " + zenv + "x)"); }
        String start = ProjectFile.toJson(app.project);
        app.player.seek(1000);
        app.addTextAtCursor();
        tv.requestFocus();
        Project.Clip x = app.project.allClips().stream().filter(Project.Clip::isText).reduce((a, b) -> b).orElse(null);
        if (app.project.allClips().stream().noneMatch(c -> !app.project.trackOf(c).main && app.project.kindOf(c) == Project.TrackKind.VIDEO)) {
            // projeto sem vídeo por cima: põe um pedaço do vídeo da principal por cima (como o usuário faria)
            Project.Clip src = app.project.clips.get(app.project.clips.size() - 1);
            app.edit("teste: vídeo por cima", () -> {
                Project.Clip o = new Project.Clip();
                o.id = nextFreeId("c"); o.mediaId = src.mediaId; o.timelineStartMs = 2000L;
                o.sourceInMs = Math.min(30000, src.sourceOutMs / 3); o.sourceOutMs = Math.min(src.sourceOutMs, o.sourceInMs + 60000);
                com.emgn.newzeditor.model.ClipEdit.placeOnFreeTrack(app.project, o, Project.TrackKind.VIDEO);
            });
        }
        Project.Clip over = app.project.extraTracks().stream().flatMap(t -> t.clips.stream()).filter(c -> app.project.kindOf(c) == Project.TrackKind.VIDEO).findFirst().orElse(null);
        GapMeter gap = new GapMeter();
        gap.start();
        java.util.List<Object[]> cases = new java.util.ArrayList<>();
        if (x != null) cases.add(new Object[]{"texto " + x.id, (java.util.function.Supplier<double[]>) () -> {
            Project.Clip c = app.project.clip(x.id); String tr = app.project.trackOf(c).id; double y = tv.yOf(tr);
            long step = Math.max(600, new Timeline(app.project).totalMs() / 40);
            return new double[]{tv.xOf(c.timelineStartMs + c.durationMs() / 2), y, tv.xOf(c.timelineStartMs + c.durationMs() / 2 + step), y}; }});
        if (over != null) cases.add(new Object[]{"vídeo por cima " + over.id, (java.util.function.Supplier<double[]>) () -> {
            Project.Clip c = app.project.clip(over.id); double y = tv.yOf(app.project.trackOf(c).id);
            long step = Math.max(500, new Timeline(app.project).totalMs() / 40);
            return new double[]{tv.xOf(c.timelineStartMs + c.durationMs() / 2), y, tv.xOf(c.timelineStartMs + c.durationMs() / 2 + step), y}; }});
        Project.Clip song = app.project.extraTracks().stream().filter(t -> !t.locked).flatMap(t -> t.clips.stream()).filter(c -> app.project.kindOf(c) == Project.TrackKind.AUDIO).reduce((a, b) -> b).orElse(null);
        if (song != null) cases.add(new Object[]{"áudio " + song.id, (java.util.function.Supplier<double[]>) () -> {
            Project.Clip c = app.project.clip(song.id); double y = tv.yOf(app.project.trackOf(c).id);
            long mid = c.timelineStartMs + c.durationMs() / 2; long step = Math.max(500, new Timeline(app.project).totalMs() / 40);
            return new double[]{tv.xOf(mid), y, tv.xOf(mid + step), y}; }});
        cases.add(new Object[]{"trecho principal (trocar a ordem)", (java.util.function.Supplier<double[]>) () -> {
            Timeline tl = new Timeline(app.project); double y = tv.yOf(app.project.main.id);
            return new double[]{tv.xOf(tl.clipStartMs(1) + tl.clipStartMs(1) / 50 + 300), y, tv.xOf(0) + 4, y}; }});
        runDragCases(cases, 0, gap, () -> {
            gap.stop();
            app.player.pause();
            for (int i = 0; i < 20 && !ProjectFile.toJson(app.project).equals(start); i++) app.undo();
            check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z volta o projeto ao começo da fase");
            then.run();
        });
    }

    private String nextFreeId(String prefix) {
        return EditorApp.nextId(prefix, app.project.allClips().stream().map(c -> c.id).toList());
    }

    @SuppressWarnings("unchecked")
    private void runDragCases(java.util.List<Object[]> cases, int i, GapMeter gap, Runnable done) {
        if (i >= cases.size()) { done.run(); return; }
        String name = (String) cases.get(i)[0];
        double[] p = ((java.util.function.Supplier<double[]>) cases.get(i)[1]).get();
        String before = ProjectFile.toJson(app.project);
        app.player.seek(300);
        app.player.play();
        after(500, () -> {
            // como a mão: aperta, anda um pouco a cada quadro da tela (45 quadros) e solta
            TimelineView tv = app.timelineView;
            gap.reset();
            tv.pressForTest(p[0], p[1], true);
            int steps = 45;
            double[] dragMax = {0};
            new javafx.animation.AnimationTimer() {
                int k = 0;
                @Override public void handle(long now) {
                    k++;
                    if (k <= steps) { tv.moveForTest(p[0] + (p[2] - p[0]) * k / steps, p[1] + (p[3] - p[1]) * k / steps, true); return; }
                    stop();
                    dragMax[0] = gap.maxMs();
                    gap.reset();
                    long t0 = System.nanoTime();
                    tv.releaseForTest(p[2], p[3], true);
                    double release = (System.nanoTime() - t0) / 1e6;
                    boolean changed = !ProjectFile.toJson(app.project).equals(before);
                    after(1500, () -> {
                line(String.format(java.util.Locale.ROOT, "   %s: maior parada arrastando %.0f ms; soltar %.0f ms; maior parada depois %.0f ms; tocando: %s",
                        name, dragMax[0], release, gap.maxMs(), app.player.isPlaying() ? "sim" : "não (parou em " + app.player.lastPauseForTest + ")"));
                check(changed, "arrastar " + name + " tocando mudou o projeto");
                check(dragMax[0] < 120, "arrastar " + name + " tocando é liso (nenhum quadro acima de 120 ms)");
                check(release < 250 && gap.maxMs() < 250, "arrastar " + name + " tocando não trava a janela (menos de 250 ms)");
                check(app.player.isPlaying(), "o vídeo continua tocando depois de soltar " + name);
                app.player.pause();
                runDragCases(cases, i + 1, gap, done);
                    });
                }
            }.start();
        });
    }

    /** M2: ícone Texto cria texto no cursor (faixa nova sozinho se já tem um ali), prévia desenha, painel Texto edita. */
    private void textPreviewTest(Runnable then) {
        line("");
        line("M2) TEXTO ANIMADO NA PRÉVIA E PAINEL TEXTO");
        String start = ProjectFile.toJson(app.project);
        app.player.seek(1000);
        app.addTextAtCursor();
        Project.Clip a = app.project.allClips().stream().filter(Project.Clip::isText).reduce((x, y) -> y).orElse(null);
        check(a != null && a.timelineStartMs == 1000 && !app.project.isBelowMain(app.project.trackOf(a)), "ícone Texto: texto novo no cursor (1 s), numa faixa acima da principal");
        check(app.tabs.getSelectionModel().getSelectedIndex() == EditorApp.TEXT_TAB && a != null && a.id.equals(app.textPanel.clipId()), "abre o painel Texto com o texto novo");
        int tracks = app.project.tracks.size();
        app.player.seek(1000);
        app.addTextAtCursor();
        Project.Clip b = app.project.allClips().stream().filter(c -> c.isText() && c != a).reduce((x, y) -> y).orElse(null);
        check(b != null && a != null && app.project.trackOf(b) != app.project.trackOf(a) && app.project.tracks.size() == tracks + 1,
                "outro texto no mesmo lugar: vai para uma faixa nova sozinho (sem ficar um por cima do outro)");
        String beforeTyping = ProjectFile.toJson(app.project);
        app.textPanel.content.setText("Inscreva-se!");
        check(b != null && "Inscreva-se!".equals(b.text.content), "digitar muda o texto na hora");
        app.textPanel.animIn.getSelectionModel().select(TextPanel.TYPES.indexOf("pop"));
        check(b != null && b.animIn != null && "pop".equals(b.animIn.type), "trocar a animação de entrada para Pop");
        app.textPanel.bgOn.fire();
        check(b != null && b.text.background != null, "caixa atrás do texto");
        // arrastar a régua horizontal: só a prévia muda (antes travava a janela)
        long t0 = System.nanoTime();
        app.textPanel.x.setValueChanging(true);
        for (int i = 0; i < 30; i++) app.textPanel.x.setValue(20 + i);
        app.textPanel.x.setValueChanging(false);
        double perMove = (System.nanoTime() - t0) / 1e6 / 31;
        line(String.format(java.util.Locale.ROOT, "   régua horizontal: %.2f ms por passo", perMove));
        check(perMove < 10, "arrastar a régua horizontal do texto é leve (menos de 10 ms por passo)");
        check(b != null && b.text.x != null && Math.abs(b.text.x - 0.49) < 1e-9, "o texto foi para 49 %");
        // tocando: mexer no texto não para nem busca o vídeo de novo
        app.player.play();
        long t1 = System.nanoTime();
        app.textPanel.x.setValue(60);
        double clickMs = (System.nanoTime() - t1) / 1e6;
        line(String.format(java.util.Locale.ROOT, "   clique na régua tocando: %.1f ms", clickMs));
        check(clickMs < 300 && app.player.isPlaying(), "clicar na régua com o vídeo tocando não trava (menos de 300 ms) e continua tocando");
        app.player.pause();
        app.player.seek(1150);
        after(700, () -> {
            check(app.textLayer.lastDrawn() == 2, "a prévia desenha os 2 textos no instante 1,15 s (" + app.textLayer.lastDrawn() + ")");
            // clicar no texto da prévia escolhe ele (o de cima primeiro)
            if (b != null) {
                double[] r = TextRenderer.bounds(app.textLayer.canvas.getWidth(), app.textLayer.canvas.getHeight(), b, 1150 - b.timelineStartMs);
                javafx.geometry.Point2D sc = r == null ? null : app.textLayer.canvas.localToScene(r[0] + r[2] / 2, r[1] + r[3] / 2);
                check(sc != null && b.id.equals(app.textLayer.textAt(sc.getX(), sc.getY())), "clicar no texto da prévia acha o texto (" + b.id + ")");
                javafx.geometry.Point2D corner = app.textLayer.canvas.localToScene(2, 2);
                check(app.textLayer.textAt(corner.getX(), corner.getY()) == null, "clicar fora do texto não escolhe texto");
            }
            shot("prova-texto-previa.png");
            after(500, () -> app.player.seek(4200));
            after(900, () -> {
                check(app.textLayer.lastDrawn() == 0, "depois do fim (4 s) os textos saem da prévia (" + app.textLayer.lastDrawn() + ")");
                for (int i = 0; i < 5; i++) app.undo();
                check(ProjectFile.toJson(app.project).equals(beforeTyping), "5 Ctrl+Z desfazem as 2 posições, a caixa, a animação e o texto digitado (um passo cada)");
                // apagar o único texto da faixa: a faixa some sozinha
                Project.Clip bb = b == null ? null : app.project.clip(b.id);
                String tb = bb == null ? "?" : app.project.trackOf(bb).id;
                if (bb != null) app.edit("teste: apagar o texto", () -> app.project.trackOf(bb).clips.remove(bb));
                check(app.project.track(tb) == null, "apagou o único texto da faixa " + tb.toUpperCase() + ": a faixa some sozinha");
                // legenda nova com o cursor em cima de outra: entra logo depois dela
                app.player.seek(1000);
                app.addCaptionAtCursor();
                app.player.seek(1000);
                app.addCaptionAtCursor();
                var caps = app.project.captions;
                Timeline tl = new Timeline(app.project);
                Project.Caption c1 = caps.get(caps.size() - 2), c2 = caps.get(caps.size() - 1);
                check(tl.captionStartMs(c2) >= tl.captionStartMs(c1) + (c1.endMs - c1.startMs), "legenda nova em cima de outra: entra logo depois dela");
                // toda ação tem volta: criar texto ou legenda deixa o cursor na caixa de escrever, e o Ctrl+Z dali tira o que foi criado
                String beforeNew = ProjectFile.toJson(app.project);
                app.player.seek(2000);
                app.addTextAtCursor();
                app.textPanel.focusContent();
                boolean inBox = app.stage.getScene().getFocusOwner() == app.textPanel.content;
                press(KeyCode.Z, "ctrl");
                check(inBox && ProjectFile.toJson(app.project).equals(beforeNew), "texto novo: Ctrl+Z com o cursor na caixa do painel Texto tira o texto");
                app.player.seek(2000);
                app.addCaptionAtCursor();
                boolean inCap = app.stage.getScene().getFocusOwner() == app.capText;
                press(KeyCode.Z, "ctrl");
                check(inCap && ProjectFile.toJson(app.project).equals(beforeNew), "legenda nova: Ctrl+Z com o cursor na caixa da legenda tira a legenda");
                app.timelineView.requestFocus();
                // texto colorido (v11): a cor troca sozinha com o tempo, na prévia
                app.selectClip(a.id);
                app.showDetails(EditorApp.TEXT_TAB);
                app.textPanel.content.setText("Sneaky Snitch - Kevin MacLeod");
                app.textPanel.cycleOn.fire();
                Project.Clip ac = app.project.clip(a.id);
                check(ac != null && ac.text.colorCycle != null && ac.text.colorCycle.isRainbow(), "painel Texto: Colorido ligado (arco-íris)");
                check(ProjectFile.toJson(app.project).contains("\"colorCycle\""), "o JSON guarda o colorido (v" + Project.FORMAT_VERSION + ")");
                app.player.seek(1300);
                after(600, () -> {
                    double[] first = textColor();
                    app.player.seek(2300); // 1 s depois: meia volta no arco-íris
                    after(600, () -> {
                        double[] second = textColor();
                        double diff = Math.abs(first[0] - second[0]) + Math.abs(first[1] - second[1]) + Math.abs(first[2] - second[2]);
                        line(String.format(java.util.Locale.ROOT, "   cor média do texto: %.2f %.2f %.2f → %.2f %.2f %.2f (%d e %d pontos)",
                                first[0], first[1], first[2], second[0], second[1], second[2], (int) first[3], (int) second[3]));
                        check(first[3] > 50 && second[3] > 50 && diff > 0.15, "a cor do texto colorido muda sozinha na prévia");
                        app.textPanel.cyclePerLetter.fire();
                        Project.Clip ap = app.project.clip(a.id);
                        check(ap != null && ap.text.colorCycle != null && Boolean.TRUE.equals(ap.text.colorCycle.perLetter), "Por letra: uma onda de cor passa pelo texto");
                        app.textLayer.redraw();
                        shot("prova-texto-colorido.png");
                        after(500, () -> { // o print sai na próxima volta da tela: só depois desfaz
                            for (int i = 0; i < 20 && !ProjectFile.toJson(app.project).equals(start); i++) app.undo();
                            check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z volta o projeto ao começo da fase");
                            app.timelineView.requestFocus(); // tira o foco da caixa do texto (o Ctrl+Z dela é o da caixa)
                            then.run();
                        });
                    });
                });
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
        app.showLibraryTab(EditorApp.LIB_FOLDERS);
        check(app.folders.node().isVisible() && !app.modelBrowser.node().isVisible() && !app.mediaList.getParent().isVisible(),
                "aba Pastas da biblioteca: mostra só as pastas (Mídias e Modelos ficam nas outras abas)");
        check(app.folders.link(folder), "vincular a pasta grava em pastas-vinculadas.json");
        check(new com.emgn.newzeditor.io.LinkedFolders(app.folders.linked.file()).folders().size() == 1, "o arquivo tem a pasta (o Claude lê o mesmo arquivo)");
        var top = app.folders.tree.getRoot().getChildren();
        javafx.scene.control.TreeItem<Path> rootItem = top.isEmpty() ? null : top.get(0);
        check(rootItem != null, "a pasta aparece na biblioteca");
        if (rootItem == null) { linkedFoldersRest(folder, song, start, then); return; }
        rootItem.setExpanded(true);
        // a pasta é lida por fora (a janela não para esperando o disco): espera o conteúdo chegar
        waitFor(() -> !rootItem.getChildren().isEmpty(), System.nanoTime(), 5, ok -> {
            javafx.scene.control.TreeItem<Path> sub = rootItem.getChildren().isEmpty() ? null : rootItem.getChildren().get(0);
            check(sub != null && sub.getValue().getFileName().toString().equals("Calmas"), "a subpasta Calmas aparece dentro dela");
            if (sub != null) {
                sub.setExpanded(true);
                app.folders.tree.getSelectionModel().select(sub);
            }
            linkedFoldersRest(folder, song, start, then);
        });
    }

    private void linkedFoldersRest(Path folder, Path song, String start, Runnable then) {
        String cat = app.folders.linked.catalog(50);
        check(cat.contains("Calmas/") && cat.contains("piano.m4a"), "o pedido para a IA lista a pasta, a subpasta e a música");
        app.player.seek(1000);
        app.useFromFolder(song, null);
        Project.Media m = app.project.media.stream().filter(x -> x.path.endsWith("Calmas/piano.m4a")).findFirst().orElse(null);
        check(m != null && com.emgn.newzeditor.io.MediaPaths.isAbsolute(m.path) && !m.path.contains("\\"),
                "a música entra pelo caminho completo, com / (" + (m == null ? "?" : m.path) + ")");
        check(!Files.exists(app.file.getParent().resolve("midia").resolve("piano.m4a")), "sem cópia em midia/");
        Project.Clip pc = m == null ? null : app.project.allClips().stream().filter(c -> m.id.equals(c.mediaId)).findFirst().orElse(null);
        Project.Track pt = pc == null ? null : app.project.trackOf(pc);
        check(pt != null && app.project.isBelowMain(pt) && pc.timelineStartMs != null && pc.timelineStartMs == 1000,
                "clique duplo numa música: vai para uma faixa embaixo da principal, no cursor (1 s)");
        // vídeo: entra no corte mais perto do cursor (aqui o começo), não mais sempre no fim
        Path video = folder.resolve("abertura.mp4");
        try { Files.copy(app.file.getParent().resolve("midia").resolve("clipe-teste.mp4"), video, StandardCopyOption.REPLACE_EXISTING); }
        catch (IOException e) { fail("não consegui copiar o vídeo: " + e.getMessage()); }
        int before = app.project.clips.size();
        app.player.seek(300);
        app.useFromFolder(video, null);
        Project.Clip first = app.project.clips.get(0);
        check(app.project.clips.size() == before + 1 && app.project.media(first.mediaId) != null
                        && app.project.media(first.mediaId).path.endsWith("abertura.mp4"),
                "vídeo com o cursor em 0:00.300: entra no começo (corte mais perto), não no fim");
        after(700, () -> {
            shot("prova-pastas.png");
            after(300, () -> {
            // pesquisa da biblioteca (em cima, vale para a aba aberta)
            app.librarySearch.setText("PIA");
            check(!app.folders.tree.isVisible() && app.folders.found.isVisible(), "pesquisar nas Pastas troca a árvore pela lista do que achou");
            after(900, () -> {
                check(app.folders.found.getItems().size() == 1 && app.folders.found.getItems().get(0).getFileName().toString().equals("piano.m4a"),
                        "\"PIA\" acha piano.m4a dentro da subpasta (sem ligar para maiúsculas): " + app.folders.found.getItems());
                shot("prova-biblioteca.png");
                after(200, () -> {
                    app.librarySearch.setText("abertúra");
                    app.showLibraryTab(EditorApp.LIB_MEDIA);
                    List<String> shown = List.copyOf(app.mediaList.getItems());
                    check(shown.size() == 1 && app.project.media(shown.get(0)).path.endsWith("abertura.mp4"),
                            "aba Mídias com \"abertúra\": só a abertura.mp4 (sem ligar para acentos)");
                    check(app.folders.tree.isVisible(), "trocar de aba tira a pesquisa da aba anterior");
                    app.librarySearch.clear();
                    check(app.mediaList.getItems().size() == app.project.media.size(), "apagar a pesquisa mostra todas as mídias de novo");
                    for (int i = 0; i < 10 && !ProjectFile.toJson(app.project).equals(start); i++) press(KeyCode.Z, "ctrl");
                    check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z tira a música de novo");
                    then.run();
                });
            });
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
        // importar: só na biblioteca. A duração é lida à parte: a janela não espera o ffprobe
        EditorApp.probeApart = true;
        long t0 = System.nanoTime();
        app.addMediaFiles(List.of(two));
        long waited = (System.nanoTime() - t0) / 1_000_000;
        EditorApp.probeApart = false;
        check(app.project.media.stream().noneMatch(mm -> mm.path.endsWith("dois-audios.mp4")) && waited < 60,
                "importar não para a janela enquanto lê a duração (" + waited + " ms)");
        waitSplit(0, () -> {
            Project.Media micM = app.project.media.stream().filter(mm -> mm.path.endsWith("(áudio 2).m4a")).findFirst().orElse(null);
            Project.Media vidM = app.project.media.stream().filter(mm -> mm.path.endsWith("dois-audios.mp4")).findFirst().orElse(null);
            check(micM != null && !app.mediaList.getItems().contains(micM.id) && vidM != null && app.mediaList.getItems().contains(vidM.id), "vídeo com 2 áudios: o 2º fica guardado com o vídeo, sem aparecer na biblioteca");
            check(micM != null && vidM != null && app.project.allClips().stream().noneMatch(c -> c.mediaId.equals(micM.id) || c.mediaId.equals(vidM.id)),
                    "importar não põe nem o vídeo nem o áudio na timeline");
            // o usuário arrasta o vídeo da biblioteca para o fim da principal: o áudio separado vai junto
            TimelineView tv = app.timelineView;
            tv.fit();
            TimelineView.Drop d = tv.dropAt(tv.xOf(mainEnd - 300), tv.yOf(app.project.main.id), Project.TrackKind.VIDEO, false, vidM == null ? 1000 : vidM.durationMs);
            String vc = d == null || vidM == null ? null
                    : app.dropMedia(new EditorApp.Dragged(vidM, List.of(), false, Project.TrackKind.VIDEO, false, vidM.durationMs, "t"), d);
            check(vc != null && new Timeline(app.project).clipStartMs(vc) == mainEnd, "o vídeo arrastado da biblioteca entrou no fim da principal (" + d + ")");
            Project.Track mic = app.project.extraTracks().stream().filter(t -> t.clips.stream().anyMatch(c -> micM != null && c.mediaId.equals(micM.id))).findFirst().orElse(null);
            Project.Clip mc = mic == null ? null : mic.clips.stream().filter(c -> c.mediaId.equals(micM.id)).findFirst().orElse(null);
            check(mic != null && app.project.isBelowMain(mic), "o 2º áudio entrou junto, numa faixa embaixo da principal");
            check(mc != null && mc.timelineStartMs == mainEnd && mc.sourceInMs == 0,
                    "alinhado ao trecho do vídeo (começa em " + (mc == null ? "?" : Main.fmt(mc.timelineStartMs)) + ", o vídeo entrou em " + Main.fmt(mainEnd) + ")");
            check(Files.isRegularFile(midia.resolve("dois-audios (áudio 2).m4a")), "o áudio separado está em midia/ e o vídeo original continua lá");
            // áudio junto com o vídeo: o vídeo vai para o começo e o áudio dele vai junto
            int last = app.project.clips.indexOf(app.project.clip(vc));
            app.edit("teste: vídeo para o começo", () -> app.project.clips.add(0, app.project.clips.remove(last)));
            Project.Clip mc2 = mc == null ? null : app.project.clip(mc.id);
            check(mc2 != null && mc2.timelineStartMs == 0, "mover o vídeo para o começo leva o áudio separado junto ("
                    + (mc2 == null ? "?" : Main.fmt(mc2.timelineStartMs)) + ")");
            // a caixa na tela F1 desliga: aí o vídeo anda e o áudio fica
            app.toggleHelp();
            app.helpOverlay.applyCss();
            if (app.helpOverlay instanceof javafx.scene.Parent hp) hp.layout();
            javafx.scene.control.CheckBox box = app.helpOverlay == null ? null : (javafx.scene.control.CheckBox) app.helpOverlay.lookupAll(".check-box")
                    .stream().findFirst().orElse(null);
            check(box != null && box.isSelected(), "a tela F1 mostra a caixa \"Áudio separado anda junto\" marcada");
            if (box != null) box.setSelected(false);
            check(!EditorApp.audioFollows(), "desmarcar na F1 desliga");
            after(500, () -> {
            shot("prova-f1-opcoes.png");
            after(400, () -> {
            app.toggleHelp();
            app.edit("teste: vídeo para o fim", () -> app.project.clips.add(app.project.clips.remove(0)));
            check(mc2 != null && app.project.clip(mc2.id) != null && app.project.clip(mc2.id).timelineStartMs == 0, "desligado: o áudio fica onde estava");
            app.setAudioFollows(true);
            after(800, () -> {
                shot("prova-dois-audios.png");
                after(300, () -> {
                    for (int i = 0; i < 10 && !ProjectFile.toJson(app.project).equals(start); i++) press(KeyCode.Z, "ctrl");
                    check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z tira o vídeo e o áudio separado");
                    EditorApp.testSplitAnswer = null;
                    // volta ao arquivo do disco (nada disso foi salvo)
                    app.dirty = false;
                    app.open(app.file);
                    app.timelineView.fit();
                    check(app.project.tracks.size() == 1, "reaberto do disco: só a faixa principal (as faixas do teste não foram salvas)");
                    after(300, () -> colorTest(this::nextPart));
                });
            });
            });
            });
        });
    }

    // ---------------- vários arquivos de uma vez, áudio separado fora da biblioteca, ordem da importação

    private Path[] manyFiles;

    /** Vídeos de cor lisa com 2 áudios cada, um som e uma imagem, numa pasta fora do projeto. Durações diferentes em cada um. */
    private boolean makeMany(Path dir) {
        try {
            Files.createDirectories(dir.resolve("outra"));
            String[] names = {"cena 1.mp4", "cena 2.mp4", "cena 3.mp4", "outra/cena 1.mp4"};
            String[] secs = {"4", "3", "2", "5"}, cols = {"red", "green", "blue", "yellow"};
            manyFiles = new Path[names.length + 2];
            List<Process> run = new ArrayList<>();
            for (int i = 0; i < names.length; i++) {
                manyFiles[i] = dir.resolve(names[i]);
                run.add(new ProcessBuilder(com.emgn.newzeditor.io.Exporter.ffmpegCommand(), "-v", "error", "-nostdin", "-y",
                        "-f", "lavfi", "-i", "color=" + cols[i] + ":s=320x180:r=30:d=" + secs[i], "-f", "lavfi", "-i", "sine=frequency=300:duration=" + secs[i],
                        "-f", "lavfi", "-i", "sine=frequency=" + (500 + 200 * i) + ":duration=" + secs[i], "-map", "0:v", "-map", "1:a", "-map", "2:a",
                        "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", manyFiles[i].toString()).redirectErrorStream(true).start());
            }
            manyFiles[4] = dir.resolve("vento.m4a");
            manyFiles[5] = dir.resolve("placa.png");
            run.add(new ProcessBuilder(com.emgn.newzeditor.io.Exporter.ffmpegCommand(), "-v", "error", "-nostdin", "-y", "-f", "lavfi", "-i", "sine=frequency=200:duration=6",
                    "-c:a", "aac", manyFiles[4].toString()).redirectErrorStream(true).start());
            run.add(new ProcessBuilder(com.emgn.newzeditor.io.Exporter.ffmpegCommand(), "-v", "error", "-nostdin", "-y", "-f", "lavfi", "-i", "color=white:s=200x200:d=1",
                    "-frames:v", "1", manyFiles[5].toString()).redirectErrorStream(true).start());
            for (Process pr : run) { pr.getInputStream().transferTo(java.io.OutputStream.nullOutputStream()); if (pr.waitFor() != 0) return false; }
            return true;
        } catch (IOException | InterruptedException e) { return false; }
    }

    private List<String> mediaNames() { return app.mediaList.getItems().stream().map(id -> Project.fileName(app.project.media(id).path)).toList(); }

    private List<String> mainNames() { return app.project.clips.stream().map(c -> Project.fileName(app.project.media(c.mediaId).path)).toList(); }

    private List<Project.Clip> belowMain() { return app.project.extraTracks().stream().filter(app.project::isBelowMain).flatMap(t -> t.clips.stream()).toList(); }

    /** Quantos dos trechos da principal têm o áudio separado embaixo, alinhado e vinculado. */
    private int withSplit() { return com.emgn.newzeditor.model.LinkedAudio.find(app.project).size(); }

    private void idle(java.util.function.BooleanSupplier ready, Runnable then) {
        waitFor(ready, System.nanoTime(), 15, ok -> { if (!ok) fail("passou de 15 s esperando"); then.run(); });
    }

    private long splitsReady() {
        return app.project.media.stream().filter(m -> m.path.matches(".*cena \\d(-\\d)? \\(áudio 2\\)\\.m4a")).count();
    }

    private void manyFilesTest() {
        line("");
        line("V) VÁRIOS ARQUIVOS DE UMA VEZ E ÁUDIO SEPARADO FORA DA BIBLIOTECA");
        Path dir = work.resolveSibling("autoteste-varios");
        if (!makeMany(dir)) { fail("não consegui gerar os vídeos do teste"); nextPart(); return; }
        String start = ProjectFile.toJson(app.project);
        EditorApp.testSplitAnswer = true;
        EditorApp.testImportMode = com.emgn.newzeditor.io.ProjectStore.ImportMode.KEEP; // "Usar de onde está"
        app.addMediaFiles(List.of(manyFiles[0], manyFiles[1], manyFiles[2]));
        List<String> three = List.of("cena 1.mp4", "cena 2.mp4", "cena 3.mp4");
        check(app.chosenMedia().stream().map(id -> Project.fileName(app.project.media(id).path)).toList().equals(three), "importar 3: os 3 já ficam escolhidos na biblioteca, prontos para arrastar");
        idle(() -> splitsReady() == 3, () -> after(300, () -> {
            List<String> names = mediaNames();
            check(names.equals(List.of("clipe-teste.mp4", "cena 1.mp4", "cena 2.mp4", "cena 3.mp4")), "a biblioteca mostra só os vídeos, na ordem da importação (" + names + ")");
            check(app.project.media.stream().map(m -> Project.fileName(m.path)).toList().equals(List.of("clipe-teste.mp4", "cena 1.mp4", "cena 1 (áudio 2).m4a", "cena 2.mp4", "cena 2 (áudio 2).m4a",
                    "cena 3.mp4", "cena 3 (áudio 2).m4a")), "no projeto, cada áudio fica logo depois do vídeo dele");
            check(app.mediaList.lookupAll(".dica").stream().filter(n -> n instanceof javafx.scene.control.Label l && l.getText().contains("+ 1 áudio separado")).count() == 3, "a linha de cada vídeo diz \"+ 1 áudio separado\"");
            shot("prova-varios-biblioteca.png");
            after(300, () -> manyChoose(start, three));
        }));
    }

    /** Ctrl+A, Ctrl e Shift com o mouse de verdade, e o arrasto que não perde a escolha. */
    private void manyChoose(String start, List<String> three) {
        app.mediaList.requestFocus();
        press(KeyCode.A, "ctrl");
        check(app.chosenMedia().size() == 4, "Ctrl+A escolhe todos (" + app.chosenMedia().size() + ")");
        mediaPress(3, false, false); mediaRelease(3, false, false);
        check(app.chosenMedia().size() == 1, "clique simples volta a escolher um só");
        mediaPress(1, false, true); mediaRelease(1, false, true);
        check(app.chosenMedia().equals(app.mediaList.getItems().subList(1, 4)), "Shift+clique escolhe do 2º ao 4º, na ordem da lista");
        mediaPress(2, true, false); mediaRelease(2, true, false);
        check(app.chosenMedia().size() == 2, "Ctrl+clique tira um da escolha");
        mediaPress(2, true, false); mediaRelease(2, true, false);
        mediaPress(2, false, false);
        check(app.chosenMedia().size() == 3, "apertar em cima de um dos escolhidos, para arrastar, não perde os outros");
        app.chooseMedia(app.mediaList.getItems().subList(1, 4));
        // solta os 3 no fim da principal
        TimelineView tv = app.timelineView;
        String before = ProjectFile.toJson(app.project);
        long end = new Timeline(app.project).mainTotalMs();
        int had = app.project.clips.size();
        tv.fit();
        EditorApp.Dragged d = app.draggedFrom(EditorApp.dragText(EditorApp.DRAG_MEDIA, app.chosenMedia()));
        long sum = d.medias().stream().mapToLong(m -> m.durationMs).sum();
        check(d.count() == 3 && d.lenMs() == sum && d.kind() == Project.TrackKind.VIDEO && d.label().equals("3 arquivos"), "o arrasto leva os 3 (" + d.label() + ", " + d.lenMs() + " ms)");
        TimelineView.Drop drop = tv.showDrop(tv.xOf(end - 200), tv.yOf(app.project.main.id), d.kind(), d.image(), d.mainMs(), d.label(), null);
        check(drop != null && drop.main() && drop.mainIndex() == had, "em cima da principal, no fim (" + drop + ")");
        after(300, () -> {
            shot("prova-varios-arrastando.png");
            tv.clearDrop();
            app.dropMedia(d, drop);
            check(mainNames().subList(had, had + 3).equals(three), "entraram um depois do outro, na ordem da lista (" + mainNames() + ")");
            check(new Timeline(app.project).mainTotalMs() == end + sum, "sem buraco e sem cortar nenhum");
            check(withSplit() == 3 && belowMain().size() == 3 && app.project.extraTracks().size() == 1, "o áudio separado de cada um entrou embaixo dele, todos na mesma faixa (" + withSplit() + ")");
            check(tv.selection().size() == 3 && app.problems.stream().noneMatch(p -> p.isError()), "os 3 ficam escolhidos na timeline, sem erro");
            after(400, () -> {
                shot("prova-varios-timeline.png");
                tv.requestFocus();
                press(KeyCode.Z, "ctrl");
                check(ProjectFile.toJson(app.project).equals(before), "um Ctrl+Z só tira os 3 e os áudios deles");
                manyKinds(start);
            });
        });
    }

    private void mediaPress(int row, boolean ctrl, boolean shift) { mediaMouse(javafx.scene.input.MouseEvent.MOUSE_PRESSED, row, ctrl, shift); }

    private void mediaRelease(int row, boolean ctrl, boolean shift) { mediaMouse(javafx.scene.input.MouseEvent.MOUSE_RELEASED, row, ctrl, shift); }

    private void mediaMouse(javafx.event.EventType<javafx.scene.input.MouseEvent> type, int row, boolean ctrl, boolean shift) {
        for (javafx.scene.Node n : app.mediaList.lookupAll(".list-cell"))
            if (n instanceof javafx.scene.control.ListCell<?> c && c.getIndex() == row && c.getItem() != null && c.isVisible()) {
                javafx.geometry.Point2D in = c.localToScene(c.getWidth() - 60, c.getHeight() / 2), at = c.localToScreen(c.getWidth() - 60, c.getHeight() / 2);
                javafx.event.Event.fireEvent(c, new javafx.scene.input.MouseEvent(type, in.getX(), in.getY(), at.getX(), at.getY(), javafx.scene.input.MouseButton.PRIMARY, 1,
                        shift, ctrl, false, false, type == javafx.scene.input.MouseEvent.MOUSE_PRESSED, false, false, true, false, true, null));
                return;
            }
        fail("não achei a linha " + row + " da biblioteca");
    }

    /** Vídeo, imagem e som juntos; pastas vinculadas; vídeos soltos do Windows. */
    private void manyKinds(String start) {
        TimelineView tv = app.timelineView;
        String before = ProjectFile.toJson(app.project);
        long end = new Timeline(app.project).mainTotalMs();
        int had = app.project.clips.size();
        // das Pastas (sem estar na biblioteca), numa faixa nova por cima
        List<Path> mix = List.of(manyFiles[4], manyFiles[5], manyFiles[1]);
        EditorApp.Dragged d = app.draggedFrom(EditorApp.dragText(EditorApp.DRAG_FILE, mix));
        check(d != null && d.linked() && d.count() == 3, "das Pastas: o arrasto leva os 3 arquivos");
        app.dropMedia(d, new TimelineView.Drop(-1, null, null, 1000));
        Project.Track t = app.project.extraTracks().stream().filter(x -> !app.project.isBelowMain(x)).findFirst().orElse(null);
        check(t != null && t.clips.size() == 3 && t.clips.get(0).timelineStartMs == 1000 && t.clips.get(1).timelineStartMs == 1000 + t.clips.get(0).durationMs()
                && t.clips.get(2).timelineStartMs == t.clips.get(1).timelineStartMs + 5000, "numa faixa extra: som, imagem e vídeo um depois do outro, na mesma faixa");
        check(belowMain().size() == 1 && belowMain().get(0).timelineStartMs.equals(t == null ? null : t.clips.get(2).timelineStartMs), "vídeo por cima também leva o áudio separado dele");
        app.undo();
        check(ProjectFile.toJson(app.project).equals(before), "Ctrl+Z tira os 3 (e as mídias novas da biblioteca)");
        // o mesmo em cima da principal: os vídeos vão para ela; som e imagem, para os lados
        app.dropMedia(d, new TimelineView.Drop(0, app.project.main.id, null, 0));
        check(app.project.clips.size() == had + 1 && mainNames().get(0).equals("cena 2.mp4") && app.project.allClips().stream().filter(c -> c.timelineStartMs != null && c.timelineStartMs == 0).count() == 3,
                "na principal só entra o vídeo; som e imagem começam no mesmo ponto, embaixo e em cima");
        app.undo();
        // arquivos do Windows soltos na timeline (antes entravam ao contrário), e o áudio que ainda não estava pronto
        for (String id : List.copyOf(app.mediaList.getItems())) if (app.project.media(id).path.contains("cena")) app.removeMedia(id, true);
        check(splitsReady() == 0, "tirar o vídeo da biblioteca tira o áudio separado dele junto");
        app.undo();
        check(splitsReady() == 1, "Ctrl+Z traz os dois de volta");
        app.redo();
        d = new EditorApp.Dragged(List.of(), List.of(manyFiles[0], manyFiles[1], manyFiles[2]), false, Project.TrackKind.VIDEO, false, 9000, 9000, "t");
        app.dropMedia(d, new TimelineView.Drop(had, app.project.main.id, null, end));
        check(mainNames().subList(had, had + 3).equals(List.of("cena 1.mp4", "cena 2.mp4", "cena 3.mp4")), "3 arquivos do Windows: na ordem em que vieram (" + mainNames() + ")");
        idle(() -> withSplit() == 3, () -> {
            check(withSplit() == 3 && mediaNames().size() == 4, "o áudio que ficou pronto depois entrou sozinho embaixo de cada vídeo (" + withSplit() + ")");
            manySameName(had, start);
        });
    }

    /** Outro vídeo com o mesmo nome; áudio apagado que volta; projeto fechado no meio da separação. */
    private void manySameName(int had, String start) {
        app.addMediaFiles(List.of(manyFiles[3]));
        idle(() -> splitsReady() == 4, () -> {
            Project.Media twin = app.project.media.stream().filter(m -> m.path.endsWith("outra/cena 1.mp4")).findFirst().orElse(null);
            List<Project.Media> its = com.emgn.newzeditor.model.LinkedAudio.splitsOf(app.project, twin);
            check(its.size() == 1 && Math.abs(its.get(0).durationMs - twin.durationMs) < 200, "outro \"cena 1.mp4\", de outra pasta: tem o áudio dele, não o do primeiro ("
                    + its.stream().map(m -> Project.fileName(m.path) + " " + m.durationMs + " ms").toList() + ")");
            // apaga só o áudio e põe de volta
            Project.Clip video = app.project.clips.get(had);
            String full = ProjectFile.toJson(app.project);
            String audio = com.emgn.newzeditor.model.LinkedAudio.linksOf(app.project, video.id, false).get(0).audioId();
            app.edit("teste: desvincular", () -> app.project.clip(audio).unlinked = true);
            app.edit("teste: apagar o áudio", () -> app.project.trackOf(app.project.clip(audio)).clips.removeIf(c -> c.id.equals(audio)));
            check(app.project.clip(video.id) != null && withSplit() == 2, "áudio desvinculado e apagado: o vídeo fica");
            app.restoreSplitAudio(List.of(video.id));
            check(withSplit() == 3, "\"Pôr de volta o áudio separado\": alinhado e vinculado de novo");
            for (int i = 0; i < 3; i++) app.undo();
            check(ProjectFile.toJson(app.project).equals(full), "Ctrl+Z volta tudo");
            manyInterrupted(start);
        });
    }

    private void manyInterrupted(String start) {
        app.edit("teste: sem as cenas", () -> { });
        for (String id : List.copyOf(app.mediaList.getItems())) if (app.project.media(id).path.contains("cena")) app.removeMedia(id, true);
        try {
            for (Path f : List.of(app.file.resolveSibling("midia/cena 1 (áudio 2).m4a"), app.file.resolveSibling("midia/cena 2 (áudio 2).m4a"))) Files.deleteIfExists(f);
        } catch (IOException e) { fail("não consegui apagar os áudios do teste: " + e.getMessage()); }
        Path cache = com.emgn.newzeditor.io.WorkFolder.of(app.file.getParent()), f = app.file;
        app.addMediaFiles(List.of(manyFiles[0], manyFiles[1]));
        app.save();
        app.showHome(); // fechou antes de os áudios ficarem prontos
        check(com.emgn.newzeditor.io.AudioSplitter.pending(cache).size() == 2, "projeto fechado no meio da separação: fica anotado o que falta");
        after(800, () -> {
            app.open(f);
            idle(() -> splitsReady() == 2, () -> {
                check(splitsReady() == 2 && com.emgn.newzeditor.io.AudioSplitter.pending(cache).isEmpty(), "ao abrir de novo, a separação termina sozinha");
                manyLate();
            });
        });
    }

    /** Um arquivo que só coube depois de liberar espaço entra no lugar dele, não no fim. */
    private void manyLate() {
        EditorApp.testImportMode = com.emgn.newzeditor.io.ProjectStore.ImportMode.COPY;
        int had = app.mediaList.getItems().size();
        long room = (300L << 20) + 3000;
        com.emgn.newzeditor.io.DiskSpace.pretendForTest(p -> room);
        app.addMediaFiles(List.of(manyFiles[4], manyFiles[5]));
        after(1500, () -> {
            check(mediaNames().size() == had + 1 && mediaNames().get(had).equals("placa.png"), "sem espaço para um, o outro entra (" + mediaNames() + ")");
            com.emgn.newzeditor.io.DiskSpace.pretendForTest(null);
            javafx.stage.Window w = diskWindow();
            if (w != null) {
                javafx.scene.control.DialogPane pane = (javafx.scene.control.DialogPane) w.getScene().getRoot();
                ((javafx.scene.control.Button) pane.lookupButton(pane.getButtonTypes().get(0))).fire();
            }
            idle(() -> mediaNames().size() == had + 2, () -> {
                check(mediaNames().size() == had + 2 && mediaNames().subList(had, had + 2).equals(List.of("vento.m4a", "placa.png")), "depois de liberar, ele entra antes, na ordem da importação (" + mediaNames() + ")");
                EditorApp.testImportMode = com.emgn.newzeditor.io.ProjectStore.ImportMode.COPY;
                EditorApp.testSplitAnswer = null;
                nextPart();
            });
        });
    }

    /** C4: "Ajustar cores" (a prévia bate com a conta do MP4) e faixas livres (texto numa faixa que tem vídeo, nomes "Faixa N"). */
    private void colorTest(Runnable then) {
        line("");
        line("C4) AJUSTAR CORES E FAIXAS LIVRES");
        // 1) a conta da prévia (efeitos do JavaFX) é a mesma do MP4 (ColorMath), em quadradinhos de cor
        int[] cols = {0x000000, 0xffffff, 0x808080, 0xff0000, 0x00ff00, 0x0000ff, 0x3366cc, 0xcc8833, 0x204060, 0xe0c0a0};
        WritableImage img = new WritableImage(cols.length * 16, 16);
        for (int i = 0; i < cols.length; i++)
            for (int x = 0; x < 16; x++) for (int y = 0; y < 16; y++) img.getPixelWriter().setArgb(i * 16 + x, y, 0xff000000 | cols[i]);
        int[][] tests = {{40, 30, 0, 60}, {-50, -40, 0, -60}, {20, -30, 0, 0}, {-20, 60, 0, 30}};
        for (int[] tc : tests) {
            Project.ColorAdjust c = new Project.ColorAdjust();
            c.exposure = tc[0]; c.contrast = tc[1]; c.saturation = tc[2]; c.temperature = tc[3];
            javafx.scene.image.ImageView iv = new javafx.scene.image.ImageView(img);
            ColorEffect.apply(iv, c);
            javafx.scene.SnapshotParameters sp = new javafx.scene.SnapshotParameters();
            sp.setFill(javafx.scene.paint.Color.TRANSPARENT);
            WritableImage out = iv.snapshot(sp, null);
            int worst = 0;
            for (int i = 0; i < cols.length; i++) {
                int got = out.getPixelReader().getArgb(i * 16 + 8, 8);
                double[] want = com.emgn.newzeditor.model.ColorMath.apply(c, (cols[i] >> 16 & 0xff) / 255.0, (cols[i] >> 8 & 0xff) / 255.0, (cols[i] & 0xff) / 255.0);
                for (int k = 0; k < 3; k++) {
                    int g = got >> (16 - 8 * k) & 0xff;
                    worst = Math.max(worst, (int) Math.abs(Math.round(want[k] * 255) - g));
                }
            }
            check(worst <= 4, "prévia = conta do MP4 (exposição " + tc[0] + ", contraste " + tc[1] + ", temperatura " + tc[3] + "): pior diferença " + worst + " de 255");
        }
        // saturação: o JavaFX usa outra conta; só confere que -100 deixa cinza
        Project.ColorAdjust gray = new Project.ColorAdjust();
        gray.saturation = -100;
        javafx.scene.image.ImageView gv = new javafx.scene.image.ImageView(img);
        ColorEffect.apply(gv, gray);
        javafx.scene.SnapshotParameters gp = new javafx.scene.SnapshotParameters();
        gp.setFill(javafx.scene.paint.Color.TRANSPARENT);
        int red = gv.snapshot(gp, null).getPixelReader().getArgb(3 * 16 + 8, 8);
        check(Math.abs((red >> 16 & 0xff) - (red >> 8 & 0xff)) <= 3 && Math.abs((red >> 8 & 0xff) - (red & 0xff)) <= 3, "saturação -100: o vermelho vira cinza na prévia");

        // 2) painel Cores no 1º trecho da principal
        String start = ProjectFile.toJson(app.project);
        String c1 = app.project.clips.get(0).id;
        app.player.seek(1000);
        app.selectClip(c1);
        app.tabs.getSelectionModel().select(EditorApp.COLOR_TAB);
        check(app.colorPanel.current() == null && app.colorPanel.reset.isDisabled(), "painel Cores abre no " + c1 + " com tudo no 0 (Redefinir apagado)");
        app.colorPanel.exposure.setValue(40);
        app.colorPanel.temperature.setValue(60);
        app.colorPanel.contrast.setValue(25);
        Project.ColorAdjust got = app.project.clip(c1).color;
        check(got != null && got.exposure == 40 && got.temperature == 60 && got.contrast == 25, "mexer nas réguas grava o ajuste no trecho");
        app.colorPanel.sepia.setValue(60);
        app.colorPanel.blur.setValue(30);
        got = app.project.clip(c1).color;
        check(got != null && got.sepia == 60 && got.blur == 30, "filtros: amarelar e desfoque gravam no trecho");
        after(300, () -> check(app.mediaView.getEffect() == null && app.player.filtersForTest().contains("gblur")
                        && app.player.filtersForTest().contains("colorchannelmixer"),
                "a prévia da principal leva as cores nos quadros do ffmpeg, sem efeito do JavaFX (" + app.player.filtersForTest() + ")"));
        check(app.problems.stream().noneMatch(com.emgn.newzeditor.model.Problem::isError) && ProjectFile.toJson(app.project).contains("\"color\""),
                "o JSON leva \"color\" e passa na validação");
        after(700, () -> {
            shot("prova-cores.png");
            after(200, () -> {
                app.colorPanel.reset.fire();
                check(app.project.clip(c1).color == null, "Redefinir volta o trecho ao normal");
                for (int i = 0; i < 8 && !ProjectFile.toJson(app.project).equals(start); i++) app.undo();
                check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z volta tudo");

                // 3) faixa livre: vídeo por cima e texto na mesma faixa
                TimelineView tv = app.timelineView;
                Project.Clip src = app.project.clips.get(app.project.clips.size() - 1);
                String oid = nextFreeId("c");
                app.edit("teste: vídeo por cima", () -> {
                    Project.Clip o = new Project.Clip();
                    o.id = oid; o.mediaId = src.mediaId; o.timelineStartMs = 0L;
                    o.sourceInMs = src.sourceInMs; o.sourceOutMs = src.sourceInMs + 1500;
                    com.emgn.newzeditor.model.ClipEdit.placeOnFreeTrack(app.project, o, Project.TrackKind.VIDEO);
                });
                Project.Track ft = app.project.trackOf(app.project.clip(oid));
                tv.redraw();
                TimelineView.Drop d = tv.dropAt(tv.xOf(3000), tv.yOf(ft.id), Project.TrackKind.TEXT, false, 2000);
                check(d != null && ft.id.equals(d.trackId()), "texto solto num espaço livre da faixa do vídeo: entra nela mesma (" + d + ")");
                app.edit("teste: texto na faixa do vídeo", () -> {
                    Project.Clip x = TextRenderer.newTextClip(nextFreeId("x"), 3000, 2000, "MISTURADO");
                    ft.clips.add(x);
                });
                check(ft.clips.size() == 2 && app.problems.stream().noneMatch(com.emgn.newzeditor.model.Problem::isError),
                        "vídeo e texto na mesma faixa passam na validação");
                check(tv.trackTitle(ft).equals(com.emgn.newzeditor.Idioma.t("Faixa {0}", 1)) && ft.label == null,
                        "a faixa não tem tipo nem nome: aparece como \"" + tv.trackTitle(ft) + "\"");
                app.player.seek(3500);
                after(800, () -> {
                    shot("prova-faixa-livre.png");
                    after(200, () -> {
                        for (int i = 0; i < 4 && !ProjectFile.toJson(app.project).equals(start); i++) app.undo();
                        check(ProjectFile.toJson(app.project).equals(start), "Ctrl+Z tira o vídeo e o texto");
                        then.run();
                    });
                });
            });
        });
    }

    private void waitSplit(int waited, Runnable then) {
        boolean done = app.project.media.stream().anyMatch(m -> m.path != null && m.path.endsWith("(áudio 2).m4a"));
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
            app.audioPanel.volume.setValue(-6);
            final Double half = com.emgn.newzeditor.model.Decibels.toVolume(-6);
            check(half.equals(app.project.clip(cid).volume), "régua de volume em -6 dB grava " + half + " no trecho " + cid);
            app.audioPanel.mute.fire();
            boolean muted = Double.valueOf(0.0).equals(app.project.clip(cid).volume);
            app.audioPanel.mute.fire();
            check(muted && half.equals(app.project.clip(cid).volume), "mudo zera e o 2º clique volta para -6 dB");
            press(KeyCode.Z, "ctrl"); press(KeyCode.Z, "ctrl"); press(KeyCode.Z, "ctrl");
            check(java.util.Objects.equals(volStart, app.project.clip(cid).volume), "Ctrl+Z 3× volta o volume de antes");
            // arrastando a régua: o som muda na hora (a prévia já usa o valor novo); ao soltar vira um passo só do desfazer
            app.audioPanel.volume.setValueChanging(true);
            app.audioPanel.volume.setValue(-20);
            boolean live = Math.abs(app.mainVolume(app.project.clip(cid)) - 0.1) < 0.001;
            app.audioPanel.volume.setValue(30);
            boolean live2 = Math.abs(app.mainVolume(app.project.clip(cid)) - 31.62278) < 0.001;
            app.audioPanel.volume.setValueChanging(false);
            check(live && live2 && Double.valueOf(31.62278).equals(app.project.clip(cid).volume),
                    "arrastando a régua, a prévia ouve o volume na hora (-20 dB → +30 dB) e ao soltar grava +30 dB");
            press(KeyCode.Z, "ctrl");
            check(java.util.Objects.equals(volStart, app.project.clip(cid).volume), "um Ctrl+Z desfaz o arrasto inteiro");
            // escrever o número e os efeitos na voz
            String beforeAudio = ProjectFile.toJson(app.project);
            app.audioPanel.number.setText("-7,5");
            app.audioPanel.number.fireEvent(new javafx.event.ActionEvent());
            boolean typed = com.emgn.newzeditor.model.Decibels.of(app.project.clip(cid).volume) == -7.5;
            app.audioPanel.number.setText("abc");
            app.audioPanel.number.fireEvent(new javafx.event.ActionEvent());
            check(typed && com.emgn.newzeditor.model.Decibels.of(app.project.clip(cid).volume) == -7.5 && app.audioPanel.number.getText().contains("7"),
                    "escrever -7,5 no campo vale; \"abc\" não muda nada (" + app.audioPanel.number.getText() + ")");
            app.audioPanel.effects.get("cave").fire();
            app.audioPanel.amount.setValue(80);
            check(new Project.VoiceFx("cave", 80.0).equals(app.project.clip(cid).voice) && app.audioPanel.effects.get("cave").isSelected()
                    && !app.audioPanel.effects.get("").isSelected(), "efeito Caverna com força 80 % no trecho " + cid);
            shot("prova-painel-audio.png");
            app.audioPanel.effects.get("").fire();
            check(app.project.clip(cid).voice == null, "\"Sem efeito\" tira o efeito");
            for (int i = 0; i < 6 && !ProjectFile.toJson(app.project).equals(beforeAudio); i++) app.undo();
            check(ProjectFile.toJson(app.project).equals(beforeAudio), "Ctrl+Z volta o áudio de antes");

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
                    nextPart();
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

    /** "⋯" do cartão no menu inicial: renomear (nome e pasta) e excluir (Lixeira; aqui, só a cópia de teste é apagada). */
    private void projectMenuTest(Path project, Runnable next) {
        app.dirty = false;
        app.showHome();
        after(800, () -> {
            int cards = app.home.cardCount();
            check(app.home.lookupAll(".mais-cartao").size() == cards, "cada cartão de projeto tem o botão ⋯ (" + cards + ")");
            Path folder = app.projectsFolder();
            check(com.emgn.newzeditor.io.ProjectStore.deleteTarget(work.resolve(source.getFileName()), folder).equals(work.resolve(source.getFileName()).toAbsolutePath().normalize()),
                    "projeto fora da pasta de projetos: excluir leva só o arquivo, não a pasta");
            Path renamed = app.home.renameProject(project, "Casa Nova Teste");
            check(renamed != null && renamed.getParent().getFileName().toString().equals("casa-nova-teste") && !Files.exists(project),
                    "renomear muda o nome e a pasta (" + (renamed == null ? "falhou" : folder.relativize(renamed)) + ")");
            check(renamed != null && "Casa Nova Teste".equals(com.emgn.newzeditor.io.ProjectStore.describe(renamed).title()), "o cartão mostra o nome novo");
            check(renamed != null && Files.isRegularFile(renamed.getParent().resolve("midia/clipe de fora.mp4")), "a mídia de midia/ foi junto com a pasta");
            if (renamed != null) {
                app.home.setStatus(renamed, com.emgn.newzeditor.io.ProjectStatus.EDITED);
                check(app.home.doneCount() == 1 && app.home.cardCount() == cards, "marcar \"Editado, falta exportar\" manda o cartão para baixo");
                Path again = app.home.renameProject(renamed, "Casa Nova Teste");
                check(renamed.equals(again) && app.home.doneCount() == 1, "a marca continua depois de renomear");
                app.markExported(renamed);
                check(com.emgn.newzeditor.io.ProjectStatus.of(renamed) == com.emgn.newzeditor.io.ProjectStatus.EXPORTED, "exportou o MP4: passa para Exportado");
                app.home.setStatus(renamed, com.emgn.newzeditor.io.ProjectStatus.TO_EDIT);
                check(app.home.doneCount() == 0, "voltar para \"Falta editar\" sobe o cartão");
                app.home.setStatus(renamed, com.emgn.newzeditor.io.ProjectStatus.EDITED); // para o print
            }
            after(600, () -> {
                shot("prova-inicio-menu.png");
                // abre o menu do "•••" e tira o print só dele (o print da janela não pega menus)
                javafx.scene.Node more = app.home.lookup(".mais-cartao");
                if (more instanceof javafx.scene.control.Button b) b.fire();
                after(500, () -> {
                    javafx.stage.Window pop = javafx.stage.Window.getWindows().stream()
                            .filter(w -> w instanceof javafx.scene.control.ContextMenu cm && cm.isShowing() && cm.getStyleClass().contains("menu-cartao"))
                            .findFirst().orElse(null);
                    check(pop != null && pop.getWidth() >= 200, "o ••• abre o menu do projeto, largo para clicar ("
                            + (pop == null ? "não abriu" : Math.round(pop.getWidth()) + " px") + ")");
                    if (pop != null) {
                        shotOf(pop, "prova-inicio-menu-aberto.png");
                        after(400, () -> ((javafx.scene.control.ContextMenu) pop).hide());
                    }
                });
            });
            after(2400, () -> { // os prints saem um pouco depois: só então exclui
                java.util.function.Predicate<Path> real = EditorApp.trash;
                List<Path> sent = new ArrayList<>();
                EditorApp.trash = p -> {
                    if (!p.startsWith(work.toAbsolutePath().normalize())) return false; // nunca fora da pasta de teste
                    sent.add(p);
                    try (var s = Files.walk(p)) {
                        for (Path f : s.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(f);
                    } catch (IOException ex) { return false; }
                    return true;
                };
                boolean gone = renamed != null && app.home.deleteProject(renamed);
                EditorApp.trash = real;
                check(gone && sent.size() == 1 && sent.get(0).equals(renamed.getParent()) && !Files.exists(renamed.getParent()),
                        "excluir manda a pasta inteira do projeto para a Lixeira");
                check(app.home.cardCount() == cards - 1, "o cartão some da lista (" + app.home.cardCount() + ")");
                next.run();
            });
        });
    }

    // ---------------- espaço no disco

    private Path spaceProject(Path folder, String name) throws IOException {
        Path d = folder.resolve(name);
        copyDir(source.getParent(), d);
        Files.move(d.resolve(source.getFileName()), d.resolve("projeto.newz.json"), StandardCopyOption.REPLACE_EXISTING);
        Path cache = d.resolve(".newz-cache");
        for (String x : List.of("previa/velha-p5.mp4", "pcm/velho.som", "recuperar-outro.newz.json")) {
            Files.createDirectories(cache.resolve(x).getParent());
            Files.write(cache.resolve(x), new byte[3_000_000]);
        }
        return d.resolve("projeto.newz.json");
    }

    private static javafx.stage.Window diskWindow() {
        return javafx.stage.Window.getWindows().stream().filter(w -> w.getScene() != null && w.getScene().getRoot().getStyleClass().contains("disco-cheio")).findFirst().orElse(null);
    }

    /** Disco cheio (imitado), liberar espaço, pasta de trabalho em outro lugar, levar os projetos e excluir logo depois de tocar. */
    private void spaceTest() {
        line("");
        line("ESPAÇO NO DISCO: onde ficam os arquivos, liberar espaço, um aviso só e excluir sem travar");
        Path folder = work.resolve("projetos-espaco"), other = work.resolve("outro-disco"), outside, a, b;
        try {
            deleteTree(folder);
            deleteTree(other);
            a = spaceProject(folder, "projeto-a");
            b = spaceProject(folder, "projeto-b");
            outside = Files.createDirectories(work.resolve("fora do projeto")).resolve("de fora.mp4");
            Files.deleteIfExists(outside);
            Files.copy(source.getParent().resolve("midia/clipe-teste.mp4"), outside);
        } catch (IOException e) { fail("não consegui preparar: " + e.getMessage()); nextPart(); return; }
        Path before = app.projectsFolderOverride;
        app.projectsFolderOverride = folder;
        app.dirty = false;
        app.open(a);
        app.showDetails(EditorApp.SETTINGS_TAB);
        StoragePanel panel = app.settings.storage;
        panel.refresh();
        after(1800, () -> {
            javafx.scene.control.Label size = (javafx.scene.control.Label) panel.node().lookup("#config-tamanho-trabalho");
            javafx.scene.control.Button free = (javafx.scene.control.Button) panel.node().lookup("#config-liberar-espaco");
            for (String id : List.of("projetos", "trabalho", "modelos", "exportados"))
                check(panel.node().lookup("#config-pasta-" + id) instanceof javafx.scene.control.Label l && !l.getText().isBlank(), "Configurações mostra onde ficam: " + id);
            check(size != null && size.getText().contains("MB") && !free.isDisabled(), "e quanto ocupam os arquivos de trabalho (" + (size == null ? "?" : size.getText()) + ")");
            showInScroll(panel.node());
            after(300, () -> shot("prova-onde-ficam.png"));
            after(700, () -> free.fire());
            after(2200, () -> {
                Path ca = a.resolveSibling(".newz-cache"), cb = b.resolveSibling(".newz-cache");
                check(!Files.exists(cb.resolve("previa/velha-p5.mp4")) && !Files.exists(cb.resolve("pcm/velho.som")), "Liberar espaço apaga os de outro projeto");
                check(Files.exists(cb.resolve("recuperar-outro.newz.json")) && Files.exists(b) && Files.exists(b.resolveSibling("midia/clipe-teste.mp4")), "e não toca no que não foi salvo, no projeto nem nas mídias");
                check(Files.exists(ca.resolve("previa/velha-p5.mp4")), "o projeto aberto fica de fora");
                fullDiskTest(outside, () -> workFolderTest(a, other, () -> moveProjectsTest(a, folder, other, () -> {
                    app.projectsFolderOverride = before;
                    com.emgn.newzeditor.io.WorkFolder.useForTest(null);
                    nextPart();
                })));
            });
        });
    }

    private void showInScroll(javafx.scene.Node n) {
        javafx.scene.Parent p = n.getParent();
        while (p != null && !(p instanceof javafx.scene.control.ScrollPane)) p = p.getParent();
        if (!(p instanceof javafx.scene.control.ScrollPane sp)) return;
        double y = sp.getContent().sceneToLocal(n.localToScene(0, 0)).getY(), h = sp.getContent().getBoundsInLocal().getHeight() - sp.getViewportBounds().getHeight();
        sp.setVvalue(h <= 0 ? 0 : Math.max(0, Math.min(1, (y - 40) / h)));
    }

    /** Três coisas não cabem ao mesmo tempo: uma janela só; liberou, as três são feitas. */
    private void fullDiskTest(Path outside, Runnable next) {
        int shown = app.room.shownForTest, media = app.project.media.size();
        List<String> again = new ArrayList<>();
        com.emgn.newzeditor.io.DiskSpace.pretendForTest(p -> 50_000_000);
        app.addMediaFiles(List.of(outside));
        for (String s : List.of("separar os áudios de x.mp4", "separar os áudios de y.mp4"))
            app.room.failed(new com.emgn.newzeditor.io.DiskSpace.FullException(work, 200_000_000, 50_000_000), s, () -> again.add(s));
        after(1500, () -> {
            javafx.stage.Window w = diskWindow();
            String text = w == null ? "" : ((javafx.scene.control.DialogPane) w.getScene().getRoot()).getContentText();
            check(w != null && app.room.shownForTest == shown + 1, "disco cheio: uma janela só (" + (app.room.shownForTest - shown) + ")");
            check(text.contains("de fora.mp4") && text.contains("x.mp4") && text.contains("y.mp4"), "ela conta tudo o que não coube");
            check(app.project.media.size() == media && !Files.exists(app.file.resolveSibling("midia/de fora.mp4")) && !Files.exists(app.file.resolveSibling("midia/de fora.mp4.copiando")), "nada ficou pela metade em midia/");
            line("   " + text.replace("\n", " / "));
            if (w == null) { com.emgn.newzeditor.io.DiskSpace.pretendForTest(null); next.run(); return; }
            shotOf(w, "prova-disco-cheio.png");
            after(500, () -> {
                com.emgn.newzeditor.io.DiskSpace.pretendForTest(null); // liberou
                javafx.scene.control.DialogPane pane = (javafx.scene.control.DialogPane) w.getScene().getRoot();
                ((javafx.scene.control.Button) pane.lookupButton(pane.getButtonTypes().get(0))).fire();
                after(3000, () -> {
                    check(again.size() == 2 && app.project.media.stream().anyMatch(m -> m.path.equals("midia/de fora.mp4")), "depois de liberar, tudo é feito de novo sozinho (" + again.size() + " + a mídia copiada)");
                    app.save();
                    next.run();
                });
            });
        });
    }

    private void workFolderTest(Path project, Path other, Runnable next) {
        app.player.seek(700);
        try { Files.createDirectories(other); } catch (IOException e) { fail(e.getMessage()); }
        app.settings.storage.changeWork(other);
        after(6000, () -> {
            Path cache = com.emgn.newzeditor.io.WorkFolder.of(project.getParent());
            long made = 0;
            try (var s = Files.walk(cache)) { made = s.filter(Files::isRegularFile).filter(f -> f.toString().endsWith(".som") || f.toString().endsWith(".jpg") || f.toString().endsWith(".onda")).count(); } catch (IOException ignored) { }
            check(cache.startsWith(other) && made > 3, "os arquivos de trabalho nascem na pasta escolhida (" + made + ")");
            check(app.player.positionMs() == 700 && app.mediaView.getImage() != null, "a prévia continua no mesmo ponto");
            app.player.play();
            after(1200, () -> {
                check(app.player.isPlaying() && app.player.positionMs() > 1200, "e toca (" + app.player.positionMs() + " ms)");
                app.player.pause();
                next.run();
            });
        });
    }

    private void moveProjectsTest(Path a, Path folder, Path other, Runnable next) {
        Path to = other.resolve("projetos");
        app.dirty = false;
        StoragePanel.takeForTest = true;
        app.player.play(); // tocando: som, imagem e ffmpeg abertos na pasta que vai mudar de lugar
        after(800, () -> app.settings.storage.changeProjects(to, folder));
        after(3800, () -> {
            Path now = to.resolve("projeto-a/projeto.newz.json");
            check(Files.exists(now) && Files.exists(to.resolve("projeto-b/midia/clipe-teste.mp4")) && !Files.exists(a.getParent()), "os projetos foram levados com as mídias, e o lugar antigo ficou vazio");
            check(app.projectsFolder().equals(to) && app.shell.getChildren().contains(app.home) && app.home.cardCount() == 2, "o menu inicial mostra os dois no lugar novo (" + app.home.cardCount() + ")");
            app.open(now);
            app.player.play();
            after(1500, () -> {
                check(app.player.isPlaying(), "o projeto levado abre e toca");
                long t0 = System.nanoTime();
                app.showHome();
                java.util.function.Predicate<Path> real = EditorApp.trash;
                int[] tries = {0};
                EditorApp.trash = p -> {
                    tries[0]++;
                    if (!p.startsWith(work.toAbsolutePath().normalize())) return false; // nunca fora da pasta de teste
                    // como a Lixeira: com um arquivo aberto, a pasta não muda de lugar
                    try { Files.move(p, p.resolveSibling("lixeira-teste")); return true; } catch (IOException ex) { return false; }
                };
                boolean gone = app.home.deleteProject(now);
                EditorApp.trash = real;
                check(gone && !Files.exists(now), "voltar ao início e excluir logo em seguida funciona (" + (System.nanoTime() - t0) / 1_000_000 + " ms, " + tries[0] + " tentativa(s))");
                next.run();
            });
        });
    }

    /** O editor fecha do nada com mudanças não salvas: ao abrir de novo elas voltam, e salvar limpa a cópia. */
    private void recoveryTest(Path file, Runnable then) {
        String saved = app.project.title;
        app.edit("nome de teste", () -> app.project.title = "Ainda não salvo");
        after(3000, () -> {
            check(com.emgn.newzeditor.io.Recovery.pending(file) != null, "2 s depois de mexer, o que não foi salvo já está guardado");
            app.dirty = false; // "caiu": fecha sem salvar e sem perguntar
            app.file = null;
            app.open(file);
            check(app.project.title.equals(saved), "reabrindo, o arquivo do projeto está como foi salvo (não foi tocado)");
            check(app.recoverUnsaved() && app.project.title.equals("Ainda não salvo") && app.dirty, "recuperar traz de volta o que não tinha sido salvo");
            app.undo();
            check(app.project.title.equals(saved), "Ctrl+Z desfaz a recuperação");
            check(app.save() && com.emgn.newzeditor.io.Recovery.pending(file) == null, "salvar apaga a cópia guardada");
            then.run();
        });
    }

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
        app.open(original);
        long stopped = new Timeline(app.project).mainTotalMs() / 2;
        app.player.seek(stopped);
        app.showHome();
        app.open(original);
        check(stopped > 300 && Math.abs(app.player.positionMs() - stopped) < 50, "sair e abrir de novo volta para onde a agulha estava (" + Main.fmt(app.player.positionMs()) + ")");
        app.showHome();
        after(1500, () -> {
            check(app.shell.getChildren().contains(app.home), "o menu inicial aparece");
            check(app.home.cardCount() >= 1, "o projeto novo aparece como cartão (" + app.home.cardCount() + ")");
            shot("prova-inicio.png");
            after(400, () -> app.open(newProject));
            after(1200, () -> {
                check(app.project != null && app.project.clips.isEmpty() && app.problems.stream().noneMatch(com.emgn.newzeditor.model.Problem::isError), "projeto vazio abre sem erro");
                recoveryTest(newProject, () -> {
                app.addMediaFiles(List.of(outsideClip));
                after(2500, () -> {
                    Project p = app.project;
                    boolean ok = p.media.size() == 1 && "midia/clipe de fora.mp4".equals(p.media.get(0).path);
                    check(ok, "mídia de outro disco foi copiada para midia/ (" + (p.media.isEmpty() ? "nada" : p.media.get(0).path) + ")");
                    check(Files.isRegularFile(newProject.getParent().resolve("midia/clipe de fora.mp4")), "a cópia existe na pasta do projeto");
                    check(Files.isRegularFile(outsideClip), "o arquivo original continua onde estava");
                    check(p.clips.isEmpty() && app.mediaList.getItems().contains(p.media.get(0).id), "importar só põe na biblioteca: a timeline continua vazia");
                    check(app.save(), "salvou o projeto novo");
                    shot("prova-midia-de-fora.png");
                    try { Files.deleteIfExists(outsideClip); Files.deleteIfExists(outsideClip.getParent()); } catch (IOException ignored) { }
                    after(400, () -> projectMenuTest(newProject, () -> {
                        app.projectsFolderOverride = null;
                        nextPart();
                    }));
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
                after(500, () -> { app.exportStage.close(); exportQualityTest(); });
            });
        });
    }

    /** Nos três temas, claro e escuro: toda letra dá para ler sobre o fundo que está atrás dela (janelas, avisos e painéis). */
    private void readableTest(int i, Theme.Look look, boolean dark) {
        Theme.Look[] all = Theme.Look.values();
        if (i == 0) { line(""); line("LETRA QUE DÁ PARA LER (janelas, avisos e painéis, em cada tema)"); }
        if (i == all.length * 2) {
            app.theme.setLook(look);
            app.theme.setDark(dark);
            app.applyTheme();
            after(300, this::nextPart);
            return;
        }
        app.theme.setLook(all[i / 2]);
        app.theme.setDark(i % 2 == 0);
        app.applyTheme();
        String name = all[i / 2].name().toLowerCase(java.util.Locale.ROOT) + (i % 2 == 0 ? " escuro" : " claro");
        ExportDialog.chooseAndExport(app);
        after(450, () -> {
            javafx.stage.Stage st = app.exportStage;
            var root = (javafx.scene.control.ScrollPane) st.getScene().getRoot();
            java.util.List<String> bad = unreadable(root, st.getScene().getFill());
            check(bad.isEmpty(), name + ": a janela de exportar dá para ler" + (bad.isEmpty() ? "" : " " + bad));
            check(root.getContent().getLayoutBounds().getHeight() <= root.getViewportBounds().getHeight() + 1, name + ": ela abre inteira, sem precisar rolar");
            check(!st.getIcons().isEmpty(), name + ": tem o ícone do editor");
            java.util.List<String> cut = new ArrayList<>();
            for (javafx.scene.Node n : root.lookupAll(".text"))
                if (n instanceof javafx.scene.text.Text x && n.getParent() instanceof javafx.scene.control.Labeled l && !x.getText().equals(l.getText()) && x.getText().endsWith("...")) cut.add(l.getText());
            check(cut.isEmpty(), name + ": nenhuma frase cortada" + (cut.isEmpty() ? "" : " " + cut));
            shotOf(st, "prova-exportar-" + name.replace(' ', '-') + ".png");
            after(350, () -> {
                st.close();
                javafx.scene.control.Alert a = new javafx.scene.control.Alert(javafx.scene.control.Alert.AlertType.CONFIRMATION, "Texto do aviso", javafx.scene.control.ButtonType.YES, javafx.scene.control.ButtonType.NO);
                a.setHeaderText("Título do aviso");
                app.styleDialog(a);
                a.getDialogPane().applyCss();
                java.util.List<String> w = unreadable(a.getDialogPane(), javafx.scene.paint.Color.WHITE);
                check(w.isEmpty(), name + ": os avisos dão para ler" + (w.isEmpty() ? "" : " " + w));
                java.util.List<String> p = new ArrayList<>();
                for (int tab : new int[]{EditorApp.COLOR_TAB, EditorApp.AUDIO_TAB, EditorApp.POSITION_TAB, EditorApp.SETTINGS_TAB, EditorApp.MARKER_TAB}) {
                    app.showDetails(tab);
                    app.stage.getScene().getRoot().applyCss();
                    app.stage.getScene().getRoot().layout();
                    for (String s : unreadable(app.stage.getScene().getRoot(), app.stage.getScene().getFill())) if (!p.contains(s)) p.add(s);
                }
                check(p.isEmpty(), name + ": o editor e os painéis dão para ler" + (p.isEmpty() ? "" : " " + p));
                after(100, () -> readableTest(i + 1, look, dark));
            });
        });
    }

    /** Letras com pouco contraste (menos de 3 para 1) com o primeiro fundo cheio que está atrás delas. O que está desligado não conta. */
    private static java.util.List<String> unreadable(javafx.scene.Parent root, javafx.scene.paint.Paint behind) {
        java.util.List<String> bad = new ArrayList<>();
        for (javafx.scene.Node n : root.lookupAll(".text")) {
            if (!(n instanceof javafx.scene.text.Text x) || x.getText().isBlank() || !(x.getFill() instanceof javafx.scene.paint.Color ink) || n.isDisabled()) continue;
            boolean seen = true;
            javafx.scene.paint.Color back = null;
            for (javafx.scene.Node q = n; q != null; q = q.getParent()) {
                if (!q.isVisible() || q.getOpacity() < 0.05) { seen = false; break; }
                if (back != null || !(q instanceof javafx.scene.layout.Region r) || r.getBackground() == null) continue;
                var fills = r.getBackground().getFills();
                if (!r.getBackground().getImages().isEmpty()) { seen = false; break; }
                for (int k = fills.size() - 1; k >= 0 && back == null; k--)
                    if (fills.get(k).getFill() instanceof javafx.scene.paint.Color c && c.getOpacity() > 0.95) back = c;
            }
            if (!seen) continue;
            if (back == null) back = behind instanceof javafx.scene.paint.Color c ? c : javafx.scene.paint.Color.WHITE;
            double ratio = contrast(ink, back);
            if (ratio < 3) bad.add(String.format(java.util.Locale.ROOT, "\"%s\" (%.1f)", x.getText().length() > 24 ? x.getText().substring(0, 24) : x.getText(), ratio));
        }
        return bad;
    }

    private static double contrast(javafx.scene.paint.Color x, javafx.scene.paint.Color y) {
        double a = light(x), b = light(y);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }

    private static double light(javafx.scene.paint.Color c) {
        double[] v = {c.getRed(), c.getGreen(), c.getBlue()};
        for (int k = 0; k < 3; k++) v[k] = v[k] <= 0.04045 ? v[k] / 12.92 : Math.pow((v[k] + 0.055) / 1.055, 2.4);
        return 0.2126 * v[0] + 0.7152 * v[1] + 0.0722 * v[2];
    }

    /** Janela de qualidade (como no Clipchamp) e exportar só o áudio (.m4a). */
    private void exportQualityTest() {
        ExportDialog.chooseAndExport(app);
        after(400, () -> {
            javafx.scene.Node audio = app.exportStage.getScene().lookup("#qualidade-audio");
            check(audio != null && app.exportStage.getScene().lookup("#qualidade-720") != null,
                    "janela de exportar: escolhe a qualidade (1080p, 720p, 480p, somente áudio)");
            shotOf(app.exportStage, "prova-exportar-qualidade.png");
            after(400, () -> {
                app.exportStage.close();
                Path m4a = work.resolve("exportado").resolve("autoteste-audio.m4a");
                long expected = new Timeline(app.project).mainTotalMs();
                ExportDialog.Quality q = ExportDialog.qualities().stream().filter(x -> x.audioOnly()).findFirst().orElseThrow();
                ExportDialog.export(app, m4a, err -> {
                    check(err == null, "exportou só o áudio sem erro" + (err == null ? "" : ": " + err));
                    if (err == null) {
                        try {
                            com.emgn.newzeditor.io.MediaInfo i = com.emgn.newzeditor.io.MediaInfo.probe(m4a);
                            long got = com.emgn.newzeditor.io.MediaProbe.ffprobe().durationMs(m4a).orElse(-1);
                            line("   M4A: " + got + " ms; montagem: " + expected + " ms");
                            check(!i.hasVideo() && i.hasAudio(), "o .m4a só tem som (sem vídeo)");
                            check(Math.abs(got - expected) <= 80, "a duração do áudio é igual à da prévia");
                        } catch (IOException e) { check(false, "ler o .m4a: " + e.getMessage()); }
                    }
                    after(300, () -> { app.exportStage.close(); exportPartTest(); });
                }, ExportDialog.settingsFor(q));
            });
        });
    }

    /** Só um pedaço do vídeo: a janela já vem com o item escolhido, recusa tempo errado, e o MP4 tem só aquilo. */
    private void exportPartTest() {
        app.selectClip(app.project.clips.get(1).id);
        long from = new Timeline(app.project).clipStartMs(1);
        ExportDialog.chooseAndExport(app);
        after(400, () -> {
            var sc = app.exportStage.getScene();
            var box = (javafx.scene.control.CheckBox) sc.lookup("#exportar-pedaco");
            var a = (javafx.scene.control.TextField) sc.lookup("#exportar-de");
            javafx.scene.control.Button go = sc.getRoot().lookupAll(".button.primario").stream().map(n -> (javafx.scene.control.Button) n).findFirst().orElseThrow();
            check(!box.isSelected() && a.getText().equals(Main.fmt(from)) && !go.isDisable(), "Só um pedaço vem desligado, já com o item escolhido (" + a.getText() + ")");
            box.fire();
            a.setText("abc");
            boolean refused = go.isDisable();
            a.setText("0:01");
            check(refused && !go.isDisable(), "tempo errado não deixa exportar; certo, deixa");
            shotOf(app.exportStage, "prova-exportar-pedaco.png");
            after(400, () -> {
                app.exportStage.close();
                Path out = work.resolve("exportado").resolve("autoteste-pedaco.mp4");
                var before = com.emgn.newzeditor.io.ProjectStatus.of(app.file);
                ExportDialog.export(app, out, err -> {
                    long got = err == null ? com.emgn.newzeditor.io.MediaProbe.ffprobe().durationMs(out).orElse(-1) : -1;
                    check(err == null && Math.abs(got - 4500) <= 60, "exportou só de 0:01 a 0:05.5: " + got + " ms" + (err == null ? "" : " " + err));
                    check(com.emgn.newzeditor.io.ProjectStatus.of(app.file) == before, "um pedaço não marca o projeto como Exportado");
                    after(300, () -> { app.exportStage.close(); nextPart(); });
                }, com.emgn.newzeditor.io.Exporter.Settings.auto().draft(), new long[]{1000, 5500});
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
        String closing = "";
        try {
            app.shutdown();
            app.stop(); // no uso normal o JavaFX desliga de novo ao terminar
        } catch (Exception e) { closing = " (" + e + ")"; }
        check(closing.isEmpty(), "fechar o editor não dá erro" + closing);
        line(failures == 0 ? "RESULTADO: PASSOU" : "RESULTADO: FALHOU (" + failures + " item(ns))");
        try {
            Files.writeString(outDir.resolve(com.emgn.newzeditor.Idioma.code().equals("pt") ? "autoteste-resultado.txt" : "autoteste-resultado-" + com.emgn.newzeditor.Idioma.code() + ".txt"), String.join(System.lineSeparator(), report) + System.lineSeparator(), StandardCharsets.UTF_8);
        } catch (IOException ignored) { }
        java.io.PrintStream out = new java.io.PrintStream(System.out, true, StandardCharsets.UTF_8);
        report.forEach(out::println);
        running = false;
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

    /** Cor média (r, g, b, quantos pontos) do miolo das letras na camada de texto da prévia (sem o contorno escuro). */
    private double[] textColor() {
        javafx.scene.SnapshotParameters sp = new javafx.scene.SnapshotParameters();
        sp.setFill(javafx.scene.paint.Color.TRANSPARENT);
        WritableImage img = app.textLayer.canvas.snapshot(sp, null);
        var pr = img.getPixelReader();
        double r = 0, g = 0, b = 0;
        int n = 0;
        for (int y = 0; y < (int) img.getHeight(); y++)
            for (int x = 0; x < (int) img.getWidth(); x++) {
                javafx.scene.paint.Color c = pr.getColor(x, y);
                if (c.getOpacity() < 0.9 || c.getBrightness() < 0.6) continue;
                r += c.getRed(); g += c.getGreen(); b += c.getBlue();
                n++;
            }
        return n == 0 ? new double[] {0, 0, 0, 0} : new double[] {r / n, g / n, b / n, n};
    }


    private void shotOf(javafx.stage.Window st, String name) {
        Platform.runLater(() -> saveShot(name, () -> st.getScene().snapshot(null)));
    }

    /** Print de um pedaço da tela, tirado na hora (o cartão da prévia fecha logo depois). */
    private void shotNode(String name, javafx.scene.Node n) { saveShot(name, () -> n.snapshot(null, null)); }

    private void saveShot(String name, java.util.function.Supplier<WritableImage> take) {
        try {
            WritableImage img = take.get();
            int w = (int) img.getWidth(), h = (int) img.getHeight();
            BufferedImage bi = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            PixelReader r = img.getPixelReader();
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) bi.setRGB(x, y, r.getArgb(x, y));
            ImageIO.write(bi, "png", outDir.resolve(name).toFile());
            line("   (print salvo: testes/" + name + ")");
        } catch (IOException | RuntimeException e) {
            line("   (não consegui salvar o print " + name + ": " + e.getMessage() + ")");
        }
    }

    private static void deleteTree(Path d) throws IOException {
        if (!Files.exists(d)) return;
        try (Stream<Path> s = Files.walk(d)) {
            for (Path p : s.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
        }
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
                else {
                    // cópias leves e som em PCM têm centenas de MB e o editor nunca escreve por cima deles (faz outro e troca): só um atalho
                    if (Files.size(p) > 20_000_000 && p.toString().contains(".newz-cache")) {
                        try { Files.createLink(target, p); continue; } catch (IOException | UnsupportedOperationException outroDisco) { /* copia */ }
                    }
                    Files.copy(p, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }
}
