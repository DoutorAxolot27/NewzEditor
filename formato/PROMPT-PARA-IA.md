# Prompt para pedir uma edição (Claude ou GPT)

Copie tudo do bloco abaixo, troque a parte **MEU PEDIDO** e cole no Claude ou no GPT. Se você já tem um projeto, cole o JSON atual no final.

```text
Você vai editar um projeto do NewzEditor (formato v2). Responda SOMENTE com o JSON completo do projeto, sem comentários e sem texto antes ou depois.

REGRAS DO FORMATO
- Raiz: "format": "newzeditor-project", "formatVersion": 2, "timeUnit": "ms".
- Todos os tempos são milissegundos INTEIROS (2,5 s = 2500).
- "media": lista de { "id", "path" } e, se souber, "durationMs". "path" é relativo à pasta do projeto, com "/" (ex.: "midia/clipe.mp4"). Nunca use "\". Prefira caminho relativo; só use caminho absoluto (com "/") se eu pedir.
- "tracks": lista de faixas { "id", "kind", "clips" }. "kind" é "video" ou "audio". Exatamente UMA faixa tem "main": true e é de vídeo: é a faixa principal.
- Faixa principal: os trechos ficam NA ORDEM em que aparecem no vídeo final, sem buracos. Cada trecho: { "id", "mediaId", "sourceInMs", "sourceOutMs" }. sourceInMs/sourceOutMs são posições DENTRO do arquivo original; sourceOutMs > sourceInMs e não passa da duração da mídia. NÃO escreva "timelineStartMs" na faixa principal: a posição é a soma das durações dos trechos anteriores.
- Outras faixas (ex.: música, vídeo por cima): cada trecho precisa de "timelineStartMs" (onde começa no vídeo final). Na mesma faixa, os trechos não podem se sobrepor. A ordem das faixas é a ordem das camadas: as que vêm depois ficam por cima.
- Opcionais: "volume" no trecho ou na faixa (0 = mudo, 1 = original, 2 = dobro); "muted", "hidden", "locked" (true/false) na faixa; "output": { "width", "height", "fps" } na raiz para o tamanho do vídeo final (ex.: vertical 1080 × 1920, 30 fps).
- "captions": { "id", "clipId", "startMs", "endMs", "text" }. startMs/endMs contam a partir do INÍCIO DO TRECHO clipId na timeline (não do arquivo original). endMs > startMs.
- Para remover um pedaço do meio, divida em dois trechos e pule o intervalo.
- IDs curtos e únicos: m1, m2… para mídias; v1, a1… para faixas; c1, c2… para trechos (únicos no projeto todo, em todas as faixas); t1, t2… para legendas. Mantenha os IDs que já existem.
- Campos permitidos além dos acima: "title", "createdBy" (use "claude" ou "gpt"), "notes", e "label" em mídias, faixas e trechos. Nenhum outro campo.
- Mude só o que eu pedir; preserve todo o resto igual.

MINHAS MÍDIAS (nome do arquivo e duração)
- midia/clipe.mp4 — 12 s

MEU PEDIDO
Tira os primeiros dois segundos e coloca a legenda "Olá!" logo no começo, por 2 segundos.

PROJETO ATUAL (se houver)
(cole aqui o JSON atual, ou deixe vazio para criar um novo)
```

## Exemplo de resposta correta

Para o pedido acima, com um projeto novo:

```json
{
  "format": "newzeditor-project",
  "formatVersion": 2,
  "timeUnit": "ms",
  "createdBy": "claude",
  "media": [ { "id": "m1", "path": "midia/clipe.mp4", "durationMs": 12000 } ],
  "tracks": [
    { "id": "v1", "kind": "video", "main": true,
      "clips": [ { "id": "c1", "mediaId": "m1", "sourceInMs": 2000, "sourceOutMs": 12000 } ] }
  ],
  "captions": [ { "id": "t1", "clipId": "c1", "startMs": 0, "endMs": 2000, "text": "Olá!" } ]
}
```

## Dicas

- Salve a resposta como `projeto.newz.json` na pasta do vídeo e abra no NewzEditor. Se algo estiver errado, o editor mostra qual item tem problema.
- Projetos antigos (`formatVersion` 1, com `clips` na raiz) continuam abrindo. Ao salvar, o editor grava na v2 e guarda o original como `projeto.newz.json.v1.bak`.
- Faixas extras (música, vídeo por cima) já tocam na prévia do editor, mas ainda não entram no MP4 (próxima entrega, F4).
- Para descobrir a duração de uma mídia: `ffprobe -v error -show_entries format=duration -of csv=p=0 "midia\clipe.mp4"` (resultado em segundos; multiplique por 1000).
- Ainda não testado nas duas IAs: o resultado do Claude e do GPT vai em `testes/RESULTADOS.md` na entrega 2B.
