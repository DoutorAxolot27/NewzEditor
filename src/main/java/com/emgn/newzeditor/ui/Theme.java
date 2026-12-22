package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.k;

import javafx.scene.Parent;
import javafx.scene.paint.Color;

import java.util.List;
import java.util.Map;
import java.util.prefs.Preferences;

/**
 * Tema: estilo (paleta pronta), escuro/claro e cor de destaque. Lembrado entre aberturas.
 * O estilo troca as cores de fundo, painéis, bordas e timeline; o destaque continua podendo ser trocado à parte.
 */
public final class Theme {

    public record Accent(String name, String hex) {}

    /** Cores de um lado (escuro ou claro) de um estilo. header/lane: cabeçalho e fundo das faixas da timeline. */
    public record Palette(String fundo, String superficie, String superficie2, String borda, String texto, String texto2,
                          String header, String lane) {}

    /** second: segunda cor do estilo (legendas e vídeo por cima); null = usa o destaque e um roxo suave. */
    public record Style(String name, String accent, String second, Palette dark, Palette light) {}

    // cores suaves (pouca saturação): cansam menos a vista do que as cores puras
    public static final List<Accent> ACCENTS = List.of(
            new Accent(k("Azul EMGN"), "#3fa7d6"),
            new Accent(k("Verde EMGN"), "#4c9a5f"),
            new Accent(k("Amarelo APSO"), "#e2c15f"),
            new Accent(k("Ciano APSO"), "#5bbcc4"),
            new Accent(k("Roxo APSO"), "#8b78d8"),
            new Accent(k("Rosa APSO"), "#cf7aa3"),
            new Accent(k("Violeta"), "#8675e0"),
            new Accent(k("Laranja"), "#d98b52"),
            new Accent(k("Roxo EMGN"), "#7f47ff"));

    /** Cores antigas (fortes) guardadas nas preferências → a versão suave de cada uma. */
    private static final Map<String, String> OLD_ACCENTS = Map.of(
            "#00b6ff", "#3fa7d6", "#159915", "#4c9a5f", "#8b5cf6", "#8b78d8",
            "#ec4899", "#cf7aa3", "#7c5cff", "#8675e0", "#f97316", "#d98b52", "#22c55e", "#4c9a5f");

