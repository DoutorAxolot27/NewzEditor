# Prompt para pedir uma edição (Claude ou GPT)

Copie tudo do bloco abaixo, troque a parte **MEU PEDIDO** e cole no Claude ou no GPT. Se você já tem um projeto, cole o JSON atual no final.

```text
Você vai editar um projeto do NewzEditor (formato v16). Responda SOMENTE com o JSON completo do projeto, sem comentários e sem texto antes ou depois.

REGRAS DO FORMATO
- Raiz: "format": "newzeditor-project", "formatVersion": 16, "timeUnit": "ms".
- Todos os tempos são milissegundos INTEIROS (2,5 s = 2500).
- "media": lista de { "id", "path" } e, se souber, "durationMs". "path" é relativo à pasta do projeto, com "/" (ex.: "midia/clipe.mp4"). Nunca use "\". Prefira caminho relativo; só use caminho absoluto (com "/") se eu pedir.
- "tracks": lista de faixas { "id", "kind", "clips" }. Exatamente UMA faixa tem "main": true e "kind": "video": é a faixa principal. TODAS as outras têm "kind": "any" (faixas livres: vídeo, imagem, som e texto podem ficar na mesma faixa).
- Faixa principal: os trechos ficam NA ORDEM em que aparecem no vídeo final, sem buracos. Cada trecho: { "id", "mediaId", "sourceInMs", "sourceOutMs" }. sourceInMs/sourceOutMs são posições DENTRO do arquivo original; sourceOutMs > sourceInMs e não passa da duração da mídia. NÃO escreva "timelineStartMs" na faixa principal: a posição é a soma das durações dos trechos anteriores.
- Outras faixas: cada trecho precisa de "timelineStartMs" (onde começa no vídeo final). Na mesma faixa, os trechos não podem se sobrepor. A ordem da lista é a ordem das camadas: faixas DEPOIS da principal ficam por cima dela (vídeo, imagem e texto aparecem); faixas ANTES da principal ficam atrás (só o som toca: lugar de música e narração).
- Opcionais: "volume" no trecho (0 = mudo, 1 = original, até 100) ou na faixa (até 2), que é 10^(dB/20): 0.1 = -20 dB (música de fundo), 0.316 = -10 dB, 3.16 = +10 dB, 10 = +20 dB; "voice": { "effect", "amount" } em trecho de vídeo ou som (efeito na voz: "clean", "deep", "high", "monster", "robot", "radio", "megaphone", "echo", "cave", "underwater" ou "blown"; amount = força de 0 a 100, padrão 50); "muted", "hidden", "locked" (true/false) na faixa; "output": { "width", "height", "fps" } na raiz para o tamanho do vídeo final (ex.: vertical 1080 × 1920, 30 fps).
- Texto na tela (numa faixa "any" depois da principal, nunca na principal): cada trecho é { "id", "timelineStartMs", "durationMs", "text": { "content" } }, SEM mediaId/sourceInMs/sourceOutMs. Texto que não cabe na largura é quebrado sozinho em mais linhas (use \n no "content" para escolher onde). Emoji sai colorido. Opcionais em "text": "font" (só fonte instalada no computador), "sizePct" (altura da letra em % do vídeo, 1 a 50, padrão 8), "color", "outlineColor", "background" (cores "#RRGGBB" ou "#RRGGBBAA"), "bold", "italic", "x" e "y" (centro do texto, de 0 a 1; y 0 = topo), "align" ("left", "center", "right"), "colorCycle" (texto colorido, troca de cor sozinho o tempo todo: { "mode": "rainbow" ou "colors", "colors": 2 ou 3 cores "#RRGGBB" só no modo colors, "speed": voltas por segundo de 0.1 a 5, padrão 0.5, "perLetter": true para uma onda de cor letra a letra }; o contorno fica com a cor dele). Animação opcional no trecho: "animIn" e "animOut" = { "type", "durationMs" }, com type "slide-up", "slide-down", "slide-left", "slide-right", "zoom", "pop" ou "typewriter". Para o texto aparecer e sumir aos poucos, use "fadeInMs"/"fadeOutMs" (abaixo), não a animação "fade".
- Ajustar cores (opcional, em trecho de vídeo ou imagem): "color": { "exposure", "contrast", "saturation", "temperature" } de -100 a 100 (0 = normal) e "transparency" de 0 a 100. Só escreva os que mudam. Filtros (v10, no mesmo "color"): "blur" de 0 a 100 (desfoque), "sepia" de 0 a 100 (amarelar, foto antiga) e "hue" de -180 a 180 (girar a cor). Esquentar = "temperature" positivo. Cores novas (v15, no mesmo "color"): "vibrance" (saturação que mexe mais no que está apagado), "shadows" (só o escuro), "highlights" (só o claro) e "tint" (negativo = verde, positivo = magenta), de -100 a 100; "sharpness" (nitidez) e "vignette" (cantos escuros), de 0 a 100.
- Cor do vídeo todo (opcional, v15): "color" na RAIZ do projeto, com os mesmos campos (menos "blur" e "transparency"). Vale para todos os trechos da faixa principal e para as cópias do mesmo vídeo por cima. Trecho com cor própria usa SÓ a dele. "skipVideoColor": true num trecho sem cor = ele não usa a cor do vídeo todo. Para mudar a cor do vídeo inteiro, use isto e não repita a cor em cada trecho.
- Zoom (opcional, em trecho de vídeo ou imagem, v15): "zooms": [{ "fromMs", "toMs", "scale", "x", "y", "inMs", "outMs" }]. fromMs e toMs são posições DENTRO do arquivo original (como sourceInMs); scale = quantas vezes maior (mais que 1, até 8); x e y = meio da parte que aparece (0 a 1, padrão 0.5); inMs e outMs = quanto leva para entrar e sair na timeline (padrão 400; 0 = de uma vez). Em ordem, sem se sobrepor. Não faça zoom com cópia do vídeo em outra faixa.
- Abaixar na fala (opcional, em trecho de SOM das faixas extras, v15): "duck": quantos dB a música desce sozinha quando alguém fala (mais que 0, até 40; use 12 se eu não disser).
- Velocidade (opcional, em trecho de vídeo ou som): "speed" de 0.25 a 100 (0.5 = metade da velocidade, 2 = o dobro; sem o campo = 1). Acima de 10 o trecho fica sem som. Deixe o trecho com pelo menos 100 ms na timeline. sourceInMs/sourceOutMs continuam do arquivo original; na timeline o trecho dura (sourceOutMs - sourceInMs) / speed, então os trechos seguintes da principal andam. As legendas do trecho são contadas na timeline: ajuste-as.
- Áudio desvinculado (opcional, v12): "unlinked": true num trecho de som com o mesmo tamanho do vídeo (o "… (áudio N).m4a" ou outro, como a dublagem) faz ele não andar mais junto com o vídeo. Mantenha o campo como está.
- Fade (opcional, em qualquer trecho: vídeo, imagem, som ou texto, v7): "fadeInMs" (aparece aos poucos e o som sobe do zero no começo) e "fadeOutMs" (some e o som desce até o zero no fim), em ms da timeline; somados, no máximo a duração do trecho. Na faixa principal a imagem vem do preto; por cima, deixa ver o que está embaixo. Use na música para não cortar seco e em cenas e textos para entrar e sair suave.
- Posição e tamanho (opcional, em trecho de vídeo ou imagem, v8): "transform": { "x", "y", "scale", "rotation", "flipH", "flipV" }. x e y = onde fica o meio da imagem (0 a 1 do quadro; 0.5 = meio), scale = tamanho sobre o que cabe inteiro (1 = normal, 0.5 = metade), rotation = graus no sentido do relógio, flipH = espelhar, flipV = de cabeça para baixo. Só escreva os que mudam. Ex.: imagem pequena no canto de cima à direita = { "x": 0.85, "y": 0.15, "scale": 0.25 }. Perspectiva (v9): "corners": [[x,y],[x,y],[x,y],[x,y]] = onde fica cada canto da imagem em fração dela (em cima à esquerda, em cima à direita, embaixo à direita, embaixo à esquerda; normal = [[0,0],[1,0],[1,1],[0,1]]); "de lado" com a direita mais longe = [[0,0],[1,0.15],[1,0.85],[0,1]]; os cantos não podem se cruzar. Recorte (v13): "crop": [esquerda, em cima, direita, embaixo] = quanto sai de cada lado, em fração da imagem (0 a 0.98); só a parte que fica aparece, no mesmo lugar, o resto fica transparente. Para desfocar só uma parte (esconder uma informação): uma cópia muda do trecho numa faixa por cima, no mesmo instante, com "color": {"blur": 60} e um "crop" em volta do que esconder. Para passar por cima de cortes: uma cópia por trecho, na mesma faixa, encostadas, com o mesmo "crop" e o mesmo "blur" (o editor trata como um desfoque só).
- Blocos (itens que andam juntos): na raiz "groups": [{ "id": "g1", "label": "Abertura" }] e "groupId": "g1" nos trechos do bloco. Nunca em trecho da faixa principal.
- "captions": { "id", "clipId", "startMs", "endMs", "text" }. startMs/endMs contam a partir do INÍCIO DO TRECHO clipId na timeline (não do arquivo original). endMs > startMs.
- Marcadores (pedidos que eu deixei no vídeo): na raiz, "markers": [{ "id", "atMs", "note" }], com "durationMs" opcional (o pedido vale de atMs até atMs + durationMs). atMs é o instante NO VÍDEO FINAL. Marcador com "personal": true é anotação minha: não faça nada com ele. Faça o pedido de cada marcador sem "done", depois ponha "done": true e um "reply" curto dizendo o que mudou. Se não der para fazer, deixe sem "done" e explique em "reply". Nunca mude "note" nem apague marcadores.
- Para remover um pedaço do meio, divida em dois trechos e pule o intervalo.
- IDs curtos e únicos: m1, m2… para mídias; v1 para a principal e f1, f2… para as outras faixas; c1, c2… para trechos de mídia e x1, x2… para trechos de texto (únicos no projeto todo, em todas as faixas); g1… para blocos; t1, t2… para legendas; k1, k2… para marcadores. Mantenha os IDs que já existem.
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
  "formatVersion": 16,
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
- Projetos antigos (`formatVersion` 1, com `clips` na raiz) continuam abrindo. Ao salvar, o editor grava na v16 e guarda o original como `projeto.newz.json.v1.bak` (ou `.v2.bak` … `.v15.bak`).
- Faixas extras (música, vídeo ou imagem por cima, texto) aparecem na prévia e entram no MP4. Faixa antes da principal: só o som. O MP4 dura o mesmo que a faixa principal: o que passa do fim dela é cortado.
- Modelos (blocos prontos) ficam em `modelos/<nome>/modelo.newz.json`, na pasta do editor: é um projeto v16 com a principal vazia e os itens a partir do 0. Para usar, copie os itens com IDs novos, some o instante escolhido no `timelineStartMs` e ponha num bloco novo (ver `docs/FORMATO.md`, "Modelos").
- Para descobrir a duração de uma mídia: `ffprobe -v error -show_entries format=duration -of csv=p=0 "midia\clipe.mp4"` (resultado em segundos; multiplique por 1000).
- Ainda não testado nas duas IAs: o resultado do Claude e do GPT vai em `testes/RESULTADOS.md` na entrega 2B.
