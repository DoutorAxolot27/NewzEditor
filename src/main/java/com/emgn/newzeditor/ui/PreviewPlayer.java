package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.io.MediaPaths;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.util.Duration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * Toca a montagem. Posição sempre em ms da timeline.
 *
 * Corte suave: cada mídia tem dois players. Enquanto um toca o trecho atual, o outro já fica parado
 * na entrada do próximo trecho. No corte, a tela só troca de player — sem esperar uma busca no arquivo.
 */
public final class PreviewPlayer {

    /** Uma leitura do relógio do player, usada pelo autoteste. */
    public record Tick(long wallNanos, long timelineMs, int clipIndex, long sourceMs) {}

    /** Como foi um corte: se usou o player pré-carregado e quanto tempo levou até o novo trecho andar. */
    public record CutInfo(int toClip, boolean preloaded, long gapMs) {}

    private final MediaView view;
    /** Dois players por mídia (slot 0 e 1). */
    private final Map<String, MediaPlayer[]> players = new HashMap<>();
    private final Map<String, Path> playerFiles = new HashMap<>();
    private Project project;
    private Path dir;
    private Timeline timeline;

    private long positionMs;
    private boolean playing;
    private int clipIndex = -1;
    private MediaPlayer current;
    /** Próximo trecho já posicionado (ou -1). */
    private int preparedClip = -1;
    private MediaPlayer preparedPlayer;
    /** Depois de um seek, o player ainda devolve o tempo antigo por alguns quadros: ignoramos até chegar perto do alvo. */
    private long seekTargetSourceMs = -1;
    private long seekStartedNanos;
    private long cutStartedNanos = -1;
    /** Até quando (relógio do tick) leituras estranhas logo após a troca são ignoradas. */
    /** Relógio (tick) de quando o trecho atual começou a andar, e em que ponto do trecho; 0 = ainda não. */
    private long clipWallStart, clipWallOffset;
    private long lastFixNanos, lastStandbyCheck;
    private int fixes, standbyFixes;
    private int ignoredReadings;
    private long lastIgnoredMs = -1;
    private boolean cutPreloaded;

    private LongConsumer onPosition = ms -> {};
    private Runnable onPlayingChanged = () -> {};
    private Consumer<Tick> tickListener;
    private final List<CutInfo> cuts = new ArrayList<>();
    private String lastError;
    private int recoveries;
    /** Vigia da imagem: o player às vezes segue andando (tempo e som) sem mandar mais quadros para a prévia. */
    private long frameHash, frameSinceNs, frameSincePos, lastFrameProbe;
    private int frozenFixedClip = -1;
    private int videoRevives;
    static final long FROZEN_NS = 1_000_000_000L;
    private final javafx.scene.SnapshotParameters frameParams = new javafx.scene.SnapshotParameters();

    private final AnimationTimer timer = new AnimationTimer() {
        @Override public void handle(long now) { tick(now); }
    };

    public PreviewPlayer(MediaView view) {
        this.view = view;
    }

    /** Volume de cada trecho da faixa principal (mudo, solo e volume da faixa e do trecho). */
    private java.util.function.ToDoubleFunction<Project.Clip> volumeFor = c -> 1;
    public void setVolumeFor(java.util.function.ToDoubleFunction<Project.Clip> f) { volumeFor = f; }
    /** Por que o último corte não usou o reserva (para o autoteste). */
    private String cutMiss;
    public String cutMiss() { return cutMiss; }

    public void setOnPosition(LongConsumer c) { onPosition = c; }
    public void setOnPlayingChanged(Runnable r) { onPlayingChanged = r; }
    public void setTickListener(Consumer<Tick> l) { tickListener = l; }
    public boolean isPlaying() { return playing; }
    public long positionMs() { return positionMs; }
    public String lastError() { return lastError; }
    private com.emgn.newzeditor.io.PreviewCopies copies;
    void setCopies(com.emgn.newzeditor.io.PreviewCopies c) { copies = c; }