    public static final List<Style> STYLES = List.of(
            new Style(k("Padrão"), "#3fa7d6", null,
                    new Palette("#141619", "#1c1f23", "#252a30", "#2e3339", "#e8eaed", "#9aa0a8", "#1a1d21", "#17191d"),
                    new Palette("#f4f4f4", "#fbfbfb", "#e9eaeb", "#d9dbde", "#1b1d21", "#5f6670", "#e2e4e7", "#f3f4f5")),
            // roxo e azulado, painéis destacados do fundo, como os editores de vídeo do Windows
            new Style(k("Estúdio roxo"), "#8675e0", null,
                    new Palette("#1a1a20", "#25252c", "#2f2f37", "#3a3a44", "#ededf2", "#a2a2ae", "#212128", "#1e1e24"),
                    new Palette("#f3f2f8", "#ffffff", "#ebe9f5", "#dcd9ea", "#1d1b29", "#5d5a72", "#e7e5f1", "#f7f6fb")),
            // APSO: amarelo com ciano, sobre cinza neutro
            new Style(k("APSO"), "#e2c15f", "#5bbcc4",
                    new Palette("#15181a", "#1e2225", "#272c30", "#33393e", "#ecebe6", "#a3a69f", "#1a1e21", "#181b1e"),
                    new Palette("#f6f5ef", "#fffefa", "#ecebe2", "#dcdad0", "#1e1f1c", "#63655d", "#e8e7df", "#f9f8f3")),
            // EMGN: verde e azul sobre preto e cinza escuro
            new Style(k("EMGN"), "#4c9a5f", "#3fa7d6",
                    new Palette("#0e0f10", "#1a1c1d", "#242628", "#303335", "#e9ecea", "#9ba19d", "#151718", "#121314"),
                    new Palette("#eef0ef", "#fafbfa", "#e2e5e3", "#cfd3d0", "#151817", "#59605c", "#dde1de", "#f3f5f4")),
            new Style(k("Meia-noite"), "#3fa7d6", null,
                    new Palette("#0b1220", "#111a2b", "#18233a", "#22304b", "#e6edf7", "#93a3bb", "#0f1828", "#0d1524"),
                    new Palette("#eef3f9", "#ffffff", "#e1e9f3", "#cfdaea", "#0f1a2b", "#526581", "#dbe4ef", "#f4f7fb")),
            new Style(k("Grafite"), "#d98b52", null,
                    new Palette("#121212", "#1b1b1b", "#242424", "#303030", "#ececec", "#a0a0a0", "#181818", "#161616"),
                    new Palette("#f2f2f2", "#fafafa", "#e6e6e6", "#d4d4d4", "#1a1a1a", "#5e5e5e", "#e0e0e0", "#f5f5f5")),
            new Style(k("Floresta"), "#4c9a5f", null,
                    new Palette("#0f1512", "#16201b", "#1e2b24", "#29392f", "#e6f0ea", "#97a99e", "#131c17", "#121a15"),
                    new Palette("#f1f5f2", "#ffffff", "#e3ece6", "#d0ddd4", "#14201a", "#536a5c", "#dde7e0", "#f5f8f6")),
            // o site da EMGN: preto neutro com o roxo da marca (é o estilo do visual novo)
            new Style(k("EMGN roxo"), "#7f47ff", null,
                    new Palette("#121212", "#1c1c1c", "#2a2a2a", "#383838", "#f2f2f2", "#a8a8a8", "#1a1a1a", "#161616"),
                    new Palette("#f4f4f4", "#ffffff", "#ebebeb", "#d6d6d6", "#1b1b1b", "#555555", "#e6e6e6", "#f8f8f8")));

    private final Preferences prefs;
    private boolean dark;
    private Accent accent;
    private Style style;
    /** Visual novo (botões, réguas e caixas num desenho só) ou o clássico, como era antes. Cada um lembra o seu estilo e a sua cor. */
    private boolean modern;

    public Theme(Preferences prefs) {
        this.prefs = prefs;
        this.dark = prefs.getBoolean("temaEscuro", true);
        this.modern = !"classico".equals(prefs.get("visual", "novo"));
        load();
    }

    private String styleKey() { return modern ? "estiloNovo" : "estilo"; }
    private String accentKey() { return modern ? "corDestaqueNovo" : "corDestaque"; }

    private void load() {
        if (modern) {
            Style first = STYLES.get(STYLES.size() - 1);
            String st = prefs.get(styleKey(), first.name());
            style = STYLES.stream().filter(s -> s.name().equals(st)).findFirst().orElse(first);
            String hex = prefs.get(accentKey(), style.accent());
            accent = ACCENTS.stream().filter(a -> a.hex().equalsIgnoreCase(hex)).findFirst().orElse(ACCENTS.get(ACCENTS.size() - 1));
            return;
        }
        // sem escolha guardada: começa no "Estúdio roxo" (o jeito dos editores de vídeo do Windows), com a cor dele
        String st = prefs.get("estilo", null);
        this.style = STYLES.stream().filter(s -> s.name().equals(st)).findFirst().orElse(STYLES.get(1));
        String saved = st == null ? style.accent() : prefs.get("corDestaque", style.accent()).toLowerCase();
        String hex = OLD_ACCENTS.getOrDefault(saved, saved);
        this.accent = ACCENTS.stream().filter(a -> a.hex().equalsIgnoreCase(hex)).findFirst().orElse(ACCENTS.get(0));
    }

    public boolean dark() { return dark; }
    public Accent accent() { return accent; }
    public Style style() { return style; }
    public boolean modern() { return modern; }

    /** Troca entre o visual novo e o clássico, com o estilo e a cor que você usava em cada um. */
    public void setModern(boolean on) {
        modern = on;
        prefs.put("visual", on ? "novo" : "classico");
        load();
    }

