package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.k;
import static com.emgn.newzeditor.Idioma.n;
import static com.emgn.newzeditor.Idioma.t;

import com.emgn.newzeditor.Main;
import com.emgn.newzeditor.io.MediaCache;
import com.emgn.newzeditor.io.MediaPaths;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.io.WorkFolder;
import com.emgn.newzeditor.model.BlurRegion;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import javafx.event.Event;
import javafx.geometry.Orientation;
import javafx.geometry.VPos;
import javafx.scene.Cursor;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.ScrollBar;
import javafx.scene.image.Image;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.PickResult;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.ArcType;
import javafx.scene.text.TextAlignment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * Timeline com várias faixas: régua, legendas, faixas de vídeo (as de cima cobrem as de baixo) e de áudio.
 * Cada faixa tem cabeçalho com olho (escondida), cadeado (travada), M (mudo) e S (solo).
 * Zoom: + e −, Ctrl+roda; "ajustar à tela" mostra tudo, e dá para afastar mais que isso. Trechos com miniaturas e forma de onda.
 * Arrastar: o meio do trecho move (na principal, muda a ordem), as bordas cortam; o mesmo vale para as legendas.
 * Durante o arrasto a timeline mostra o resultado numa cópia; ao soltar, a edição vai para o editor (com desfazer).
 * O arrasto gruda no cursor e no começo e fim dos outros trechos e legendas (com Alt, não gruda).
 */
public final class TimelineView extends Pane {
    static final double HEAD_W = 168, RULER_H = 24, CAP_H = 22, VIDEO_H = 56, AUDIO_H = 40, GAP = 3, BAR_H = 12, RIGHT = 18, VBAR_W = 14;
    private static final double BTN = 20;
    static final double LOW_RATIO = 0.55;

    /** Uma linha da timeline: a das legendas (track == null) ou uma faixa. */
    record Row(Project.Track track, double y, double h) {}

    private Theme theme;
    private final Canvas canvas = new Canvas();
    /** Camada só da agulha, por cima: tocando, só ela é redesenhada (a timeline inteira custa até 30 ms num projeto longo). */
    private final Canvas cursorLayer = new Canvas();
    private double cursorDrawnX = Double.NaN;
    private final ScrollBar hbar = new ScrollBar();
    /** Barra de subir e descer as faixas (quando há mais faixas do que cabem), à direita; dá para arrastar. */
    private final ScrollBar vbar = new ScrollBar();
    private boolean vbarSync;
    private Project project;
    private Timeline timeline;
    private Path projectDir;
    private MediaCache cache;
    private long positionMs;
    private String selectedClip, selectedCaption, selectedTrack;
    private Set<String> problemIds = new HashSet<>();
    private Set<String> solo = Set.of();
    private final List<Row> rows = new ArrayList<>();

    // zoom e rolagem
    private boolean fit = true;
    private double pxPerMs = 0.1;
    private double scrollMs, scrollY;
    private boolean scrubbing;
    private double rowScale = 1.0;
    private java.util.function.DoubleConsumer onRowScale = s -> {};

    private LongConsumer onSeek = ms -> {};
    private Consumer<String> onClipClicked = id -> {};
    private Consumer<String> onCaptionClicked = id -> {};
    private Consumer<String> onMarkerClicked = id -> {};
    private BiConsumer<String, Long> onMarkerMoved = (id, ms) -> {};
    /** Marcador escolhido (contorno branco na bandeirinha). */
    String selectedMarker;
    /** Bandeirinha sendo arrastada na régua. */
    private String markerGrab;
    private double markerGrabX;
    private double markerGrabOffset;
    private boolean markerDragging;
    private long markerDragMs;
    private Consumer<String> onTrackSelected = id -> {};
    private BiConsumer<String, String> onTrackToggle = (id, what) -> {};
    private TrackMenu onTrackMenu = (id, x, y) -> {};
    private Consumer<ClipEdit.Op> onEdit = op -> {};
    private Consumer<String> onDragInfo = s -> {};

    // arrasto: o que foi pego e onde; durante o arrasto, base = projeto original e project = cópia com o resultado
    private record Grab(ClipEdit.Kind kind, String id, Project.Track track, double x, double y, long start, long end) {}
    private static final double EDGE = 7, DRAG_START_PX = 4, MIN_GRAB = 10;
    private Grab grab;
    private boolean dragging;
    private Project base;
    private List<Row> baseRows;
    private ClipEdit.Op dragOp;
    private String dragError;

    interface TrackMenu { void open(String trackId, double screenX, double screenY); }
    /** Botão direito num item: abre o menu dele (Apagar, Apagar tudo neste pedaço, Desvincular...). */
    private TrackMenu onClipMenu = (id, x, y) -> {};
    void setOnClipMenu(TrackMenu m) { onClipMenu = m; }
    /** Itens vinculados (áudio separado e o vídeo de onde saiu): ganham a correntinha. */
    private Set<String> linkedIds = Set.of();
    void setLinked(Set<String> ids) { linkedIds = ids; draw(); }

