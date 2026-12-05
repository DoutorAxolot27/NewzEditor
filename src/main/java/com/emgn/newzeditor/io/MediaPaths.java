package com.emgn.newzeditor.io;

import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * Caminhos de mídia no projeto, sempre com '/'.
 * Relativo à pasta do projeto (recomendado, portátil) ou completo (ex.: "E:/videos/a.mp4": só funciona neste computador).
 */
public final class MediaPaths {
    private static final Pattern WINDOWS_DRIVE = Pattern.compile("^[A-Za-z]:/.*");

    private MediaPaths() {}

    /** Diz o que está errado no caminho (erro), ou null se ele pode ser usado. */
    public static String portabilityIssue(String path) {
        if (path == null || path.isBlank()) return "caminho vazio";
        if (path.indexOf('\\') >= 0) return "use '/' em vez de '\\' (" + path + ")";
        return null;
    }

    /** Caminho completo (de disco), em vez de relativo à pasta do projeto. */
    public static boolean isAbsolute(String path) {
        return path != null && (path.startsWith("/") || WINDOWS_DRIVE.matcher(path).matches());
    }

    /** Imagem parada (PNG, JPG…): não tem duração própria. */
    public static boolean isImage(String path) {
        String s = path == null ? "" : path.toLowerCase(java.util.Locale.ROOT);
        return s.endsWith(".png") || s.endsWith(".jpg") || s.endsWith(".jpeg") || s.endsWith(".webp") || s.endsWith(".bmp");
    }

    public static Path resolve(Path projectDir, String path) {
        if (isAbsolute(path)) return Path.of(path).toAbsolutePath().normalize();
        Path p = projectDir;
        for (String part : path.split("/")) {
            if (!part.isEmpty() && !part.equals(".")) p = p.resolve(part);
        }
        return p.normalize();
    }

    /** Caminho relativo com '/', ou null se não dá para relativizar (ex.: outro disco no Windows). */
    public static String toPortable(Path projectDir, Path file) {
        try {
            Path rel = projectDir.toAbsolutePath().normalize().relativize(file.toAbsolutePath().normalize());
            StringBuilder sb = new StringBuilder();
            for (Path part : rel) {
                if (sb.length() > 0) sb.append('/');
                sb.append(part);
            }
            return sb.length() == 0 ? null : sb.toString();
        } catch (IllegalArgumentException differentRoot) {
            return null;
        }
    }
}
