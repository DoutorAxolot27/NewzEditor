package com.emgn.newzeditor.io;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Em que pé está cada vídeo no menu inicial: falta editar (o normal), editado mas não exportado, ou exportado.
 * Fica num arquivo ao lado do projeto ({@code .newz-situacao.json}: {"projeto.newz.json": "editado"}), fora do formato do
 * projeto: acompanha a pasta quando ela muda de nome e outro programa pode ler.
 */
public enum ProjectStatus {
    TO_EDIT(""), EDITED("editado"), EXPORTED("exportado");

    public static final String FILE = ".newz-situacao.json";
    private final String code;

    ProjectStatus(String code) { this.code = code; }

    public static ProjectStatus of(Path project) {
        JsonObject all = read(project);
        JsonElement v = all.get(project.getFileName().toString());
        if (v != null && v.isJsonPrimitive())
            for (ProjectStatus s : values()) if (s != TO_EDIT && s.code.equals(v.getAsString())) return s;
        return TO_EDIT;
    }

    /** Guarda a situação. "Falta editar" tira o projeto do arquivo; arquivo sem nenhum projeto é apagado. */
    public static void set(Path project, ProjectStatus s) throws IOException {
        JsonObject all = read(project);
        String name = project.getFileName().toString();
        if (s == TO_EDIT) all.remove(name); else all.addProperty(name, s.code);
        Path f = file(project);
        if (all.size() == 0) Files.deleteIfExists(f);
        else Files.writeString(f, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(all), StandardCharsets.UTF_8);
    }

    private static Path file(Path project) { return project.toAbsolutePath().normalize().resolveSibling(FILE); }

    private static JsonObject read(Path project) {
        try {
            Path f = file(project);
            if (!Files.isRegularFile(f)) return new JsonObject();
            JsonElement root = new Gson().fromJson(Files.readString(f, StandardCharsets.UTF_8), JsonElement.class);
            return root != null && root.isJsonObject() ? root.getAsJsonObject() : new JsonObject();
        } catch (IOException | RuntimeException e) {
            return new JsonObject(); // arquivo estragado: como se ninguém estivesse marcado
        }
    }
}