    /** Miniaturas já carregadas, por arquivo e altura (as mais usadas ficam). */
    private final Map<String, Image> images = new LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Image> e) { return size() > com.emgn.newzeditor.io.PerfProfile.current().thumbCache(); }
    };

    public TimelineView() {
        cursorLayer.setMouseTransparent(true);
        getChildren().addAll(canvas, cursorLayer, hbar, vbar);
        setMinHeight(RULER_H + CAP_H + VIDEO_H + BAR_H + 12);
        setPrefHeight(260);
        hbar.setOrientation(Orientation.HORIZONTAL);
        hbar.getStyleClass().add("barra-timeline");
        hbar.valueProperty().addListener((o, a, b) -> { if (!fit) { scrollMs = b.doubleValue(); draw(); } });
        vbar.setOrientation(Orientation.VERTICAL);
        vbar.getStyleClass().add("barra-timeline");
        vbar.setVisible(false);
        vbar.valueProperty().addListener((o, a, b) -> {
            if (vbarSync) return;
            scrollY = clamp(b.doubleValue(), 0, Math.max(0, contentHeight() - rowsViewHeight()));
            draw();
        });
        widthProperty().addListener(o -> relayout());
        heightProperty().addListener(o -> relayout());
        canvas.setOnMousePressed(this::pressed);
        canvas.setOnMouseDragged(this::dragged);
        canvas.setOnMouseReleased(this::released);
        canvas.setOnMouseMoved(e -> canvas.setCursor(cursorFor(e.getX(), e.getY())));
        canvas.setOnScroll(e -> {
            if (timeline == null) return;
            if (e.isControlDown() || e.isShortcutDown()) {
                if (e.getDeltaY() != 0) zoomAt(e.getDeltaY() > 0 ? 1.25 : 0.8, e.getX());
            } else if (e.isAltDown()) {
                // Alt + roda: faixas mais altas ou mais baixas
                double d = e.getDeltaY() != 0 ? e.getDeltaY() : e.getDeltaX();
                if (d != 0) growRows(d > 0 ? 1.15 : 1 / 1.15);
            } else if (e.isShiftDown() || Math.abs(e.getDeltaX()) > Math.abs(e.getDeltaY()) || contentHeight() <= rowsViewHeight()) {
                double d = e.isShiftDown() && e.getDeltaX() == 0 ? e.getDeltaY() : (Math.abs(e.getDeltaX()) > 0 ? e.getDeltaX() : e.getDeltaY());
                scrollBy(-d / pxPerMs);
            } else {
                scrollY = clamp(scrollY - e.getDeltaY(), 0, Math.max(0, contentHeight() - rowsViewHeight()));
                draw();
            }
            e.consume();
        });
    }

    // ---------------------------------------------------------------- ligações

    public void setOnSeek(LongConsumer c) { onSeek = c; }
    public void setOnClipClicked(Consumer<String> c) { onClipClicked = c; }
    public void setOnCaptionClicked(Consumer<String> c) { onCaptionClicked = c; }
    public void setOnMarkerClicked(Consumer<String> c) { onMarkerClicked = c; }
    public void setOnMarkerMoved(BiConsumer<String, Long> c) { onMarkerMoved = c; }
    public void selectMarker(String id) { selectedMarker = id; draw(); }
    public void setOnTrackSelected(Consumer<String> c) { onTrackSelected = c; }
    /** what: "mudo", "solo", "escondida" ou "travada". */
    public void setOnTrackToggle(BiConsumer<String, String> c) { onTrackToggle = c; }
    void setOnTrackMenu(TrackMenu m) { onTrackMenu = m; }
    /** Arrasto terminado: a edição a fazer no projeto. */
    public void setOnEdit(Consumer<ClipEdit.Op> c) { onEdit = c; }
    /** O áudio separado segue o vídeo dele? (a opção do editor) */
    private java.util.function.BooleanSupplier audioFollows = () -> true;
    void setAudioFollows(java.util.function.BooleanSupplier s) { audioFollows = s; }
    /** Texto para a barra de status durante o arrasto. */
    public void setOnDragInfo(Consumer<String> c) { onDragInfo = c; }

    public void setCache(MediaCache c) { cache = c; }

    public void setProject(Project p, Path dir, Set<String> problemIds, Set<String> solo) {
        grab = null;
        dragging = false;
        base = null;
        baseBlurs = Map.of();
        baseRows = null;
        dragOp = null;
        dragError = null;
        this.project = p;
        this.projectDir = dir;
        this.timeline = p == null ? null : new Timeline(p);
        this.problemIds = problemIds;
        this.solo = solo;
        if (p != null && (selectedTrack == null || p.track(selectedTrack) == null)) selectedTrack = p.main.id;
        if (p == null) selection.clear(); else selection.removeIf(id -> p.clip(id) == null);
        if (p == null || (insideGroup != null && p.group(insideGroup) == null)) insideGroup = null;
        relayout();
        if (!blurs.isEmpty()) for (String id : List.copyOf(selection)) selection.addAll(blurIds(id)); // ganhou cópias: continua escolhido inteiro
    }

    public void setTheme(Theme t) { theme = t; relayout(); } // a fita de filme deixa a faixa principal mais alta

    // ---------- tema Película: a faixa principal é uma fita de filme

    /** Altura da borda da fita, onde ficam os furinhos; e a distância de um furinho ao outro. */
    static final double FILM_H = 10, HOLE_STEP = 13;

    boolean film() { return theme != null && theme.film(); }
    /** Quanto a faixa principal cresce para caber a borda da fita (as miniaturas ficam do mesmo tamanho). */
    private double filmExtra() { return film() ? 2 * FILM_H - 4 : 0; }
    /** Distância da borda da faixa até o trecho. */
    private double inset(Project.Track t) { return film() && t.main ? FILM_H : 2; }
    /** Cantos: mais discretos na Película (os quadros da fita são retos: ver o desenho do trecho). */
    private double arc(double r) { return film() ? r * 0.6 : r; }

    /** A fita, do começo ao fim do vídeo, com os furinhos presos nela (rolando ou com zoom, eles andam junto). */
    private void drawFilm(GraphicsContext g, double x0, double x1, double top, double hgt, double w) {
        double left = Math.max(HEAD_W - 2, x0), right = Math.min(w, x1);
        if (right <= left) return;
        g.setFill(theme.filmEdge());
        g.fillRect(left, top, right - left, hgt);
        g.setFill(theme.filmHole());
        double first = x0 + 4 + Math.max(0, Math.floor((left - x0 - 4) / HOLE_STEP)) * HOLE_STEP;
        for (double x = first; x + 7 <= right; x += HOLE_STEP) {
            g.fillRoundRect(x, top + 2.5, 7, 5, 2.5, 2.5);
            g.fillRoundRect(x, top + hgt - 7.5, 7, 5, 2.5, 2.5);
        }
    }

    /** A emenda entre dois trechos: um risco claro na fita, para o corte aparecer mesmo entre duas imagens escuras. */
    private void drawSplice(GraphicsContext g, double x, double top, double hgt, boolean whole) {
        g.setFill(theme.filmInk());
        if (whole) g.fillRect(x - 1, top, 2, hgt);
        else {
            g.fillRect(x - 0.5, top, 1, FILM_H);
            g.fillRect(x - 0.5, top + hgt - FILM_H, 1, FILM_H);
        }
    }

    /** Quanto o braço da claquete está aberto (0 a 1): bate no corte, fica fechado um instante e abre de novo. */
    static double clapOpen(long sinceCutMs) {
        if (sinceCutMs < 0) return 1;
        return clamp((sinceCutMs - 180) / 120.0, 0, 1);
    }

    /** A claquete da logo em cima da agulha. */
    private void drawClapper(GraphicsContext g, double px) {
        double open = clapOpen(timeline.sinceCutMs(positionMs));
        Color ink = Color.web("#191815");
        g.setFill(ink);
        g.fillRect(px - 12, 12, 24, 12);
        g.setFill(theme.accentColor());
        g.fillRect(px - 11, 13, 22, 10);
        g.save();
        g.translate(px - 11, 12.5);
        g.rotate(-17 * open);
        g.setFill(ink);
        g.fillRect(-1, -5.5, 24, 6);
        g.setFill(theme.filmInk());
        for (int i = 0; i < 3; i++) {
            double x = 1.5 + i * 7.5;
            g.fillPolygon(new double[]{x + 2, x + 5.5, x + 3.5, x}, new double[]{-4.5, -4.5, -0.5, -0.5}, 4);
        }
        g.restore();
    }

    /**
     * Onde a agulha está. follow = tocando, ou você acabou de mandar ela para outro lugar: com zoom, a timeline vai até ela.
     * Fora disso a tela fica onde você deixou (antes ela voltava para a agulha a cada edição, e quando uma cópia da
     * prévia ficava pronta).
     */
    public void setPosition(long ms, boolean follow) {
        positionMs = ms;
        if (follow && !fit && !scrubbing && !dragging && !boxing && timeline != null) {
            double vis = visibleMs();
            if (ms < scrollMs || ms > scrollMs + vis) { setScroll(ms - vis * 0.1); return; }
        }
        drawCursor(); // só a agulha: o resto não mudou
    }
    public void setSelectedClip(String id) { selectedClip = id; draw(); }
    public void setSelectedCaption(String id) { selectedCaption = id; draw(); }
    public String selectedTrack() { return selectedTrack; }
    public void selectTrack(String id) { selectedTrack = id; draw(); }

    /** Para o autoteste. */
    double pxPerMs() { return pxPerMs; }
    boolean isFit() { return fit; }
    List<Row> rows() { return rows; }

    public void redraw() { draw(); }
    /** Desenha de novo no próximo quadro (várias mudanças seguidas viram um desenho só). */
    public void redrawSoon() { drawSoon(); }

    private boolean drawQueued;
    /** Desenha uma vez só no próximo quadro (várias miniaturas chegando juntas não viram vários desenhos seguidos). */
    private void drawSoon() {
        if (drawQueued) return;
        drawQueued = true;
        javafx.application.Platform.runLater(() -> { drawQueued = false; draw(); });
    }

    // ---------------------------------------------------------------- zoom

    public void fit() {
        fit = true;
        scrollMs = 0;
        relayout();
    }

    /** Aproxima (f > 1) ou afasta (f < 1) em volta do cursor. */
    public void zoom(double f) {
        double x = msToX(positionMs);
        if (x < HEAD_W || x > getWidth() - RIGHT) x = HEAD_W + contentWidth() / 2;
        zoomAt(f, x);
    }

    /** O mais longe que dá para afastar: o vídeo inteiro com um décimo da largura da timeline. */
    static final double MIN_ZOOM = 0.1;
    private static final double MAX_PX = 2.0; // 2 px por ms já mostra cada quadro bem largo

    /** Zoom seguinte: vai de um décimo de "tudo na tela" ({@code fit}) até o máximo e, passando por "tudo na tela", para nele. */
    static double nextZoom(double now, double f, double fit) {
        double next = clamp(now * f, fit * MIN_ZOOM, Math.max(MAX_PX, fit));
        if (f < 1 ? next > now : next < now) return now; // já passou do limite (o vídeo mudou de tamanho): não anda ao contrário
        boolean atFit = isFitPx(now, fit);
        return !atFit && (now > fit) != (next > fit) || isFitPx(next, fit) ? fit : next;
    }

    private static boolean isFitPx(double px, double fit) { return Math.abs(px - fit) <= fit * 0.0001; }

    private void zoomAt(double f, double x) {
        if (timeline == null) return;
        double anchorMs = xToMsRaw(x), next = nextZoom(pxPerMs, f, fitPx());
        if (next == pxPerMs) return;
        if (next == fitPx()) { fit(); return; }
        fit = false;
        pxPerMs = next;
        setScroll(anchorMs - (x - HEAD_W) / pxPerMs);
        relayout();
    }

    /** Zoom de agora: "tudo" ou "pxPorMs;inicioMs" (para lembrar por projeto). */
    public String zoomState() {
        return fit ? "tudo" : pxPerMs + ";" + Math.round(scrollMs);
    }

    /** Volta o zoom guardado com {@link #zoomState()} (na largura de agora). */
    public void restoreZoom(String s) {
        if (s == null || timeline == null || getWidth() <= 0) return;
        if (s.equals("tudo")) { fit(); return; }
        String[] p = s.split(";");
        try {
            double px = clamp(Double.parseDouble(p[0]), fitPx() * MIN_ZOOM, MAX_PX);
            if (isFitPx(px, fitPx()) && (p.length < 2 || Double.parseDouble(p[1]) <= 0)) { fit(); return; }
            fit = false;
            pxPerMs = px;
            relayout();
            setScroll(p.length > 1 ? Double.parseDouble(p[1]) : 0);
        } catch (NumberFormatException ignored) { }
    }

    /** Largura mínima (px) para um item novo dar para pegar; abaixo disso a timeline aproxima até {@link #REVEAL_PX}. */
    static final double REVEAL_MIN_PX = 48, REVEAL_PX = 180;

    /**
     * Item que acabou de entrar: se ficou fino demais para pegar (vídeo longo com a timeline afastada),
     * aproxima nele; se está fora da vista, rola até ele. Devolve true se mexeu no zoom.
     */
    public boolean reveal(String clipId) {
        if (timeline == null || project == null || getWidth() <= 0) return false;
        Project.Clip c = project.clip(clipId);
        if (c == null) return false;
        long s = timeline.clipStartMs(clipId), e = s + c.durationMs();
        if (s < 0) return false;
        boolean zoomed = false;
        if ((e - s) * pxPerMs < REVEAL_MIN_PX) {
            double next = clamp(REVEAL_PX / Math.max(1.0, e - s), fitPx(), MAX_PX);
            if (next > pxPerMs * 1.0001) { fit = false; pxPerMs = next; zoomed = true; }
        }
        double seen = (Math.min(e, scrollMs + visibleMs()) - Math.max(s, scrollMs)) * pxPerMs; // quanto dele já aparece
        if (zoomed || (!fit && seen < Math.min(REVEAL_MIN_PX, (e - s) * pxPerMs * 0.99))) {
            relayout();
            setScroll((s + e) / 2.0 - visibleMs() / 2);
        }
        return zoomed;
    }

    private double fitPx() { return contentWidth() / Math.max(1000.0, viewTotal()); }

    private long viewTotal() {
        if (timeline == null) return 1000;
        long t = timeline.totalMs();
        // arrastando: a escala não muda no meio do arrasto
        if (base != null) t = Math.max(t, new Timeline(base).totalMs());
        return Math.max(1000, t);
    }

    private double contentWidth() { return Math.max(50, getWidth() - HEAD_W - RIGHT); }

    private double visibleMs() { return contentWidth() / pxPerMs; }

    // ---------------------------------------------------------------- altura das faixas

    static final double MIN_ROW_SCALE = 1.0, MAX_ROW_SCALE = 3.0;

    public double rowScale() { return rowScale; }

    /** Altura das faixas: 1 = normal, até 3 vezes mais alta. */
    public void setRowScale(double s) {
        double next = clamp(Math.round(s * 20) / 20.0, MIN_ROW_SCALE, MAX_ROW_SCALE);
        if (next == rowScale) return;
        rowScale = next;
        if (grab == null) relayout();
        onRowScale.accept(rowScale);
    }

    public void growRows(double f) { setRowScale(rowScale * f); }

    /** Para o autoteste: altura da faixa principal na tela. */
    double mainRowHeightForTest() {
        for (Row r : rows) if (r.track() != null && r.track().main) return r.h();
        return 0;
    }

    /** Altura que mostraria todas as faixas sem rolar. */
    public double neededHeight() { return RULER_H + contentHeight() + (addAudioRect() != null ? ADD_AUDIO_H + GAP + 2 : 0) + (fit ? 0 : BAR_H) + 4; }

    /** Quanto as faixas cresceram (px) desde que tinham a altura {@code scale}; negativo = ficaram mais baixas. */
    double grownSince(double scale) {
        return project == null ? 0 : heightOf(rowsAt(rowScale)) - heightOf(rowsAt(scale));
    }

    public void setOnRowScale(java.util.function.DoubleConsumer c) { onRowScale = c; }

    /** Quanto da tela pode ficar vazio depois do fim do vídeo: rolando até o fim da barra, o fim fica no meio. */
    static final double TAIL = 0.5;

    private double maxScroll() { return Math.max(0, viewTotal() - visibleMs() * (1 - TAIL)); }

    /** Roda do mouse para os lados. Mostrando tudo, rolar para a direita também passa do fim; voltando ao começo, mostra tudo de novo. */
    private void scrollBy(double ms) {
        if (fit) {
            if (ms <= 0) return;
            fit = false;
            relayout(); // a barra de rolagem aparece
        }
        setScroll(scrollMs + ms);
        if (ms < 0 && scrollMs <= 0 && isFitPx(pxPerMs, fitPx())) fit();
    }

    /** Onde o vídeo acaba na tela (fora da tela, um número maior que a largura). */
    double endXForTest() { return msToX(timeline.totalMs()); }
    void scrollByForTest(double ms) { scrollBy(ms); }

    private void setScroll(double ms) {
        scrollMs = clamp(ms, 0, maxScroll());
        double old = hbar.getValue();
        hbar.setValue(scrollMs);
        if (fit || old == scrollMs) draw(); // senão a barra já desenhou

    }

    // ---------------------------------------------------------------- linhas

    private void relayout() {
        double w = getWidth(), h = getHeight();
        if (fit) { pxPerMs = fitPx(); scrollMs = 0; }
        boolean showBar = !fit;
        // o vídeo ficou mais curto do que o lugar onde a tela estava: ela volta só até ainda aparecer alguma coisa
        if (!fit && timeline != null && !dragging) scrollMs = Math.min(scrollMs, maxScroll());
        hbar.setVisible(showBar && maxScroll() > 0); // bem afastado não há para onde rolar (o lugar da barra fica, para nada pular)
        hbar.setManaged(showBar);
        double barH = showBar ? BAR_H : 0;
        canvas.setWidth(w);
        canvas.setHeight(Math.max(0, h - barH));
        cursorLayer.setWidth(w);
        cursorLayer.setHeight(Math.max(0, h - barH));
        hbar.resizeRelocate(HEAD_W, h - barH, Math.max(0, w - HEAD_W - RIGHT), barH);
        if (showBar && timeline != null) {
            hbar.setMin(0);
            hbar.setMax(Math.max(1, maxScroll()));
            // o JavaFX divide por (máximo − mínimo): assim o pegador tem o tamanho certo e nunca enche a barra inteira
            hbar.setVisibleAmount(maxScroll() * visibleMs() / (maxScroll() + visibleMs()));
            hbar.setUnitIncrement(visibleMs() / 20);
            hbar.setBlockIncrement(visibleMs() * 0.8);
            hbar.setValue(scrollMs);
        }
        buildRows();
        draw();
    }

    @Override protected void layoutChildren() { /* posições feitas em relayout() */ }

    /** Os desfoques de "Desfocar uma parte": o ID de cada cópia → todas as cópias daquele desfoque (uma por trecho que ele cobre). */
    private final Map<String, List<Project.Clip>> blurs = new HashMap<>();

    /** As cópias do desfoque de que este item faz parte, na ordem; vazia = não é um desfoque. Na timeline ele é um item só. */
    List<Project.Clip> blur(String clipId) { return clipId == null ? List.of() : blurs.getOrDefault(clipId, List.of()); }

    private List<String> blurIds(String clipId) {
        List<Project.Clip> run = blur(clipId);
        return run.isEmpty() ? List.of(clipId) : run.stream().map(c -> c.id).toList();
    }

    /** O mesmo, de antes do arrasto (durante ele, {@link #blurs} é o do resultado). */
    private Map<String, List<Project.Clip>> baseBlurs = Map.of();

    /** Quantos itens estão escolhidos (o desfoque conta uma vez). */
    int selectedItems() {
        Set<List<Project.Clip>> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        int count = 0;
        for (String id : selection) if (blur(id).isEmpty() || seen.add(blur(id))) count++;
        return count;
    }

    /** Ordem de cima para baixo: legendas, vídeos (a camada de cima primeiro), depois os áudios. */
    private void buildRows() {
        rows.clear();
        blurs.clear();
        if (project == null) return;
        for (Project.Track t : project.extraTracks())
            for (List<Project.Clip> run : BlurRegion.runs(project, t)) for (Project.Clip c : run) blurs.put(c.id, run);
        rows.addAll(rowsAt(rowScale));
        // nada acima da principal: linha tracejada "+ Adicionar texto" no lugar (como no Clipchamp)
        addTextY = nothingAbove() ? rows.get(0).h() + GAP : -1;
        scrollY = clamp(scrollY, 0, Math.max(0, contentHeight() - rowsViewHeight()));
    }

    private boolean nothingAbove() { return project.tracks.indexOf(project.main) == project.tracks.size() - 1; }

    /** As linhas com a altura de faixa {@code scale} (só a conta, não muda a tela). */
    private List<Row> rowsAt(double scale) {
        List<Row> rows = new ArrayList<>();
        // altura escolhida pelo usuário (a das legendas cresce menos: é só uma linha de texto)
        double capH = Math.round(CAP_H * Math.min(scale, 1.5)), videoH = Math.round(VIDEO_H * scale),
                audioH = Math.max(30, Math.round(videoH * LOW_RATIO)); // texto e som: pouco mais da metade do vídeo
        double y = 0;
        rows.add(new Row(null, y, capH));
        y += capH + GAP;
        List<Project.Track> tr = project.tracks;
        if (nothingAbove()) y += ADD_AUDIO_H + GAP; // lugar do "+ Adicionar texto"
        // faixas livres: a lista é a ordem das camadas (a de depois fica por cima), então na tela vai de trás para frente.
        // Faixa só de som ou de texto fica mais baixa; vazia abaixo da principal também.
        for (int i = tr.size() - 1; i >= 0; i--) {
            Project.Track t = tr.get(i);
            boolean low = !t.main && (t.clips.isEmpty() ? project.isBelowMain(t)
                    : t.clips.stream().allMatch(c -> project.kindOf(c) != Project.TrackKind.VIDEO || blurs.containsKey(c.id))); // desfoque: só o nome, sem miniatura
            double hh = low ? audioH : videoH + (t.main ? filmExtra() : 0);
            rows.add(new Row(t, y, hh));
            y += hh + GAP;
        }
        return rows;
    }

    private double contentHeight() { return heightOf(rows); }

    private static double heightOf(List<Row> rows) {
        if (rows.isEmpty()) return 0;
        Row last = rows.get(rows.size() - 1);
        return last.y() + last.h();
    }

    private double rowsViewHeight() { return Math.max(0, canvas.getHeight() - RULER_H); }

    private double rowTop(Row r) { return RULER_H + r.y() - scrollY + (r.y() >= gapAt ? gapH : 0); }

    private Row rowAt(double y) {
        for (Row r : rows) { double t = rowTop(r); if (y >= t && y < t + r.h()) return r; }
        return null;
    }

    // ---------------------------------------------------------------- tempo ↔ x

    private double xToMsRaw(double x) { return scrollMs + (x - HEAD_W) / pxPerMs; }

    private long xToMs(double x) {
        long total = timeline == null ? 0 : timeline.totalMs();
        return Math.max(0, Math.min(total, Math.round(xToMsRaw(x))));
    }

    private double msToX(double ms) { return HEAD_W + (ms - scrollMs) * pxPerMs; }

    /** Início de cada trecho da faixa na timeline. */
    private long clipStart(Project.Track t, int i) {
        if (t.main) return timeline.clipStartMs(i);
        Long s = t.clips.get(i).timelineStartMs;
        return s == null ? 0 : s;
    }

    // ---------------------------------------------------------------- soltar mídia da biblioteca

    /**
     * Onde uma mídia arrastada da biblioteca cai. mainIndex >= 0: entra na faixa principal nessa posição.
     * Senão começa em startMs: na faixa trackId, ou numa faixa nova (trackId null) perto de nearId
     * (null = vídeo no topo dos vídeos, áudio embaixo de tudo).
     */
    public record Drop(int mainIndex, String trackId, String nearId, long startMs) {
        public boolean main() { return mainIndex >= 0; }
    }

    private Drop drop;
    private long dropLen;
    private String dropLabel;
    private Project.TrackKind dropKind;
    private Path dropFile;
    private boolean dropImage;
    /** Enquanto desenha, com uma faixa nova a caminho: as faixas a partir desta altura descem, abrindo o espaço dela. */
    private double gapAt = Double.MAX_VALUE, gapH;
    /** Para o autoteste: onde a última prévia de soltar foi desenhada {x, y, largura, altura}. */
    double[] ghostForTest;

    /**
     * Onde a mídia cairia com o mouse em (x, y). kind: VIDEO (vídeo ou imagem) ou AUDIO; image não entra na principal.
     * Vídeo em cima da principal entra no corte mais perto; em cima de uma faixa do mesmo tipo, começa no mouse
     * (grudando nos cortes) se couber; em qualquer outro lugar, numa faixa nova.
     */
    public Drop dropAt(double x, double y, Project.TrackKind kind, boolean image, long lenMs) {
        if (project == null || timeline == null) return null;
        long ms = Math.max(0, Math.round(xToMsRaw(Math.max(HEAD_W, x))));
        Row r = rowAt(y);
        Project.Track t = r == null ? null : r.track();
        if (t != null && t.main && kind == Project.TrackKind.VIDEO && !image) {
            int idx = 0;
            for (int i = 0; i < project.clips.size(); i++)
                if (ms > timeline.clipStartMs(i) + project.clips.get(i).durationMs() / 2.0) idx++;
            return new Drop(idx, t.id, null, idx >= project.clips.size() ? timeline.mainTotalMs() : timeline.clipStartMs(idx));
        }
        snapCache = null;
        long len = Math.max(1, lenMs);
        long s = snapBoth(ms, ms + len, "");
        snapCache = null;
        if (t != null && !t.main && !t.locked) { // faixas livres: qualquer item em qualquer faixa
            boolean free = t.clips.stream().allMatch(c -> c.timelineStartMs == null
                    || c.timelineStartMs + c.durationMs() <= s || c.timelineStartMs >= s + len);
            if (free) return new Drop(-1, t.id, null, s);
            long near = ClipEdit.fitNew(t, s, len, slackMs());
            if (near >= 0) return new Drop(-1, t.id, null, near); // quase cabe: encosta no vizinho
            return new Drop(-1, null, t.id, s); // ocupado: faixa nova logo acima dela
        }
        // imagem ou texto na principal: faixa nova logo acima dela; som: logo abaixo dela
        if (t != null && t.main) {
            if (kind != Project.TrackKind.AUDIO) return new Drop(-1, null, t.id, s);
            int mi = project.tracks.indexOf(project.main);
            return new Drop(-1, null, mi > 0 ? project.tracks.get(mi - 1).id : null, s);
        }
        return new Drop(-1, null, null, s);
    }

    /** Mostra onde a mídia vai cair (enquanto arrasta por cima). */
    public Drop showDrop(double x, double y, Project.TrackKind kind, boolean image, long lenMs, String label) {
        return showDrop(x, y, kind, image, lenMs, label, null);
    }

    /** O mesmo, com o arquivo arrastado (a prévia de onde vai cair mostra a imagem ou a onda dele). */
    public Drop showDrop(double x, double y, Project.TrackKind kind, boolean image, long lenMs, String label, Path from) {
        Drop d = dropAt(x, y, kind, image, lenMs);
        if (java.util.Objects.equals(d, drop) && lenMs == dropLen && java.util.Objects.equals(label, dropLabel) && java.util.Objects.equals(from, dropFile)) return d;
        drop = d; dropLen = lenMs; dropLabel = label; dropKind = kind; dropFile = from; dropImage = image;
        drawSoon();
        return d;
    }

    public void clearDrop() {
        if (drop == null) return;
        drop = null;
        drawSoon();
    }

    Drop shownDrop() { return drop; }

    /** Faixa nova a caminho: abre o espaço dela entre as faixas (só no desenho; o mouse continua valendo pelas de verdade). */
    private void openGap() {
        gapAt = Double.MAX_VALUE;
        gapH = 0;
        Drop d = drop;
        if (d == null || d.main() || d.trackId() != null || rows.isEmpty()) return;
        double at = contentHeight() + GAP; // som sem faixa perto: embaixo de todas
        if (d.nearId() != null || dropKind != Project.TrackKind.AUDIO)
            for (Row r : rows)
                if (r.track() != null && (d.nearId() == null || r.track().id.equals(d.nearId()))) { at = r.y(); break; }
        gapAt = at;
        gapH = newTrackH() + GAP;
    }

    /** Altura da faixa que vai nascer (som e texto ficam mais baixos, como em buildRows). */
    private double newTrackH() {
        double v = Math.round(VIDEO_H * rowScale);
        return dropKind == Project.TrackKind.VIDEO ? v : Math.max(30, Math.round(v * LOW_RATIO));
    }

    /** Onde o item arrastado vai cair, do tamanho que ele vai ter. Na principal quem desenha é drawTrack. */
    private void drawDropHint(GraphicsContext g, double w, double h) {
        Drop d = drop;
        if (d == null) { ghostForTest = null; return; }
        if (d.main()) return;
        double x0 = msToX(d.startMs()), len = Math.max(6, dropLen * pxPerMs);
        Row on = d.trackId() == null ? null : rows.stream().filter(r -> r.track() != null && r.track().id.equals(d.trackId())).findFirst().orElse(null);
        if (on != null) { drawGhost(g, x0, len, rowTop(on) + 2, on.h() - 4); return; }
        double hh = newTrackH(), top = Math.max(RULER_H + 2, Math.min(h - hh - 2, RULER_H + gapAt - scrollY));
        g.setFill(laneBg());
        g.fillRect(0, top, w, hh);
        Color a = theme.accentColor();
        g.setFill(Color.color(a.getRed(), a.getGreen(), a.getBlue(), 0.12));
        g.fillRect(0, top, w, hh);
        g.setFill(theme.clipText());
        g.setFont(theme.font(12));
        g.setTextBaseline(VPos.CENTER);
        g.setTextAlign(TextAlignment.LEFT);
        g.fillText("+ " + t("Faixa nova"), 10, top + hh / 2);
        drawGhost(g, x0, len, top + 2, hh - 4);
    }

    /** O item que está sendo arrastado, já no lugar: imagem (ou onda), nome, duração e onde começa. */
    private void drawGhost(GraphicsContext g, double x, double len, double top, double hh) {
        double left = Math.max(HEAD_W, x), right = Math.min(canvas.getWidth(), x + len), cw = Math.max(6, right - left);
        ghostForTest = new double[]{x, top, len, hh};
        Color accent = theme.accentColor();
        g.setFill(theme.surface().interpolate(accent, 0.45));
        g.fillRoundRect(left, top, cw, hh, arc(8), arc(8));
        Project.Clip c = new Project.Clip();
        c.sourceOutMs = Math.max(1, dropLen);
        if (dropFile != null && cache != null && dropKind != Project.TrackKind.TEXT) {
            g.setGlobalAlpha(0.7);
            if (dropKind == Project.TrackKind.VIDEO) drawThumbs(g, c, dropFile, dropImage, x + 1, x + len - 1, top + 1, hh - 2);
            else {
                byte[] wave = cache.wave(WorkFolder.of(projectDir), dropFile);
                if (wave != null && wave.length > 0) drawWave(g, c, wave, x + 1, x + len - 1, top + 16, hh - 17, theme.dark());
            }
            g.setGlobalAlpha(1);
        }
        String text = (dropLabel == null ? "" : dropLabel + "  ·  ") + t("começa em {0}", Main.fmt(drop.startMs()));
        double tw = Math.min(cw, text.length() * 6.6 + 12);
        g.setFill(Color.color(0, 0, 0, 0.62));
        g.fillRoundRect(left, top, tw, 17, arc(8), arc(8));
        g.setFill(Color.WHITE);
        g.setFont(theme.font(11));
        g.setTextBaseline(VPos.TOP);
        g.setTextAlign(TextAlignment.LEFT);
        fitText(g, text, left + 6, top + 2, tw - 8, 11);
        g.setStroke(accent);
        g.setLineWidth(2.5);
        g.strokeRoundRect(left + 1, top + 1, cw - 2, hh - 2, arc(8), arc(8));
        g.setLineWidth(1);
    }

    // ---------------------------------------------------------------- "+ Adicionar áudio" (como no Clipchamp)

    static final double ADD_AUDIO_H = 30;
    private Runnable onAddAudio = () -> {};

    public void setOnAddAudio(Runnable r) { onAddAudio = r; }
    private Runnable onAddText = () -> {};
    public void setOnAddText(Runnable r) { onAddText = r; }
    /** Onde fica o "+ Adicionar texto" (em relação ao topo das faixas), ou -1 quando já existe faixa de texto. */
    private double addTextY = -1;

    /** Linha tracejada "+ Adicionar texto" acima dos vídeos: {x, y, largura, altura}, ou null. */
    double[] addTextRect() {
        if (project == null || addTextY < 0) return null;
        double x = HEAD_W + 4;
        return new double[]{x, RULER_H + addTextY - scrollY, Math.max(40, canvas.getWidth() - RIGHT - 2 - x), ADD_AUDIO_H};
    }

    /** Faixa tracejada embaixo de tudo enquanto o projeto não tem faixa de áudio: {x, y, largura, altura}, ou null. */
    double[] addAudioRect() {
        if (project == null || rows.isEmpty() || project.tracks.indexOf(project.main) > 0) return null; // já tem faixa abaixo da principal
        Row last = rows.get(rows.size() - 1);
        double x = HEAD_W + 4;
        return new double[]{x, rowTop(last) + last.h() + GAP + 2, Math.max(40, canvas.getWidth() - RIGHT - 2 - x), ADD_AUDIO_H};
    }

    private void drawAddAudio(GraphicsContext g) {
        double[] r = addAudioRect();
        if (r == null || r[1] > canvas.getHeight()) return;
        boolean hot = drop != null && drop.trackId() == null && !drop.main() && dropKind == Project.TrackKind.AUDIO;
        if (hot) return; // soltando música aqui: a faixa nova (tracejada roxa) aparece no mesmo lugar
        dashedPlaceholder(g, r, "♫   + " + t("Adicionar áudio"));
    }

    private void drawAddText(GraphicsContext g) {
        double[] r = addTextRect();
        if (r == null || r[1] > canvas.getHeight() || r[1] + r[3] < RULER_H) return;
        dashedPlaceholder(g, r, "T   + " + t("Adicionar texto"));
    }

    /** Largura clicável do convite ("T + Adicionar texto"): o resto da linha só move a agulha. */
    static final double LABEL_HIT_W = 170;

    /** O mouse está em cima do rótulo do convite (só ele cria texto ou abre o importar). */
    static boolean onLabel(double[] r, double x, double y) {
        return r != null && x >= r[0] && x <= r[0] + Math.min(r[2], LABEL_HIT_W) && y >= r[1] && y <= r[1] + r[3];
    }

    /** Retângulo tracejado com o convite ("+ Adicionar ..."), como no Clipchamp. */
    private void dashedPlaceholder(GraphicsContext g, double[] r, String label) {
        g.setStroke(theme.rulerTick());
        g.setLineWidth(1);
        g.setLineDashes(5, 4);
        g.strokeRoundRect(r[0], r[1], r[2], r[3], arc(8), arc(8));
        g.setLineDashes((double[]) null);
        g.setFill(theme.ruler());
        g.setFont(theme.font(12));
        g.setTextBaseline(VPos.CENTER);
        g.setTextAlign(TextAlignment.LEFT);
        g.fillText(label, r[0] + 10, r[1] + r[3] / 2);
    }

    // ---------------------------------------------------------------- seleção e blocos (M4)

    /** Itens escolhidos na timeline (Ctrl+clique, Shift+caixa ou o bloco inteiro). */
    private final java.util.LinkedHashSet<String> selection = new java.util.LinkedHashSet<>();
    /** Bloco em que entrou com clique duplo (cada item anda sozinho); null = fora. */
    private String insideGroup;
    private boolean boxing;
    /** Modo Selecionar: a caixa começa em qualquer lugar e o clique põe ou tira da escolha. */
    private boolean selectMode;
    /** No modo Selecionar, o item em que o botão foi apertado (null = vazio), e se a caixa soma à escolha (Shift ou Ctrl). */
    private String boxPick;
    private boolean boxAdd;
    /** Onde foi o clique que pode virar caixa de seleção (se não arrastar, a agulha vai para lá). */
    private long boxClickMs;
    private String boxTrack;
    /** Arrastar menos que isto no vazio conta como clique, não como caixa. */
    static final double BOX_MIN_PX = 4;
    private double boxX0, boxY0, boxX1, boxY1;
    private Consumer<Set<String>> onSelection = s -> {};

    public void setOnSelection(Consumer<Set<String>> c) { onSelection = c; }
    public Set<String> selection() { return java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(selection)); }
    public String insideGroup() { return insideGroup; }

    /** Escolhe estes itens (o que não existe mais no projeto fica de fora). */
    public void select(java.util.Collection<String> ids) {
        selection.clear();
        if (project != null) for (String id : ids) if (project.clip(id) != null) selection.addAll(blurIds(id));
        onSelection.accept(selection());
        draw();
    }

    public boolean selectMode() { return selectMode; }
    public void setSelectMode(boolean on) {
        selectMode = on;
        canvas.setCursor(on ? Cursor.CROSSHAIR : Cursor.DEFAULT);
        draw();
    }

    public void leaveGroup() { insideGroup = null; draw(); }

    /** O item e, se ele está num bloco (e você não entrou nele), o bloco todo. */
    /** Primeiro item do Shift+clique (o último clicado sem Shift). */
    private String anchorClip;

    /** Escolhe os itens entre a e b: das faixas entre as duas (inclusive) e que começam entre o começo e o fim dos dois. */
    private void selectRange(String a, String b) {
        Project.Clip ca = project.clip(a), cb = project.clip(b);
        Project.Track ta = project.trackOf(ca), tb = project.trackOf(cb);
        int ra = -1, rb = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).track() == ta) ra = i;
            if (rows.get(i).track() == tb) rb = i;
        }
        if (ra < 0 || rb < 0) return;
        long sa = clipStart(ta, ta.clips.indexOf(ca)), sb = clipStart(tb, tb.clips.indexOf(cb));
        long lo = Math.min(sa, sb), hi = Math.max(sa + ca.durationMs(), sb + cb.durationMs());
        selection.clear();
        for (int r = Math.min(ra, rb); r <= Math.max(ra, rb); r++) {
            Project.Track t = rows.get(r).track();
            if (t == null) continue;
            for (int i = 0; i < t.clips.size(); i++) {
                long s = clipStart(t, i);
                if (s >= lo && s < hi) selection.addAll(members(t.clips.get(i).id));
            }
        }
        selection.add(a);
        selection.add(b);
    }

    private List<String> members(String clipId) {
        Project.Clip c = project.clip(clipId);
        if (c == null || c.groupId == null || c.groupId.equals(insideGroup)) return blurIds(clipId);
        List<String> out = new ArrayList<>();
        for (Project.Clip o : project.groupClips(c.groupId)) out.add(o.id);
        return out.isEmpty() ? List.of(clipId) : out;
    }

    /** Arrastando um item da seleção: andam todos juntos (só se todos estão nas faixas extras). */
    private boolean movesTogether(Grab g) {
        if (g.kind() != ClipEdit.Kind.MOVE || g.track() == null || g.track().main) return false;
        if (selection.size() < 2 || !selection.contains(g.id()) || baseBlurs.containsKey(g.id()) && baseBlurs.get(g.id()).stream().map(c -> c.id).toList().containsAll(selection)) return false; // um desfoque só anda como um item
        for (String id : selection) {
            Project.Clip c = base.clip(id);
            if (c == null || base.trackOf(c).main) return false;
        }
        return true;
    }

    private void finishBox() {
        boxing = false;
        double x0 = Math.min(boxX0, boxX1), x1 = Math.max(boxX0, boxX1), y0 = Math.min(boxY0, boxY1), y1 = Math.max(boxY0, boxY1);
        if (!boxAdd) selection.clear();
        for (Row r : rows) {
            if (r.track() == null) continue;
            double top = rowTop(r);
            if (top + r.h() < y0 || top > y1) continue;
            for (int i = 0; i < r.track().clips.size(); i++) {
                long s = clipStart(r.track(), i), e = s + r.track().clips.get(i).durationMs();
                if (msToX(e) >= x0 && msToX(s) <= x1) selection.addAll(members(r.track().clips.get(i).id));
            }
        }
        onSelection.accept(selection());
        if (!selection.isEmpty()) onDragInfo.accept(n(selectedItems(), "1 item escolhido", "{0} itens escolhidos"));
        draw();
    }

    // ---------------------------------------------------------------- mouse

    private void pressed(MouseEvent e) {
        if (timeline == null) return;
        double x = e.getX(), y = e.getY();
        if (x < HEAD_W) {
            Row r = rowAt(y);
            if (r == null || r.track() == null) return;
            String what = headerButtonAt(r, x, y);
            if (what != null) { onTrackToggle.accept(r.track().id, what); return; }
            selectedTrack = r.track().id;
            onTrackSelected.accept(selectedTrack);
            if (e.getButton() == MouseButton.SECONDARY || e.getClickCount() == 2) onTrackMenu.open(r.track().id, e.getScreenX(), e.getScreenY());
            draw();
            return;
        }
        if (y < RULER_H) {
            // bandeirinha de marcador na régua: escolhe (e pode arrastar para mudar o instante)
            String mk = markerAt(x, y);
            if (mk != null) {
                selectedMarker = mk;
                onMarkerClicked.accept(mk);
                if (e.getButton() == MouseButton.PRIMARY) {
                    markerGrab = mk;
                    markerGrabX = x;
                    markerDragging = false;
                    markerDragMs = project.marker(mk).atMs;
                    markerGrabOffset = x - msToX(markerDragMs); // a bandeirinha não pula para o mouse
                }
                draw();
                return;
            }
        }
        long ms = xToMs(x);
        if (y >= RULER_H) {
            double[] at = addTextRect();
            if (at != null && e.getButton() == MouseButton.PRIMARY && onLabel(at, x, y)) {
                onAddText.run();
                return;
            }
            double[] aa = addAudioRect();
            if (aa != null && e.getButton() == MouseButton.PRIMARY && onLabel(aa, x, y)) {
                onAddAudio.run();
                return;
            }
            Row r = rowAt(y);
            String hitClip = r == null || r.track() == null ? null : clipAt(r.track(), Math.max(0, Math.round(xToMsRaw(x))));
            boolean primary = e.getButton() == MouseButton.PRIMARY;
            if (selectMode && primary && hitClip != null && selection.contains(hitClip)) {
                // num item já escolhido: arrastar leva todos (nunca encurta sem querer); só clicar tira ele da escolha
                Project.Track ht = r.track();
                int hi = ht.clips.indexOf(project.clip(hitClip));
                long hs = clipStart(ht, hi);
                onClipClicked.accept(hitClip);
                grab = new Grab(ClipEdit.Kind.MOVE, hitClip, ht, x, y, hs, hs + ht.clips.get(hi).durationMs());
                draw();
                return;
            }
            if (selectMode && primary) {
                boxing = true;
                boxAdd = e.isShiftDown() || e.isControlDown() || e.isShortcutDown();
                boxPick = hitClip;
                boxX0 = boxX1 = x; boxY0 = boxY1 = y;
                boxClickMs = ms;
                boxTrack = r == null || r.track() == null ? null : r.track().id;
                return;
            }
            if (primary && hitClip != null && (e.isShortcutDown() || e.isControlDown())) {
                // Ctrl+clique: põe ou tira da seleção (o bloco inteiro, se não estiver dentro dele)
                List<String> mem = members(hitClip);
                if (selection.containsAll(mem)) selection.removeAll(mem); else selection.addAll(mem);
                onSelection.accept(selection());
                draw();
                return;
            }
            Project.Clip hc = hitClip == null ? null : project.clip(hitClip);
            if (primary && hc != null && hc.groupId != null && e.getClickCount() == 2) {
                // clique duplo num bloco: entra nele para mexer num item sozinho
                insideGroup = hc.groupId;
                selection.clear();
                selection.add(hitClip);
                onSelection.accept(selection());
                onDragInfo.accept(t("Dentro do bloco {0}: cada item anda sozinho. Clique fora do bloco para sair.", project.groupTitle(hc.groupId)));
                draw();
                return;
            }
            if (e.getButton() == MouseButton.SECONDARY && hitClip != null) {
                // botão direito num item: escolhe ele (se não estava escolhido) e abre o menu
                if (!selection.contains(hitClip)) { selection.clear(); selection.addAll(members(hitClip)); }
                anchorClip = hitClip;
                onClipClicked.accept(hitClip);
                onSelection.accept(selection());
                draw();
                onClipMenu.open(hitClip, e.getScreenX(), e.getScreenY());
                return;
            }
            if (primary && hitClip != null && e.isShiftDown() && anchorClip != null && project.clip(anchorClip) != null && !anchorClip.equals(hitClip)) {
                // Shift+clique: escolhe tudo do primeiro item clicado até este (na mesma faixa ou nas faixas entre os dois)
                selectRange(anchorClip, hitClip);
                onSelection.accept(selection());
                onDragInfo.accept(n(selectedItems(), "1 item escolhido", "{0} itens escolhidos"));
                draw();
                return;
            }
            if (primary && hitClip == null && r != null && r.track() != null) {
                // arrastar no vazio de uma faixa: caixa de seleção (sem tecla). Se soltar sem arrastar, é um clique:
                // limpa a escolha e leva a agulha para lá (ver released)
                boxing = true;
                boxAdd = false;
                boxPick = null;
                boxX0 = boxX1 = x; boxY0 = boxY1 = y;
                boxClickMs = ms;
                boxTrack = r.track().id;
                return;
            }
            if (primary) {
                if (hc == null || (insideGroup != null && !insideGroup.equals(hc.groupId))) {
                    if (insideGroup != null && hc == null) onDragInfo.accept(t("Saiu do bloco"));
                    insideGroup = null;
                }
                if (hitClip == null) { if (!selection.isEmpty()) { selection.clear(); onSelection.accept(selection()); } }
                else if (!selection.contains(hitClip)) { selection.clear(); selection.addAll(members(hitClip)); onSelection.accept(selection()); }
                if (hitClip != null) anchorClip = hitClip;
            }
            if (r != null && r.track() == null) {
                String cap = captionAt(ms);
                if (cap != null) onCaptionClicked.accept(cap);
            } else if (r != null) {
                selectedTrack = r.track().id;
                onTrackSelected.accept(selectedTrack);
                String clip = clipAt(r.track(), ms);
                if (clip != null) onClipClicked.accept(clip);
            }
            // em cima de um trecho ou legenda: pode virar arrasto; se for só clique, o cursor vai para lá ao soltar
            if (e.getButton() == MouseButton.PRIMARY) {
                grab = hitAt(x, y);
                if (grab != null) { draw(); return; }
            }
        }
        scrubbing = true;
        onSeek.accept(ms);
    }

    private void dragged(MouseEvent e) {
        if (timeline == null) return;
        if (markerGrab != null) {
            if (!markerDragging && Math.abs(e.getX() - markerGrabX) < DRAG_START_PX) return;
            markerDragging = true;
            markerDragMs = Math.max(0, xToMs(e.getX() - markerGrabOffset));
            draw();
            return;
        }
        if (boxing) { boxX1 = e.getX(); boxY1 = e.getY(); draw(); frames.start(); return; }
        if (grab != null) {
            if (!dragging && Math.abs(e.getX() - grab.x()) < DRAG_START_PX && Math.abs(e.getY() - grab.y()) < DRAG_START_PX) return;
            if (!dragging) {
                if (grab.track() != null && grab.track().locked) {
                    onDragInfo.accept(t("A faixa {0} está travada (cadeado no cabeçalho)", grab.track().id.toUpperCase(java.util.Locale.ROOT)));
                    grab = null;
                    return;
                }
                dragging = true;
                base = project;
                baseBlurs = Map.copyOf(blurs);
                baseRows = new ArrayList<>(rows);
                canvas.setCursor(isMove(grab.kind()) ? Cursor.CLOSED_HAND : Cursor.H_RESIZE);
            }
            // só guarda a posição: o desenho é feito no máximo uma vez por quadro da tela (frame)
            pendX = e.getX(); pendY = e.getY(); pendAlt = e.isAltDown(); pending = true;
            frames.start();
            return;
        }
        if (scrubbing) {
            // arrastando a agulha: guarda e trata no próximo quadro da tela (o mouse manda muito mais eventos que isso)
            scrubX = e.getX();
            scrubMs = xToMs(inView(scrubX));
            frames.start(); // fica ligado até soltar: na beirada a timeline rola sozinha (rollAtEdge)
        }
    }

    // ---------- agulha na beirada, com zoom: a timeline rola junto, para a frente ou para trás, enquanto você segura

    /** A partir de quantos pixels da beirada ela começa a rolar, e a velocidade (px/s) quando o mouse está bem na beirada. */
    static final double EDGE_PX = 36, EDGE_SPEED = 700;
    /** Onde o mouse está arrastando a agulha (NaN = não está). */
    private double scrubX = Double.NaN;
    private long rollNs;

    /** Velocidade da rolagem em px/s (negativa = para trás): começa devagar perto da beirada e cresce até 4x com o mouse para fora. */
    static double edgeSpeed(double x, double left, double right) {
        double in = x > right - EDGE_PX ? x - (right - EDGE_PX) : x < left + EDGE_PX ? x - (left + EDGE_PX) : 0;
        return clamp(in / EDGE_PX, -4, 4) * EDGE_SPEED;
    }

    /** A agulha arrastada nunca sai da parte visível: na beirada é a timeline que anda por baixo dela. */
    private double inView(double x) {
        double margin = Math.max(1, pxPerMs); // pelo menos 1 ms para dentro: ao soltar, a tela não pula
        double left = fit || scrollMs <= 0 ? HEAD_W : HEAD_W + margin;
        return clamp(x, left, Math.max(left, fit ? x : canvas.getWidth() - RIGHT - margin));
    }

    private void rollAtEdge(long now) {
        double dt = rollNs == 0 ? 0 : Math.min(0.05, (now - rollNs) / 1e9);
        rollNs = now;
        if (boxing && !fit && dt > 0) {
            // caixa de seleção na beirada: a timeline rola e o começo da caixa fica preso no instante dele
            double speed = edgeSpeed(boxX1, HEAD_W, canvas.getWidth() - RIGHT), before = scrollMs;
            if (speed != 0) setScroll(scrollMs + speed * dt / pxPerMs);
            if (scrollMs != before) { boxX0 -= (scrollMs - before) * pxPerMs; draw(); }
            return;
        }
        if (!scrubbing || fit || Double.isNaN(scrubX) || dt <= 0) return;
        double speed = edgeSpeed(scrubX, HEAD_W, canvas.getWidth() - RIGHT);
        if (speed == 0) return;
        double before = scrollMs;
        setScroll(scrollMs + speed * dt / pxPerMs);
        if (scrollMs != before) scrubMs = xToMs(inView(scrubX));
    }

    /** Agulha arrastada: posição ainda não tratada (-1 = nada). */
    private long scrubMs = -1;
    private LongConsumer onScrub = ms -> onSeek.accept(ms);
    /** Enquanto arrasta a agulha (a cada quadro); ao soltar vem um onSeek exato. */
    public void setOnScrub(LongConsumer c) { onScrub = c; }

    private void released(MouseEvent e) {
        if (markerGrab != null) {
            String id = markerGrab;
            boolean moved = markerDragging;
            long at = markerDragMs;
            markerGrab = null;
            markerDragging = false;
            Project.Marker m = project == null ? null : project.marker(id);
            if (m != null && moved && at != m.atMs) onMarkerMoved.accept(id, at);
            else if (m != null) onSeek.accept(m.atMs); // só clique: a agulha vai até o marcador
            draw();
            return;
        }
        if (boxing) {
            boxX1 = e.getX(); boxY1 = e.getY();
            frames.stop();
            rollNs = 0;
            if (Math.hypot(boxX1 - boxX0, boxY1 - boxY0) < BOX_MIN_PX) {
                if (boxPick != null && project != null && project.clip(boxPick) != null) {
                    // modo Selecionar: o clique num item põe ele na escolha
                    boxing = false;
                    selection.addAll(members(boxPick));
                    anchorClip = boxPick;
                    onClipClicked.accept(boxPick);
                    onSelection.accept(selection());
                    onDragInfo.accept(n(selectedItems(), "1 item escolhido", "{0} itens escolhidos"));
                    draw();
                    return;
                }
                // foi só um clique no vazio: tira a escolha e leva a agulha para lá
                boxing = false;
                if (insideGroup != null) { onDragInfo.accept(t("Saiu do bloco")); insideGroup = null; }
                if (!selection.isEmpty()) { selection.clear(); onSelection.accept(selection()); }
                if (boxTrack != null) {
                    selectedTrack = boxTrack;
                    onTrackSelected.accept(selectedTrack);
                }
                onSeek.accept(boxClickMs);
                draw();
                return;
            }
            finishBox();
            return;
        }
        if (scrubbing) {
            long at = xToMs(inView(e.getX())); // posição exata ao soltar
            scrubbing = false;
            scrubMs = -1;
            scrubX = Double.NaN;
            rollNs = 0;
            if (grab == null) frames.stop();
            onSeek.accept(at);
        }
        if (grab == null) return;
        Grab g = grab;
        if (!dragging) {
            grab = null;
            if (selectMode && g.id() != null && project != null && project.clip(g.id()) != null) {
                members(g.id()).forEach(selection::remove);
                onSelection.accept(selection());
                draw();
                return;
            }
            // clique (sem arrastar) num item que estava numa escolha de vários: fica escolhido só ele (e o bloco dele).
            // Antes a escolha antiga continuava e o Delete apagava todos.
            if (g.id() != null && project != null && project.clip(g.id()) != null && !e.isShiftDown() && !e.isControlDown()) {
                List<String> only = members(g.id());
                if (selection.size() != only.size() || !selection.containsAll(only)) {
                    selection.clear();
                    selection.addAll(only);
                    onSelection.accept(selection());
                    draw();
                }
            }
            onSeek.accept(xToMs(g.x()));
            return;
        }
        // a soltura vale pela posição exata do mouse ao soltar
        ClipEdit.Op op = dragOp(e.getX(), e.getY(), e.isAltDown());
        String err = ClipEdit.apply(ProjectFile.copy(base), op, audioFollows.getAsBoolean());
        cancelDrag();
        canvas.setCursor(cursorFor(e.getX(), e.getY()));
        if (op == null) return;
        if (err != null) { onDragInfo.accept(t("Não deu: {0}", err)); return; }
        onEdit.accept(op);
    }

    private static boolean isMove(ClipEdit.Kind k) { return k == ClipEdit.Kind.MOVE || k == ClipEdit.Kind.CAP_MOVE; }

    /** Volta a mostrar o projeto original (o arrasto não mudou nada nele). */
    private void cancelDrag() {
        boolean was = base != null;
        if (was) {
            project = base;
            timeline = new Timeline(project);
        }
        base = null;
        baseBlurs = Map.of();
        baseRows = null;
        grab = null;
        dragging = false;
        dragOp = null;
        dragError = null;
        dragTrack = null;
        pending = false;
        snapCache = null;
        lastInfo = null;
        dragBadge = null;
        frames.stop();
        if (was) { buildRows(); draw(); }
    }

    /** Mostra o resultado do arrasto numa cópia do projeto. */
    private void preview(ClipEdit.Op op) {
        dragOp = op;
        Project view = ProjectFile.copy(base);
        dragError = ClipEdit.apply(view, op, audioFollows.getAsBoolean());
        boolean ontoMain = op.kind() == ClipEdit.Kind.MOVE && base.main.id.equals(op.toTrack());
        if (dragError == null && op.kind() == ClipEdit.Kind.MOVE && (ontoMain || grab.track().main)) {
            // a principal muda: os áudios e as janelinhas de desfoque aparecem já no lugar em que vão ficar
            if (audioFollows.getAsBoolean()) com.emgn.newzeditor.model.LinkedAudio.follow(base, view);
            BlurRegion.follow(base, view);
        } else if (dragError == null && isMoveOf(op) && !baseBlurs.isEmpty()) BlurRegion.follow(base, view); // o desfoque já aparece por cima dos trechos de lá
        dragTrack = op.kind() != ClipEdit.Kind.MOVE ? null : op.toTrack() != null ? op.toTrack() : grab.track().id;
        project = dragError == null ? view : base;
        timeline = new Timeline(project);
        buildRows();
        // os tempos (que mudam a cada quadro) vão numa etiqueta junto ao mouse, desenhada na própria timeline;
        // a barra de status só muda quando a mensagem muda de verdade (mudar ela reorganiza a janela toda)
        dragBadge = dragError != null ? t("Não dá: {0}", dragError) : dragText(op);
        draw();
        String info = dragError != null ? t("Não dá: {0}", dragError) : t("Arrastando {0} (com Alt, não gruda)", op.id());
        if (!info.equals(lastInfo)) { lastInfo = info; onDragInfo.accept(info); }
    }

    private boolean isMoveOf(ClipEdit.Op op) {
        return (op.kind() == ClipEdit.Kind.MOVE || op.kind() == ClipEdit.Kind.MOVE_MANY) && op.ids().stream().anyMatch(baseBlurs::containsKey);
    }

    private String dragBadge;
    /** A faixa em que o item arrastado vai cair (fica marcada); null = nenhuma. */
    private String dragTrack;
    String dragTrackForTest() { return dragTrack; }

    /** Quanto um item pode andar (em pixels) para encaixar no espaço livre ao lado, em vez de não caber. */
    static final double FIT_PX = 120;
    private long slackMs() { return Math.round(FIT_PX / pxPerMs); }

    /** Marca a faixa em que o item vai cair; se não couber ali, em vermelho, com o contorno dele onde o mouse está. */
    private void drawDragTarget(GraphicsContext g, double w) {
        if (!dragging || dragTrack == null || grab == null) return;
        for (Row r : rows) {
            if (r.track() == null || !r.track().id.equals(dragTrack)) continue;
            double top = rowTop(r), h = r.h();
            Color a = dragError != null ? theme.error() : theme.accentColor();
            g.setFill(Color.color(a.getRed(), a.getGreen(), a.getBlue(), 0.13));
            g.fillRect(HEAD_W, top, w - HEAD_W, h);
            g.setFill(a);
            g.fillRect(0, top, 4, h);
            g.setStroke(a);
            g.setLineWidth(1.5);
            g.strokeRect(HEAD_W + 1, top + 1, w - HEAD_W - 2, h - 2);
            if (dragError != null) {
                double x0 = Math.max(HEAD_W + 2, msToX(grab.start()) + pendX - grab.x()), x1 = Math.min(w - 2, msToX(grab.end()) + pendX - grab.x());
                if (x1 > x0) {
                    g.setFill(Color.color(a.getRed(), a.getGreen(), a.getBlue(), 0.35));
                    g.fillRoundRect(x0, top + 3, x1 - x0, h - 6, arc(8), arc(8));
                    g.setLineDashes(6, 4);
                    g.strokeRoundRect(x0, top + 3, x1 - x0, h - 6, arc(8), arc(8));
                    g.setLineDashes((double[]) null);
                }
            }
            g.setLineWidth(1);
            return;
        }
    }

    /** Etiqueta com os tempos do arrasto, perto do mouse. */
    private void drawDragBadge(GraphicsContext g, double w, double h) {
        if (dragBadge == null || dragBadge.isEmpty() || !dragging) return;
        g.setFont(theme.bold(12));
        g.setTextBaseline(VPos.CENTER);
        g.setTextAlign(TextAlignment.LEFT);
        double bw = dragBadge.length() * 7.0 + 16, bh = 24;
        double bx = Math.max(HEAD_W + 4, Math.min(w - bw - 4, pendX + 14));
        double by = Math.max(RULER_H + 4, Math.min(h - bh - 4, pendY - bh - 12));
        g.setFill(dragError != null ? theme.error() : Color.color(0, 0, 0, 0.78));
        g.fillRoundRect(bx, by, bw, bh, arc(10), arc(10));
        g.setFill(Color.WHITE);
        g.fillText(dragBadge, bx + 8, by + bh / 2);
    }

    private double pendX, pendY;
    private boolean pendAlt, pending;
    private String lastInfo;
    private List<Long> snapCache;
    private final javafx.animation.AnimationTimer frames = new javafx.animation.AnimationTimer() {
        @Override public void handle(long now) {
            rollAtEdge(now);
            if (scrubMs >= 0) {
                long ms = scrubMs;
                scrubMs = -1;
                onScrub.accept(ms);
            }
            if (!pending || grab == null || base == null) return;
            pending = false;
            preview(dragOp(pendX, pendY, pendAlt));
        }
    };

    private String dragText(ClipEdit.Op op) {
        if (op.kind() == ClipEdit.Kind.MOVE_MANY) {
            Project.Clip c = project.clip(grab.id());
            long s = c == null || c.timelineStartMs == null ? 0 : c.timelineStartMs;
            return n(op.ids().size(), "1 item", "{0} itens juntos") + "  ·  " + Main.fmt(s);
        }
        String id = op.id();
        for (Project.Caption cap : project.captions)
            if (cap.id.equals(id)) return Main.fmt(timeline.captionStartMs(cap)) + " → " + Main.fmt(timeline.captionEndMs(cap));
        Project.Clip c = project.clip(id);
        if (c == null) return "";
        long s = timeline.clipStartMs(id);
        return Main.fmt(s) + " → " + Main.fmt(s + c.durationMs()) + "  ·  " + Main.fmt(c.durationMs());
    }

    /** A edição que o arrasto até (x, y) representa, calculada sobre o projeto original. */
    private ClipEdit.Op dragOp(double x, double y, boolean noSnap) {
        Grab g = grab;
        long delta = Math.round((x - g.x()) / pxPerMs);
        switch (g.kind()) {
            case MOVE -> {
                if (movesTogether(g)) {
                    if (!noSnap) delta = snapBoth(g.start() + delta, g.end() + delta, g.id()) - g.start();
                    return ClipEdit.Op.moveMany(selection, delta);
                }
                Project.Track to = targetTrack(g, y);
                // o desfoque fica sempre por cima do vídeo: mais para baixo, ele continua na faixa dele
                if (baseBlurs.containsKey(g.id()) && to != null && (to == BOTTOM || to.main || base.isBelowMain(to))) to = g.track();
                if (to != null && to.main) {
                    // nova posição na principal: quantos outros trechos têm o meio antes do mouse
                    Timeline tl = new Timeline(base);
                    double m = xToMsRaw(x);
                    int idx = 0;
                    for (int i = 0; i < base.clips.size(); i++) {
                        Project.Clip o = base.clips.get(i);
                        if (o.id.equals(g.id())) continue;
                        if (m > tl.clipStartMs(i) + o.durationMs() / 2.0) idx++;
                    }
                    return g.track().main ? ClipEdit.Op.reorder(g.id(), idx) : ClipEdit.Op.toMain(g.id(), to.id, idx);
                }
                if (!noSnap) delta = snapBoth(g.start() + delta, g.end() + delta, g.id()) - g.start();
                return ClipEdit.Op.move(g.id(), Math.max(-g.start(), delta), to == null ? ClipEdit.NEW_TRACK : to == BOTTOM ? ClipEdit.NEW_TRACK_BELOW : to.id, slackMs());
            }
            case TRIM_IN -> {
                // na principal o começo fica parado na timeline (o resto encosta): não gruda
                if (!noSnap && !g.track().main) delta = snap(g.start() + delta, g.id()) - g.start();
                return ClipEdit.Op.of(g.kind(), g.id(), delta);
            }
            case CAP_MOVE -> {
                if (!noSnap) delta = snapBoth(g.start() + delta, g.end() + delta, g.id()) - g.start();
                return ClipEdit.Op.of(g.kind(), g.id(), Math.max(-g.start(), delta));
            }
            case CAP_IN -> {
                if (!noSnap) delta = snap(g.start() + delta, g.id()) - g.start();
                return ClipEdit.Op.of(g.kind(), g.id(), delta);
            }
            default -> { // TRIM_OUT e CAP_OUT
                if (!noSnap) delta = snap(g.end() + delta, g.id()) - g.end();
                return ClipEdit.Op.of(g.kind(), g.id(), delta);
            }
        }
    }

    /** Marca de "faixa nova embaixo de todas" (targetTrack). */
    private static final Project.Track BOTTOM = new Project.Track();

    /**
     * Faixa onde o trecho cai: a que está debaixo do mouse (nas linhas de antes do arrasto, para nada pular durante o arrasto).
     * null = faixa nova em cima de todas (da linha das legendas para cima); BOTTOM = faixa nova embaixo de todas. Entre as
     * faixas que existem nunca nasce uma nova, e no vãozinho entre duas vale a mais perto.
     */
    private Project.Track targetTrack(Grab g, double y) {
        Project.TrackKind kind = project.kindOf(project.clip(g.id()) != null ? project.clip(g.id()) : g.track().clips.get(0));
        List<Row> rs = baseRows != null ? baseRows : rows;
        if (y < RULER_H) return null;
        Row first = null, last = null, hit = null;
        double best = Double.MAX_VALUE;
        for (Row r : rs) {
            if (r.track() == null) continue;
            if (first == null) first = r;
            last = r;
            double t = rowTop(r), away = y < t ? t - y : y >= t + r.h() ? y - t - r.h() : 0;
            if (away < best) { best = away; hit = r; }
        }
        if (hit == null) return g.track();
        if (y < rowTop(first)) return null;               // legendas, "+ Adicionar texto" ou mais alto: faixa nova em cima
        if (y >= rowTop(last) + last.h()) return BOTTOM;  // abaixo de tudo: faixa nova embaixo
        if (!hit.track().main || kind == Project.TrackKind.VIDEO) return hit.track(); // faixas livres
        // texto e som não entram na principal: vale a faixa vizinha do lado em que o mouse está
        List<Project.Track> all = base != null ? base.tracks : project.tracks;
        int m = all.indexOf(base != null ? base.main : project.main);
        Project.Track up = m + 1 < all.size() ? all.get(m + 1) : null, down = m > 0 ? all.get(m - 1) : null;
        boolean upper = y < rowTop(hit) + hit.h() / 2;
        Project.Track side = upper ? (up != null ? up : down) : (down != null ? down : up);
        return side != null ? side : g.track();
    }

    /** Pontos onde o arrasto gruda: começo, cursor, bordas dos outros trechos e legendas. */
    private List<Long> snapPoints(String except) {
        if (snapCache != null) return snapCache; // calculado uma vez por arrasto
        List<Long> pts = new ArrayList<>();
        Project base = this.base != null ? this.base : project; // soltando da biblioteca: o projeto atual
        pts.add(0L);
        pts.add(positionMs);
        Timeline tl = new Timeline(base);
        for (Project.Track t : base.tracks)
            for (int i = 0; i < t.clips.size(); i++) {
                Project.Clip c = t.clips.get(i);
                if (c.id.equals(except) || (dragging && selection.size() > 1 && selection.contains(c.id)) || except != null && baseBlurs.getOrDefault(except, List.of()).contains(c)) continue;
                long s = t.main ? tl.clipStartMs(i) : (c.timelineStartMs == null ? 0 : c.timelineStartMs);
                pts.add(s);
                pts.add(s + c.durationMs());
            }
        for (Project.Caption c : base.captions) {
            if (c.id.equals(except)) continue;
            long s = tl.captionStartMs(c);
            if (s >= 0) { pts.add(s); pts.add(tl.captionEndMs(c)); }
        }
        snapCache = pts;
        return pts;
    }

    private long snap(long ms, String except) {
        long best = ms;
        double bestD = 8 / pxPerMs;
        for (long p : snapPoints(except)) { double d = Math.abs(p - ms); if (d < bestD) { bestD = d; best = p; } }
        return best;
    }

    /** Gruda o começo ou o fim (o que estiver mais perto); devolve o novo começo. */
    private long snapBoth(long start, long end, String except) {
        long s = snap(start, except), e = snap(end, except);
        long ds = Math.abs(s - start), de = Math.abs(e - end);
        if (s != start && (e == end || ds <= de)) return s;
        if (e != end) return start + (e - end);
        return start;
    }

    /** O que está sob o mouse para arrastar: meio ou borda de um trecho ou legenda. */
    private Grab hitAt(double x, double y) {
        if (x < HEAD_W || y < RULER_H) return null;
        Row r = rowAt(y);
        if (r == null) return null;
        if (r.track() == null) {
            Grab found = null;
            for (Project.Caption c : project.captions) {
                long s = timeline.captionStartMs(c), e = timeline.captionEndMs(c);
                if (s < 0) continue;
                ClipEdit.Kind k = part(x, msToX(s), msToX(e), ClipEdit.Kind.CAP_MOVE, ClipEdit.Kind.CAP_IN, ClipEdit.Kind.CAP_OUT);
                if (k != null) found = new Grab(k, c.id, null, x, y, s, e); // a última vence, como no desenho
            }
            return found;
        }
        Project.Track t = r.track();
        for (int i = 0; i < t.clips.size(); i++) {
            Project.Clip c = t.clips.get(i);
            long s = clipStart(t, i), e = s + c.durationMs();
            List<Project.Clip> run = blur(c.id);
            if (run.size() > 1) { // as bordas são as do desfoque inteiro, não as dos cortes
                if (run.get(0) != c) continue;
                e = run.get(run.size() - 1).timelineStartMs + run.get(run.size() - 1).durationMs();
            }
            ClipEdit.Kind k = part(x, msToX(s), msToX(e), ClipEdit.Kind.MOVE, ClipEdit.Kind.TRIM_IN, ClipEdit.Kind.TRIM_OUT);
            if (k != null) return new Grab(k, c.id, t, x, y, s, e);
        }
        return null;
    }

    private static ClipEdit.Kind part(double x, double x0, double x1, ClipEdit.Kind body, ClipEdit.Kind in, ClipEdit.Kind out) {
        if (x1 - x0 < MIN_GRAB) {
            // item fininho: pega numa área de MIN_GRAB px em volta dele, só para mover
            double mid = (x0 + x1) / 2;
            return Math.abs(x - mid) <= MIN_GRAB / 2 ? body : null;
        }
        if (x < x0 || x > x1) return null;
        double edge = Math.min(EDGE, (x1 - x0) / 4);
        if (x - x0 < edge) return in;
        if (x1 - x < edge) return out;
        return body;
    }

    private Cursor cursorFor(double x, double y) {
        if (dragging) return canvas.getCursor();
        if (y < RULER_H && markerAt(x, y) != null) return Cursor.HAND;
        if (onLabel(addTextRect(), x, y) || onLabel(addAudioRect(), x, y)) return Cursor.HAND;
        if (selectMode && y >= RULER_H && x >= HEAD_W) {
            Row r = timeline == null ? null : rowAt(y);
            String hit = r == null || r.track() == null ? null : clipAt(r.track(), Math.max(0, Math.round(xToMsRaw(x))));
            return hit != null && selection.contains(hit) ? Cursor.OPEN_HAND : Cursor.CROSSHAIR;
        }
        Grab g = timeline == null ? null : hitAt(x, y);
        if (g == null || (g.track() != null && g.track().locked)) return Cursor.DEFAULT;
        return isMove(g.kind()) ? Cursor.OPEN_HAND : Cursor.H_RESIZE;
    }

    // ---------------------------------------------------------------- para o autoteste

    /** x na timeline de um instante. */
    double xOf(long ms) { return msToX(ms); }

    /** Meio vertical da faixa (null = linha das legendas). */
    double yOf(String trackId) {
        for (Row r : rows)
            if ((trackId == null && r.track() == null) || (r.track() != null && r.track().id.equals(trackId))) return rowTop(r) + r.h() / 2;
        return -1;
    }

    /** Arrasta com os mesmos eventos que o mouse manda, em alguns passos. */
    void dragForTest(double x0, double y0, double x1, double y1, boolean alt) {
        pressDragForTest(x0, y0, x1, y1, alt);
        releaseForTest(x1, y1, alt);
    }

    /** Para o autoteste: a cor de um ponto da timeline, e onde acaba o último desfoque desta faixa na tela. */
    Color colorForTest(double x, double y) {
        javafx.scene.SnapshotParameters sp = new javafx.scene.SnapshotParameters();
        sp.setViewport(new javafx.geometry.Rectangle2D(canvas.getLayoutX() + x, canvas.getLayoutY() + y, 1, 1));
        return canvas.snapshot(sp, null).getPixelReader().getColor(0, 0);
    }
    double blurEndXForTest(String trackId) {
        double x = -1;
        for (Project.Clip c : project.track(trackId).clips) if (blurs.containsKey(c.id)) x = Math.max(x, msToX(c.timelineStartMs + c.durationMs()));
        return x;
    }

    /** Aperta e arrasta, sem soltar. */
    void pressDragForTest(double x0, double y0, double x1, double y1, boolean alt) {
        fire(MouseEvent.MOUSE_PRESSED, x0, y0, alt);
        for (int i = 1; i <= 6; i++) fire(MouseEvent.MOUSE_DRAGGED, x0 + (x1 - x0) * i / 6, y0 + (y1 - y0) * i / 6, alt);
    }

    void releaseForTest(double x, double y, boolean alt) { fire(MouseEvent.MOUSE_RELEASED, x, y, alt); }
    void pressForTest(double x, double y, boolean alt) { fire(MouseEvent.MOUSE_PRESSED, x, y, alt); }
    void moveForTest(double x, double y, boolean alt) { fire(MouseEvent.MOUSE_DRAGGED, x, y, alt); }

    /** Para o autoteste: segura a agulha arrastada em x (o mouse parado); {@link #dropCursorForTest} solta. */
    void holdCursorForTest(double from, double x) {
        fire(MouseEvent.MOUSE_PRESSED, from, RULER_H / 2, false);
        fire(MouseEvent.MOUSE_DRAGGED, x, RULER_H / 2, false);
    }
    void dropCursorForTest(double x) { fire(MouseEvent.MOUSE_RELEASED, x, RULER_H / 2, false); }
    double scrollForTest() { return scrollMs; }
    double rightEdgeForTest() { return canvas.getWidth() - RIGHT; }
    double rowHeightForTest(String track) { return rows.stream().filter(r -> r.track() != null && r.track().id.equals(track)).mapToDouble(Row::h).findFirst().orElse(0); }
    double cursorXForTest() { return msToX(positionMs); }

    /**
     * Mede o arrastar da agulha na régua como um mouse rápido: 8 eventos por quadro da tela.
     * Devolve ms por quadro (todos os eventos + o quadro) e a posição da agulha depois de soltar em x1.
     */
    double[] benchScrubForTest(double x0, double x1, int frameCount) {
        double y = RULER_H / 2.0;
        fire(MouseEvent.MOUSE_PRESSED, x0, y, false);
        // os primeiros quadros aquecem (JIT, cache das miniaturas) e não entram na conta
        int warm = 10;
        double[] ms = new double[frameCount];
        for (int f = 1 - warm; f <= frameCount; f++) {
            long t0 = System.nanoTime();
            for (int k = 1; k <= 8; k++) {
                double x = x0 + (x1 - x0) * (Math.max(0, f - 1) * 8 + k) / (frameCount * 8.0);
                fire(MouseEvent.MOUSE_DRAGGED, x, y, false);
            }
            frames.handle(0);
            if (f >= 1) ms[f - 1] = (System.nanoTime() - t0) / 1e6;
        }
        fire(MouseEvent.MOUSE_RELEASED, x1, y, false);
        // mediana: um engasgo do Windows ou do coletor de lixo num quadro não muda o resultado
        double mean = java.util.Arrays.stream(ms).average().orElse(0);
        double[] sorted = ms.clone();
        java.util.Arrays.sort(sorted);
        double median = sorted[sorted.length / 2], max = sorted[sorted.length - 1];
        return new double[]{median, positionMs, mean, max};
    }

    /**
     * Mede o arrasto: aperta em (x0, y), passa por {@code steps} posições até x1 e mede, em ms por passo,
     * o quadro do arrasto (cópia + regra + desenho) e o "layout" da janela que vem depois. Cancela no fim.
     */
    double[] benchDragForTest(double x0, double x1, double y, int steps) {
        fire(MouseEvent.MOUSE_PRESSED, x0, y, true);
        fire(MouseEvent.MOUSE_DRAGGED, x0 + DRAG_START_PX * 2, y, true);
        double[] frame = new double[steps], layout = new double[steps], render = new double[steps];
        javafx.scene.image.WritableImage shot = null, pulse = null;
        javafx.scene.SnapshotParameters onePixel = new javafx.scene.SnapshotParameters();
        onePixel.setViewport(new javafx.geometry.Rectangle2D(0, 0, 1, 1));
        for (int i = 1; i <= steps; i++) {
            double x = x0 + (x1 - x0) * i / steps;
            fire(MouseEvent.MOUSE_DRAGGED, x, y, true);
            long t0 = System.nanoTime();
            frames.handle(0);
            long t1 = System.nanoTime();
            // o mesmo passo de um quadro de verdade (estilo e layout só do que mudou): o print de 1 ponto faz isso antes de pintar.
            // root.applyCss() refaria o estilo da janela inteira, o que o programa nunca faz arrastando.
            pulse = canvas.snapshot(onePixel, pulse);
            long t2 = System.nanoTime();
            shot = canvas.snapshot(null, shot); // pinta de verdade os comandos do quadro (placa de vídeo)
            long t3 = System.nanoTime();
            frame[i - 1] = (t1 - t0) / 1e6;
            layout[i - 1] = (t2 - t1) / 1e6;
            render[i - 1] = (t3 - t2) / 1e6;
        }
        cancelDrag();
        // base de comparação: o mesmo "print" de uma tela vazia do mesmo tamanho (custo de ler a imagem de volta)
        Canvas empty = new Canvas(canvas.getWidth(), canvas.getHeight());
        javafx.scene.image.WritableImage e = null;
        double[] base = new double[steps];
        for (int i = 0; i < steps; i++) {
            long t0 = System.nanoTime();
            empty.getGraphicsContext2D().fillRect(0, 0, 10, 10);
            e = empty.snapshot(null, e);
            base[i] = (System.nanoTime() - t0) / 1e6;
        }
        // medianas: um engasgo do Windows ou do coletor de lixo num passo não muda o resultado
        double baseline = median(base);
        return new double[]{median(frame), median(layout), Math.max(0, median(render) - baseline), baseline};
    }

    private static double median(double[] v) {
        double[] s = v.clone();
        java.util.Arrays.sort(s);
        return s[s.length / 2];
    }

    private void fire(javafx.event.EventType<MouseEvent> type, double x, double y, boolean alt) { fire(type, x, y, false, false, alt, 1); }

    /** Para o autoteste: a roda do mouse em cima da timeline (notches > 0 = para a frente), com ou sem Ctrl. */
    void wheelForTest(double x, int notches, boolean ctrl) {
        javafx.geometry.Point2D sc = canvas.localToScene(x, RULER_H + 10);
        for (int i = 0; i < Math.abs(notches); i++)
            Event.fireEvent(canvas, new javafx.scene.input.ScrollEvent(javafx.scene.input.ScrollEvent.SCROLL, sc.getX(), sc.getY(), 0, 0, false, ctrl, false, false, true, false,
                    0, notches > 0 ? 40 : -40, 0, 0, javafx.scene.input.ScrollEvent.HorizontalTextScrollUnits.NONE, 0,
                    javafx.scene.input.ScrollEvent.VerticalTextScrollUnits.NONE, 0, 0, new PickResult(canvas, sc.getX(), sc.getY())));
    }
    double fitPxForTest() { return fitPx(); }

    javafx.scene.control.ScrollBar vbarForTest() { return vbar; }
    double scrollYForTest() { return scrollY; }

    /** Clique (apertar e soltar), com Shift, Ctrl e quantos cliques. */
    void clickForTest(double x, double y, boolean shift, boolean ctrl, int clicks) {
        fire(MouseEvent.MOUSE_PRESSED, x, y, shift, ctrl, false, clicks);
        fire(MouseEvent.MOUSE_RELEASED, x, y, shift, ctrl, false, clicks);
    }

    /** Arrastar no vazio sem tecla: caixa de seleção. */
    void boxForTest(double x0, double y0, double x1, double y1) {
        fire(MouseEvent.MOUSE_PRESSED, x0, y0, false, false, false, 1);
        for (int i = 1; i <= 6; i++) fire(MouseEvent.MOUSE_DRAGGED, x0 + (x1 - x0) * i / 6, y0 + (y1 - y0) * i / 6, false, false, false, 1);
        fire(MouseEvent.MOUSE_RELEASED, x1, y1, false, false, false, 1);
    }

    /** Shift + arrastar no vazio: caixa de seleção. */
    void shiftBoxForTest(double x0, double y0, double x1, double y1) {
        fire(MouseEvent.MOUSE_PRESSED, x0, y0, true, false, false, 1);
        for (int i = 1; i <= 6; i++) fire(MouseEvent.MOUSE_DRAGGED, x0 + (x1 - x0) * i / 6, y0 + (y1 - y0) * i / 6, true, false, false, 1);
        fire(MouseEvent.MOUSE_RELEASED, x1, y1, true, false, false, 1);
    }

    private void fire(javafx.event.EventType<MouseEvent> type, double x, double y, boolean shift, boolean ctrl, boolean alt, int clicks) {
        // coordenadas da cena (a PickResult e o evento sem origem esperam a cena); o JavaFX converte para o canvas
        javafx.geometry.Point2D sp = canvas.localToScreen(x, y), sc = canvas.localToScene(x, y);
        double sx = sp == null ? x : sp.getX(), sy = sp == null ? y : sp.getY();
        MouseEvent ev = new MouseEvent(type, sc.getX(), sc.getY(), sx, sy, MouseButton.PRIMARY, clicks,
                shift, ctrl, alt, false, type != MouseEvent.MOUSE_RELEASED, false, false, true, false, false,
                new PickResult(canvas, sc.getX(), sc.getY()));
        Event.fireEvent(canvas, ev);
    }

    private String clipAt(Project.Track t, long ms) {
        for (int i = 0; i < t.clips.size(); i++) {
            long s = clipStart(t, i);
            if (ms >= s && ms < s + t.clips.get(i).durationMs()) return t.clips.get(i).id;
        }
        // item fininho na tela: vale uma área de MIN_GRAB px em volta do meio dele (igual a hitAt)
        for (int i = 0; i < t.clips.size(); i++) {
            long d = t.clips.get(i).durationMs();
            if (d * pxPerMs >= MIN_GRAB) continue;
            double mid = clipStart(t, i) + d / 2.0;
            if (Math.abs(ms - mid) * pxPerMs <= MIN_GRAB / 2) return t.clips.get(i).id;
        }
        return null;
    }

    private String captionAt(long ms) {
        String found = null;
        for (Project.Caption c : project.captions) {
            long s = timeline.captionStartMs(c), e = timeline.captionEndMs(c);
            if (s >= 0 && ms >= s && ms < e) found = c.id;
        }
        return found;
    }

    /** Botões do cabeçalho, da direita para a esquerda: S, M, cadeado e (vídeo) olho. */
    private List<String> buttons(Project.Track t) {
        return List.of("solo", "mudo", "travada", "escondida"); // faixas livres: todas têm os mesmos botões
    }

    private double buttonX(int i) { return HEAD_W - 10 - (i + 1) * (BTN + 3); }

    /** Faixa baixa (texto, som): botões no meio da altura; faixa alta: embaixo. */
    private static double buttonY(double top, double h) { return h < 46 ? top + Math.round((h - BTN) / 2) : top + h - BTN - 6; }

    private String headerButtonAt(Row r, double x, double y) {
        double by = buttonY(rowTop(r), r.h());
        if (y < by || y > by + BTN) return null;
        List<String> b = buttons(r.track());
        for (int i = 0; i < b.size(); i++) { double bx = buttonX(i); if (x >= bx && x <= bx + BTN) return b.get(i); }
        return null;
    }

    // ---------------------------------------------------------------- desenho

    /** Tempo gasto desenhando a timeline (para o teste de desempenho). */
    long drawNsForTest, drawsForTest;

    private void draw() {
        preparingForTest = 0;
        long t0 = System.nanoTime();
        openGap();
        try { drawAll(); } finally { gapAt = Double.MAX_VALUE; gapH = 0; drawNsForTest += System.nanoTime() - t0; drawsForTest++; }
    }

    private void drawAll() {
        GraphicsContext g = canvas.getGraphicsContext2D();
        double w = canvas.getWidth(), h = canvas.getHeight();
        if (w <= 0 || h <= 0) return;
        g.setFill(theme == null ? Color.BLACK : theme.background());
        g.fillRect(0, 0, w, h);
        if (theme == null || timeline == null) return;

        // Sem recortes (clip) em lugar nenhum: no JavaFX cada desenho dentro de um recorte é muito mais lento
        // (era o que deixava o arrasto atrás do mouse). Em vez disso, a ordem cobre o que passa da borda:
        // faixa → cabeçalho da faixa por cima → régua por cima de tudo (rolagem vertical).
        for (Row r : rows) {
            double top = rowTop(r);
            if (top > h || top + r.h() < RULER_H) continue;
            if (r.track() == null) drawCaptionRow(g, top, r.h(), w);
            else drawTrack(g, r.track(), top, r.h(), w);
        }
        drawDragTarget(g, w);

        drawAddAudio(g);
        drawAddText(g);
        drawRuler(g, w);
        drawPastEnd(g, w, h);
        drawMarkers(g, w, h);

        // mais faixas do que cabem: barrinha à direita (role com a roda do mouse)
        double view = rowsViewHeight(), content = contentHeight();
        if (content > view + 1) {
            vbarSync = true;
            vbar.resizeRelocate(w - VBAR_W - 1, RULER_H, VBAR_W, view);
            vbar.setMin(0);
            vbar.setMax(content - view);
            vbar.setVisibleAmount(view * (content - view) / content);
            vbar.setUnitIncrement(30);
            vbar.setBlockIncrement(view * 0.8);
            vbar.setValue(scrollY);
            vbarSync = false;
        }
        vbar.setVisible(content > view + 1);

        cursorDrawnX = Double.NaN; // a camada da agulha é limpa inteira
        drawCursor();
        if (boxing) {
            Color a = theme.accentColor();
            double bx = Math.min(boxX0, boxX1), by = Math.min(boxY0, boxY1);
            g.setFill(Color.color(a.getRed(), a.getGreen(), a.getBlue(), 0.18));
            g.fillRect(bx, by, Math.abs(boxX1 - boxX0), Math.abs(boxY1 - boxY0));
            g.setStroke(a);
            g.strokeRect(bx, by, Math.abs(boxX1 - boxX0), Math.abs(boxY1 - boxY0));
        }
        drawDropHint(g, w, h);
        drawDragBadge(g, w, h);
    }

    /** Depois do fim do vídeo é só espaço para enxergar (e soltar mais coisa): fica apagado, com uma linha onde o vídeo acaba. */
    private void drawPastEnd(GraphicsContext g, double w, double h) {
        double x = msToX(timeline.totalMs());
        if (fit || timeline.totalMs() <= 0 || x >= w) return;
        double from = Math.max(HEAD_W, x);
        Color back = theme.background();
        g.setFill(Color.color(back.getRed(), back.getGreen(), back.getBlue(), 0.6));
        g.fillRect(from, 0, w - from, h);
        if (x < HEAD_W) return;
        g.setStroke(theme.ruler());
        g.setLineWidth(1);
        g.strokeLine(Math.round(x) + 0.5, RULER_H - 8, Math.round(x) + 0.5, h);
    }

    /** Só a agulha, na camada de cima: apaga a faixinha onde ela estava e desenha no lugar novo. */
    private void drawCursor() {
        GraphicsContext g = cursorLayer.getGraphicsContext2D();
        double w = cursorLayer.getWidth(), h = cursorLayer.getHeight();
        if (Double.isNaN(cursorDrawnX)) g.clearRect(0, 0, w, h);
        else g.clearRect(cursorDrawnX - 16, 0, 32, h); // cabe a claquete, com o braço aberto
        cursorDrawnX = Double.NaN;
        if (theme == null || timeline == null) return;
        double px = msToX(positionMs);
        if (px < HEAD_W - 1 || px > w) return;
        g.setStroke(theme.playhead());
        g.setLineWidth(2);
        if (film()) {
            g.strokeLine(px, RULER_H, px, h);
            drawClapper(g, px);
        } else {
            g.strokeLine(px, 2, px, h);
            g.setFill(theme.playhead());
            g.fillPolygon(new double[]{px - 6, px + 6, px}, new double[]{2, 2, 10}, 3);
        }
        g.setLineWidth(1);
        cursorDrawnX = px;
    }

    // ---------------------------------------------------------------- marcadores (pedidos para a IA)

    static final double FLAG_W = 20, FLAG_H = 15;

    private long markerShownMs(Project.Marker m) { return m.id.equals(markerGrab) && markerDragging ? markerDragMs : m.atMs; }

    /** Bandeirinha de marcador no ponto (x, y) da régua, ou null. A de cima (desenhada por último) ganha. */
    private String markerAt(double x, double y) {
        if (project == null || y < 2 || y > 3 + FLAG_H + 2) return null;
        String hit = null;
        for (Project.Marker m : project.markers) {
            double mx = msToX(markerShownMs(m));
            if (mx >= HEAD_W - 1 && x >= mx - 2 && x <= mx + FLAG_W + 1) hit = m.id;
        }
        return hit;
    }

    /** Pendente: laranja; feito: verde. */
    /** Cor da bandeirinha: azul = anotação sua, laranja = pedido para a IA, verde = pedido feito. */
    static String markerHex(Project.Marker m) { return m.personal ? "#58a6ff" : m.done ? "#3fb950" : "#f5a524"; }

    static Color markerColor(Project.Marker m) { return Color.web(markerHex(m)); }

    private void drawMarkers(GraphicsContext g, double w, double h) {
        if (project == null || project.markers.isEmpty()) return;
        g.setFont(theme.bold(10));
        g.setTextAlign(TextAlignment.CENTER);
        g.setTextBaseline(VPos.CENTER);
        for (int i = 0; i < project.markers.size(); i++) {
            Project.Marker m = project.markers.get(i);
            long at = markerShownMs(m);
            double x = msToX(at);
            Color c = markerColor(m);
            if (m.durationMs != null) {
                // marcador de trecho: faixa colorida na régua e sombra leve sobre as faixas
                double x0 = Math.max(HEAD_W, x), x1 = Math.min(w, msToX(at + m.durationMs));
                if (x1 > x0) {
                    g.setFill(Color.color(c.getRed(), c.getGreen(), c.getBlue(), 0.10));
                    g.fillRect(x0, RULER_H, x1 - x0, h - RULER_H);
                    g.setFill(Color.color(c.getRed(), c.getGreen(), c.getBlue(), 0.85));
                    g.fillRect(x0, RULER_H - 4, x1 - x0, 4);
                }
            }
            if (x < HEAD_W - 1 || x > w) continue;
            g.setStroke(Color.color(c.getRed(), c.getGreen(), c.getBlue(), 0.7));
            g.setLineWidth(1.5);
            g.setLineDashes(4, 3);
            g.strokeLine(x + 0.75, RULER_H, x + 0.75, h);
            g.setLineDashes((double[]) null);
            g.setFill(c);
            g.fillRect(x, 3, 2, RULER_H - 3); // mastro
            g.fillRoundRect(x, 3, FLAG_W, FLAG_H, arc(5), arc(5));
            if (m.id.equals(selectedMarker)) {
                g.setStroke(Color.WHITE);
                g.setLineWidth(1.5);
                g.strokeRoundRect(x, 3, FLAG_W, FLAG_H, arc(5), arc(5));
            }
            g.setFill(Color.web("#14161a"));
            g.fillText(String.valueOf(i + 1), x + FLAG_W / 2 + 1, 3 + FLAG_H / 2);
        }
        g.setLineWidth(1);
        g.setTextAlign(TextAlignment.LEFT);
        g.setTextBaseline(VPos.TOP);
    }

    /** Para o autoteste: x da bandeirinha do marcador na tela (-1 se fora). */
    double markerXForTest(String id) {
        Project.Marker m = project == null ? null : project.marker(id);
        return m == null ? -1 : msToX(m.atMs);
    }

    /** Para o autoteste: arrasta a bandeirinha de x0 para x1 na régua. */
    void dragMarkerForTest(double x0, double x1) {
        double y = 3 + FLAG_H / 2;
        fire(MouseEvent.MOUSE_PRESSED, x0 + FLAG_W / 2, y, false);
        for (int i = 1; i <= 6; i++) fire(MouseEvent.MOUSE_DRAGGED, x0 + FLAG_W / 2 + (x1 - x0) * i / 6, y, false);
        fire(MouseEvent.MOUSE_RELEASED, x1 + FLAG_W / 2, y, false);
    }

    private Color headerBg() { return theme.headerBg(); }
    private Color laneBg() { return theme.laneBg(); }

    private void drawRuler(GraphicsContext g, double w) {
        g.setFill(headerBg());
        g.fillRect(0, 0, w, RULER_H);
        g.setFont(theme.font(11));
        g.setTextAlign(TextAlignment.LEFT);
        long step = niceStep(pxPerMs);
        long first = (long) Math.floor(scrollMs / step) * step;
        g.setStroke(theme.rulerTick());
        g.setFill(theme.ruler());
        g.setTextBaseline(VPos.TOP);
        for (long t = first; t <= scrollMs + visibleMs() + step; t += step) {
            double x = msToX(t);
            g.strokeLine(x, RULER_H - 8, x, RULER_H);
            double half = msToX(t + step / 2.0);
            g.strokeLine(half, RULER_H - 4, half, RULER_H);
            g.fillText(Main.fmt(t), x + 3, 3);
        }
        // canto da esquerda por cima do que passou da borda
        g.setFill(headerBg());
        g.fillRect(0, 0, HEAD_W, RULER_H);
        g.setTextBaseline(VPos.CENTER);
        g.setFill(theme.ruler());
        g.fillText(fit ? t("tudo") : zoomText(pxPerMs / fitPx()), 12, RULER_H / 2);
        g.setStroke(theme.rulerTick());
        g.strokeLine(0, RULER_H - 0.5, w, RULER_H - 0.5);
    }

    private void drawHeader(GraphicsContext g, String title, String tag, double top, double hgt, boolean selected) {
        g.setFill(headerBg());
        g.fillRect(0, top, HEAD_W - 2, hgt);
        if (selected) {
            g.setFill(film() ? theme.outline() : theme.accentColor());
            g.fillRect(0, top, 3, hgt);
        }
        g.setTextBaseline(VPos.TOP);
        g.setTextAlign(TextAlignment.LEFT);
        g.setFont(theme.bold(11));
        g.setFill(theme.ruler());
        g.fillText(tag, 10, top + 6);
        g.setFont(theme.font(12));
        g.setFill(theme.clipText());
        double tx = tag.isEmpty() ? 10 : 10 + tag.length() * 8 + 6;
        // faixa baixa: os botões ficam na mesma linha do nome, então o nome para antes deles
        double end = hgt < 46 && !tag.equals("T") ? buttonX(3) - 1 : HEAD_W - 8;
        fitText(g, title, tx, top + (hgt < 46 ? Math.round((hgt - 14) / 2) : 5), end - tx, 12);
    }

    /** Texto cortado com "…" para caber em maxW (conta aproximada pela letra média; sem recorte, que é lento). */
    private static void fitText(GraphicsContext g, String s, double x, double y, double maxW, double size) {
        if (maxW < size) return;
        double cw = size * 0.58;
        int fits = (int) (maxW / cw);
        if (s.length() > fits) s = fits <= 1 ? "" : s.substring(0, fits - 1) + "…";
        if (!s.isEmpty()) g.fillText(s, x, y);
    }

    private void drawCaptionRow(GraphicsContext g, double top, double hgt, double w) {
        g.setFill(laneBg());
        g.fillRect(HEAD_W, top, w - HEAD_W, hgt);
        g.setFont(theme.font(11));
        g.setTextBaseline(VPos.TOP);
        for (Project.Caption c : project.captions) {
            long s = timeline.captionStartMs(c), e = timeline.captionEndMs(c);
            if (s < 0) continue;
            double x0 = msToX(s), x1 = msToX(e);
            if (x1 < HEAD_W || x0 > w) continue;
            g.setFill(problemIds.contains(c.id) ? theme.error() : theme.caption());
            g.fillRoundRect(x0, top + 2, Math.max(2, x1 - x0), hgt - 4, arc(12), arc(12));
            if (film()) {
                g.setFill(theme.ruler());
                g.fillRect(x0, top + hgt - 4, Math.max(2, x1 - x0), 2);
            }
            if (c.id.equals(selectedCaption)) {
                g.setStroke(theme.outline());
                g.setLineWidth(2);
                g.strokeRoundRect(x0, top + 2, Math.max(2, x1 - x0), hgt - 4, arc(12), arc(12));
                g.setLineWidth(1);
            }
            g.setFill(theme.captionText());
            fitText(g, c.text.replace('\n', ' '), x0 + 5, top + 6, x1 - x0 - 8, 11);
            drawFlash(g, c.id, x0, top + 2, Math.max(2, x1 - x0), hgt - 4, arc(12));
        }
        drawHeader(g, t("Legendas"), "T", top, hgt, false);
    }

    String trackTitle(Project.Track t) {
        if (t.label != null && !t.label.isBlank()) return t.label;
        if (t.main) return t("Vídeo principal");
        // faixas livres não têm tipo nem nome: só o número, de cima para baixo
        int n = 0;
        for (int i = project.tracks.size() - 1; i >= 0; i--) {
            Project.Track o = project.tracks.get(i);
            if (o.main) continue;
            n++;
            if (o == t) break;
        }
        return t("Faixa {0}", n);
    }

    private void drawTrack(GraphicsContext g, Project.Track t, double top, double hgt, double w) {
        boolean silent = t.muted || (!solo.isEmpty() && !solo.contains(t.id));
        boolean dim = t.hidden || (project.isAudioOnly(t) && silent);
        g.setFill(laneBg());
        g.fillRect(HEAD_W, top, w - HEAD_W, hgt);
        if (dim) g.setGlobalAlpha(0.45);
        // soltando um vídeo na principal: os trechos depois dele já aparecem empurrados (e, no fim da tela, os de antes recuam)
        boolean open = t.main && drop != null && drop.main();
        double push = open ? Math.max(6, dropLen * pxPerMs) : 0;
        double back = open ? Math.max(0, msToX(drop.startMs()) + Math.min(push, 160) - (w - RIGHT)) : 0;
        double in = inset(t);
        boolean film = film() && t.main && timeline.mainTotalMs() > 0;
        if (film) drawFilm(g, msToX(0) - back, msToX(timeline.mainTotalMs()) + push - back, top, hgt, w);
        for (int i = 0; i < t.clips.size(); i++) {
            Project.Clip c = t.clips.get(i);
            long s = clipStart(t, i);
            double move = open ? (i >= drop.mainIndex() ? push : 0) - back : 0;
            double x0 = msToX(s) + move, x1 = msToX(s + c.durationMs()) + move;
            List<Project.Clip> blur = blur(c.id);
            if (blur.size() > 1) { // uma faixa só, do começo ao fim do desfoque
                if (blur.get(0) != c) continue;
                x1 = msToX(blur.get(blur.size() - 1).timelineStartMs + blur.get(blur.size() - 1).durationMs());
            }
            if (x1 < HEAD_W || x0 > w) continue;
            if (blur.isEmpty() || problemIds.contains(c.id)) drawClip(g, t, c, i, x0, x1, top + in, hgt - 2 * in);
            else drawBlur(g, blur, x0, x1, top + in, hgt - 2 * in);
            if (film && i > 0) drawSplice(g, x0, top, hgt, x1 - x0 > 14);
        }
        g.setGlobalAlpha(1);
        if (open) drawGhost(g, msToX(drop.startMs()) - back, push, top + in, hgt - 2 * in);
        if (t.locked) {
            g.setStroke(theme.rulerTick());
            for (double x = HEAD_W - hgt; x < w; x += 14) g.strokeLine(x, top + hgt, x + hgt, top);
        }

        // cabeçalho por último: cobre o que passou da borda esquerda
        drawHeader(g, trackTitle(t), "", top, hgt, t.id.equals(selectedTrack));
        // botões do cabeçalho
        List<String> b = buttons(t);
        for (int i = 0; i < b.size(); i++) {
            String what = b.get(i);
            boolean on = switch (what) {
                case "solo" -> solo.contains(t.id);
                case "mudo" -> t.muted;
                case "travada" -> t.locked;
                default -> t.hidden;
            };
            drawButton(g, what, buttonX(i), buttonY(top, hgt), on);
        }
        if (hgt >= 46 && t.volume != null && Math.abs(t.volume - 1) > 0.001) {
            g.setFont(theme.font(10));
            g.setFill(theme.ruler());
            g.setTextBaseline(VPos.TOP);
            g.fillText(com.emgn.newzeditor.model.Decibels.label(t.volume), 10, top + hgt - BTN - 3);
        }
    }

    /** Cor por tipo, em tons suaves: vídeo principal (destaque), vídeo por cima (segunda cor do estilo ou roxo),
     *  imagem (âmbar), áudio (verde). */
    private Color clipColor(Project.Track t, Project.Clip c, int i) {
        if (theme.film()) return t.main ? theme.filmFrame() : theme.label(); // o tipo aparece na borda de baixo (typeColor)
        Color base = theme.surface();
        double k = theme.dark() ? 0.34 : 0.24;
        Project.Media m = project.media(c.mediaId);
        if (m != null && MediaPaths.anyLength(m.path)) return base.interpolate(Color.web("#d4a24c"), k);
        Project.TrackKind kind = project.kindOf(c); // a cor vem do item (as faixas não têm tipo)
        if (kind == Project.TrackKind.AUDIO) return base.interpolate(Color.web("#5fa874"), k - (i % 2) * 0.06);
        if (kind == Project.TrackKind.TEXT) return base.interpolate(Color.web("#c77dba"), k - (i % 2) * 0.06);
        if (!t.main) return base.interpolate(theme.overlayTint(), k - (i % 2) * 0.06);
        return theme.clipFill(i);
    }

    /** Película: a cor do tipo, na borda de baixo da etiqueta: imagem (âmbar), som (verde), texto (tinta), vídeo por cima (azul). */
    private Color typeColor(Project.Clip c) {
        Project.Media m = project.media(c.mediaId);
        if (m != null && MediaPaths.anyLength(m.path)) return Color.web("#c98f2e");
        return switch (project.kindOf(c)) {
            case AUDIO -> Color.web("#6f9320");
            case TEXT -> theme.ruler();
            default -> Color.web("#4b83a6");
        };
    }

    /** Altura da onda embaixo das miniaturas do vídeo: cresce junto com a faixa (18 px na altura normal). */
    static double waveStripH(double hgt) { return Math.max(18, Math.round(hgt * 0.3)); }

    private void drawClip(GraphicsContext g, Project.Track t, Project.Clip c, int i, double x0, double x1, double top, double hgt) {
        double cw = Math.max(2, x1 - x0 - 2);
        if (!t.main && cw < 6) { x0 = (x0 + x1) / 2 - 4; cw = 6; } // item fininho: aparece com 6 px para dar para ver e pegar
        Color fill = problemIds.contains(c.id) ? theme.error() : clipColor(t, c, i);
        g.setFill(fill);
        boolean onFilm = theme.film() && t.main; // em cima da fita (preta) tudo o que se escreve é claro
        double rad = onFilm ? 0 : Math.min(arc(CLIP_R), cw / 2); // quadro de filme tem canto reto
        Color ink = onFilm ? theme.filmInk() : theme.clipText();
        g.fillRoundRect(x0 + 1, top, cw, hgt, rad * 2, rad * 2);

        // sem recorte: miniaturas e onda já são desenhadas só dentro do trecho;
        // os cantos arredondados são pintados por cima no fim, com a cor do fundo da faixa
        Path file = mediaFile(c);
        Project.Media m = project.media(c.mediaId);
        boolean image = m != null && MediaPaths.anyLength(m.path);
        // miniaturas (vídeo e imagem) na parte de cima
        double thumbH = 0;
        Project.TrackKind kind = project.kindOf(c);
        if (kind == Project.TrackKind.VIDEO && file != null && cache != null && hgt >= 40) {
            thumbH = hgt - waveStripH(hgt);
            drawThumbs(g, c, file, image, x0 + 1, x1 - 1, top, thumbH);
        }
        // forma de onda: áudio na faixa toda, vídeo na faixa de baixo
        if (file != null && cache != null && !image) {
            byte[] wave = cache.waveSoFar(WorkFolder.of(projectDir), file);
            double wy = thumbH > 0 ? top + thumbH : top + 16;
            double wh = top + hgt - wy;
            if (wave != null && wave.length > 0 && c.tooFastForSound()) drawNote(g, t("sem som"), x0, x1, wy, wh, 50, onFilm || theme.dark());
            else if (wave != null && wave.length > 0) drawWave(g, c, wave, x0 + 1, x1 - 1, wy, wh, onFilm || theme.dark());
            else if (wave == null) drawPreparing(g, x0, x1, wy, wh, onFilm || theme.dark());
        }
        // nome por cima
        g.setFont(theme.font(11));
        g.setTextBaseline(VPos.TOP);
        g.setTextAlign(TextAlignment.LEFT);
        String name = project.titleOf(c) + (c.speed != null && c.speed != 1 ? "  " + speedLabel(c.speed()) : "")
                + (c.volume != null && c.volume != 1 ? "  " + com.emgn.newzeditor.model.Decibels.label(c.volume) : "")
                + (c.voice != null ? "  " + AudioPanel.effectName(c.voice.effect) : "");
        g.setFill(Color.color(0, 0, 0, thumbH > 0 ? 0.45 : 0));
        if (thumbH > 0) g.fillRect(x0 + 1, top, Math.min(cw, name.length() * 6.6 + 10), 16);
        g.setFill(thumbH > 0 ? Color.WHITE : ink);
        double nameX = x0 + 6;
        if (linkedIds.contains(c.id) && cw > 30) {
            // correntinha: este item anda junto com o vídeo (ou o áudio) dele
            g.setStroke(thumbH > 0 ? Color.WHITE : ink);
            g.setLineWidth(1.4);
            g.strokeRoundRect(nameX, top + 5, 7, 5, 4, 4);
            g.strokeRoundRect(nameX + 4.5, top + 5, 7, 5, 4, 4);
            g.setLineWidth(1);
            nameX += 15;
        }
        fitText(g, name, nameX, top + 2, cw - 10 - (nameX - x0 - 6), 11);
        if (kind == Project.TrackKind.VIDEO && thumbH > 0) {
            g.setFill(onFilm ? ink : theme.clipSubtext());
            fitText(g, t("orig. {0} → {1}", Main.fmt(c.sourceInMs), Main.fmt(c.sourceOutMs)), x0 + 6, top + hgt - 15, cw - 10, 11);
        }
        if (theme.film() && !t.main) {
            g.setFill(typeColor(c));
            g.fillRect(x0 + 1, top + hgt - 3, cw, 3);
        }
        drawZooms(g, c, x0 + 1, x0 + 1 + cw, top, hgt);
        drawFades(g, c, x0 + 1, x0 + 1 + cw, top, hgt);
        roundCorners(g, x0 + 1, top, cw, hgt, rad);

        drawFrame(g, c, List.of(c.id), x0, cw, top, hgt, rad, onFilm);
    }

    /** O azul do desfoque: o mesmo nos três temas, para ele ser reconhecido de longe. */
    static final Color BLUR = Color.web("#2f6fd0");

    /** "Desfocar uma parte": uma faixa azul com o nome, em vez da miniatura do vídeo. Os cortes por baixo dela ficam marcados de leve. */
    private void drawBlur(GraphicsContext g, List<Project.Clip> run, double x0, double x1, double top, double hgt) {
        double cw = Math.max(2, x1 - x0 - 2);
        if (cw < 6) { x0 = (x0 + x1) / 2 - 4; cw = 6; }
        Project.Clip first = run.get(0), last = run.get(run.size() - 1);
        double rad = Math.min(arc(CLIP_R), cw / 2);
        g.setFill(BLUR);
        g.fillRoundRect(x0 + 1, top, cw, hgt, rad * 2, rad * 2);
        g.setStroke(Color.color(1, 1, 1, 0.35));
        g.setLineWidth(1);
        for (Project.Clip c : run) if (c != first) {
            double x = Math.round(msToX(c.timelineStartMs)) + 0.5;
            if (x > HEAD_W) g.strokeLine(x, top + hgt - Math.min(8, hgt / 3), x, top + hgt);
        }
        drawFades(g, first, x0 + 1, x0 + 1 + cw, top, hgt);
        if (last != first) drawFades(g, last, x0 + 1, x0 + 1 + cw, top, hgt);
        roundCorners(g, x0 + 1, top, cw, hgt, rad);
        // o nome acompanha a tela: num desfoque comprido ele não some quando o começo sai para a esquerda
        double nameX = Math.max(x0, HEAD_W) + 8;
        g.setFont(theme.bold(12));
        g.setTextAlign(TextAlignment.LEFT);
        g.setTextBaseline(VPos.CENTER);
        g.setFill(Color.WHITE);
        fitText(g, project.titleOf(first), nameX, top + hgt / 2, x0 + 1 + cw - nameX - 6, 12);
        g.setTextBaseline(VPos.TOP);
        drawFrame(g, first, run.stream().map(c -> c.id).toList(), x0, cw, top, hgt, rad, false);
    }

    /** O que vai por cima de qualquer item: o bloco dele, o contorno de escolhido e a piscada do que mudou. */
    private void drawFrame(GraphicsContext g, Project.Clip c, List<String> ids, double x0, double cw, double top, double hgt, double rad, boolean onFilm) {
        if (c.groupId != null) {
            // bloco: faixinha embaixo e etiqueta com o nome do bloco (tracejado quando você entrou nele)
            Color gc = theme.accentColor();
            g.setFill(gc);
            g.fillRect(x0 + 1 + rad, top + hgt - 3, Math.max(0, cw - 2 * rad), 3);
            String tag = project.groupTitle(c.groupId);
            if (tag.length() > 16) tag = tag.substring(0, 15) + "…";
            double tw = tag.length() * 6.5 + 8;
            if (cw > tw + 30) {
                g.fillRoundRect(x0 + cw - tw - 3, top + 2, tw, 14, arc(6), arc(6));
                g.setFill(Theme.textOn(gc));
                g.setFont(theme.bold(10));
                g.fillText(tag, x0 + cw - tw + 1, top + 3);
            }
            if (c.groupId.equals(insideGroup)) {
                g.setStroke(gc);
                g.setLineWidth(1.5);
                g.setLineDashes(5, 4);
                g.strokeRoundRect(x0 + 1, top, cw, hgt, rad * 2, rad * 2);
                g.setLineDashes((double[]) null);
                g.setLineWidth(1);
            }
        }

        if (selectedClip != null && ids.contains(selectedClip) || ids.stream().anyMatch(selection::contains)) {
            // escolhido: contorno claro e grosso, como nos editores de vídeo do Windows. Fino e tracejado: é só o que os
            // painéis mostram, não uma escolha sua (a tesoura corta tudo)
            boolean chosen = ids.stream().anyMatch(selection::contains);
            g.setStroke(onFilm ? theme.accentColor() : theme.outline());
            g.setLineWidth(chosen ? 2.5 : 1);
            if (!chosen) g.setLineDashes(4, 4);
            g.strokeRoundRect(x0 + 2, top + 1, cw - 2, hgt - 2, rad * 2, rad * 2);
            g.setLineDashes((double[]) null);
            g.setLineWidth(1);
        }
        for (String id : ids) if (flashIds.contains(id)) { drawFlash(g, id, x0 + 2, top + 1, cw - 2, hgt - 2, rad * 2); break; }
    }

    /** Zooms (v15): uma faixa embaixo do nome, que sobe onde a imagem se aproxima, fica e desce onde ela volta, com o tamanho escrito. */
    private void drawZooms(GraphicsContext g, Project.Clip c, double x0, double x1, double top, double hgt) {
        if (!c.hasZooms() || hgt < 24) return;
        Color fill = theme.accentColor();
        double y1 = top + 17, h = Math.min(13, hgt - 20);
        for (Project.Zoom z : c.zooms) {
            double a = c.zoomStart(z), b = c.zoomEnd(z);
            double[] r = z.ramps(b - a);
            double xa = Math.max(x0, x0 + a * pxPerMs), xb = Math.min(x1, x0 + b * pxPerMs);
            if (xb - xa < 1) continue;
            double up = Math.max(xa, x0 + (a + r[0]) * pxPerMs), down = Math.min(xb, x0 + (b - r[1]) * pxPerMs);
            g.setFill(Color.color(fill.getRed(), fill.getGreen(), fill.getBlue(), 0.88));
            g.fillPolygon(new double[]{xa, Math.min(up, xb), Math.max(down, xa), xb}, new double[]{y1 + h, y1, y1, y1 + h}, 4);
            String s = ZoomPanel.times(z.scale);
            if (down - up > s.length() * 6.5 + 4 && h > 11) {
                g.setFill(Theme.textOn(fill));
                g.setFont(theme.bold(10));
                g.fillText(s, up + 4, y1 + 1);
            }
        }
    }

    /**
     * Fade do som (v7): escurece o canto acima da rampa e desenha a rampa (sobe no começo, desce no fim),
     * como nos editores de vídeo, para ver de longe onde o som entra e sai devagar.
     */
    private void drawFades(GraphicsContext g, Project.Clip c, double x0, double x1, double top, double hgt) {
        if (c.fadeIn() <= 0 && c.fadeOut() <= 0) return;
        double bottom = top + hgt, w = x1 - x0;
        double fi = Math.min(w, c.fadeIn() * pxPerMs), fo = Math.min(w, c.fadeOut() * pxPerMs);
        g.setFill(Color.color(0, 0, 0, 0.38));
        g.setStroke(Color.color(1, 1, 1, 0.9));
        g.setLineWidth(1.5);
        if (fi >= 1) {
            g.fillPolygon(new double[] {x0, x0 + fi, x0}, new double[] {top, top, bottom}, 3);
            g.strokeLine(x0, bottom, x0 + fi, top);
        }
        if (fo >= 1) {
            g.fillPolygon(new double[] {x1 - fo, x1, x1}, new double[] {top, top, bottom}, 3);
            g.strokeLine(x1 - fo, top, x1, bottom);
        }
        g.setLineWidth(1);
    }

    // ---------------------------------------------------------------- "ao vivo": pisca o que o Claude mudou

    /** Quanto tempo o que mudou fica piscando. */
    static final long FLASH_NS = 5_000_000_000L;
    private final Set<String> flashIds = new java.util.HashSet<>();
    private long flashStart;
    private final javafx.animation.AnimationTimer flashTimer = new javafx.animation.AnimationTimer() {
         public void handle(long now) {
            if (now - flashStart > FLASH_NS) { flashIds.clear(); stop(); }
            draw();
        }
    };

    /** Faz piscar (5 s) os trechos e legendas com estes IDs. */
    public void flash(java.util.Collection<String> ids) {
        flashIds.clear();
        flashIds.addAll(ids);
        if (flashIds.isEmpty()) { flashTimer.stop(); draw(); return; }
        flashStart = System.nanoTime();
        flashTimer.start();
    }

    /** O que está piscando agora (para o autoteste). */
    Set<String> flashing() { return java.util.Collections.unmodifiableSet(flashIds); }

    /** Brilho do piscar: pulsa 1,2 vez por segundo e some no último 1,5 s. */
    private double flashAlpha() {
        double t = (System.nanoTime() - flashStart) / 1e9;
        double fade = t > 3.5 ? Math.max(0, 1 - (t - 3.5) / 1.5) : 1;
        return fade * (0.55 + 0.45 * Math.sin(t * Math.PI * 2.4));
    }

    private void drawFlash(GraphicsContext g, String id, double x, double y, double w, double h, double r) {
        if (!flashIds.contains(id)) return;
        double a = flashAlpha();
        Color c = theme.accentColor();
        g.setFill(Color.color(c.getRed(), c.getGreen(), c.getBlue(), 0.28 * a));
        g.fillRoundRect(x, y, w, h, r, r);
        g.setStroke(Color.color(c.getRed(), c.getGreen(), c.getBlue(), a));
        g.setLineWidth(3.5);
        g.strokeRoundRect(x, y, w, h, r, r);
        g.setLineWidth(1);
    }

    private static final double CLIP_R = 8;

    /** Pinta os 4 cantinhos de fora da curva com a cor da faixa: o trecho fica arredondado sem recorte com curvas. */
    private void roundCorners(GraphicsContext g, double x, double y, double w, double h, double r) {
        if (r < 1) return;
        g.setFill(laneBg());
        corner(g, x, y, r, 1, 1);
        corner(g, x + w, y, r, -1, 1);
        corner(g, x, y + h, r, 1, -1);
        corner(g, x + w, y + h, r, -1, -1);
    }

    /** Um canto: o quadradinho r×r menos o quarto de círculo; (sx, sy) aponta para dentro do trecho. */
    private static void corner(GraphicsContext g, double cx, double cy, double r, int sx, int sy) {
        g.beginPath();
        g.moveTo(cx, cy);
        g.lineTo(cx + sx * r, cy);
        g.arcTo(cx, cy, cx, cy + sy * r, r);
        g.closePath();
        g.fill();
    }

    /** Arquivo existe? A timeline pergunta para cada trecho a cada desenho: a resposta vem de {@link com.emgn.newzeditor.io.FileExists}. */

    private Path mediaFile(Project.Clip c) {
        Project.Media m = project.media(c.mediaId);
        if (m == null || projectDir == null || MediaPaths.portabilityIssue(m.path) != null) return null;
        Path f = MediaPaths.resolve(projectDir, m.path);
        return com.emgn.newzeditor.io.FileExists.isFile(f) ? f : null; // reconferido por fora, sem parar o desenho
    }

    private void drawThumbs(GraphicsContext g, Project.Clip c, Path file, boolean image, double x0, double x1, double top, double h) {
        List<Path> frames;
        long interval;
        Project.Media gif = MediaPaths.isGif(file.toString()) ? project.media(c.mediaId) : null;
        // GIF: as miniaturas dele, repetindo do começo como na prévia
        long loopMs = gif == null || gif.durationMs == null ? 0 : Math.max(1, gif.durationMs);
        if (image && MediaPaths.fxShows(file.toString())) {
            frames = List.of(file);
            interval = Long.MAX_VALUE;
        } else {
            Project.Media m = project.media(c.mediaId);
            long dur = m != null && m.durationMs != null ? m.durationMs : c.sourceOutMs;
            MediaCache.Thumbs th = cache.thumbs(WorkFolder.of(projectDir), file, dur);
            // vídeo longo: as comuns demoram a sair; com zoom as exatas já podem aparecer antes delas
            frames = th == null ? List.of() : th.frames();
            if (th == null) drawPreparing(g, x0, x1, top, h, theme.dark());
            interval = th == null || frames.isEmpty() ? MediaCache.intervalFor(dur) : th.intervalMs();
        }
        double tw = h * 16 / 9.0;
        Image first = frames.isEmpty() ? null : image(frames.get(0), h);
        if (first != null && first.getWidth() > 0) tw = first.getWidth() * h / first.getHeight();
        double start = Math.max(x0, HEAD_W - tw);
        // as miniaturas ficam presas à posição na timeline (não "andam" ao rolar)
        double origin = x0;
        double k0 = Math.floor((start - origin) / tw);
        // com muito zoom, cada miniatura cobre menos tempo do que o espaço entre as comuns (vídeo longo: uma a cada
        // vários segundos): pede o quadro exato daquele instante, para a timeline bater com a prévia
        boolean exactOnes = !image && tw / pxPerMs * c.speed() < interval * 0.75;
        if (frames.isEmpty() && !exactOnes) return;
        for (double x = origin + k0 * tw; x < Math.min(x1, canvas.getWidth()); x += tw) {
            double mid = x + tw / 2;
            double srcMs = c.sourceInMs + (mid - x0) / pxPerMs * c.speed();
            if (loopMs > 0) srcMs %= loopMs;
            int idx = image && loopMs == 0 ? 0 : (int) Math.max(0, Math.min(frames.size() - 1, Math.round(srcMs / interval)));
            Path exact = exactOnes ? cache.exactThumb(WorkFolder.of(projectDir), file, Math.round(srcMs)) : null;
            Image img = exact == null ? null : image(exact, h);
            if ((img == null || img.getProgress() < 1 || img.isError()) && !frames.isEmpty()) img = image(frames.get(idx), h); // a exata ainda carregando
            if (img == null || img.getProgress() < 1 || img.isError()) continue;
            if (x + tw <= x1) g.drawImage(img, x, top, tw, h);
            else {
                // a última passa da borda do trecho: desenha só o pedaço que cabe (sem recorte)
                double part = (x1 - x) / tw;
                g.drawImage(img, 0, 0, img.getWidth() * part, img.getHeight(), x, top, x1 - x, h);
            }
        }
    }

    /** Trechos com "preparando…" no último desenho (autoteste). */
    int preparingForTest;

    /** "preparando…" onde a miniatura ou a onda ainda não chegou: o trecho vazio parecia defeito. */
    private void drawPreparing(GraphicsContext g, double x0, double x1, double top, double h, boolean light) {
        if (drawNote(g, t("preparando…"), x0, x1, top, h, 90, light)) preparingForTest++;
    }

    /** Palavra apagada no meio da área de um item (se couber): "preparando…" ou "sem som". */
    private boolean drawNote(GraphicsContext g, String words, double x0, double x1, double top, double h, double need, boolean light) {
        double left = Math.max(x0, HEAD_W), right = Math.min(x1, canvas.getWidth());
        if (h < 12 || right - left < need) return false;
        g.setFont(theme.font(11));
        g.setTextBaseline(VPos.CENTER);
        g.setTextAlign(TextAlignment.CENTER);
        g.setFill(light ? Color.color(1, 1, 1, 0.6) : Color.color(0, 0, 0, 0.55));
        g.fillText(words, (left + right) / 2, top + h / 2);
        return true;
    }

    /**
     * Miniatura carregada na altura em que aparece (vezes a escala da tela do Windows, para ficar nítida),
     * em degraus de 30 px para reaproveitar enquanto a altura muda. Imagem solta: nunca maior que 540 px.
     */
    private Image image(Path p, double h) {
        double scale = getScene() != null && getScene().getWindow() != null ? getScene().getWindow().getOutputScaleY() : 1;
        double want = Math.ceil(h * scale / 30) * 30;
        boolean thumb = p.toString().contains("miniaturas-"); // comuns e exatas: geradas com THUMB_H de altura
        double req = Math.max(30, Math.min(want, thumb ? MediaCache.THUMB_H : 540));
        String key = p + "@" + (int) req;
        Image img = images.get(key);
        if (img == null) {
            Image fresh = new Image(p.toUri().toString(), 0, req, true, true, true);
            fresh.progressProperty().addListener((o, a, b) -> {
                if (b.doubleValue() >= 1 && !fresh.isError()) { readyImages.put(p, fresh); drawSoon(); }
            });
            if (thumb) fresh.errorProperty().addListener((o, a, bad) -> { // estava sendo gravada, por exemplo: lê de novo daqui a pouco
                if (!bad) return;
                javafx.animation.PauseTransition later = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(3));
                later.setOnFinished(e -> { if (images.remove(key, fresh)) drawSoon(); });
                later.play();
            });
            if (!thumb) fresh.errorProperty().addListener((o, a, bad) -> { if (bad && MediaPaths.fxFailed(p)) drawSoon(); }); // WebP com nome de .png: usa a miniatura do ffmpeg
            images.put(key, fresh);
            img = fresh;
        }
        if (img.getProgress() < 1) {
            // ainda carregando no tamanho novo: mostra a que já estava pronta (a faixa não pisca em branco)
            Image old = readyImages.get(p);
            if (old != null) return old;
        }
        return img;
    }

    /** "2×", "0,5×": a velocidade do trecho como aparece na tela. */
    static String speedLabel(double s) {
        java.text.NumberFormat nf = java.text.NumberFormat.getInstance();
        nf.setMaximumFractionDigits(2);
        return nf.format(s) + "×";
    }

    /** Última miniatura pronta de cada arquivo (em qualquer tamanho). */
    private final Map<Path, Image> readyImages = new LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Path, Image> e) { return size() > com.emgn.newzeditor.io.PerfProfile.current().thumbCache(); }
    };

    private void drawWave(GraphicsContext g, Project.Clip c, byte[] wave, double x0, double x1, double top, double h, boolean light) {
        if (h < 4) return;
        g.setFill(light ? Color.color(1, 1, 1, 0.55) : Color.color(0, 0, 0, 0.45));
        double mid = top + h / 2;
        double from = Math.max(x0, HEAD_W), to = Math.min(x1, canvas.getWidth());
        double msPerPx = c.speed() / pxPerMs; // no original (com a velocidade)
        for (double x = from; x < to; x += 2) {
            double s = c.sourceInMs + (x - x0) * msPerPx;
            int b0 = (int) (s / MediaCache.WAVE_STEP_MS), b1 = (int) ((s + 2 * msPerPx) / MediaCache.WAVE_STEP_MS);
            int peak = 0;
            for (int b = b0; b <= b1 && b < wave.length; b++) if (b >= 0) peak = Math.max(peak, wave[b] & 0xff);
            double a = Math.max(1, waveLevel(peak, top(wave)) * h * 0.92);
            g.fillRect(x, mid - a / 2, 1.4, a);
        }
    }

    /** Faixa de volume mostrada na forma de onda: do pico do arquivo até 42 dB abaixo dele. */
    static final double WAVE_DB_RANGE = 42;

    /**
     * Altura (0 a 1) de um pico na forma de onda, em decibéis como nos editores de áudio:
     * fala e música baixas aparecem, em vez de sumir perto de um pico alto.
     */
    static double waveLevel(int peak, int top) {
        if (peak <= 0 || top <= 0) return 0;
        double db = 20 * Math.log10(Math.min(1.0, peak / (double) top));
        return Math.max(0, 1 + db / WAVE_DB_RANGE);
    }

    /** Maior pico do arquivo: a forma de onda é desenhada em proporção a ele (áudio baixo também aparece). */
    private final Map<byte[], Integer> waveTops = new java.util.IdentityHashMap<>();

    private int top(byte[] wave) {
        return waveTops.computeIfAbsent(wave, w -> { int m = 8; for (byte b : w) m = Math.max(m, b & 0xff); return m; });
    }

    /** Desenho simples dos botões: olho, cadeado, M e S. */
    private void drawButton(GraphicsContext g, String what, double x, double y, boolean on) {
        g.setFill(on ? (what.equals("mudo") ? Color.web("#d64550") : what.equals("solo") ? Color.web("#f0c36d") : theme.accentColor())
                : theme.trackButton());
        g.fillRoundRect(x, y, BTN, BTN, 6, 6);
        Color ink = !on ? theme.ruler() : what.equals("solo") || (film() && !what.equals("mudo")) ? Color.web("#0b0d10")
                : theme.modern() ? Color.WHITE : Color.web("#0b0d10");
        g.setStroke(ink);
        g.setFill(ink);
        g.setLineWidth(1.4);
        double cx = x + BTN / 2, cy = y + BTN / 2;
        switch (what) {
            case "escondida" -> {
                g.strokeArc(cx - 7, cy - 5, 14, 10, 0, 360, ArcType.OPEN);
                g.fillOval(cx - 2.5, cy - 2.5, 5, 5);
                if (on) g.strokeLine(x + 4, y + BTN - 4, x + BTN - 4, y + 4);
            }
            case "travada" -> {
                g.strokeArc(cx - 4, cy - 7, 8, 9, 0, 180, ArcType.OPEN);
                g.strokeLine(cx - 4, cy - 2.5, cx - 4, cy - 1);
                g.strokeLine(cx + 4, cy - 2.5, cx + 4, cy - 1);
                g.fillRoundRect(cx - 5.5, cy - 1, 11, 8, 2, 2);
            }
            default -> {
                g.setFont(theme.bold(11));
                g.setTextAlign(TextAlignment.CENTER);
                g.setTextBaseline(VPos.CENTER);
                g.fillText(what.equals("mudo") ? "M" : "S", cx, cy);
                g.setTextAlign(TextAlignment.LEFT);
            }
        }
        g.setLineWidth(1);
    }

    /** "zoom 3×"; mais longe que tudo na tela, com uma casa: "zoom 0,5×". */
    static String zoomText(double times) {
        return times > 0.95 ? String.format(java.util.Locale.ROOT, "zoom %.0f×", times) : String.format(java.util.Locale.getDefault(), "zoom %.1f×", times);
    }

    /** Passo da régua: marcas a pelo menos ~80 px. */
    private static long niceStep(double pxPerMs) {
        long[] steps = {40, 100, 200, 250, 500, 1000, 2000, 5000, 10000, 15000, 30000, 60000, 120000, 300000, 600000, 1800000, 3600000, 7200000};
        for (long s : steps) if (s * pxPerMs >= 80) return s;
        return 18000000;
    }

    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
}
