package com.emgn.newzeditor;

import com.emgn.newzeditor.io.MediaProbe;
import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.Project;
import com.emgn.newzeditor.model.ProjectDiff;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ProjectDiffTest {
    @Test
    void resumeOQueOClaudeMudou() throws Exception {
        Project a = ProjectFile.read(ProjectCoreTest.EXAMPLE, MediaProbe.none()).project();
        Project b = ProjectFile.copy(a);
        b.clips.get(1).sourceOutMs = 11000;
        b.captions.get(0).text = "Outro texto";
        List<String> d = ProjectDiff.describe(a, b);
        assertTrue(d.contains("Trecho c2: saída 12000 → 11000"), d.toString());
        assertTrue(d.contains("Legenda t1: texto \"Pulamos 3 segundos!\" → \"Outro texto\""), d.toString());
        assertEquals(2, d.size(), d.toString());
    }
}
