package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.Project;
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
import java.util.List;

/**
 * As cores que o usuário guardou com um nome (ex.: "Minecraft do canal"): valem para <b>todos</b> os projetos e para o Claude.
 * Ficam em {@code cores-salvas.json}, ao lado do editor:
 * <pre>{"format": "newzeditor-cores", "cores": [{"nome": "Minecraft do canal", "color": {"saturation": 15, "contrast": 10}}]}</pre>
 * "color" tem os mesmos campos do "color" de um projeto, sem desfoque nem transparência.
 */
public final class SavedColors {
    public static final String FILE = "cores-salvas.json";

    public record Saved(String name, Project.ColorAdjust color) {}

    private Path file;
    private final List<Saved> all = new ArrayList<>();
    private boolean damaged; // tem coisa no arquivo que não deu para entender

    public SavedColors(Path file) { useFile(file); }

    public static Path defaultFile() { return AppFolder.resolve(FILE); }

    /** Troca o arquivo (o autoteste usa uma cópia, nunca o do usuário). */
    public void useFile(Path f) {
        file = f;
        reload();
    }

    public List<Saved> all() { return List.copyOf(all); }

    /** Lê de novo (o Claude também pode mudar o arquivo). O que não der para entender fica de fora. */
    public void reload() {
        all.clear();
        damaged = false;
        if (file == null || !Files.isRegularFile(file)) return;
        try {
            JsonElement root = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), JsonElement.class);
            if (root == null || !root.isJsonObject() || !root.getAsJsonObject().has("cores")) { damaged = true; return; }
            for (JsonElement e : root.getAsJsonObject().getAsJsonArray("cores")) {
                if (!e.isJsonObject() || !e.getAsJsonObject().has("nome")) { damaged = true; continue; }
                Project.ColorAdjust c = ProjectFile.colorFrom(e.getAsJsonObject());
                if (c != null && c.hasLook()) all.add(new Saved(e.getAsJsonObject().get("nome").getAsString(), new Project.ColorAdjust().withLook(c)));
                else damaged = true;
            }
        } catch (IOException | RuntimeException e) {
            all.clear();
            damaged = true;
        }
    }

    /** Já existe uma com este nome? */
    public boolean exists(String name) { return all.stream().anyMatch(s -> s.name().equalsIgnoreCase(name.trim())); }

    /** Guarda com este nome; se já existe, troca (no mesmo lugar da lista). */
    public void save(String name, Project.ColorAdjust color) throws IOException {
        reload();
        Saved s = new Saved(name.trim(), new Project.ColorAdjust().withLook(color));
        for (int i = 0; i < all.size(); i++) if (all.get(i).name().equalsIgnoreCase(s.name())) { all.set(i, s); write(); return; }
        all.add(s);
        write();
    }

    public void remove(String name) throws IOException {
        reload();
        if (all.removeIf(s -> s.name().equals(name))) write();
    }

    /** Arquivo com erro (ex.: mexido à mão): antes de gravar por cima, o que estava lá fica guardado em .bak. */
    private void write() throws IOException {
        if (damaged && Files.isRegularFile(file)) {
            Path bak = file.resolveSibling(file.getFileName() + ".bak");
            for (int i = 2; Files.exists(bak); i++) bak = file.resolveSibling(file.getFileName() + "." + i + ".bak");
            Files.copy(file, bak);
            damaged = false;
        }
        JsonObject root = new JsonObject();
        root.addProperty("format", "newzeditor-cores");
        root.addProperty("leiaMe", "Cores salvas com nome, para usar em qualquer projeto. Os campos de color são os do projeto (docs/FORMATO.md).");
        JsonArray arr = new JsonArray();
        for (Saved s : all) {
            JsonObject o = new JsonObject();
            o.addProperty("nome", s.name());
            o.add("color", ProjectFile.colorTo(s.color()));
            arr.add(o);
        }
        root.add("cores", arr);
        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, gson.toJson(root) + "\n", StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
    }
}
