package com.emgn.newzeditor.ui;

import static com.emgn.newzeditor.Idioma.k;

import javafx.scene.Parent;
import javafx.scene.paint.Color;

import java.util.List;
import java.util.Map;
import java.util.prefs.Preferences;

/**
 * Tema: o desenho do editor ({@link Look}), escuro/claro, estilo (paleta pronta) e cor de destaque. Lembrado entre aberturas.
 * O estilo troca as cores de fundo, painéis, bordas e timeline; o destaque continua podendo ser trocado à parte.
 */
public final class Theme {

    public record Accent(String name, String hex) {}

    /**
     * O desenho do editor (botão Temas). Cada um lembra o seu estilo e a sua cor. ORIGINAL: o visual novo de dez/2026.
     * PELICULA: a claquete e a fita de filme da logo (cantos retos, papel e tinta). CLASSICO: como era antes.
     * code, styleKey e accentKey são os nomes nas preferências: não mudar.
     */
    public enum Look {
        ORIGINAL("novo", k("Original"), "estiloNovo", "corDestaqueNovo", "EMGN roxo"),
        PELICULA("pelicula", k("Película"), "estiloPelicula", "corDestaquePelicula", "Claquete"),
        CLASSICO("classico", k("Clássico"), "estilo", "corDestaque", "Estúdio roxo");

