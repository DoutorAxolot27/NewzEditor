package com.emgn.newzeditor.io;

import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static com.emgn.newzeditor.Idioma.t;

/**
 * Modelos (M5): blocos guardados para usar em qualquer projeto, numa pasta ao lado do editor:
 * <pre>modelos/&lt;nome&gt;/modelo.newz.json   (projeto v3 com a faixa principal vazia)
 * modelos/&lt;nome&gt;/midia/...           (cópias das mídias usadas)</pre>
 * No arquivo, os itens ficam nas faixas extras com {@code timelineStartMs} contado do começo do modelo (0)
 * e, se forem 2 ou mais, num bloco. O Claude lê e escreve o mesmo formato.
 */
public final class Models {
    public static final String DIR = "modelos", FILE = "modelo.newz.json";

    /** Um modelo lido do disco. */
    public record Model(String name, Path file, Project project, long durationMs, int items) {
        public Path dir() { return file.getParent(); }
    }

    private Path dir;

    public Models(Path dir) { this.dir = dir; }

    /** Preferência: a pasta escolhida nas Configurações (vazia = ao lado do editor). */
    public static final String PREF = "pastaModelos";

    /** A pasta escolhida ou, sem escolha, a que fica ao lado do editor (pasta onde ele roda). */
    public static Path defaultDir() {
        Path p = WorkFolder.pref(PREF);
        return p == null ? AppFolder.resolve(DIR) : p;
    }

    public Path dir() { return dir; }

    /** Troca a pasta (o autoteste usa uma cópia, nunca a do usuário). */
    public void useDir(Path d) { dir = d; }

    /** Modelos da pasta, por nome. Arquivo com defeito fica de fora. */
    public List<Model> list() {
        List<Model> out = new ArrayList<>();
        if (dir == null || !Files.isDirectory(dir)) return out;
        try (Stream<Path> s = Files.list(dir)) {
            for (Path d : s.filter(Files::isDirectory).toList()) {
                Model m = read(d.resolve(FILE));
                if (m != null) out.add(m);
            }
        } catch (IOException ignored) { }
        out.sort(Comparator.comparing(m -> m.name().toLowerCase(Locale.ROOT)));
        return out;
    }