    /** Arquivo que a prévia abre para a mídia: a cópia da prévia, se o original precisa de uma (null enquanto ela não fica pronta). */
    private Path fileOf(Project.Media m) {
        Path f = MediaPaths.resolve(dir, m.path);
        if (copies == null || MediaPaths.isImage(m.path)) return f;
        Path p = copies.playable(f);
        if (p.equals(f) && com.emgn.newzeditor.io.PreviewCopies.needsCopy(f)) { copies.request(f); return null; }
        return p;
    }
    public int recoveries() { return recoveries; }
    /** Vezes que a imagem da prévia ficou parada com o vídeo andando e o player foi trocado por um novo. */
    public int videoRevives() { return videoRevives; }
    /** Leituras de tempo ignoradas logo depois de uma troca no corte. */
    public int ignoredReadings() { return ignoredReadings; }
    public long lastIgnoredMs() { return lastIgnoredMs; }
    /** Vezes que o reserva parado saiu do lugar e foi recolocado antes do corte. */
    public int standbyFixes() { return standbyFixes; }

    /** Só para o autoteste: imita o defeito do player, jogando o atual para o fim do arquivo enquanto toca. */
    void injectJumpToEndForTest() {
        if (current != null) current.seek(Duration.millis(current.getTotalDuration().toMillis() - 5));
    }
    public List<CutInfo> cuts() { return cuts; }

    /** Só para o autoteste: imita a imagem congelada (a prévia passa a mostrar outro player, parado). */
    void injectFrozenViewForTest() {
        if (clipIndex < 0) return;
        MediaPlayer o = other(project.clips.get(clipIndex).mediaId, current);
        if (o != null && o != current) { o.pause(); view.setMediaPlayer(o); }
    }

    /** Só para o autoteste: o volume do trecho no ponto da agulha (do motor de som; sem ele, o do player). */
    double volumeForTest() {
        if (audio != null && clipIndex >= 0 && clipIndex < project.clips.size()) return audio.gainAt(project.clips.get(clipIndex).id, positionMs);
        return current == null ? -1 : current.getVolume();
    }

    /**
     * Motor de som (todos os sons num lugar só, um relógio só). Com ele, os players do vídeo ficam mudos e a agulha
     * anda pelo relógio do som; o vídeo é que acompanha (e se ficar para trás ou à frente, só a imagem é recolocada).
     */
    private com.emgn.newzeditor.io.AudioEngine audio;
    private long lastVideoResync;
    /**
     * O player do próximo trecho leva ~0,2 s para começar a andar depois do play (medido: a imagem ficava 0,19 s atrás
     * do som depois de cada corte). Com o motor de som, ele arranca esse tempo antes do corte, escondido, e no corte
     * só troca a imagem.
     */
    static final long PREROLL_MS = 200;
    private MediaPlayer prerolled;
    /** Última diferença entre o som e a imagem, em ms (+ = imagem atrás), para o autoteste. */
    private long lastLagMs;

    private final java.util.List<Long> lagSamples = new java.util.ArrayList<>();

    /** Diferença entre o som e a imagem desde o último play: mediana, 90 % e pior (ms, + = imagem atrás). */
    String lagStats() {
        if (lagSamples.isEmpty()) return "sem leituras";
        java.util.List<Long> a = new java.util.ArrayList<>();
        for (long v : lagSamples) a.add(Math.abs(v));
        java.util.Collections.sort(a);
        return "mediana " + a.get(a.size() / 2) + " ms, 90 % até " + a.get(a.size() * 9 / 10) + " ms, pior " + a.get(a.size() - 1) + " ms (" + a.size() + " leituras)";
    }

    long lagForTest() { return lastLagMs; }

    double rateForTest() { return current == null ? -1 : current.getRate(); }
    /** Vezes que a imagem foi recolocada no relógio do som (para o autoteste). */
    private int videoResyncs;

    void setAudio(com.emgn.newzeditor.io.AudioEngine a) { audio = a; }

    int videoResyncs() { return videoResyncs; }

    /** Só para o autoteste: o vídeo da prévia. */
    MediaView viewForTest() { return view; }

    /** Qual player está na prévia (mídia/slot), o estado e o tempo, para o autoteste. */
    String currentForTest() {
        if (current == null) return "nenhum";
        String slot = "?";
        for (var e : players.entrySet()) for (int i = 0; i < 2; i++) if (e.getValue()[i] == current) slot = e.getKey() + "/" + i;
        return slot + " " + current.getStatus() + " " + Math.round(current.getCurrentTime().toMillis()) + " ms rate " + current.getRate()
                + (view.getMediaPlayer() == current ? "" : " (VIEW MOSTRA OUTRO)") + " trecho " + (clipIndex >= 0 ? project.clips.get(clipIndex).id : "-");
    }
    /** Onde o player da prévia está no original agora (-1 sem player). */
    long mediaMsForTest() { return current == null ? -1 : Math.round(current.getCurrentTime().toMillis()); }

