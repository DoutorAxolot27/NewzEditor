package com.emgn.newzeditor;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.prefs.Preferences;

/**
 * Idioma da janela. O texto em português escrito no código é a própria chave:
 * {@code t("Salvar")} devolve "Save" em inglês. As traduções ficam em
 * {@code src/main/resources/idiomas/<código>.json} ({"texto em português": "tradução"}).
 * Texto sem tradução aparece em português (nunca some).
 * Partes que mudam vão como {0}, {1}…: {@code t("Trecho {0} apagado", id)}.
 * O idioma vale ao abrir o editor (fica nas preferências, chave "idioma").
 */
public final class Idioma {
    private Idioma() {}

    /** Código, nome no próprio idioma. */
    public record Lang(String code, String name) {}

    public static final List<Lang> LANGS = List.of(
            new Lang("pt", "Português (Brasil)"),
            new Lang("en", "English"),
            new Lang("es", "Español"));

    /** O mesmo nó de preferências do editor (ui.EditorApp). */
    static final Preferences PREFS = Preferences.userRoot().node("com/emgn/newzeditor/ui");

    private static String code;
    private static Map<String, String> dict = Map.of();

    static {
        // -Dnewz.idioma=pt (os testes usam isso: conferem textos em português)
        String forced = System.getProperty("newz.idioma");
        String saved = PREFS.get("idioma", null);
        use(forced != null ? forced : saved != null ? saved : systemDefault());
    }

    /** Idioma do Windows, se o editor tiver; senão português. */
    static String systemDefault() {
        String sys = Locale.getDefault().getLanguage();
        return LANGS.stream().anyMatch(l -> l.code().equals(sys)) ? sys : "pt";
    }

    public static String code() { return code; }

    /** Escolha do usuário: grava e vale ao abrir o editor de novo. */
    public static void save(String c) { PREFS.put("idioma", c); }

    /** Idioma salvo (o que vai valer ao abrir de novo). */
    public static String saved() { return PREFS.get("idioma", code); }

    /** Troca agora, sem gravar (autoteste, linha de comando). */
    public static void use(String c) {
        code = LANGS.stream().anyMatch(l -> l.code().equals(c)) ? c : "pt";
        dict = code.equals("pt") ? Map.of() : load(code);
    }

    /** Lê idiomas/<c>.json (só para o teste que confere as traduções). */
    public static Map<String, String> load(String c) {
        Map<String, String> m = new HashMap<>();
        try (InputStream in = Idioma.class.getResourceAsStream("/idiomas/" + c + ".json")) {
            if (in == null) return m;
            JsonObject o = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String k : o.keySet()) if (!k.startsWith("//")) m.put(k, o.get(k).getAsString());
        } catch (Exception e) {
            System.err.println("Idioma " + c + ": " + e.getMessage());
        }
        return m;
    }

    /** Texto no idioma atual; {0}, {1}… viram os valores. */
    public static String t(String pt, Object... args) {
        String s = dict.getOrDefault(pt, pt);
        for (int i = 0; i < args.length; i++) s = s.replace("{" + i + "}", String.valueOf(args[i]));
        return s;
    }

    /** Marca um texto para tradução sem traduzir agora (nome de atalho: é a chave; traduz só ao mostrar). */
    public static String k(String pt) { return pt; }

    /** "1 trecho" / "3 trechos": escolhe a forma pelo número (as duas são traduzidas). */
    public static String n(long count, String one, String many) {
        return t(count == 1 ? one : many, count);
    }
}
