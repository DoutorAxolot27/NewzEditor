package com.emgn.newzeditor;

import com.emgn.newzeditor.io.ProjectFile;
import com.emgn.newzeditor.model.ColorMath;
import com.emgn.newzeditor.model.Project;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** Formato v10: filtros (desfoque, amarelar, girar a cor) e marcadores pessoais. */
class FormatV10Test {
    static final String SCHEMA = "newzeditor-projeto.v10.schema.json";

    static String v10(String c1Extra, String markers) {
        String j = FormatV9Test.v9(c1Extra).replace("\"formatVersion\":9", "\"formatVersion\":10");
        assertTrue(j.contains("\"captions\":[]}"), j);
        return j.replace("\"captions\":[]}", "\"captions\":[],\"markers\":[" + markers + "]}");
    }

    static final String FILTERS = ",\"color\":{\"blur\":40,\"sepia\":70,\"hue\":-30,\"temperature\":15}";
    static final String MARKERS = "{\"id\":\"m1\",\"atMs\":500,\"note\":\"olhar o som\",\"personal\":true},{\"id\":\"m2\",\"atMs\":900,\"note\":\"põe zoom\"}";

    @Test
    void idaEVoltaEEsquema() throws Exception {
        String json = v10(FILTERS, MARKERS);
        var errors = FormatV2Test.schema(SCHEMA).validate(new ObjectMapper().readTree(json));
        assertTrue(errors.isEmpty(), errors.toString());
        Project p = ProjectFile.parse(json, new ArrayList<>());
        Project.ColorAdjust c = p.clip("c1").color;
        assertEquals(40, c.blur);
        assertEquals(70, c.sepia);
        assertEquals(-30, c.hue);
        assertTrue(p.markers.get(0).personal);
        assertFalse(p.markers.get(1).personal);
        String out = ProjectFile.toJson(p);
        assertTrue(out.contains("\"blur\": 40") && out.contains("\"personal\": true") && out.contains("\"formatVersion\": 11"), out);
        assertEquals(out, ProjectFile.toJson(ProjectFile.parse(out, new ArrayList<>())));
        assertTrue(FormatV2Test.schema(FormatV11Test.SCHEMA).validate(new ObjectMapper().readTree(out)).isEmpty());
    }

    @Test
    void camposNovosSoNaV10EFaixas() {
        String inV9 = FormatV2Test.problems(v10(FILTERS, MARKERS).replace("\"formatVersion\":10", "\"formatVersion\":9")).toString();
        assertTrue(inV9.contains("blur") && inV9.contains("personal"), inV9);
        String far = FormatV2Test.problems(v10(",\"color\":{\"blur\":150,\"hue\":200,\"sepia\":-1}", "")).toString();
        assertTrue(far.contains("blur precisa") && far.contains("hue precisa") && far.contains("sepia precisa"), far);
    }

    @Test
    void amarelarPuxaParaOAmareloEMantemOBranco() {
        Project.ColorAdjust c = new Project.ColorAdjust();
        c.sepia = 100;
        double[] blue = ColorMath.apply(c, 0, 0, 1);
        assertTrue(blue[0] > blue[2], "azul vira marrom/amarelado");
        double[] white = ColorMath.apply(c, 1, 1, 1);
        assertEquals(1, white[0], 1e-9);
        assertTrue(white[2] < 0.8, "o branco fica amarelado");
        c.sepia = 0;
        assertArrayEquals(new double[]{0.2, 0.4, 0.6}, ColorMath.apply(c, 0.2, 0.4, 0.6), 1e-9);
        c.blur = 100;
        assertEquals(0.02, ColorMath.blurSigma(c), 1e-12);
    }
}