    /** Fade da imagem do trecho da principal (0 a 1): some até o preto. */
    public void setImageFade(double g) { ColorEffect.setFade(view, g); }
    /** Só para o autoteste: opacidade da imagem da principal agora. */
    double imageOpacityForTest() { return view.getOpacity(); }

    /** Reaplica as cores do trecho na tela (depois de mexer no painel Ajustar cores). */
    public void refreshColor() { applyColor(); }

    private void applyColor() {
        Project.Clip c = project == null || clipIndex < 0 || clipIndex >= project.clips.size() ? null : project.clips.get(clipIndex);
        ColorEffect.apply(view, c == null ? null : c.color);
    }

    /** Troca o projeto (ao abrir ou após cada edição), mantendo a posição quando possível. */
    public void setProject(Project project, Path dir) {
        // a faixa principal não mudou (ex.: mexeu num texto ou numa música): só troca a referência,
        // sem parar nem buscar de novo (a busca do player pode segurar a janela por até 2 s)
        this.dir = dir; // fileOf usa a pasta
        String sig = mainSignature(project, dir);
        if (this.project != null && sig.equals(mainSig)) {
            this.project = project;
            this.timeline = new Timeline(project);
            applyColor(); // as cores do trecho podem ter mudado
            return;
        }
        mainSig = sig;
        boolean wasPlaying = playing;
        if (playing) pauseInternal();
        this.project = project;
        this.dir = dir;
        this.timeline = new Timeline(project);
        // descarta players cujo arquivo mudou ou cuja mídia saiu do projeto
        players.keySet().removeIf(id -> {
            Project.Media m = project.media(id);
            Path f = m == null ? null : fileOf(m);
            if (m == null || f == null || !f.equals(playerFiles.get(id))) {
                for (MediaPlayer mp : players.get(id)) if (mp != null) mp.dispose();
                playerFiles.remove(id);
                return true;
            }
            return false;
        });
        current = null;
        clipIndex = -1;
        preparedClip = -1;
        preparedPlayer = null;
        seek(Math.min(positionMs, Math.max(0, timeline.mainTotalMs() - 1)));
        if (wasPlaying) play();
    }

    private String mainSig = "";

    /** O que a prévia principal toca: pasta, e de cada trecho da principal o arquivo e o pedaço. */
    private String mainSignature(Project p, Path dir) {
        StringBuilder sb = new StringBuilder(String.valueOf(dir));
        for (Project.Clip c : p.clips) {
            Project.Media m = p.media(c.mediaId);
            Path f = m == null ? null : fileOf(m);
            sb.append('|').append(c.id).append(',').append(f).append(',').append(c.sourceInMs).append(',').append(c.sourceOutMs);
        }
        return sb.toString();
    }

    public void togglePlay() { if (playing) pause(); else play(); }

    public void play() {
        if (project == null || project.clips.isEmpty()) return;
        if (positionMs >= timeline.mainTotalMs() - 10) seek(0);
        playing = true;
        cuts.clear();
        lagSamples.clear();
        startAt(positionMs);
        if (audio != null) audio.play(positionMs);
        timer.start();
        onPlayingChanged.run();
    }

    public void pause() {
        pauseInternal();
        onPlayingChanged.run();
    }

    private void pauseInternal() {
        prerolled = null;
        if (audio != null && playing) { long clock = audio.positionMs(); audio.pause(); if (positionMs < timeline.mainTotalMs() - 15) positionMs = Math.min(timeline.mainTotalMs(), clock); }
        playing = false;
        timer.stop();
        for (MediaPlayer[] pair : players.values()) for (MediaPlayer mp : pair) if (mp != null) mp.pause();
    }

    public void seek(long timelineMs) {
        if (project == null || timeline == null) return;
        positionMs = Math.max(0, Math.min(timelineMs, timeline.mainTotalMs()));
        if (!project.clips.isEmpty()) startAt(positionMs);
        if (audio != null) { if (playing) audio.play(positionMs); else audio.seekPaused(positionMs); }
        onPosition.accept(positionMs);
    }

