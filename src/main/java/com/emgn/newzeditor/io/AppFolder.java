package com.emgn.newzeditor.io;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.prefs.Preferences;

/**
 * Onde o editor guarda as coisas dele (projetos, modelos, pastas vinculadas, diários e preferências) e onde estão o ffmpeg e o
 * ffprobe. Quem roda pelo código, ou pelo programa instalado a partir dele, continua usando a pasta do código. No programa
 * baixado do GitHub (o NewzEditor.cfg dele traz -Dnewz.baixado=true) tudo fica na pasta "NewzEditor" dentro de Vídeos, com as
 * preferências separadas: baixar o programa num computador que já tem o editor não mexe no que está lá.
 */
public final class AppFolder {
    /** É o programa baixado do GitHub? */
    public static final boolean DOWNLOADED = Boolean.getBoolean("newz.baixado");

    private AppFolder() {}

    /** A pasta do editor. A variável NEWZ_PASTA troca (é como os testes não encostam nos vídeos de ninguém). */
    public static Path dir() { return dir(DOWNLOADED, System.getenv("NEWZ_PASTA")); }

    static Path dir(boolean downloaded, String chosen) {
        Path p = !downloaded ? Path.of("") : chosen != null && !chosen.isBlank() ? Path.of(chosen) : StartFolder.videos().resolve("NewzEditor");
        return p.toAbsolutePath().normalize();
    }

    public static Path resolve(String name) { return dir().resolve(name); }

    /** As preferências do editor (as do programa baixado ficam à parte). */
    public static Preferences prefs() { return Preferences.userRoot().node(DOWNLOADED ? "com/emgn/newzeditor/baixado" : "com/emgn/newzeditor/ui"); }

    public static String ffmpeg() { return tool("ffmpeg", System.getenv("NEWZ_FFMPEG"), programDir()); }

    public static String ffprobe() { return tool("ffprobe", System.getenv("NEWZ_FFPROBE"), programDir()); }

    /** O da variável de ambiente; senão o que veio junto do programa (pasta ffmpeg ao lado do NewzEditor.exe); senão o do PATH. */
    static String tool(String name, String env, Path program) {
        if (env != null && !env.isBlank()) return env;
        if (program != null) {
            Path own = program.resolve("ffmpeg").resolve(name + ".exe");
            if (Files.isRegularFile(own)) return own.toString();
        }
        return name;
    }

    private static Path programDir;

    /** A pasta do NewzEditor.exe (o .jar fica em app, dentro dela); null se não der para saber. */
    private static synchronized Path programDir() {
        if (programDir == null) {
            try {
                programDir = Path.of(AppFolder.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent().getParent();
            } catch (Exception e) {
                return null;
            }
        }
        return programDir;
    }

    /** O ffmpeg e o ffprobe abrem? Leva uns décimos de segundo: não chame na linha da janela. */
    public static boolean toolsWork() { return works(ffmpeg()) && works(ffprobe()); }

    static boolean works(String tool) {
        try {
            Process p = new ProcessBuilder(tool, "-version").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (p.waitFor(30, TimeUnit.SECONDS)) return p.exitValue() == 0;
            p.destroyForcibly();
            return true; // demorou, mas abriu
        } catch (java.io.IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        }
    }
}
