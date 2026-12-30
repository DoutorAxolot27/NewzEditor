package com.emgn.newzeditor;

import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.io.ProjectValidator;
import com.emgn.newzeditor.model.BlurRegion;
import com.emgn.newzeditor.model.ClipEdit;
import com.emgn.newzeditor.model.LinkedAudio;
import com.emgn.newzeditor.model.Problem;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.Timeline;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Milhares de edições ao acaso na timeline (dividir, arrastar, cortar pelas bordas, juntar em bloco, copiar e colar,
 * apagar um pedaço, mudar a velocidade), como quem mexe rápido. Depois de cada uma o projeto tem de continuar certo:
 * nada em cima de nada, faixa travada igual, edição recusada sem mudar nada. É onde os outros editores mais quebram.
 */
class TimelineFuzzTest {
    @TempDir static Path tmp;

    private static Project.Clip clip(Project p, String id, String media, Long at, long in, long out) {
        Project.Clip c = new Project.Clip();
        c.id = id; c.mediaId = media; c.timelineStartMs = at; c.sourceInMs = in; c.sourceOutMs = out;
        return c;
    }

    private static Project.Track track(Project p, String id, boolean below, Project.Clip... clips) {
        Project.Track t = new Project.Track();
        t.id = id; t.kind = Project.TrackKind.ANY;
        t.clips.addAll(List.of(clips));
        if (below) p.tracks.add(0, t); else p.tracks.add(t);
        return t;
    }