    /** Intervalo mínimo entre buscas no vídeo enquanto a agulha é arrastada. */
    static final long SCRUB_SEEK_NANOS = 60_000_000L;
    private long lastScrubSeek;
    private boolean scrubHeld;

    /**
     * Agulha sendo arrastada: a posição muda na hora, mas o vídeo só busca o ponto novo de 60 em 60 ms
     * (cada busca é pesada; buscar a cada evento do mouse enchia a fila e a agulha ficava para trás).
     * O player reserva do próximo corte só é preparado no {@link #seek} final, ao soltar.
     */
    public void scrub(long timelineMs) {
        if (project == null || timeline == null) return;
        positionMs =Math.max(0, Math.min(timelineMs, timeline.mainTotalMs()));
        if (audio != null) { if (playing) audio.play(positionMs); else audio.seekPaused(positionMs); }
        long now = System.nanoTime();
        scrubHeld = now - lastScrubSeek < SCRUB_SEEK_NANOS;
        if (!scrubHeld && !project.clips.isEmpty()) {
            lastScrubSeek = now;
            startAt(positionMs, false);
        }
        onPosition.accept(positionMs);
        scrubHeld = false;
    }

    /** Verdadeiro durante um aviso de posição em que a busca no vídeo foi adiada (as faixas extras também esperam). */
    public boolean scrubHeld() { return scrubHeld; }

    private void startAt(long tlMs) { startAt(tlMs, true); }

    /** Coloca um player no ponto do original que corresponde ao instante da timeline e prepara o próximo trecho. */
    private void startAt(long tlMs, boolean prepare) {
        prerolled = null;
        Timeline.Position pos = timeline.locate(tlMs);
        if (pos == null) return;
        Project.Clip clip = project.clips.get(pos.clipIndex());
        // reaproveita o player atual se for da mesma mídia; senão usa o slot 0 da mídia
        MediaPlayer mp = current != null && isOf(current, clip.mediaId) ? current : player(clip.mediaId, 0);
        if (mp == null) return;
        pauseAllExcept(mp);
        current = mp;
        view.setMediaPlayer(mp);
        clipIndex = pos.clipIndex();
        applyColor();
        clipWallStart = 0; // o relógio de referência recomeça quando a busca chegar (ver tick)
        frameSinceNs = 0; // o vigia da imagem recomeça do ponto novo
        seekTargetSourceMs = pos.sourceMs();
        seekStartedNanos = System.nanoTime();
        long target = pos.sourceMs();
        boolean thenPlay = playing;
        whenReady(mp, () -> {
            mp.seek(Duration.millis(target));
            mp.setRate(clip.speed());
            if (thenPlay && playing && current == mp) mp.play(); else mp.pause();
        });
        // pausado: já deixa o próximo trecho pronto. Tocando: espera o trecho atual andar (ver tick),
        // para não abrir dois arquivos ao mesmo tempo bem na partida.
        preparedClip = -1;
        preparedPlayer = null;
        if (!playing && prepare) prepareNext();
    }

    /** Deixa o player "reserva" parado na entrada do próximo trecho. */
    private void prepareNext() {
        if (prerolled != null && prerolled != current) prerolled.pause();
        prerolled = null;
        preparedClip = -1;
        preparedPlayer = null;
        int next = clipIndex + 1;
        if (clipIndex < 0 || next >= project.clips.size()) return;
        Project.Clip cur = project.clips.get(clipIndex), n = project.clips.get(next);
        if (n.mediaId.equals(cur.mediaId) && n.sourceInMs == cur.sourceOutMs && java.util.Objects.equals(n.speed, cur.speed)) return; // continua sem corte
        MediaPlayer standby = isOf(current, n.mediaId) ? other(n.mediaId, current) : player(n.mediaId, 0);
        if (standby == null || standby == current) return;
        long target = n.sourceInMs;
        standby.pause();
        whenReady(standby, () -> {
            standby.seek(Duration.millis(target));
            standby.pause();
        });
        preparedClip = next;
        preparedPlayer = standby;
    }

