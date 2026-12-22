package com.emgn.newzeditor.io;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Pastas vinculadas (ex.: "Músicas"): valem para <b>todos</b> os projetos e para o Claude.
 * Ficam em {@code pastas-vinculadas.json}, ao lado do editor:
 * <pre>{"format": "newzeditor-pastas", "pastas": [{"nome": "Músicas", "caminho": "G:/Musicas"}]}</pre>
 * As mídias dessas pastas (e subpastas) entram no projeto pelo caminho completo, sem cópia, e nunca são alteradas.
 */
public final class LinkedFolders {
    public static final String FILE = "pastas-vinculadas.json";
    /** Extensões que aparecem nas pastas (vídeo, áudio e imagem). */
    public static final Set<String> MEDIA_EXT = Set.of("mp4", "m4v", "mov", "mkv", "webm", "avi",
            "mp3", "wav", "m4a", "aac", "ogg", "opus", "flac", "png", "jpg", "jpeg", "jfif", "jpe", "webp", "bmp", "gif");

    public record Folder(String name, String path) {
        public Path dir() { return Path.of(path); }
    }

    private Path file;
    private final List<Folder> folders = new ArrayList<>();

    public LinkedFolders(Path file) {
        this.file = file;
        reload();
    }

    /** O arquivo ao lado do editor (pasta onde ele roda). */
    public static Path defaultFile() {
        return Path.of(FILE).toAbsolutePath().normalize();
    }

    public Path file() { return file; }

    /** Troca o arquivo (o autoteste usa uma cópia, nunca o do usuário). */
    public void useFile(Path f) {
        file = f;
        reload();
    }

    public List<Folder> folders() { return List.copyOf(folders); }

    /** Lê de novo (o Claude também pode mudar o arquivo). Arquivo com defeito = nenhuma pasta. */
    public void reload() {
        folders.clear();
        if (file == null || !Files.isRegularFile(file)) return;
        try {
            JsonElement root = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), JsonElement.class);
            if (root == null || !root.isJsonObject() || !root.getAsJsonObject().has("pastas")) return;
            for (JsonElement e : root.getAsJsonObject().getAsJsonArray("pastas")) {
                if (!e.isJsonObject()) continue;
                JsonObject o = e.getAsJsonObject();
                if (!o.has("caminho")) continue;
                String path = o.get("caminho").getAsString().replace('\\', '/');
                String name = o.has("nome") ? o.get("nome").getAsString() : Path.of(path).getFileName() == null ? path : Path.of(path).getFileName().toString();
                folders.add(new Folder(name, path));
            }
        } catch (IOException | RuntimeException e) {
            folders.clear();
        }
    }

    /** Vincula uma pasta (se ainda não está). Devolve false se já estava. */
    public boolean add(Path dir) throws IOException {
        String path = dir.toAbsolutePath().normalize().toString().replace('\\', '/');
        for (Folder f : folders) if (f.path().equalsIgnoreCase(path)) return false;
        String name = dir.getFileName() == null ? path : dir.getFileName().toString();
        folders.add(new Folder(name, path));
        save();
        return true;
    }

    public void remove(Folder f) throws IOException {
        folders.removeIf(x -> x.path().equals(f.path()));
        save();
    }

    private void save() throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("format", "newzeditor-pastas");
        root.addProperty("leiaMe", "Pastas que valem para todos os projetos. As mídias entram pelo caminho completo (com /) e nunca são alteradas.");
        JsonArray arr = new JsonArray();
        for (Folder f : folders) {
            JsonObject o = new JsonObject();
            o.addProperty("nome", f.name());
            o.addProperty("caminho", f.path());
            arr.add(o);
        }
        root.add("pastas", arr);
        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, gson.toJson(root) + "\n", StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    /** Subpastas e mídias de uma pasta, em ordem alfabética (pastas primeiro). Pastas ocultas ficam de fora. */
    public static List<Path> children(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) return List.of();
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> {
                        String n = p.getFileName().toString();
                        if (n.startsWith(".")) return false;
                        return Files.isDirectory(p) || isMedia(p);
                    })
                    .sorted(Comparator.comparing((Path p) -> !Files.isDirectory(p))
                            .thenComparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    public static boolean isMedia(Path p) {
        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
        int i = n.lastIndexOf('.');
        return i > 0 && MEDIA_EXT.contains(n.substring(i + 1));
    }

    /** Caminho para o JSON do projeto: completo, com / (igual ao "usar de onde está"). */
    public static String jsonPath(Path f) {
        return f.toAbsolutePath().normalize().toString().replace('\\', '/');
    }

    /** Lista para o pedido da IA: cada pasta, com as subpastas e mídias (até {@code max} arquivos no total). */
    public String catalog(int max) {
        StringBuilder sb = new StringBuilder();
        int[] count = {0};
        for (Folder f : folders) {
            sb.append("- ").append(f.name()).append(": ").append(f.path()).append('\n');
            walk(f.dir(), "    ", sb, count, max);
        }
        if (count[0] >= max) sb.append("  (lista cortada em ").append(max).append(" arquivos)\n");
        return sb.toString();
    }

    private static void walk(Path dir, String indent, StringBuilder sb, int[] count, int max) {
        for (Path p : children(dir)) {
            if (count[0] >= max) return;
            if (Files.isDirectory(p)) {
                sb.append(indent).append(p.getFileName()).append("/\n");
                walk(p, indent + "  ", sb, count, max);
            } else {
                sb.append(indent).append(p.getFileName()).append('\n');
                count[0]++;
            }
        }
    }
}
