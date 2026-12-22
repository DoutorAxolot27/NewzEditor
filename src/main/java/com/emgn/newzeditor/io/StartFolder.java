package com.emgn.newzeditor.io;

import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Em que pasta abre cada janela de escolher arquivo: a última que você usou nela; se não houver, a pasta Vídeos do Windows.
 * Nunca a pasta do projeto só por ele estar aberto.
 */
public final class StartFolder {
    private static final Pattern REG = Pattern.compile("My Video\\s+REG_(?:EXPAND_)?SZ\\s+(.+)");
    private static Path videos;

    private StartFolder() {}

    /** last = a última pasta usada (pode ser vazia ou já não existir); notInside = pasta que não vale como última (null = todas valem). */
    public static Path pick(String last, Path notInside, Path videos) {
        if (last != null && !last.isBlank()) {
            try {
                Path p = Path.of(last).toAbsolutePath().normalize();
                if (Files.isDirectory(p) && (notInside == null || !p.startsWith(notInside.toAbsolutePath().normalize()))) return p;
            } catch (java.nio.file.InvalidPathException ignored) { } // preferência estragada: como se não houvesse
        }
        return videos;
    }

    /** A pasta Vídeos do usuário, também quando ele a mudou de disco (o Windows guarda o lugar no registro). */
    public static synchronized Path videos() {
        if (videos != null) return videos;
        Path home = Path.of(System.getProperty("user.home"));
        Path moved = fromRegistry();
        for (Path p : new Path[]{moved, home.resolve("Videos"), home})
            if (p != null && Files.isDirectory(p)) return videos = p;
        return home;
    }

    /** O caminho na resposta do "reg query", com as %VARIÁVEIS% trocadas; null se não estiver lá. */
    static Path parse(String regOutput) {
        Matcher m = REG.matcher(regOutput);
        if (!m.find()) return null;
        Matcher var = Pattern.compile("%([^%]+)%").matcher(m.group(1).trim());
        String s = var.replaceAll(r -> {
            String v = System.getenv(r.group(1));
            return Matcher.quoteReplacement(v == null ? r.group() : v);
        });
        try { return Path.of(s); } catch (java.nio.file.InvalidPathException e) { return null; }
    }

    private static Path fromRegistry() {
        try {
            Process p = new ProcessBuilder("reg", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\User Shell Folders", "/v", "My Video")
                    .redirectErrorStream(true).start();
            p.getOutputStream().close();
            if (!p.waitFor(2, TimeUnit.SECONDS)) { p.destroyForcibly(); return null; }
            String enc = System.getProperty("sun.jnu.encoding", "UTF-8"); // a resposta é curta: cabe no cano, dá para ler depois
            return parse(new String(p.getInputStream().readAllBytes(), Charset.forName(enc)));
        } catch (java.io.IOException | RuntimeException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
