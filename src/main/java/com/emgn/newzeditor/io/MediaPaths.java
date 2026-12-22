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

    /** Extensões de imagem parada (.jfif e .jpe são JPG comuns, com outro nome). A lista vale para o editor inteiro. */
    public static final java.util.Set<String> IMAGE_EXT = java.util.Set.of("png", "jpg", "jpeg", "jfif", "jpe", "webp", "bmp");

    private static String ext(String path) {
        String s = path == null ? "" : path.toLowerCase(java.util.Locale.ROOT);
        return s.substring(s.lastIndexOf('.') + 1);
    }

    /** Imagem parada (PNG, JPG…): não tem duração própria. */
    public static boolean isImage(String path) { return IMAGE_EXT.contains(ext(path)); }

    /** GIF: tem quadros e duração, mas repete do começo até o fim do trecho. */
    public static boolean isGif(String path) { return "gif".equals(ext(path)); }

    /** Pode ficar na tela o tempo que quiser: imagem parada ou GIF (que repete). */
    public static boolean anyLength(String path) { return isImage(path) || isGif(path); }

    /** Tempo com que a mídia entra na timeline: imagem, 5 s; GIF, 5 s ou o tempo dele, se for maior; -1 = não se sabe. */
    public static long startLength(String path, Long durationMs) {
        if (isImage(path)) return 5000;
        if (isGif(path)) return Math.max(5000, durationMs == null ? 0 : durationMs);
        return durationMs == null ? -1 : durationMs;
    }

    /** O JavaFX abre esta imagem sozinho? (WebP ele não abre; o GIF dele não segue a agulha.) */
    public static boolean fxShows(String path) { return isImage(path) && !"webp".equals(ext(path)) && !FX_FAILED.contains(path); }

    /** Imagens que o JavaFX tentou e não abriu (ex.: um WebP com nome de .png): daí em diante quem lê é o ffmpeg. */
    private static final java.util.Set<String> FX_FAILED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** @return true na primeira vez */
    public static boolean fxFailed(Path file) { return FX_FAILED.add(file.toString()); }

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
