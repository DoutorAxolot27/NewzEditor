package com.emgn.newzeditor.ui;

import com.emgn.newzeditor.io.MediaPaths;
import com.emgn.newzeditor.model.Project;
import javafx.scene.Node;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.util.Duration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Toca as faixas extras (música, vídeo ou imagem por cima) junto com a faixa principal.
 * O relógio é o da prévia principal: a cada quadro, {@link #update} confere cada trecho extra
 * e põe o player dele no ponto certo do original (ou para, fora do trecho).
 * <p>
 * Cada trecho extra tem o seu player, preparado ~3 s antes de entrar. Se um player se atrasa
 * ou adianta mais de 250 ms, é recolocado.
 */
final class LayerPlayer {
    private static final long PREPARE_MS = 3000, DRIFT_MS = 250, RESYNC_GAP_NS = 700_000_000L;
    /** Ajuste fino: atraso acima de 90 ms, no máximo a cada 1 s (e 6 vezes por trecho). */
    private static final long FINE_MS = 90, FINE_GAP_NS = 1_000_000_000L;
    private int fineFixes;
    int fineFixes() { return fineFixes; }

    /** Camada de vídeo/imagem de uma faixa, por cima da prévia principal. */
    private final class Layer {
        final MediaView view = new MediaView();
        final ImageView image = new ImageView();
        final StackPane box = new StackPane(view, image);
        /** Trecho à mostra nesta camada agora. */
        String activeId;
        Layer() {
            view.setPreserveRatio(true);
            image.setPreserveRatio(true);
            box.setMouseTransparent(true);
            box.setPickOnBounds(false);
            // cabe inteiro no quadro do vídeo (como no MP4); sem quadro, na prévia inteira
            view.fitWidthProperty().bind(frame != null ? frame.widthProperty() : host.widthProperty());
            view.fitHeightProperty().bind(frame != null ? frame.heightProperty() : host.heightProperty());
            image.fitWidthProperty().bind(frame != null ? frame.widthProperty() : host.widthProperty());
            image.fitHeightProperty().bind(frame != null ? frame.heightProperty() : host.heightProperty());
            if (frame != null) box.setClip(frame.newClip()); // o que sai do quadro não aparece
            box.setVisible(false);
        }
    }

    private static final class ClipPlayer {
        MediaPlayer mp;
        Path file;
        /** Arquivo do projeto (o original); {@code file} pode ser a cópia da prévia. */
        Path original;
        long lastSeekNanos;
        boolean active;
        /** Recolocações seguidas sem voltar à sincronia. */
        int streak;
        /** Quanto buscar à frente para compensar a demora do player em voltar a tocar (aprendido). */
        long lead;
        int fineFixes;
        long goodSince;
        int errors;
    }

    private final StackPane host;
    /** Logo acima da prévia principal: as camadas entram aqui, abaixo da legenda. */
    private final int insertIndex;
    private final Map<String, Layer> layers = new HashMap<>();
    private final Map<String, ClipPlayer> players = new HashMap<>();
    private final Map<Path, Image> images = new HashMap<>();
    /** GIF e WebP (o JavaFX não mostra direito): um por trecho, porque cada um está num ponto da animação. */
    private final Map<String, AnimatedImage> animated = new HashMap<>();
    private Project project;
    private Path dir;
    private com.emgn.newzeditor.io.PreviewCopies copies;
    void setCopies(com.emgn.newzeditor.io.PreviewCopies c) { copies = c; }
    private Set<String> solo = Set.of();
    private int resyncs;
    private String lastError;

    private PreviewFrame frame;

    /** O quadro do vídeo (antes de abrir um projeto): as camadas cabem nele e a posição conta nele. */
    void setFrame(PreviewFrame f) { frame = f; }

    /** O vídeo ou a imagem na tela agora para o trecho (null se ele não está à mostra). */
    javafx.scene.Node nodeFor(String clipId) {
        if (project == null) return null;
        for (Project.Track t : project.extraTracks()) {
            Layer layer = layers.get(t.id);
            if (layer == null || !layer.box.isVisible() || !clipId.equals(layer.activeId)) continue;
            return layer.image.isVisible() ? layer.image : layer.view;
        }
        return null;
    }

    LayerPlayer(StackPane host, int insertIndex) {
        this.host = host;
        this.insertIndex = insertIndex;
    }

    private int replacements, reopened;
    /** Vezes que um player deu erro ao abrir e foi aberto de novo. */
    int reopened() { return reopened; }

    int resyncs() { return resyncs; }
    /** Vezes que um player travado no lugar errado foi trocado por um novo. */
    int replacements() { return replacements; }

    /** Só para o autoteste: imita o defeito do JavaFX, jogando o player do trecho para o fim do arquivo. */
    void injectJumpToEndForTest(String clipId) {
        ClipPlayer cp = players.get(clipId);
        if (cp != null && cp.mp != null) cp.mp.seek(Duration.millis(cp.mp.getTotalDuration().toMillis() - 5));
    }
    String lastError() { return lastError; }

    /** Com o motor de som, os sons tocam por ele: aqui só a imagem (sons sem imagem nem abrem player). */
    private boolean engineSound;

    void setEngineSound(boolean on) { engineSound = on; }

    /** Trecho que só tem som na prévia (arquivo de som, ou faixa atrás da principal). */
    private boolean soundOnly(Project.Track t, Project.Clip c) {
        return project.isBelowMain(t) || project.kindOf(c) == Project.TrackKind.AUDIO;
    }

    void setProject(Project p, Path dir, Set<String> solo) {
        this.project = p;
        this.dir = dir;
        this.solo = solo;
        // descarta players de trechos que sumiram ou mudaram de arquivo
        Set<String> keep = new HashSet<>();
        for (Project.Track t : p.extraTracks()) for (Project.Clip c : t.clips) keep.add(c.id);
        players.entrySet().removeIf(e -> {
            Project.Clip c = p.clip(e.getKey());
            Path f = c == null ? null : file(c);
            if (!keep.contains(e.getKey()) || f == null || !f.equals(e.getValue().file)) {
                if (e.getValue().mp != null) e.getValue().mp.dispose();
                return true;
            }
            return false;
        });
        animated.keySet().removeIf(k -> !keep.contains(k.substring(0, k.indexOf('|'))));
        // uma camada por faixa extra de vídeo, na ordem das faixas (a de depois fica por cima)
        List<Node> boxes = new ArrayList<>();
        Set<String> videoTracks = new HashSet<>();
        for (Project.Track t : p.extraTracks()) {
            if (p.isBelowMain(t)) continue; // abaixo da principal fica atrás dela: não aparece
            videoTracks.add(t.id);
            boxes.add(layers.computeIfAbsent(t.id, id -> new Layer()).box);
        }
        layers.keySet().removeIf(id -> !videoTracks.contains(id));
        host.getChildren().removeIf(n -> n.getProperties().containsKey("camada"));
        for (Node b : boxes) b.getProperties().put("camada", true);
        host.getChildren().addAll(Math.min(insertIndex, host.getChildren().size()), boxes);
    }

    private long lastMs;
    private boolean lastPlaying, retryScheduled;
    private int retries;

    /** Parado, um player que ainda está abrindo ou acabou de buscar precisa de mais uma conferida depois. */
    private void retryLater() {
        if (retryScheduled || retries >= 12) return; // no máximo ~1,5 s de conferidas no mesmo ponto
        retries++;
        retryScheduled = true;
        javafx.animation.PauseTransition p = new javafx.animation.PauseTransition(javafx.util.Duration.millis(120));
        p.setOnFinished(e -> { retryScheduled = false; if (!lastPlaying) update(lastMs, false); });
        p.play();
    }

    /** Chamado a cada quadro da prévia (e ao pausar ou mover o cursor). */
    void update(long ms, boolean playing) {
        if (project == null) return;
        if (ms != lastMs || playing != lastPlaying) retries = 0;
        lastMs = ms;
        lastPlaying = playing;
        long now = System.nanoTime();
        for (Project.Track t : project.extraTracks()) {
            Layer layer = layers.get(t.id);
            Project.Clip active = null;
            for (Project.Clip c : t.clips) {
                if (c.timelineStartMs == null || c.isText()) continue; // texto: quem desenha é o TextLayer
                long s = c.timelineStartMs, e = s + c.durationMs();
                ClipPlayer cp = players.get(c.id);
                if (engineSound && soundOnly(t, c)) { // o motor de som toca este: player nenhum
                    if (cp != null && cp.mp != null) { cp.mp.dispose(); players.remove(c.id); }
                    continue;
                }
                if (ms >= s && ms < e) {
                    active = c;
                    drive(t, c, ms - s, playing, now);
                } else if (ms < s && s - ms <= PREPARE_MS) {
                    Path gif = isImage(c) ? file(c) : null;
                    if (gif != null && !MediaPaths.fxShows(gif.toString())) animatedFor(c, gif); // já lê os quadros
                    prepare(c); // deixa parado na entrada
                } else if (cp != null && cp.mp != null && cp.active) {
                    cp.mp.pause();
                    cp.active = false;
                }
            }
            if (layer != null) showLayer(t, layer, active, ms);
            // fade da imagem: o vídeo/imagem por cima some e deixa ver o que está embaixo
            if (layer != null && active != null) layer.box.setOpacity(active.fadeGain(ms - active.timelineStartMs));
            if (layer != null) {
                layer.activeId = active == null ? null : active.id;
                if (active != null && frame != null) frame.apply(layer.image.isVisible() ? layer.image : layer.view, active.transform);
            }
        }
    }

    void pauseAll() {
        for (ClipPlayer cp : players.values()) if (cp.mp != null) cp.mp.pause();
    }

    /** Volume do trecho: faixa muda ou fora do solo = 0; senão volume da faixa × do trecho (máx. 1 na prévia). */
    double volumeOf(Project.Track t, Project.Clip c) {
        if (t.muted || (!solo.isEmpty() && !solo.contains(t.id))) return 0;
        double v = (t.volume == null ? 1 : t.volume) * (c.volume == null ? 1 : c.volume);
        return Math.max(0, Math.min(1, v));
    }

    private void showLayer(Project.Track t, Layer layer, Project.Clip active, long ms) {
        if (active == null || t.hidden || project.kindOf(active) != Project.TrackKind.VIDEO) { layer.box.setVisible(false); return; }
        Path f = file(active);
        if (f != null && isImage(active)) {
            Image img;
            if (MediaPaths.fxShows(f.toString())) img = images.computeIfAbsent(f, p -> new Image(p.toUri().toString(), true));
            else img = animatedFor(active, f).at(active.sourceInMs + active.toSource(ms - active.timelineStartMs));
            if (img == null) { layer.box.setVisible(false); return; } // os quadros ainda estão chegando
            layer.image.setImage(img);
            layer.image.setVisible(true);
            layer.view.setVisible(false);
            ColorEffect.apply(layer.image, active.color);
        } else {
            ClipPlayer cp = players.get(active.id);
            if (cp == null || cp.mp == null) { layer.box.setVisible(false); return; }
            if (layer.view.getMediaPlayer() != cp.mp) layer.view.setMediaPlayer(cp.mp);
            layer.view.setVisible(true);
            layer.image.setVisible(false);
            ColorEffect.apply(layer.view, active.color);
        }
        layer.box.setVisible(true);
    }

    private AnimatedImage animatedFor(Project.Clip c, Path f) {
        return animated.computeIfAbsent(c.id + "|" + f, k -> new AnimatedImage(f, () -> { if (!lastPlaying) update(lastMs, false); }));
    }

    /** Quadro do GIF à mostra (para o autoteste; -1 = nenhum). */
    int gifFrameForTest(String clipId) {
        for (Map.Entry<String, AnimatedImage> e : animated.entrySet()) if (e.getKey().startsWith(clipId + "|")) return e.getValue().shownForTest();
        return -1;
    }

    private void drive(Project.Track t, Project.Clip c, long inClip, boolean playing, long now) {
        if (isImage(c)) return;
        ClipPlayer cp = prepare(c);
        if (cp == null || cp.mp == null) return;
        MediaPlayer mp = cp.mp;
        double vol = volumeOf(t, c) * c.fadeGain(inClip); // com o fade do som (v7)
        AudioGain.apply(mp, engineSound ? 0 : vol); // com o motor de som, aqui só a imagem
        long expected = c.sourceInMs + c.toSource(inClip); // com a velocidade do trecho (v6)
        double rate = c.speed();
        if (Math.abs(mp.getRate() - rate) > 0.001) mp.setRate(rate);
        MediaPlayer.Status st = mp.getStatus();
        if (st == MediaPlayer.Status.UNKNOWN) { if (!playing) retryLater(); return; } // ainda abrindo
        long cur = Math.round(mp.getCurrentTime().toMillis());
        if (playing) {
            long diff = cur - expected; // < 0: o player está atrasado
            if (!cp.active || st != MediaPlayer.Status.PLAYING) {
                cp.active = true;
                if (Math.abs(diff) > 40) mp.seek(Duration.millis(expected + cp.lead));
                cp.lastSeekNanos = now;
                mp.play();
            } else if (Math.abs(diff) > DRIFT_MS && now - cp.lastSeekNanos > RESYNC_GAP_NS) {
                resyncs++;
                cp.lastSeekNanos = now;
                // o player do JavaFX às vezes "pula" para o fim do arquivo e não volta com busca: na 2ª vez seguida, troca por um novo
                if (++cp.streak >= 2) { replacements++; open(c, cp); }
                else mp.seek(Duration.millis(expected + cp.lead));
            } else if (Math.abs(diff) > FINE_MS && now - cp.lastSeekNanos > FINE_GAP_NS && cp.fineFixes < 6) {
                // atraso pequeno e fixo: é o tempo que o player leva para voltar a tocar depois de uma busca.
                // Aprende esse tempo e busca um pouco à frente.
                fineFixes++;
                cp.fineFixes++;
                cp.lead = Math.max(0, Math.min(500, cp.lead - diff));
                cp.lastSeekNanos = now;
                mp.seek(Duration.millis(expected + cp.lead));
            }
            // só zera a contagem de recolocações depois de 1 s seguido no lugar certo
            if (Math.abs(diff) <= DRIFT_MS) {
                if (cp.goodSince == 0) cp.goodSince = now;
                else if (now - cp.goodSince > 1_000_000_000L) cp.streak = 0;
            } else {
                cp.goodSince = 0;
            }
        } else {
            cp.active = true;
            if (st == MediaPlayer.Status.PLAYING) mp.pause();
            if (Math.abs(cur - expected) > 40) {
                if (now - cp.lastSeekNanos > 60_000_000L) {
                    cp.lastSeekNanos = now;
                    mp.seek(Duration.millis(expected));
                }
                retryLater(); // confere de novo quando a busca terminar
            }
        }
    }

    /** Cria (se preciso) o player do trecho e o deixa parado na entrada. */
    private ClipPlayer prepare(Project.Clip c) {
        ClipPlayer cp = players.get(c.id);
        if (cp != null) {
            if (!cp.active && cp.mp != null && cp.mp.getStatus() != MediaPlayer.Status.UNKNOWN
                    && Math.abs(cp.mp.getCurrentTime().toMillis() - c.sourceInMs) > 60
                    && System.nanoTime() - cp.lastSeekNanos > 300_000_000L) {
                cp.lastSeekNanos = System.nanoTime();
                cp.mp.seek(Duration.millis(c.sourceInMs));
                cp.mp.pause();
            }
            return cp;
        }
        cp = new ClipPlayer();
        players.put(c.id, cp);
        cp.file = file(c);
        cp.original = original(c);
        if (cp.file == null || isImage(c)) return cp;
        open(c, cp);
        return cp;
    }

    /** Abre (ou reabre, trocando o antigo) o player do trecho, parado na entrada. */
    private void open(Project.Clip c, ClipPlayer cp) {
        Path f = cp.file;
        if (cp.mp != null) cp.mp.dispose();
        cp.mp = null;
        cp.active = false;
        cp.streak = 0;
        try {
            MediaPlayer mp = new MediaPlayer(new Media(f.toUri().toString()));
            long target = c.sourceInMs;
            mp.setOnReady(() -> {
                checkVideo(c, cp, mp);
                mp.seek(Duration.millis(target));
                mp.pause();
                if (!lastPlaying) update(lastMs, false); // parado: já vai para o ponto do cursor
            });
            // o GStreamer às vezes falha ao abrir (ERROR_MEDIA_INVALID): abre de novo, até 3 vezes
            mp.setOnError(() -> javafx.application.Platform.runLater(() -> {
                if (cp.mp != mp) return; // já trocado
                boolean unsupported = mp.getError() != null && mp.getError().getType() == javafx.scene.media.MediaException.Type.MEDIA_UNSUPPORTED;
                if (!unsupported && cp.errors++ < 3) {
                    // espera um pouco antes de abrir de novo (abrir na hora costuma falhar igual)
                    reopened++;
                    javafx.animation.PauseTransition wait = new javafx.animation.PauseTransition(javafx.util.Duration.millis(300.0 * cp.errors));
                    wait.setOnFinished(e -> { if (cp.mp == mp) open(c, cp); });
                    wait.play();
                } else if (copies != null && cp.original != null && cp.original.equals(cp.file)) {
                    copies.request(cp.original); // o JavaFX não abre: faz uma cópia para a prévia
                } else lastError = String.valueOf(mp.getError());
            }));
            cp.mp = mp;
            cp.lastSeekNanos = System.nanoTime();
        } catch (RuntimeException e) {
            if (copies != null && cp.original != null && cp.original.equals(f)) copies.request(cp.original);
            else lastError = "não consegui abrir " + f.getFileName() + ": " + e.getMessage();
        }
    }

    /** Vídeo que abriu sem imagem (codec que o JavaFX não decodifica): pede a cópia da prévia. */
    private void checkVideo(Project.Clip c, ClipPlayer cp, MediaPlayer mp) {
        if (copies == null || cp.original == null || !cp.original.equals(cp.file)) return;
        if (com.emgn.newzeditor.io.PreviewCopies.isAudio(cp.original)) return;
        Project.Track t = project.trackOf(c);
        if (t == null || project.isBelowMain(t) || project.kindOf(c) != Project.TrackKind.VIDEO) return;
        boolean hasVideo = mp.getMedia().getTracks().stream().anyMatch(x -> x instanceof javafx.scene.media.VideoTrack)
                && mp.getMedia().getWidth() > 0;
        if (!hasVideo || com.emgn.newzeditor.io.PreviewCopies.heavy(mp.getMedia().getWidth(), mp.getMedia().getHeight()))
            copies.request(cp.original);
    }

    /** Player de um trecho extra (para o autoteste conferir a sincronia). */
    MediaPlayer playerOf(String clipId) {
        ClipPlayer cp = players.get(clipId);
        return cp == null ? null : cp.mp;
    }

    boolean layerVisible(String trackId) {
        Layer l = layers.get(trackId);
        return l != null && l.box.isVisible();
    }

    private boolean isImage(Project.Clip c) {
        Project.Media m = project.media(c.mediaId);
        return m != null && MediaPaths.anyLength(m.path);
    }

    /** Arquivo que o player abre: a cópia da prévia, se o original precisa de uma (ou null enquanto ela não fica pronta). */
    private Path file(Project.Clip c) {
        Path f = original(c);
        if (f == null || copies == null || isImage(c)) return f;
        Path p = copies.playable(f);
        if (p.equals(f) && com.emgn.newzeditor.io.PreviewCopies.needsCopy(f)) { copies.request(f); return null; }
        return p;
    }

    private Path original(Project.Clip c) {
        Project.Media m = project.media(c.mediaId);
        if (m == null || dir == null || MediaPaths.portabilityIssue(m.path) != null) return null;
        Path f = MediaPaths.resolve(dir, m.path);
        return com.emgn.newzeditor.io.FileExists.isFile(f) ? f : null;
    }

    void dispose() {
        for (ClipPlayer cp : players.values()) if (cp.mp != null) cp.mp.dispose();
        players.clear();
    }
}