    public void setDark(boolean d) { dark = d; prefs.putBoolean("temaEscuro", d); }
    public void setAccent(Accent a) { accent = a; prefs.put(accentKey(), a.hex()); }

    /** Troca o estilo e usa a cor de destaque dele (dá para trocar a cor depois). */
    public void setStyle(Style s) {
        style = s;
        prefs.put(styleKey(), s.name());
        ACCENTS.stream().filter(a -> a.hex().equalsIgnoreCase(s.accent())).findFirst().ifPresent(this::setAccent);
    }

    private Palette pal() { return dark ? style.dark() : style.light(); }

    /** Aplica o tema a uma raiz de cena ou de diálogo. */
    public void apply(Parent root) {
        root.getStyleClass().removeAll("tema-escuro", "tema-claro", "visual-novo");
        root.getStyleClass().add(dark ? "tema-escuro" : "tema-claro");
        if (modern) root.getStyleClass().add("visual-novo");
        Color a = accentColor(), base = surface();
        Palette p = pal();
        root.setStyle("-destaque-suave: " + toHex(base.interpolate(a, dark ? 0.26 : 0.14)) + "; -destaque-claro: " + toHex(a.interpolate(dark ? Color.WHITE : Color.BLACK, 0.14)) + ";"
                + " -destaque: " + accent.hex() + "; -destaque-texto: " + toHex(textOn(accentColor())) + ";"
                + " -fundo: " + p.fundo() + "; -superficie: " + p.superficie() + "; -superficie-2: " + p.superficie2() + ";"
                + " -borda: " + p.borda() + "; -texto: " + p.texto() + "; -texto-2: " + p.texto2() + ";"
                + " -fx-base: " + (dark ? p.superficie() : p.fundo()) + "; -fx-control-inner-background: " + p.superficie() + ";");
    }

    // ---------- cores usadas na timeline (desenhada à mão) ----------

    public Color accentColor() { return Color.web(accent.hex()); }
    public Color background() { return Color.web(pal().fundo()); }
    public Color headerBg() { return Color.web(pal().header()); }
    public Color laneBg() { return Color.web(pal().lane()); }
    public Color surface() { return Color.web(pal().superficie()); }
    public Color ruler() { return Color.web(pal().texto2()); }
    /** Fundo dos botões do cabeçalho das faixas (olho, cadeado, M e S) desligados. */
    public Color trackButton() { return modern ? Color.web(pal().superficie2()) : Color.web(dark ? "#272b31" : "#d3d6da"); }
    public Color rulerTick() { return Color.web(pal().borda()); }
    public Color clipFill(int i) {
        return surface().interpolate(accentColor(), i % 2 == 0 ? (dark ? 0.27 : 0.19) : (dark ? 0.20 : 0.13));
    }
    /** Segunda cor do estilo (APSO: ciano, EMGN: azul); sem ela, a cor de destaque. */
    public Color secondColor() { return style.second() == null ? accentColor() : Color.web(style.second()); }
    /** Tinta do vídeo por cima: a segunda cor do estilo, ou um roxo suave. */
    public Color overlayTint() { return Color.web(style.second() == null ? "#9a86cf" : style.second()); }
    public Color clipText() { return Color.web(pal().texto()); }
    public Color clipSubtext() { return Color.web(pal().texto()).interpolate(Color.web(pal().texto2()), 0.6); }
    public Color caption() { return secondColor(); }
    public Color captionText() { return textOn(secondColor()); }
    public Color error() { return Color.web("#d64550"); }
    public Color playhead() { return Color.web(dark ? "#ffffff" : "#16181b"); }

    public static Color textOn(Color c) {
        double l = 0.2126 * c.getRed() + 0.7152 * c.getGreen() + 0.0722 * c.getBlue();
        return l > 0.55 ? Color.web("#0b0d10") : Color.WHITE;
    }

    static String toHex(Color c) {
        return String.format("#%02x%02x%02x", (int) Math.round(c.getRed() * 255), (int) Math.round(c.getGreen() * 255), (int) Math.round(c.getBlue() * 255));
    }
}
