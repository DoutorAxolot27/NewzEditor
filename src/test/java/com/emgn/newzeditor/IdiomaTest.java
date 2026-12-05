package com.emgn.newzeditor;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Todo texto marcado com t(…), n(…) ou k(…) no código tem tradução em inglês e espanhol, com os mesmos {0}, {1}… */
class IdiomaTest {

    static final Path SRC = Path.of(System.getProperty("newz.root", ".")).resolve("src/main/java");
    private static final Pattern CALL = Pattern.compile("(?<![\\w.])[tnk]\\(");
    private static final Pattern HOLE = Pattern.compile("\\{\\d+}");

    /** Os textos em português marcados no código (são as chaves dos arquivos de idioma). */
    static TreeSet<String> keysInCode() throws IOException {
        TreeSet<String> keys = new TreeSet<>();
        List<Path> files;
        try (Stream<Path> s = Files.walk(SRC)) { files = s.filter(p -> p.toString().endsWith(".java")).toList(); }
        for (Path f : files) {
            if (f.getFileName().toString().equals("AutoTest.java")) continue;
            String src = Files.readString(f, StandardCharsets.UTF_8);
            Matcher m = CALL.matcher(src);
            while (m.find()) keys.addAll(literalsAtDepth1(src, m.end()));
        }
        return keys;
    }

    /** Strings soltas (profundidade 1) entre o "(" em start-1 e o ")" que fecha. */
    static List<String> literalsAtDepth1(String s, int start) {
        List<String> out = new ArrayList<>();
        int depth = 1;
        for (int i = start; i < s.length() && depth > 0; i++) {
            char c = s.charAt(i);
            if (c == '"') {
                StringBuilder sb = new StringBuilder();
                int j = i + 1;
                for (; j < s.length() && s.charAt(j) != '"'; j++) {
                    char d = s.charAt(j);
                    if (d == '\\') {
                        char e = s.charAt(++j);
                        sb.append(switch (e) { case 'n' -> '\n'; case 't' -> '\t'; default -> e; });
                    } else sb.append(d);
                }
                if (depth == 1) out.add(sb.toString());
                i = j;
            } else if (c == '\'') {
                i += s.charAt(i + 1) == '\\' ? 3 : 2;
            } else if (c == '(') depth++;
            else if (c == ')') depth--;
        }
        return out;
    }

    static TreeSet<String> holes(String s) {
        TreeSet<String> h = new TreeSet<>();
        Matcher m = HOLE.matcher(s);
        while (m.find()) h.add(m.group());
        return h;
    }

    @Test
    void todoTextoTemTraducao() throws IOException {
        TreeSet<String> keys = keysInCode();
        // lista para quem for traduzir (build/ fica fora do git); \n vira \\n para caber numa linha
        Path list = Path.of(System.getProperty("newz.root", ".")).resolve("build/idioma-chaves.txt");
        Files.createDirectories(list.getParent());
        Files.write(list, keys.stream().map(k -> k.replace("\n", "\\n")).toList(), StandardCharsets.UTF_8);
        assertTrue(keys.size() > 300, "achou só " + keys.size() + " textos: o leitor do código quebrou?");
        for (String lang : List.of("en", "es")) {
            Map<String, String> dict = Idioma.load(lang);
            List<String> missing = new ArrayList<>(), badHoles = new ArrayList<>();
            for (String k : keys) {
                String v = dict.get(k);
                if (v == null || v.isBlank()) missing.add(k);
                else if (!holes(k).equals(holes(v))) badHoles.add(k + "  →  " + v);
            }
            assertTrue(missing.isEmpty(), lang + ": faltam " + missing.size() + " traduções:\n" + String.join("\n", missing));
            assertTrue(badHoles.isEmpty(), lang + ": {0}/{1} diferentes:\n" + String.join("\n", badHoles));
        }
    }

    @Test
    void trocaDeIdiomaEPreenchimento() {
        try {
            Idioma.use("en");
            assertEquals("Save", Idioma.t("Salvar"));
            assertEquals("Clip c3 deleted", Idioma.t("Trecho {0} apagado", "c3"));
            assertEquals("1 clip", Idioma.n(1, "{0} trecho", "{0} trechos"));
            assertEquals("Texto que não existe", Idioma.t("Texto que não existe")); // sem tradução: fica em português
            Idioma.use("es");
            assertEquals("Guardar", Idioma.t("Salvar"));
        } finally {
            Idioma.use("pt");
        }
        assertEquals("Salvar", Idioma.t("Salvar"));
    }
}