    /**
     * Um quadro da prévia. Com o motor de som, a agulha anda pelo relógio do som em todo quadro, mesmo quando a
     * imagem está presa esperando o player (antes ela parava junto com a imagem).
     */
    private void tick(long now) {
        reported = false;
        tickVideo(now);
        if (audio == null || !playing || reported || timeline == null) return;
        long clock = Math.min(timeline.mainTotalMs(), audio.positionMs());
        if (clock >= timeline.mainTotalMs() - 5) { positionMs = timeline.mainTotalMs(); pause(); onPosition.accept(positionMs); return; }
        positionMs = clock;
        onPosition.accept(positionMs);
    }

    private boolean reported;

    private void tickVideo(long now) {
        if (!playing || clipIndex < 0 || clipIndex >= project.clips.size() || current == null) return;
        Project.Clip clip = project.clips.get(clipIndex);
        MediaPlayer mp = current;
        double rate = clip.speed(); // velocidade do trecho (v6)
        if (Math.abs(mp.getRate() - rate) > 0.001) mp.setRate(rate);
        long cur = Math.round(mp.getCurrentTime().toMillis());
        // volume do trecho × fade do som (v7) no ponto em que o player está
        double vol = volumeFor.applyAsDouble(clip) * clip.fadeGain(clip.toTimeline(Math.max(0, cur - clip.sourceInMs)));
        AudioGain.apply(mp, audio != null ? 0 : vol); // com o motor de som, o vídeo só mostra a imagem
        int readClip = clipIndex; // trecho em que esta leitura foi feita

        if (seekTargetSourceMs >= 0) {
            boolean arrived = Math.abs(cur - seekTargetSourceMs) < 250;
            boolean timedOut = System.nanoTime() - seekStartedNanos > 600_000_000L;
            if (!arrived && !timedOut) return;
            seekTargetSourceMs = -1;
            clipWallStart = now;
            clipWallOffset = Math.max(0, cur - clip.sourceInMs);
        }
        // O player às vezes "pula" sozinho para o fim do arquivo logo depois de um corte (visto: 12000 ms em vez de ~7000).
        // Compara com o relógio: se a leitura fugiu mais de 1 s do esperado, é defeito do player, não o fim do trecho.
        if (clipWallStart > 0) {
            long expectedInClip = clipWallOffset + Math.round((now - clipWallStart) / 1_000_000.0 * rate);
            long actualInClip = cur - clip.sourceInMs;
            if (actualInClip - expectedInClip > 1000) {
                ignoredReadings++;
                lastIgnoredMs = cur;
                if (now - lastFixNanos > 150_000_000L) {
                    lastFixNanos = now;
                    fixes++;
                    long target = clip.sourceInMs + Math.min(expectedInClip, Math.max(0, clip.sourceSpanMs() - 20));
                    // 1ª tentativa: busca no mesmo player; depois: troca para o outro player da mesma mídia
                    MediaPlayer use = fixes % 2 == 1 ? mp : other(clip.mediaId, mp);
                    if (use == null) use = mp;
                    MediaPlayer chosen = use;
                    if (chosen != mp) {
                        mp.pause();
                        view.setMediaPlayer(chosen);
                        current = chosen;
                        // o reserva virou o atual: prepara de novo o próximo corte no outro player
                        if (preparedPlayer == chosen) { preparedPlayer = null; preparedClip = -1; }
                    }
                    whenReady(chosen, () -> { chosen.seek(Duration.millis(target)); chosen.setRate(clip.speed()); if (playing && current == chosen) chosen.play(); });
                }
                return;
            }
        }
        // prepara o próximo trecho assim que o atual estiver andando (o reserva nunca pode ser o que está tocando)
        if (preparedPlayer != null && preparedPlayer == current) { preparedPlayer = null; preparedClip = -1; }
        if (preparedClip != clipIndex + 1 && clipIndex + 1 < project.clips.size()) prepareNext();
        // o reserva parado às vezes "escorrega" para o fim do arquivo: confere e recoloca antes de chegar no corte
        if (preparedPlayer != null && preparedClip == clipIndex + 1 && now - lastStandbyCheck > 200_000_000L) {
            lastStandbyCheck = now;
            Project.Clip n = project.clips.get(preparedClip);
            MediaPlayer sb = preparedPlayer;
            MediaPlayer.Status st = sb.getStatus();
            if ((st == MediaPlayer.Status.PAUSED || st == MediaPlayer.Status.READY)
                    && Math.abs(sb.getCurrentTime().toMillis() - n.sourceInMs) >= 60) {
                standbyFixes++;
                sb.seek(Duration.millis(n.sourceInMs));
                sb.pause();
            }
        }
        if (cutStartedNanos >= 0 && cur > clip.sourceInMs + 1) {
            cuts.add(new CutInfo(clipIndex, cutPreloaded, (System.nanoTime() - cutStartedNanos) / 1_000_000));
            cutStartedNanos = -1;
        }

        // com o motor de som: arranca o reserva escondido um pouco antes do corte
        if (audio != null && prerolled == null && preparedPlayer != null && preparedClip == clipIndex + 1
                && cur >= clip.sourceOutMs - Math.round(PREROLL_MS * clip.speed())
                && preparedReady(preparedPlayer, project.clips.get(preparedClip))) {
            Project.Clip n = project.clips.get(preparedClip);
            prerolled = preparedPlayer;
            AudioGain.apply(prerolled, 0);
            prerolled.setRate(n.speed());
            prerolled.play();
        }
        // troca um pouco antes do fim (meio quadro), para o próximo trecho entrar no tempo certo
        if (cur >= clip.sourceOutMs - 12) {
            int next = clipIndex + 1;
            if (next >= project.clips.size()) {
                positionMs = timeline.mainTotalMs();
                pause();
                onPosition.accept(positionMs);
                return;
            }
            Project.Clip n = project.clips.get(next);
            positionMs = timeline.clipStartMs(next);
            cutStartedNanos = System.nanoTime();
            if (n.mediaId.equals(clip.mediaId) && n.sourceInMs == clip.sourceOutMs && java.util.Objects.equals(n.speed, clip.speed)) {
                clipIndex = next; // continua sem pular
                applyColor();
                cutPreloaded = true;
                clipWallStart = now;
                clipWallOffset = Math.max(0, cur - n.sourceInMs);
                prepareNext();
            } else if (next == preparedClip && preparedPlayer != null && (preparedPlayer == prerolled || preparedReady(preparedPlayer, n))) {
                MediaPlayer standby = preparedPlayer;
                view.setMediaPlayer(standby);
                standby.setRate(n.speed());
                if (standby != prerolled) standby.play(); // o que arrancou antes já está andando
                prerolled = null;
                mp.pause();
                current = standby;
                clipIndex = next;
                applyColor();
                cutPreloaded = true;
                clipWallStart = now;
                clipWallOffset = 0;
                prepareNext();
            } else {
                cutPreloaded = false;
                cutMiss = preparedPlayer == null ? "sem reserva (preparado " + preparedClip + ")"
                        : "reserva " + preparedPlayer.getStatus() + " em " + Math.round(preparedPlayer.getCurrentTime().toMillis())
                        + " ms (esperado " + n.sourceInMs + ", preparado " + preparedClip + ", próximo " + next + ")";
                startAt(positionMs);
            }
        } else {
            long inClip = Math.max(0, cur - clip.sourceInMs);
            positionMs = timeline.clipStartMs(clipIndex) + clip.toTimeline(inClip);
        }
        if (audio != null && playing) {
            // a agulha anda pelo relógio do som; se a imagem se afastou dele, só a imagem é recolocada (o som nunca volta)
            long clock = Math.min(timeline.mainTotalMs(), audio.positionMs());
            long lag = clock - positionMs; // + = a imagem está atrás do som
            lastLagMs = lag;
            if (lagSamples.size() < 20000) lagSamples.add(lag);
            if (Math.abs(lag) > 250 && now - lastVideoResync > 1_500_000_000L) {
                lastVideoResync = now;
                videoResyncs++;
                startAt(clock);
            }
            positionMs = clock;
        }
        watchFrames(now);
        if (tickListener != null) tickListener.accept(new Tick(now, positionMs, readClip, cur));
        reported = true;
        onPosition.accept(positionMs);
    }