    /** Lê um modelo; null se não existe ou não abre. */
    public static Model read(Path file) {
        if (!Files.isRegularFile(file)) return null;
        try {
            List<Problem> problems = new ArrayList<>();
            Project p = ProjectFile.parse(Files.readString(file, StandardCharsets.UTF_8), problems);
            if (p == null || problems.stream().anyMatch(Problem::isError)) return null;
            long end = 0;
            int n = 0;
            for (Project.Track t : p.extraTracks())
                for (Project.Clip c : t.clips) {
                    long s = c.timelineStartMs == null ? 0 : c.timelineStartMs;
                    end = Math.max(end, s + c.durationMs());
                    n++;
                }
            if (n == 0) return null;
            String name = p.title != null && !p.title.isBlank() ? p.title : file.getParent().getFileName().toString();
            return new Model(name, file, p, end, n);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Pasta que um nome de modelo usa. */
    public Path folderFor(String name) { return dir.resolve(ProjectStore.slug(name)); }

    public boolean exists(String name) { return Files.exists(folderFor(name)); }

    /** Itens que podem entrar num modelo: só os das faixas extras (a principal não entra em bloco). */
    public static List<Project.Clip> usable(Project src, Collection<String> ids) {
        List<Project.Clip> out = new ArrayList<>();
        for (String id : ids) {
            Project.Clip c = src.clip(id);
            Project.Track t = c == null ? null : src.trackOf(c);
            if (t != null && !t.main && !out.contains(c)) out.add(c);
        }
        return out;
    }

    /**
     * Guarda os itens como modelo: copia as mídias usadas para modelos/&lt;nome&gt;/midia/ e grava o modelo.newz.json.
     * Se já existe um modelo com esse nome, ele é trocado (quem chama pergunta antes).
     */
    public Model save(String name, Project src, Path srcDir, Collection<String> ids) throws IOException {
        List<Project.Clip> chosen = usable(src, ids);
        if (chosen.isEmpty()) throw new IOException(t("Escolha itens das faixas de cima (a faixa principal não entra em modelo)"));
        Timeline tl = new Timeline(src);
        long min = Long.MAX_VALUE;
        for (Project.Clip c : chosen) min = Math.min(min, tl.clipStartMs(c.id));

        // tudo numa pasta nova ao lado; só no fim troca a antiga (se havia)
        Files.createDirectories(dir);
        Path target = folderFor(name);
        Path work = dir.resolve(target.getFileName() + ".salvando");
        deleteTree(work);
        Files.createDirectories(work);
        try {
            Project copy = ProjectFile.copy(src);
            Set<String> ids0 = new HashSet<>();
            for (Project.Clip c : chosen) ids0.add(c.id);
            Project m = new Project();
            m.title = name;
            m.createdBy = "editor";
            Map<String, String> mediaIds = new HashMap<>();
            for (Project.Track t : copy.extraTracks()) {
                List<Project.Clip> mine = t.clips.stream().filter(c -> ids0.contains(c.id)).toList();
                if (mine.isEmpty()) continue;
                Project.Track nt = ClipEdit.newTrack(m, Project.TrackKind.VIDEO, null);
                if (copy.isBelowMain(t)) { m.tracks.remove(nt); m.tracks.add(m.tracks.indexOf(m.main), nt); } // mesma ordem, do mesmo lado
                if (t.label != null) nt.label = t.label;
                nt.volume = t.volume;
                for (Project.Clip c : mine) {
                    c.timelineStartMs = (c.timelineStartMs == null ? 0 : c.timelineStartMs) - min;
                    c.groupId = chosen.size() >= 2 ? "g1" : null;
                    if (c.mediaId != null && !mediaIds.containsKey(c.mediaId)) {
                        Project.Media sm = copy.media(c.mediaId);
                        Path real = sm == null ? null : MediaPaths.resolve(srcDir, sm.path);
                        if (real == null || !Files.isRegularFile(real))
                            throw new IOException(t("Não achei a mídia {0}", sm == null ? c.mediaId : sm.path));
                        Project.Media nm = new Project.Media();
                        nm.id = sm.id;
                        nm.path = ProjectStore.importMedia(work, real, ProjectStore.ImportMode.COPY);
                        nm.durationMs = sm.durationMs;
                        nm.label = sm.label;
                        m.media.add(nm);
                        mediaIds.put(c.mediaId, nm.id);
                    }
                    nt.clips.add(c);
                }
            }
            if (chosen.size() >= 2) {
                Project.Group g = new Project.Group();
                g.id = "g1";
                g.label = name;
                m.groups.add(g);
            }
            Files.writeString(work.resolve(FILE), ProjectFile.toJson(m), StandardCharsets.UTF_8);
            deleteTree(target);
            Files.move(work, target);
        } catch (IOException | RuntimeException e) {
            deleteTree(work);
            throw e;
        }
        Model saved = read(target.resolve(FILE));
        if (saved == null) throw new IOException(t("O modelo {0} foi gravado mas não abre", name));
        return saved;
    }

    /**
     * Copia as mídias do modelo para a pasta do projeto (midia/; reaproveita se já está lá igual).
     * Devolve, para cada mídia do modelo, o caminho que vai no projeto.
     */
    public static Map<String, String> copyMedia(Model model, Path projectDir) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        for (Project.Media m : model.project().media) {
            Path real = MediaPaths.resolve(model.dir(), m.path);
            if (!Files.isRegularFile(real)) throw new IOException(t("O modelo {0} perdeu a mídia {1}", model.name(), m.path));
            out.put(m.id, ProjectStore.importMedia(projectDir, real, ProjectStore.ImportMode.COPY));
        }
        return out;
    }

    /**
     * Põe o modelo no projeto a partir de {@code atMs}: IDs novos, cada faixa do modelo numa faixa livre do mesmo tipo
     * (ou numa faixa nova) e, com 2 ou mais itens, um bloco com o nome do modelo.
     *
     * @param paths o que {@link #copyMedia} devolveu
     * @return os IDs dos itens novos
     */
    public static List<String> insert(Project p, Model model, Map<String, String> paths, long atMs) {
        Project mc = ProjectFile.copy(model.project());
        long at = Math.max(0, atMs);
        Set<String> used = new HashSet<>();
        for (Project.Track t : p.tracks) for (Project.Clip c : t.clips) used.add(c.id);
        Map<String, String> mediaIds = new HashMap<>();
        for (Project.Media m : mc.media) {
            String path = paths.getOrDefault(m.id, m.path);
            Project.Media same = p.media.stream().filter(x -> x.path.equals(path)).findFirst().orElse(null);
            if (same == null) {
                same = new Project.Media();
                same.id = nextId("m", p.media.stream().map(x -> x.id).toList());
                same.path = path;
                same.durationMs = m.durationMs;
                same.label = m.label;
                p.media.add(same);
            }
            mediaIds.put(m.id, same.id);
        }
        List<String> made = new ArrayList<>();
        Set<Project.Track> taken = new HashSet<>();
        for (Project.Track mt : mc.extraTracks()) {
            if (mt.clips.isEmpty()) continue;
            Project.Track target = null;
            for (Project.Track t : p.extraTracks()) {
                if (p.isBelowMain(t) != mc.isBelowMain(mt) || t.locked || taken.contains(t)) continue;
                boolean free = true;
                for (Project.Clip c : mt.clips) {
                    long s = at + (c.timelineStartMs == null ? 0 : c.timelineStartMs), e = s + c.durationMs();
                    for (Project.Clip o : t.clips) {
                        long os = o.timelineStartMs == null ? 0 : o.timelineStartMs;
                        if (os < e && s < os + o.durationMs()) { free = false; break; }
                    }
                    if (!free) break;
                }
                if (free) { target = t; break; }
            }
            if (target == null) {
                target = ClipEdit.newTrack(p, mc.isBelowMain(mt) ? Project.TrackKind.AUDIO : Project.TrackKind.VIDEO, null);
                if (mt.label != null) target.label = mt.label;
                target.volume = mt.volume;
            }
            taken.add(target);
            for (Project.Clip c : mt.clips) {
                c.id = nextId(c.isText() ? "x" : "c", used);
                used.add(c.id);
                if (c.mediaId != null) c.mediaId = mediaIds.get(c.mediaId);
                c.timelineStartMs = at + (c.timelineStartMs == null ? 0 : c.timelineStartMs);
                c.groupId = null;
                target.clips.add(c);
                made.add(c.id);
            }
            target.clips.sort(Comparator.comparingLong(x -> x.timelineStartMs == null ? 0 : x.timelineStartMs));
        }
        if (made.size() >= 2) {
            String g = ClipEdit.group(p, made);
            if (g != null) p.group(g).label = model.name();
        }
        return made;
    }

    /** Apaga o modelo (a pasta dele, com as cópias das mídias). */
    public void delete(Model m) throws IOException {
        Path d = m.dir().toAbsolutePath().normalize();
        if (!d.getParent().equals(dir.toAbsolutePath().normalize())) throw new IOException(t("{0} não é um modelo", d));
        deleteTree(d);
    }

    private static String nextId(String prefix, Collection<String> existing) {
        int n = 1;
        while (existing.contains(prefix + n)) n++;
        return prefix + n;
    }

    private static void deleteTree(Path d) throws IOException {
        if (!Files.exists(d)) return;
        try (Stream<Path> s = Files.walk(d)) {
            for (Path f : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(f);
        }
    }
}
