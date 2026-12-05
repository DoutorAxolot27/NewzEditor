package com.emgn.newzeditor.ui;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Regras do formato para colar no Claude ou no GPT. A fonte é formato/PROMPT-PARA-IA.md (copiado para o app no build). */
final class AiPrompt {
    private AiPrompt() {}

    static String rules() {
        try (InputStream in = AiPrompt.class.getResourceAsStream("/PROMPT-PARA-IA.md")) {
            if (in != null) {
                String md = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
                int start = md.indexOf("```text\n");
                int stop = md.indexOf("MINHAS MÍDIAS", start);
                if (start >= 0 && stop > start) return md.substring(start + 8, stop);
            }
        } catch (IOException ignored) {
            // usa o texto curto abaixo
        }
        return "Você vai editar um projeto do NewzEditor (formato v2). Responda SOMENTE com o JSON completo.\n"
                + "Tempos em milissegundos inteiros. tracks com uma faixa \"main\": true; nela, clips na ordem da timeline com sourceInMs/sourceOutMs do original.\n"
                + "Nas outras faixas (música, vídeo por cima), cada trecho tem timelineStartMs.\n"
                + "captions com clipId e startMs/endMs contados do início do trecho na timeline.\n";
    }
}