    private static Project start() {
        Project p = new Project();
        p.title = "fuzz";
        for (String[] m : new String[][]{{"m1", "jogo.mp4", "60000"}, {"m2", "jogo (áudio 1).m4a", "60000"}, {"m3", "foto.png", "5000"}, {"m4", "musica.mp3", "90000"}}) {
            Project.Media x = new Project.Media();
            x.id = m[0]; x.path = m[1]; x.durationMs = Long.parseLong(m[2]);
            p.media.add(x);
        }
        long at = 0;
        List<Project.Clip> sound = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            Project.Clip c = clip(p, "c" + (i + 1), "m1", null, i * 9000L, i * 9000L + 5000 + i * 300);
            c.speed = new Double[]{null, 0.25, null, 2.0, 37.0, 3.0}[i];
            p.clips.add(c);
            Project.Clip a = clip(p, "a" + (i + 1), "m2", at, c.sourceInMs, c.sourceOutMs);
            a.speed = c.speed;
            sound.add(a);
            at += c.durationMs();
        }
        track(p, "som", true, sound.toArray(new Project.Clip[0]));
        track(p, "musica", true, clip(p, "mu1", "m4", 0L, 0, 20000));
        Project.Clip blur = clip(p, "b1", "m1", 500L, 500, 4000);
        blur.volume = 0.0;
        blur.color = new Project.ColorAdjust();
        blur.color.blur = 60;
        blur.transform = new Project.Transform();
        blur.transform.crop = new double[]{0.2, 0.2, 0.5, 0.5};
        track(p, "f1", false, blur, clip(p, "i1", "m3", 9000L, 0, 3000), clip(p, "o1", "m1", 14000L, 20000, 24000));
        track(p, "f2", false, com.emgn.newzeditor.ui.TextRenderer.newTextClip("x1", 1000, 2000, "OI"), com.emgn.newzeditor.ui.TextRenderer.newTextClip("x2", 6000, 2500, "TCHAU"));
        track(p, "travada", false, clip(p, "z1", "m3", 2000L, 0, 3000)).locked = true;
        Project.Caption cap = new Project.Caption();
        cap.id = "t1"; cap.clipId = "c2"; cap.startMs = 500; cap.endMs = 2500; cap.text = "legenda";
        p.captions.add(cap);
        return p;
    }

    private static long near(Random r, long v) { return v + (r.nextInt(3) == 0 ? r.nextInt(5) - 2 : r.nextInt(6000) - 3000); }

    /** Uma edição ao acaso; devolve o que foi feito. */
    private static String step(Project p, Random r, Project[] clipboard) {
        List<Project.Clip> all = p.allClips();
        if (all.isEmpty()) return "nada";
        Timeline tl = new Timeline(p);
        long total = Math.max(1, tl.totalMs());
        Project.Clip c = all.get(r.nextInt(all.size()));
        List<String> some = new ArrayList<>();
        for (Project.Clip x : all) if (r.nextInt(5) == 0) some.add(x.id);
        String before = ProjectFile.toJson(p);
        ClipEdit.Op op = null;
        String did;
        switch (r.nextInt(17)) {
            case 0, 1 -> { long at = near(r, (long) (r.nextDouble() * total)); did = "dividir em " + at + " -> " + ClipEdit.split(p, at, r.nextBoolean() ? c.id : null); }
            case 2 -> { op = ClipEdit.Op.of(ClipEdit.Kind.TRIM_IN, c.id, near(r, 0)); did = "" + op; }
            case 3 -> { op = ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, c.id, near(r, 0)); did = "" + op; }
            case 4, 5 -> {
                String to = switch (r.nextInt(4)) { case 0 -> ClipEdit.NEW_TRACK; case 1 -> ClipEdit.NEW_TRACK_BELOW; default -> p.tracks.get(r.nextInt(p.tracks.size())).id; };
                op = to.equals(p.main.id) ? ClipEdit.Op.toMain(c.id, to, r.nextInt(p.clips.size() + 1)) : ClipEdit.Op.move(c.id, near(r, 0), to, r.nextInt(3) * 1500L);
                did = "" + op;
            }
            case 6 -> { op = ClipEdit.Op.reorder(p.clips.isEmpty() ? c.id : p.clips.get(r.nextInt(p.clips.size())).id, r.nextInt(p.clips.size() + 1)); did = "" + op; }
            case 7 -> { if (some.isEmpty()) return "nada"; op = ClipEdit.Op.moveMany(some, near(r, 0)); did = "" + op; }
            case 8 -> did = "bloco " + some + " -> " + ClipEdit.group(p, some);
            case 9 -> {
                if (clipboard[0] == null || r.nextBoolean()) { clipboard[0] = ProjectFile.copy(p); clipboard[1] = null; return "copiar"; }
                List<String> ids = new ArrayList<>();
                for (Project.Clip x : clipboard[0].allClips()) if (r.nextInt(6) == 0) ids.add(x.id);
                if (ids.isEmpty()) return "nada";
                long at = Math.max(0, near(r, (long) (r.nextDouble() * total)));
                did = "colar " + ids + " em " + at + " -> " + ClipEdit.paste(p, ProjectFile.copy(clipboard[0]), ids, at, r.nextInt(p.clips.size() + 1));
            }
            case 10 -> { long s = (long) (r.nextDouble() * total), e = s + r.nextInt(3000); did = "apagar de " + s + " a " + e + " -> " + ClipEdit.deleteRange(p, s, e); }
            case 11, 12 -> { // Delete em um ou vários, e vídeo novo no meio da principal: o que vem depois anda junto
                if (r.nextInt(3) == 0) {
                    String id = "n" + (all.stream().filter(x -> x.id.startsWith("n")).mapToInt(x -> Integer.parseInt(x.id.substring(1))).max().orElse(0) + 1);
                    long in = r.nextInt(50000);
                    Project.Clip x = clip(p, id, "m1", null, in, in + 200 + r.nextInt(6000));
                    x.speed = new Double[]{null, null, null, 1.7, 9.0, 100.0}[r.nextInt(6)]; // a 100×, às vezes dura só uns ms
                    int at = r.nextInt(p.clips.size() + 1);
                    did = "pôr " + id + " na posição " + at + " -> " + ClipEdit.insert(p, at, x, true);
                } else {
                    List<String> ids = new ArrayList<>(r.nextBoolean() ? some : List.of(c.id));
                    ids.removeIf(id -> p.trackOf(p.clip(id)).locked);
                    if (ids.isEmpty()) return "nada";
                    did = "apagar " + ids + " -> " + ClipEdit.delete(p, ids, true);
                }
            }
            case 14 -> { // soltar vários arquivos numa faixa extra (ou nova)
                int next = all.stream().filter(x -> x.id.matches("r\\d+")).mapToInt(x -> Integer.parseInt(x.id.substring(1))).max().orElse(0) + 1;
                List<Project.Clip> run = new ArrayList<>();
                long at = Math.max(0, near(r, (long) (r.nextDouble() * total)));
                for (int i = 0; i < 1 + r.nextInt(3); i++) {
                    Project.Clip x = clip(p, "r" + (next + i), new String[]{"m1", "m3", "m4"}[r.nextInt(3)], at, 0, 300 + r.nextInt(4000));
                    at += x.durationMs();
                    run.add(x);
                }
                String to = p.tracks.get(r.nextInt(p.tracks.size())).id, near = r.nextBoolean() ? null : p.tracks.get(r.nextInt(p.tracks.size())).id;
                did = "soltar " + run.size() + " em " + to + " -> " + ClipEdit.placeRun(p, run, r.nextBoolean() ? Project.TrackKind.AUDIO : Project.TrackKind.VIDEO, near == null ? to : null, near).id;
            }
            case 15 -> did = "áudio de volta em " + c.id + " -> " + ClipEdit.placeSplits(p, c);
            case 16 -> { // o desfoque inteiro: esticar, encurtar e levar
                List<Project.Clip> blurs = all.stream().filter(x -> BlurRegion.is(p, x)).toList();
                if (blurs.isEmpty()) return "nada";
                String id = blurs.get(r.nextInt(blurs.size())).id;
                op = switch (r.nextInt(4)) {
                    case 0 -> ClipEdit.Op.of(ClipEdit.Kind.TRIM_IN, id, 2 * near(r, 0));
                    case 1, 2 -> ClipEdit.Op.of(ClipEdit.Kind.TRIM_OUT, id, 2 * near(r, 0));
                    default -> ClipEdit.Op.move(id, near(r, 0), r.nextInt(3) == 0 ? ClipEdit.NEW_TRACK : null);
                };
                did = "" + op;
            }
            default -> {
                if (p.trackOf(c).locked || c.isText() || p.trackOf(c).clips.size() > 40) return "nada";
                p.trackOf(c).clips.remove(c);
                p.captions.removeIf(x -> x.clipId.equals(c.id));
                did = "apagar " + c.id;
            }
        }
        if (op != null) {
            String no = ClipEdit.apply(p, op);
            if (no != null) assertEquals(before, ProjectFile.toJson(p), "recusou (" + no + ") mas mudou o projeto: " + op);
            did += no == null ? "" : " (recusado: " + no + ")";
        }
        return did;
    }

    @Test
    void milharesDeEdicoesAoAcasoNaoEstragamOProjeto() throws Exception {
        for (Project.Media m : start().media) Files.writeString(tmp.resolve(m.path), "x");
        MediaProbe probe = f -> java.util.OptionalLong.of(f.toString().endsWith("mp3") ? 90000L : f.toString().endsWith("png") ? 5000L : 60000L);
        java.util.Map<String, String> bad = new java.util.TreeMap<>();
        int steps = 0;
        for (int seed = 0; seed < 400; seed++) {
            Random r = new Random(seed);
            Project p = start();
            Project[] clipboard = {null, null};
            assertTrue(errors(p, probe).isEmpty(), errors(p, probe).toString());
            String locked = lockedOf(p);
            List<String> done = new ArrayList<>();
            for (int k = 0; k < 40; k++) {
                Project before = ProjectFile.copy(p);
                Set<String> had = ClipEdit.withClips(p);
                String did;
                try {
                    did = step(p, r, clipboard);
                    // a mesma ordem do editor (EditorApp.edit)
                    LinkedAudio.follow(before, p);
                    BlurRegion.follow(before, p);
                    ClipEdit.removeEmptied(p, had);
                    ClipEdit.pruneGroups(p);
                    ClipEdit.fitCaptions(p);
                } catch (RuntimeException | AssertionError e) {
                    bad.putIfAbsent(e.getClass().getSimpleName() + " " + String.valueOf(e.getMessage()).split("\n")[0].replaceAll("\\d+", "#"), "seed " + seed + " passo " + k + " depois de " + tail(done) + " | " + e.getMessage() + " @ " + e.getStackTrace()[0]);
                    break;
                }
                done.add(did);
                steps++;
                List<Problem> errors = errors(p, probe);
                if (!errors.isEmpty()) {
                    bad.putIfAbsent(errors.get(0).message().replaceAll("[a-z]*\\d+", "#"), "seed " + seed + " passo " + k + ": " + tail(done) + " | " + errors.get(0));
                    break;
                }
                if (!locked.equals(lockedOf(p))) { bad.putIfAbsent("faixa travada mudou", "seed " + seed + " passo " + k + ": " + tail(done)); break; }
                String json = ProjectFile.toJson(p);
                if (!json.equals(ProjectFile.toJson(ProjectFile.parse(json, new ArrayList<>())))) { bad.putIfAbsent("salvar e abrir muda o projeto", "seed " + seed + " passo " + k + ": " + tail(done)); break; }
            }
        }
        System.out.println("edições ao acaso: " + steps);
        assertTrue(bad.isEmpty(), bad.size() + " defeito(s):\n" + String.join("\n", bad.entrySet().stream().map(e -> e.getKey() + "\n     " + e.getValue()).toList()));
        assertTrue(steps > 14000, "só " + steps);
    }

    private static String tail(List<String> done) { return String.valueOf(done.subList(Math.max(0, done.size() - 2), done.size())); }

    private static List<Problem> errors(Project p, MediaProbe probe) {
        return ProjectValidator.validate(p, tmp, probe).stream().filter(Problem::isError).toList();
    }

    private static String lockedOf(Project p) {
        Project.Track t = p.track("travada");
        return t == null ? "sumiu" : ProjectFile.toJson(p).replaceAll("(?s).*?(\\{\\s*\"id\": \"travada\".*?\\n    \\}).*", "$1");
    }
}