    /**
     * Tocando, olha a imagem da prévia 3 vezes por segundo (bem pequena, uma conta rápida). Se ela fica igual por mais
     * de 1 s enquanto a agulha anda, o player travou só na imagem (visto num vídeo longo: um trecho sim, outro não):
     * troca esse player por um novo no mesmo ponto. Uma vez por trecho, para não ficar trocando numa cena parada de verdade.
     */
    private void watchFrames(long now) {
        if (now - lastFrameProbe < 300_000_000L) return;
        lastFrameProbe = now;
        if (view.getScene() == null || !view.isVisible() || view.getBoundsInLocal().getWidth() < 2) return;
        double k = 24 / Math.max(24, view.getBoundsInLocal().getWidth());
        frameParams.setTransform(javafx.scene.transform.Transform.scale(k, k));
        javafx.scene.image.WritableImage img = view.snapshot(frameParams, null);
        javafx.scene.image.PixelReader pr = img.getPixelReader();
        long h = 1125899906842597L;
        if (pr != null) for (int y = 0; y < (int) img.getHeight(); y++) for (int x = 0; x < (int) img.getWidth(); x++) h = 31 * h + pr.getArgb(x, y);
        if (h != frameHash || frameSinceNs == 0) {
            // a imagem voltou a andar depois de ficar parada com a agulha andando: anota no diário da prévia
            long stillMs = (now - frameSinceNs) / 1_000_000L;
            if (frameSinceNs != 0 && stillMs >= 500 && positionMs - frameSincePos >= 400) logStill(stillMs, frameSincePos);
            frameHash = h; frameSinceNs = now; frameSincePos = positionMs; return;
        }
        if (now - frameSinceNs < FROZEN_NS || positionMs - frameSincePos < 800 || frozenFixedClip == clipIndex) return;
        frozenFixedClip = clipIndex;
        videoRevives++;
        frameSinceNs = 0;
        revive(current);
    }