        final String code, title, styleKey, accentKey, firstStyle;
        Look(String code, String title, String styleKey, String accentKey, String firstStyle) {
            this.code = code; this.title = title; this.styleKey = styleKey; this.accentKey = accentKey; this.firstStyle = firstStyle;
        }
        static Look of(String code) {
            for (Look l : values()) if (l.code.equals(code)) return l;
            return ORIGINAL;
        }
    }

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
            new Accent(k("Roxo EMGN"), "#7f47ff"),
            new Accent(k("Verde claquete"), "#a6cf2c"));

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
                    new Palette("#f4f4f4", "#ffffff", "#ebebeb", "#d6d6d6", "#1b1b1b", "#555555", "#e6e6e6", "#f8f8f8")),
            // a logo: papel e tinta com o verde da claquete (é o estilo do tema Película)
            new Style(k("Claquete"), "#a6cf2c", null,
                    new Palette("#171614", "#23211d", "#322f29", "#48443b", "#f4efe2", "#aea795", "#23211d", "#1d1b18"),
                    new Palette("#d9d3c4", "#e8e3d7", "#cdc6b5", "#b3ab97", "#23211d", "#575248", "#d9d3c4", "#cfc8b7")));

    private final Preferences prefs;
    private boolean dark;
    private Accent accent;
    private Style style;
    private Look look;

    public Theme(Preferences prefs) {
        this.prefs = prefs;
        this.dark = prefs.getBoolean("temaEscuro", true);
        this.look = Look.of(prefs.get("visual", Look.ORIGINAL.code));
        load();
    }

    private void load() {
        style = styleOf(look);
        accent = accentOf(look);
    }

    private static Style styleNamed(String name, Style other) {
        return STYLES.stream().filter(s -> s.name().equals(name)).findFirst().orElse(other);
    }

    private static Accent accentWith(String hex, Accent other) {
        return ACCENTS.stream().filter(a -> a.hex().equalsIgnoreCase(hex)).findFirst().orElse(other);
    }

    /** O estilo que você usa nesse tema (sem escolha guardada: o dele). */
    Style styleOf(Look l) {
        return styleNamed(prefs.get(l.styleKey, l.firstStyle), styleNamed(l.firstStyle, STYLES.get(0)));
    }

    /** A cor de destaque que você usa nesse tema (sem escolha guardada: a do estilo). */
    Accent accentOf(Look l) {
        Style s = styleOf(l);
        // clássico sem estilo guardado: vale a cor do estilo, não a cor solta de versões antigas
        String saved = l == Look.CLASSICO && prefs.get(l.styleKey, null) == null ? s.accent() : prefs.get(l.accentKey, s.accent()).toLowerCase();
        if (l == Look.CLASSICO) saved = OLD_ACCENTS.getOrDefault(saved, saved);
        return accentWith(saved, accentWith(s.accent(), ACCENTS.get(0)));
    }

    public boolean dark() { return dark; }
    public Accent accent() { return accent; }
    public Style style() { return style; }
    public Look look() { return look; }
    /** Botões, réguas e caixas num desenho só (Original e Película); o clássico não. */
    public boolean modern() { return look != Look.CLASSICO; }
    /** Tema Película: fita de filme na faixa principal, claquete na agulha, cantos retos. */
    public boolean film() { return look == Look.PELICULA; }

    /** Troca de tema, com o estilo e a cor que você usava nele. */
    public void setLook(Look l) {
        look = l;
        prefs.put("visual", l.code);
        load();
    }

    public void setDark(boolean d) { dark = d; prefs.putBoolean("temaEscuro", d); }
    public void setAccent(Accent a) { accent = a; prefs.put(look.accentKey, a.hex()); }

    /** Troca o estilo e usa a cor de destaque dele (dá para trocar a cor depois). */
    public void setStyle(Style s) {
        style = s;
        prefs.put(look.styleKey, s.name());
        ACCENTS.stream().filter(a -> a.hex().equalsIgnoreCase(s.accent())).findFirst().ifPresent(this::setAccent);
    }

    private Palette pal() { return dark ? style.dark() : style.light(); }

    /** Aplica o tema a uma raiz de cena ou de diálogo. */
    public void apply(Parent root) {
        root.getStyleClass().removeAll("tema-escuro", "tema-claro", "visual-novo", "visual-pelicula", "letra-pelicula");
        root.getStyleClass().add(dark ? "tema-escuro" : "tema-claro");
        if (modern()) root.getStyleClass().add("visual-novo");
        if (film()) {
            root.getStyleClass().add("visual-pelicula"); // por cima do visual novo: só o que muda
            if (FilmFont.READY) root.getStyleClass().add("letra-pelicula");
        }
        Color a = accentColor(), base = surface();
        Palette p = pal();
        // na Película o destaque só pinta (botão principal, claquete): o que está ligado ou escolhido é papel e tinta,
        // porque o verde claro da logo não se lê sobre o papel
        String soft = film() ? toHex(base.interpolate(Color.web(p.borda()), 0.7)) : toHex(base.interpolate(a, dark ? 0.26 : 0.14));
        String clear = film() ? p.texto() : toHex(a.interpolate(dark ? Color.WHITE : Color.BLACK, 0.14));
        root.setStyle("-destaque-suave: " + soft + "; -destaque-claro: " + clear + ";"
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
    public Color trackButton() { return modern() ? Color.web(pal().superficie2()) : Color.web(dark ? "#272b31" : "#d3d6da"); }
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
    public Color caption() { return film() ? label() : secondColor(); }
    public Color captionText() { return film() ? clipText() : textOn(secondColor()); }
    public Color error() { return Color.web("#d64550"); }
    public Color playhead() { return film() ? Color.web("#d8432e") : outline(); }
    /** Contorno do que está escolhido. */
    public Color outline() { return film() ? clipText() : Color.web(dark ? "#ffffff" : "#16181b"); }

    // ---------- só da Película: a fita, os furinhos e as etiquetas de papel ----------

    /** A base da fita (a borda preta onde ficam os furinhos). */
    public Color filmEdge() { return Color.web(dark ? "#0b0a09" : "#191815"); }
    /** O trecho na fita, onde não tem miniatura (embaixo da forma de onda, como a trilha de som do filme). */
    public Color filmFrame() { return Color.web("#2b2823"); }
    /** O que se escreve em cima da fita: sempre claro, nos dois lados do tema. */
    public Color filmInk() { return Color.web("#f4efe2"); }
    /** Os furinhos: no claro, a mesa aparece por eles; no escuro, a luz de baixo. */
    public Color filmHole() { return dark ? Color.web("#8f8877") : laneBg(); }
    /** Etiqueta de papel: os itens que não são o vídeo principal. */
    public Color label() { return Color.web(dark ? "#3b372f" : "#f4efe2"); }

    /** Letra da timeline desenhada à mão. */
    public javafx.scene.text.Font font(double size) { return javafx.scene.text.Font.font(family(), size); }
    public javafx.scene.text.Font bold(double size) { return javafx.scene.text.Font.font(family(), javafx.scene.text.FontWeight.BOLD, size); }
    private String family() { return film() && FilmFont.READY ? FilmFont.NAME : "Segoe UI"; }

    /** Esta letra só existe dentro do editor (o JavaFX não a acha sozinho): não pode ser oferecida para os textos do vídeo. */
    static boolean onlyForScreen(String family) { return FilmFont.NAME.equalsIgnoreCase(family); }

    /**
     * Letra da Película: a Bahnschrift, letra de placa que vem no Windows 10 e 11. O JavaFX não mostra fontes variáveis na
     * lista dele, mas abre o arquivo. Sem ela (Windows antigo), fica a Segoe UI. Só é aberta quando o tema é usado.
     */
    private static final class FilmFont {
        static final String NAME = "Bahnschrift";
        static final boolean READY = load();
        private static boolean load() {
            String win = System.getenv("WINDIR");
            java.nio.file.Path f = java.nio.file.Path.of(win == null ? "C:/Windows" : win, "Fonts", "bahnschrift.ttf");
            try (java.io.InputStream in = java.nio.file.Files.newInputStream(f)) {
                javafx.scene.text.Font font = javafx.scene.text.Font.loadFont(in, 13);
                return font != null && NAME.equals(font.getFamily());
            } catch (java.io.IOException | RuntimeException e) {
                return false;
            }
        }
    }

    public static Color textOn(Color c) {
        double l = 0.2126 * c.getRed() + 0.7152 * c.getGreen() + 0.0722 * c.getBlue();
        return l > 0.55 ? Color.web("#0b0d10") : Color.WHITE;
    }

    static String toHex(Color c) {
        return String.format("#%02x%02x%02x", (int) Math.round(c.getRed() * 255), (int) Math.round(c.getGreen() * 255), (int) Math.round(c.getBlue() * 255));
    }
}
