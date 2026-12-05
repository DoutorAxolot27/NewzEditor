package com.emgn.newzeditor.ui;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javafx.scene.input.KeyCombination;

import java.util.List;
import java.util.prefs.Preferences;

import static org.junit.jupiter.api.Assertions.*;

/** Teclas de atalho configuráveis: trocar, conflito, guardar e voltar ao padrão. */
class ShortcutsTest {
    private Preferences prefs;

    @BeforeEach
    void setUp() throws Exception {
        prefs = Preferences.userRoot().node("newzeditor-teste-atalhos");
        prefs.clear();
    }

    @AfterEach
    void tearDown() throws Exception {
        prefs.removeNode();
    }

    private Shortcuts build() {
        Shortcuts s = new Shortcuts(prefs);
        s.add("Projeto", "Salvar", true, () -> true, () -> {}, "Shortcut+S");
        s.add("Editar", "Dividir no cursor", false, () -> true, () -> {}, "S");
        s.add("Editar", "Refazer", false, () -> true, () -> {}, "Shortcut+Shift+Z", "Shortcut+Y");
        s.add("Tocar", "Tocar / pausar", false, () -> true, () -> {}, "Space");
        s.add("Tocar", "1 quadro para trás", false, () -> true, () -> {}, "Left");
        return s;
    }

    @Test
    void teclasAparecemDoJeitoCerto() {
        Shortcuts s = build();
        assertEquals("Ctrl+S", s.find("Salvar").keys());
        assertEquals("Ctrl+Shift+Z ou Ctrl+Y", s.find("Refazer").keys());
        assertEquals("Espaço", s.find("Tocar / pausar").keys());
        assertEquals("←", s.find("1 quadro para trás").keys());
        assertEquals("Alt+↓", Shortcuts.display(KeyCombination.valueOf("Alt+Down")));
    }

    @Test
    void trocarTeclaTiraDeQuemUsavaEGuarda() {
        Shortcuts s = build();
        // Salvar passa a ser S: "Dividir no cursor" perde o S
        String msg = s.setKeys(s.find("Salvar"), List.of("S"));
        assertEquals("S", s.find("Salvar").keys());
        assertEquals("", s.find("Dividir no cursor").keys());
        assertTrue(msg.contains("Dividir no cursor"), msg);
        assertTrue(s.find("Salvar").customized());

        // abrindo de novo, as trocas continuam
        Shortcuts again = build();
        assertEquals("S", again.find("Salvar").keys());
        assertEquals("", again.find("Dividir no cursor").keys());
        assertEquals("Ctrl+Shift+Z ou Ctrl+Y", again.find("Refazer").keys(), "o que não foi trocado fica no padrão");

        // voltar ao padrão apaga o que foi guardado
        again.resetAll();
        assertEquals("Ctrl+S", again.find("Salvar").keys());
        assertEquals("S", again.find("Dividir no cursor").keys());
        Shortcuts third = build();
        assertEquals("Ctrl+S", third.find("Salvar").keys());
        assertFalse(third.find("Salvar").customized());
    }

    @Test
    void ficarSemTeclaEVoltarUmSo() {
        Shortcuts s = build();
        s.setKeys(s.find("Refazer"), List.of());
        assertEquals("", s.find("Refazer").keys());
        assertEquals("", build().find("Refazer").keys(), "sem tecla também fica guardado");
        s.reset(s.find("Refazer"));
        assertEquals("Ctrl+Shift+Z ou Ctrl+Y", build().find("Refazer").keys());
    }

    @Test
    void valorEstragadoNasPreferenciasNaoQuebra() {
        prefs.put("Salvar", "|||");
        assertEquals("", build().find("Salvar").keys());
    }
}