    /** Diário da prévia: cada vez que a imagem fica parada tocando, uma linha em {@code previa-travadas.log} (pasta do editor). */
    private static final java.util.concurrent.ExecutorService LOG = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "diario-previa");
        t.setDaemon(true);
        return t;
    });

    private void logStill(long stillMs, long atMs) {
        if (AutoTest.running || project == null) return;
        Project.Clip c = clipIndex >= 0 && clipIndex < project.clips.size() ? project.clips.get(clipIndex) : null;
        Project.Media m = c == null ? null : project.media(c.mediaId);
        String line = String.format(java.util.Locale.ROOT, "%s · imagem parada %d ms tocando, a partir de %s na timeline · trecho %s · %s%n",
                java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")),
                stillMs, com.emgn.newzeditor.Main.fmt(atMs), c == null ? "?" : c.id, m == null ? "?" : m.path);
        LOG.execute(() -> {
            try {
                java.nio.file.Files.writeString(java.nio.file.Path.of("previa-travadas.log").toAbsolutePath(), line,
                        java.nio.charset.StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            } catch (java.io.IOException ignored) {
            }
        });
    }

    /** Joga fora o player que parou de mostrar a imagem e continua do mesmo ponto com outro (o par da mídia é recriado). */
    private void revive(MediaPlayer stuck) {
        if (stuck == null || clipIndex < 0) return;
        MediaPlayer[] pair = players.get(project.clips.get(clipIndex).mediaId);
        if (pair == null) return;
        if (pair[0] == stuck) pair[0] = null; else if (pair[1] == stuck) pair[1] = null; else return;
        if (preparedPlayer == stuck) { preparedPlayer = null; preparedClip = -1; }
        current = null;
        stuck.dispose();
        startAt(positionMs);
    }

    /** O reserva está pronto se já carregou e está parado perto da entrada do próximo trecho. */
    private static boolean preparedReady(MediaPlayer p, Project.Clip n) {
        MediaPlayer.Status s = p.getStatus();
        if (s != MediaPlayer.Status.PAUSED && s != MediaPlayer.Status.READY && s != MediaPlayer.Status.STOPPED) return false;
        return Math.abs(p.getCurrentTime().toMillis() - n.sourceInMs) < 60;
    }

    // ---------- players ----------

    private boolean isOf(MediaPlayer mp, String mediaId) {
        MediaPlayer[] pair = players.get(mediaId);
        return mp != null && pair != null && (pair[0] == mp || pair[1] == mp);
    }

    private MediaPlayer other(String mediaId, MediaPlayer mp) {
        MediaPlayer[] pair = players.get(mediaId);
        int slot = pair != null && pair[0] == mp ? 1 : 0;
        return player(mediaId, slot);
    }

    private void pauseAllExcept(MediaPlayer keep) {
        for (MediaPlayer[] pair : players.values()) for (MediaPlayer p : pair) if (p != null && p != keep) p.pause();
    }

    private static void whenReady(MediaPlayer mp, Runnable r) {
        if (mp.getStatus() == MediaPlayer.Status.UNKNOWN) {
            Runnable previous = mp.getOnReady();
            mp.setOnReady(() -> { if (previous != null) previous.run(); r.run(); });
        } else {
            r.run();
        }
    }

    private MediaPlayer player(String mediaId, int slot) {
        MediaPlayer[] pair = players.get(mediaId);
        if (pair != null && pair[slot] != null) return pair[slot];
        Project.Media m = project.media(mediaId);
        if (m == null || MediaPaths.portabilityIssue(m.path) != null) return null;
        Path orig = MediaPaths.resolve(dir, m.path);
        if (!Files.isRegularFile(orig)) return null;
        Path f = fileOf(m);
        if (f == null) return null; // cópia da prévia ainda sendo feita
        try {
            MediaPlayer mp = new MediaPlayer(new Media(f.toUri().toString()));
            mp.setOnError(() -> Platform.runLater(() -> recover(mediaId, mp)));
            if (copies != null && f.equals(orig) && !com.emgn.newzeditor.io.PreviewCopies.isAudio(orig)) {
                whenReady(mp, () -> {
                    boolean hasVideo = mp.getMedia().getTracks().stream().anyMatch(x -> x instanceof javafx.scene.media.VideoTrack)
                            && mp.getMedia().getWidth() > 0;
                    // abriu sem imagem (codec que o JavaFX não decodifica) ou pesado demais (1080p): a prévia usa uma cópia leve
                    if (!hasVideo || com.emgn.newzeditor.io.PreviewCopies.heavy(mp.getMedia().getWidth(), mp.getMedia().getHeight()))
                        copies.request(orig);
                });
            }
            if (pair == null) { pair = new MediaPlayer[2]; players.put(mediaId, pair); }
            pair[slot] = mp;
            playerFiles.put(mediaId, f);
            return mp;
        } catch (RuntimeException e) {
            if (copies != null && f.equals(orig)) { copies.request(orig); return null; }
            lastError = "não consegui abrir " + m.path + ": " + e.getMessage();
            return null;
        }
    }

    /**
     * O GStreamer às vezes falha ao abrir um arquivo recém-copiado (ex.: antivírus lendo ao mesmo tempo).
     * Recria o player e volta ao mesmo ponto, até 3 vezes.
     */
    private void recover(String mediaId, MediaPlayer failed) {
        MediaPlayer[] pair = players.get(mediaId);
        if (pair == null || (pair[0] != failed && pair[1] != failed)) return; // já trocado
        String err = String.valueOf(failed.getError());
        Project.Media fm = project.media(mediaId);
        Path orig = fm == null ? null : MediaPaths.resolve(dir, fm.path);
        boolean unsupported = failed.getError() != null && failed.getError().getType() == javafx.scene.media.MediaException.Type.MEDIA_UNSUPPORTED;
        if (copies != null && orig != null && orig.equals(playerFiles.get(mediaId)) && (unsupported || recoveries >= 3)) {
            if (pair[0] == failed) pair[0] = null; else pair[1] = null;
            failed.dispose();
            if (current == failed) current = null;
            if (preparedPlayer == failed) { preparedPlayer = null; preparedClip = -1; }
            if (playing) pause();
            copies.request(orig); // o JavaFX não abre: a prévia passa a usar uma cópia
            return;
        }
        if (pair[0] == failed) pair[0] = null; else pair[1] = null;
        failed.dispose();
        if (current == failed) current = null;
        if (preparedPlayer == failed) { preparedPlayer = null; preparedClip = -1; }
        recoveries++;
        if (recoveries > 3) {
            lastError = err;
            if (playing) pause();
            return;
        }
        boolean wasPlaying = playing;
        startAt(positionMs);
        if (wasPlaying) timer.start();
    }

    public void dispose() {
        timer.stop();
        for (MediaPlayer[] pair : players.values()) for (MediaPlayer mp : pair) if (mp != null) mp.dispose();
        players.clear();
        playerFiles.clear();
    }
}
