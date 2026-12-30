# Formato de projeto NewzEditor, versão 16

Um projeto é **um arquivo `.newz.json`** dentro de uma pasta, com as mídias ao lado (normalmente em `midia/`).

```
meu-video/
├── projeto.newz.json
└── midia/
    └── clipe.mp4
```

Esquema: `formato/newzeditor-projeto.v16.schema.json`. A v16 é a v15 com a **velocidade do trecho até 100×** (antes, até 4×; veja [Velocidade](#velocidade-v6)). A v15 é a v14 com a **cor do vídeo todo** (`color` na raiz) e cores mais completas (veja [Cor do vídeo todo](#cor-do-vídeo-todo-e-cores-novas-v15)), o **zoom no trecho** (`zooms`; veja [Zoom](#zoom-v15)) e o som que **abaixa quando alguém fala** (`duck`; veja [Abaixar na fala](#abaixar-quando-alguém-fala-v15)). A v14 é a v13 com os **efeitos na voz** (`voice`) e o **volume do trecho até +40 dB** (veja [Volume e efeitos na voz](#volume-e-efeitos-na-voz-v14)). A v13 é a v12 com o **recorte** da imagem (`transform.crop`: mostrar só uma parte do vídeo ou imagem; veja [Recorte](#recorte-v13)). A v12 é a v11 com o **áudio desvinculado** (`unlinked`: o áudio separado de um vídeo não anda mais junto com ele; veja [Áudio vinculado](#áudio-vinculado-e-desvinculado-v12)). A v11 é a v10 com o **texto colorido** (`text.colorCycle`: o texto troca de cor sozinho; veja [Texto colorido](#texto-colorido-v11)). A v10 é a v9 com os **filtros** em `color` (`blur` desfoque, `sepia` amarelar, `hue` girar a cor) e os **marcadores pessoais** (`personal`: anotação só para o usuário; veja [Filtros e marcadores pessoais](#filtros-e-marcadores-pessoais-v10)). A v9 é a v8 com a **perspectiva e os 4 cantos** da imagem (`transform.corners`: "deixar de lado" e distorcer livre; veja [Perspectiva e 4 cantos](#perspectiva-e-4-cantos-v9)). A v8 trouxe a **posição e o tamanho** da imagem (`transform`: mover, redimensionar, girar e espelhar; veja [Posição e tamanho](#posição-e-tamanho-v8)). A v7 trouxe o **fade** do trecho (`fadeInMs`, `fadeOutMs`: som e imagem, em vídeo, imagem, som e texto; veja [Fade](#fade-v7)). A v6 trouxe a **velocidade do trecho** (`speed`; veja [Velocidade](#velocidade-v6)). A v5 trouxe os **marcadores** (pedidos deixados na timeline para a IA; veja [Marcadores](#marcadores-v5)). A v4 trouxe as **faixas livres** (qualquer item em qualquer faixa extra) e **Ajustar cores** nos trechos (veja [Faixas livres e cores](#faixas-livres-e-cores-v4)). As versões 1 a 14 (`newzeditor-projeto.v1.schema.json` … `v14`) continuam abrindo; ao salvar, o editor grava na v15 e guarda o original como `.v14.bak` (ou `.v1.bak` … `.v13.bak`).

## Regras principais

1. **Unidade de tempo:** milissegundos inteiros. O arquivo declara isso com `"timeUnit": "ms"`. 2,5 s = `2500`.
2. **Mídias** (`media`): cada uma tem um `id` e um `path`, sempre com `/`. O normal é **relativo à pasta do `.newz.json`** (ex.: `midia/clipe.mp4`): assim a pasta do projeto pode ser movida ou levada para outro PC. Caminho absoluto com `/` (ex.: `D:/Videos/bruto.mp4`) também abre, mas gera um aviso: só funciona neste computador. `\` é erro.
3. **Faixas** (`tracks`): cada uma tem `id`, `kind` e `clips`. A principal é `"kind": "video"`; todas as outras são `"kind": "any"` (livres: vídeo, imagem, som e texto podem ficar na mesma faixa). A ordem da lista é a ordem das camadas: as que vêm **depois** da principal ficam por cima dela; as que vêm **antes** ficam atrás (delas só se ouve o som).
4. **Faixa principal:** exatamente uma faixa tem `"main": true`, e ela é de vídeo. Nela, a **ordem dos trechos é a ordem na timeline**, sem buracos, como na v1. A posição não é escrita: o 1º trecho começa em 0 e cada um começa onde o anterior terminou.
5. **Outras faixas** (música, vídeo por cima, texto): cada trecho diz onde começa na timeline (`timelineStartMs`). Na mesma faixa, dois trechos não podem ocupar o mesmo tempo.
6. **Trecho:** aponta para uma mídia (`mediaId`) e diz onde começa e termina **dentro do arquivo original** (`sourceInMs` e `sourceOutMs`; a saída é exclusiva). Para imagem (PNG, JPG, JFIF, WebP, BMP), `sourceOutMs − sourceInMs` é o tempo na tela. GIF anda e **repete** até o fim do trecho: `sourceOutMs` pode passar da duração dele (`sourceInMs` diz em que ponto ele começa).
7. **Legendas** (`captions`): cada uma fica presa a um trecho de qualquer faixa (`clipId`). `startMs` e `endMs` contam a partir do **início daquele trecho na timeline**. A legenda pode passar do fim do trecho, mas não do fim da montagem.
8. **IDs** são curtos: `m1`, `v1`, `a1`, `c1`, `t1`… Letras, números, `_` e `-`. Os IDs de trecho são únicos no projeto inteiro (as legendas apontam para eles).
9. **Campos desconhecidos são erro.** Isso pega erros de digitação das IAs (ex.: `sourceIn` em vez de `sourceInMs`).

## Faixas livres e cores (v4)

**Faixas livres:** a faixa não tem tipo nem nome automático (o editor mostra "Faixa 1", "Faixa 2"… de cima para baixo). O tipo vem de cada trecho: com `text` é texto; com mídia de áudio (MP3, M4A, WAV…) é som; o resto é vídeo ou imagem.

- Faixa **depois** da principal: vídeo, imagem e texto aparecem por cima; o som toca.
- Faixa **antes** da principal: fica atrás do vídeo principal, então só o som toca (lugar normal de músicas e narração).
- Texto nunca vai na faixa principal; som (arquivo só de áudio) também não.

**Ajustar cores** (`color`, opcional, em trecho de vídeo ou imagem de qualquer faixa): `{ "exposure": 40, "contrast": 20, "saturation": -30, "temperature": 50, "transparency": 10 }`. Os quatro primeiros vão de −100 a 100 (0 = normal); `transparency` vai de 0 a 100 (100 = invisível; na faixa principal escurece até o preto). Campo que falta vale 0. Vale na prévia e no MP4 (as mesmas contas). Filtros (v10, no mesmo `color`): `"blur"` de 0 a 100 (desfoque; 100 = borrão de 2 % da altura), `"sepia"` de 0 a 100 (amarelar, foto antiga) e `"hue"` de −180 a 180 (girar a cor, em graus). "Esquentar" é `temperature` positivo.

## Cor do vídeo todo e cores novas (v15)

Uma cor só para o vídeo inteiro, na **raiz** do projeto, em vez de repetir em cada trecho:

```json
"color": { "saturation": 10, "contrast": 8, "vibrance": 25, "shadows": 20 }
```

- Vale para todos os trechos da faixa principal e para os vídeos por cima que usam a **mesma mídia** de um trecho da principal (zoom ou parte desfocada feitos com cópia). Outras imagens e vídeos por cima (meme, foto) não mudam.
- **O trecho com cor própria fica só com a dele** (as duas não se somam): basta ter em `color` qualquer campo que não seja `blur` nem `transparency`. Um trecho em preto e branco continua em preto e branco.
- `"skipVideoColor": true` no trecho: ele não usa a cor do vídeo todo e fica sem cor. Só em trecho sem cor própria.
- Na raiz não vão `blur` nem `transparency`, que são de cada trecho.

Campos novos do `color`, na raiz ou no trecho (campo que falta vale 0):

| Campo | De | Até | O que faz |
| --- | --- | --- | --- |
| `vibrance` | −100 | 100 | Como a saturação, mas mexe mais no que está apagado: o que já é colorido não estoura |
| `shadows` | −100 | 100 | Só as partes escuras (positivo clareia) |
| `highlights` | −100 | 100 | Só as partes claras (negativo recupera o que estourou) |
| `tint` | −100 | 100 | Matiz: negativo = mais verde, positivo = mais magenta |
| `sharpness` | 0 | 100 | Nitidez |
| `vignette` | 0 | 100 | Vinheta (cantos escuros) |

**Cores com nome** ("Minhas cores"): ficam fora do projeto, em `cores-salvas.json`, na raiz do editor, e valem para todos os vídeos: `{"format": "newzeditor-cores", "cores": [{"nome": "Minecraft do canal", "color": {"saturation": 10}}]}`. Usar uma delas é copiar o `color` para a raiz do projeto (ou para o trecho).

## Zoom (v15)

Num trecho de vídeo ou imagem, `zooms` faz a imagem se aproximar, ficar perto e voltar, sem cópia do vídeo:

```json
{ "id": "c4", "mediaId": "m1", "sourceInMs": 60000, "sourceOutMs": 68000,
  "zooms": [ { "fromMs": 62000, "toMs": 65000, "scale": 1.8, "x": 0.7, "y": 0.4 } ] }
```

- `fromMs` e `toMs`: quando começa a se aproximar e quando já voltou, no tempo do **arquivo original** (como `sourceInMs`). Por isso cortar, dividir, mover ou mudar a velocidade do trecho não tira o zoom do lugar; o que fica fora do corte não aparece.
- `scale`: quantas vezes maior (mais que 1, até 8). `x` e `y`: o meio da parte que aparece, em fração da imagem (padrão 0.5). A borda da imagem nunca aparece.
- `inMs` e `outMs`: quanto leva para entrar e para sair, em ms da **timeline** (padrão 400; 0 = de uma vez, sem movimento). Para ir chegando devagar, `inMs` do tamanho do zoom e `outMs` 0.
- Vários zooms no mesmo trecho: na ordem do tempo, sem se sobrepor.
- O zoom acontece dentro do espaço que a imagem ocupa: `transform` (posição, tamanho, recorte) continua valendo por fora. A cópia de "Desfocar uma parte" precisa dos mesmos `zooms` do original (o editor faz isso sozinho).

## Abaixar quando alguém fala (v15)

`"duck": 12` num trecho de **som** das faixas extras (música) faz ele descer 12 dB sozinho enquanto alguém fala no vídeo ou na narração, e voltar nas pausas (mais que 0, até 40 dB; costuma ir bem de 10 a 15).

- Quem fala: qualquer trecho com som, de vídeo ou narração, que não tenha `duck`, não esteja mudo e não esteja em faixa muda. Arquivo de som com menos de 3 s é tratado como efeito e não conta.
- O editor acha a fala sozinho (som com tom de voz, que desliza; nota de piano, vento e batida não contam) e guarda em `.newz-cache/fala/`. A música começa a descer 0,2 s antes da fala, espera 0,3 s depois dela e volta em 0,7 s; pausa menor que 1,3 s não faz ela subir.
- Soma com `volume` e fade. Na faixa principal, em imagem e em texto é erro.

## Posição e tamanho (v8)

Trecho de vídeo ou imagem (principal ou por cima) pode mudar de lugar, de tamanho, girar e espelhar com `"transform"`:

```json
{ "id": "o1", "mediaId": "m3", "timelineStartMs": 2000, "sourceInMs": 0, "sourceOutMs": 5000,
  "transform": { "x": 0.8, "y": 0.2, "scale": 0.35, "rotation": -10, "flipH": true } }
```

- `x` e `y`: onde fica o **meio** da imagem, em fração do quadro (0 = esquerda/topo, 1 = direita/baixo; 0,5 = meio). Pode sair um pouco da borda (−0,5 a 1,5); o que sai do quadro é cortado.
- `scale`: tamanho sobre o que cabe inteiro no quadro (1 = cabe inteira, 0,5 = metade, 2 = o dobro; 0,05 a 10).
- `rotation`: giro em graus no sentido do relógio (90 = deitada para a direita; −360 a 360).
- `flipH`: espelhar (esquerda vira direita). `flipV`: de cabeça para baixo.
- Campos que faltam valem o normal (`x` e `y` 0,5, `scale` 1, sem giro, sem espelho). Sem `transform` = normal.
- Na faixa principal, o que sobra em volta fica **preto**; por cima, aparece o que está embaixo. Primeiro a escala e o espelho, depois o giro em volta do meio (igual na prévia e no MP4).
- Só vídeo e imagem (som com `transform` é erro). Texto usa os próprios `text.x`, `text.y` e `text.sizePct`.

## Áudio vinculado e desvinculado (v12)

O áudio separado de um vídeo (arquivo "… (áudio N).m4a", criado ao separar os áudios, com o mesmo tamanho do vídeo) anda junto com o trecho do vídeo na principal quando os dois estão alinhados: mover, cortar ou apagar um faz o mesmo no outro. Um som com outro nome e o mesmo tamanho do vídeo (ex.: "jogo.m4a" ou a dublagem "voz.m4a") também já vem vinculado quando está alinhado com o corte.

Para o áudio andar sozinho, ponha `"unlinked": true` no trecho do áudio (no editor: botão direito > Desvincular áudio e vídeo). Sem o campo = vinculado.

```json
{ "id": "jg5", "mediaId": "m5", "timelineStartMs": 24310, "sourceInMs": 16840, "sourceOutMs": 29120, "unlinked": true }
```

## Texto colorido (v11)

Dentro do `text` de um trecho de texto, `"colorCycle"` faz o texto trocar de cor sozinho durante todo o tempo em que está na tela (separado de `animIn`/`animOut`). O contorno continua com a cor dele.

```json
"text": { "content": "Sneaky Snitch - Kevin MacLeod", "outlineColor": "#000000",
          "colorCycle": { "mode": "rainbow", "speed": 0.5, "perLetter": true } }
```

- `mode`: `"rainbow"` (padrão: passa por todas as cores) ou `"colors"` (vai e volta entre as cores de `colors`).
- `colors`: só com `"mode": "colors"`, 2 ou 3 cores `#RRGGBB`.
- `speed`: voltas por segundo, de 0,1 a 5 (padrão 0,5).
- `perLetter`: `true` = cada letra numa fase diferente (uma onda de cor passando pelo texto); sem o campo = o texto todo da mesma cor.
- Vale na prévia, em tela cheia e no MP4 com a mesma conta (`TextRenderer.cycleColor`). Bom para o nome da música na placa "tocando agora".

## Filtros e marcadores pessoais (v10)

- **Filtros**, dentro de `color` do trecho de vídeo ou imagem: `blur` (0 a 100), `sepia` (0 a 100) e `hue` (−180 a 180). Ex.: foto antiga = `{"sepia": 70, "temperature": 15}`; fundo borrado = `{"blur": 40}`. Na prévia e no MP4 com as mesmas contas (`ColorMath`).
- **Marcador pessoal**: `"personal": true` num marcador = anotação do usuário para ele mesmo. A IA **não** faz nada com ele (nem marca `done`). Sem o campo, o marcador é um pedido para a IA, como na v5.

## Perspectiva e 4 cantos (v9)

Dentro do `transform`, `"corners"` diz onde fica cada canto da imagem, em **fração do tamanho dela** (antes do giro e do espelho), na ordem: em cima à esquerda, em cima à direita, embaixo à direita, embaixo à esquerda.

```json
"transform": { "scale": 0.8, "corners": [[0, 0], [1, 0.15], [1, 0.85], [0, 1]] }
```

- Sem distorção = `[[0,0],[1,0],[1,1],[0,1]]` (o editor não grava). Cada número de −1 a 2.
- **De lado** (a direita mais longe): diminua a altura de um lado, como no exemplo. A esquerda mais longe: `[[0,0.15],[1,0],[1,1],[0,0.85]]`. **Deitada para trás** (o topo mais longe): `[[0.15,0],[0.85,0],[1,1],[0,1]]`.
- **Livre**: cada canto em qualquer lugar (ex.: encaixar numa tela ou placa do vídeo), sem os cantos se cruzarem e sem perspectiva forte demais (o validador avisa).
- A distorção vem depois do tamanho e antes do espelho e do giro; o meio da imagem continua sendo o ponto `x`, `y`. O que fica fora da imagem é transparente (na principal, preto). Prévia e MP4 fazem a mesma conta.
- No editor: painel **Posição**, "Cantos da imagem na prévia": Tamanho, **Perspectiva** ou **Livre** (ou segure Ctrl ao puxar um canto); "Tirar distorção" volta ao normal.

## Volume e efeitos na voz (v14)

`volume` é o número que multiplica o som: 1 = original (sem o campo), 0 = mudo. O editor mostra em **decibéis**, com o 0 no som original: `volume = 10^(dB/20)`. A cada +10 dB o som parece dobrar; a cada −10 dB, cair pela metade.

| dB | −40 | −30 | −20 | −15 | −10 | −6 | 0 | +6 | +10 | +15 | +20 | +30 | +40 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `volume` | 0.01 | 0.0316 | 0.1 | 0.178 | 0.316 | 0.501 | 1 | 2 | 3.16 | 5.62 | 10 | 31.6 | 100 |

- Trecho: de 0 a **100** (+40 dB; até a v13 o máximo era 2). Faixa: de 0 a 2.
- Acima do original, os picos são segurados em −1 dB: fica alto sem estourar (na prévia e no MP4).
- O som do MP4 sai **nivelado** no fim: aumentar todos os trechos juntos não deixa o vídeo mais alto. O volume serve para um trecho ficar mais alto que os outros.

`"voice"` põe um efeito no som de um trecho de vídeo ou de som (não em imagem nem texto):

```json
"voice": { "effect": "robot", "amount": 70 }
```

- `effect`: `clean` (voz limpa: tira chiado e ronco), `deep` (grossa), `high` (fina), `monster` (monstro), `robot` (robô), `radio` (rádio), `megaphone` (megafone), `echo` (eco), `cave` (caverna), `underwater` (debaixo d'água) ou `blown` (estourada).
- `amount`: força, de 0 a 100 (sem o campo = 50).
- O tempo do trecho não muda, e a altura do som fica parecida: o `volume` continua valendo por cima. Eco e caverna acabam no fim do trecho.
- No editor: painel **Áudio**. Prévia e MP4 usam os mesmos filtros.

## Recorte (v13)

Dentro do `transform`, `"crop": [esquerda, em cima, direita, embaixo]` diz quanto sai de cada lado da imagem, em **fração do tamanho dela** (0 a 0.98; sobra pelo menos 2 % em cada direção). Só a parte que fica aparece, **no mesmo lugar** de antes; o resto é transparente (na principal, preto).

```json
"transform": { "crop": [0.3, 0.3, 0.3, 0.3] }
```

- Sem recorte = sem o campo (ou `[0,0,0,0]`, que o editor não grava).
- O recorte vem antes do tamanho, da distorção, do espelho e do giro (é recortado na imagem, e o que sobra se mexe junto). Prévia e MP4 fazem a mesma conta.
- **Desfocar só uma parte** (esconder uma informação): uma cópia muda do mesmo trecho numa faixa por cima, no mesmo instante, com `"color": {"blur": 60}` e um `crop` em volta do que esconder. No editor: painel **Posição**, "Recortar" e o botão **Desfocar uma parte** (também no botão direito do item); na prévia, arrastar a caixa muda só o `crop`. Mantenha `x`, `y`, `scale`, `rotation`, `corners` e a velocidade iguais aos do original: é assim que o editor reconhece a caixa e a mantém em cima dele. **Desfoque por cima de cortes:** uma cópia para cada trecho que ele cobre, na mesma faixa, encostadas (cada uma começa e acaba junto com o trecho dela), todas com o mesmo `crop` e o mesmo `blur` e sem fade no meio. O editor mostra e mexe nelas como um desfoque só.
- No editor: painel **Posição** ou as alças na prévia (arrastar move, cantos mudam o tamanho, a bolinha de cima gira).

## Fade (v7)

Qualquer trecho (vídeo, imagem, som ou texto) pode aparecer e sumir devagar com `"fadeInMs"` e `"fadeOutMs"` (milissegundos **da timeline**; sem o campo = sem fade):

```json
{ "id": "s1", "mediaId": "m2", "timelineStartMs": 0, "sourceInMs": 0, "sourceOutMs": 60000, "fadeInMs": 2000, "fadeOutMs": 3000 }
```

- No começo, em `fadeInMs`, o som sobe do zero até o volume do trecho e a imagem aparece; no fim, nos últimos `fadeOutMs`, os dois somem. Em linha reta (a mesma conta na prévia e no MP4).
- Imagem do vídeo ou da foto: na faixa principal vem do **preto** e volta ao preto; por cima, fica transparente e deixa ver o que está embaixo. Texto: aparece e some aos poucos. Som: só o volume.
- `fadeInMs + fadeOutMs` no máximo a duração do trecho na timeline.
- Texto: use `fadeInMs`/`fadeOutMs` no lugar da animação `"fade"` (faz o mesmo; o editor converte a antiga sozinho). As outras animações (`slide-up` etc.) continuam em `animIn`/`animOut`.
- Ao dividir um trecho, a entrada fica na 1ª metade e a saída vai para a 2ª. Ao encurtar um trecho, os fades encolhem para caber (o editor faz sozinho).
- Use para a música não cortar seco e para uma cena ou um texto aparecer e sumir suave (no editor: aba **Fade**).

## Velocidade (v6)

Trecho de vídeo ou de som pode tocar mais lento ou mais rápido com `"speed"` (de `0.25` a `100`; até a v15, `4`; sem o campo = 1):

```json
{ "id": "c2", "mediaId": "m1", "sourceInMs": 7000, "sourceOutMs": 12000, "speed": 0.5 }
```

- `sourceInMs` e `sourceOutMs` continuam sendo do **arquivo original**. Na timeline o trecho dura `(sourceOutMs - sourceInMs) / speed`: no exemplo, 5 s do original a 0,5× ocupam **10 s** da timeline. A 2×, 4 s do original ocupam 2 s.
- Na faixa principal, isso empurra os trechos seguintes (ela é magnética). Nas outras faixas, confira que o trecho mais longo não passa por cima do próximo da mesma faixa.
- O som acompanha sem mudar o tom **até 10×**; acima disso o trecho fica sem som, na prévia e no MP4 (ponha uma música por baixo, se precisar). Imagem e texto não têm velocidade.
- Bem rápido, cuidado com o tamanho na timeline: 3 s do original a 100× duram 0,03 s e quase não aparecem (o `validar` avisa). Deixe pelo menos 0,1 s: `speed` até `(sourceOutMs - sourceInMs) / 100`. É o limite que o editor usa.
- Um trecho acelerado muito comprido demora para exportar: o vídeo original inteiro precisa ser lido.
- Legendas (`startMs`/`endMs`) continuam contadas na **timeline**, a partir do início do trecho: ao mudar a velocidade, ajuste-as para o pedaço certo (o editor faz isso sozinho).
- Áudio separado do vídeo (`vídeo (áudio N).m4a`) alinhado com ele usa a mesma velocidade.

## Marcadores (v5)

Marcadores são **pedidos que o usuário deixa em pontos do vídeo** para a IA fazer ("põe um efeito aqui", "deixa esse pedaço mais baixo"). Ficam na raiz, em `markers`, e não aparecem no vídeo final:

```json
"markers": [
  { "id": "k1", "atMs": 12500, "note": "coloca um efeito de 67 aqui" },
  { "id": "k2", "atMs": 30000, "durationMs": 4000, "note": "rebaixa o som pra virar meme",
    "done": true, "reply": "volume do c3 em 30 % de 30,0 s a 34,0 s" }
]
```

- `atMs`: instante **na timeline** (ms desde o começo do vídeo final, como a agulha do editor). `durationMs` (opcional): o pedido vale de `atMs` até `atMs + durationMs`.
- `note`: o pedido, escrito pelo usuário. Não mude o texto do pedido.
- `done`: `true` quando foi feito (sem o campo = pendente). `reply`: o que foi feito, curto, com os IDs e instantes.
- O número que o usuário vê na bandeirinha ("marcador 2") é a **posição na lista** (1, 2, 3…), não o ID.

**Como a IA trabalha com marcadores:** leia os marcadores sem `done`, faça cada pedido no ponto indicado (o instante da timeline diz qual trecho está ali: veja a tabela abaixo), depois ponha `"done": true` e um `reply` curto em cada um que fez. Se não der para fazer um pedido (ex.: efeito que o editor ainda não tem), deixe sem `done` e explique em `reply`. Não apague marcadores e não crie marcadores novos sem o usuário pedir.

## Texto animado e blocos (v3)

**Texto**: um trecho com `text` numa faixa extra é um texto na tela, sem mídia. Ele tem `timelineStartMs`, `durationMs` e o objeto `text`:

```json
{ "id": "f2", "kind": "any", "clips": [
  { "id": "x1", "timelineStartMs": 500, "durationMs": 3000, "groupId": "g1",
    "text": { "content": "Inscreva-se!", "sizePct": 10, "color": "#ffcc00", "bold": true, "x": 0.5, "y": 0.85,
              "outlineColor": "#000000", "background": "#00000099" },
    "animIn": { "type": "slide-up", "durationMs": 400 },
    "fadeOutMs": 300 } ] }
```

- `content`: o texto (uma quebra de linha vira linha nova). Obrigatório.
- `sizePct`: altura da letra em % da altura do vídeo (1 a 50; padrão 8). `x` e `y`: centro do texto no quadro, de 0 a 1 (padrão 0,5 e 0,5; `y` 0 = topo).
- Texto que não cabe na largura do vídeo é quebrado nas palavras, em linhas parecidas; se ainda não couber, a letra diminui (igual na prévia e no MP4). Para escolher onde quebra, ponha `\n` no `content`. O `validar` avisa.
- Emoji sai colorido (com as cores do Windows), qualquer que seja o `color`.
- `font` (padrão Segoe UI; precisa estar instalada no computador, senão sai com a padrão e o `validar` avisa), `bold`, `italic`, `align` (`left`, `center`, `right`).
- Cores `#RRGGBB` ou `#RRGGBBAA` (as duas últimas letras são a transparência): `color` (padrão branco), `outlineColor` (contorno), `background` (caixa atrás do texto).
- `animIn` começa no início do trecho; `animOut` termina no fim. Tipos: `slide-up`, `slide-down`, `slide-left`, `slide-right`, `zoom`, `pop`, `typewriter` (digitando). O tipo `fade` ainda é aceito, mas prefira `fadeInMs`/`fadeOutMs` (ver [Fade](#fade-v7)).
- Texto nunca vai na faixa principal. Pode dividir a faixa com vídeos e imagens (sem se sobrepor no tempo); as faixas de depois ficam por cima.

**Blocos** (`groups`): itens das faixas extras que andam juntos (por exemplo, um título com fundo e música, vindo de um modelo). A raiz tem `"groups": [{ "id": "g1", "label": "Abertura" }]` e cada trecho do bloco tem `"groupId": "g1"`. Trecho da faixa principal não entra em bloco.

## Modelos (blocos prontos)

Um modelo fica em `modelos/<nome>/modelo.newz.json`, na pasta do editor (vale para todos os projetos), com as cópias das mídias em `modelos/<nome>/midia/`. O arquivo é um **projeto comum (v16)** com a faixa principal vazia (`"clips": []`) e `title` com o nome do modelo. Os itens ficam nas faixas extras, com `timelineStartMs` contado do **começo do modelo** (o 1º item começa em 0); com 2 ou mais itens, todos ficam num bloco (`groups` com um item, `label` = nome do modelo).

Para pôr um modelo num projeto a partir do instante `T` (ms):

1. copie as mídias de `modelos/<nome>/midia/` para `midia/` do projeto (se já existe um arquivo igual, use ele) e acrescente em `media` com IDs novos;
2. copie cada item com **ID novo** (único no projeto todo), `mediaId` trocado e `timelineStartMs` = `T` + o do modelo;
3. cada faixa do modelo vai numa faixa extra do mesmo lado da principal (antes ou depois dela) que esteja livre de `T` até o fim do item, ou numa faixa nova;
4. crie um bloco novo em `groups` (ID livre, `label` = nome do modelo) e ponha o `groupId` nos itens.

O editor faz isso no clique duplo do modelo (seção MODELOS da biblioteca) ou ao arrastar o modelo para a timeline.

## Posição no arquivo × posição na timeline

| Trecho | Faixa | No arquivo original | Na timeline |
| --- | --- | --- | --- |
| c1 | v1 (principal) | 0 → 4000 | 0 → 4000 |
| c2 | v1 (principal) | 7000 → 12000 | 4000 → 9000 |
| s1 | a1 (`timelineStartMs: 1000`, antes da principal) | 0 → 9500 | 1000 → 10500 |

O trecho de 4000 a 7000 do arquivo foi removido. Uma legenda com `clipId: "c2"` e `startMs: 200` aparece aos **4200 ms da timeline**, que corresponde a 7200 ms no arquivo original. A montagem termina no maior fim entre as faixas (aqui, 10500 ms por causa da música).

## Exemplo

```json
{
  "format": "newzeditor-project",
  "formatVersion": 6,
  "timeUnit": "ms",
  "title": "Corte simples (exemplo)",
  "output": { "width": 1080, "height": 1920, "fps": 30 },
  "media": [ { "id": "m1", "path": "midia/clipe-teste.mp4", "durationMs": 12000 } ],
  "tracks": [
    { "id": "a1", "kind": "any", "label": "Música", "volume": 0.5, "clips": [
      { "id": "s1", "mediaId": "m1", "timelineStartMs": 1000, "sourceInMs": 0, "sourceOutMs": 9500 } ] },
    { "id": "v1", "kind": "video", "main": true, "clips": [
      { "id": "c1", "mediaId": "m1", "sourceInMs": 0, "sourceOutMs": 4000, "color": { "exposure": 20, "temperature": 30 } },
      { "id": "c2", "mediaId": "m1", "sourceInMs": 7000, "sourceOutMs": 12000 } ] }
  ],
  "captions": [ { "id": "t1", "clipId": "c2", "startMs": 200, "endMs": 2500, "text": "Pulamos 3 segundos!" } ],
  "markers": [ { "id": "k1", "atMs": 6000, "note": "põe um zoom aqui" } ]
}
```

## Campos

| Campo | Obrigatório | Descrição |
| --- | --- | --- |
| `format` | sim | Sempre `"newzeditor-project"` |
| `formatVersion` | sim | `16` nesta versão (1 a 15 também abrem) |
| `timeUnit` | sim | Sempre `"ms"` |
| `title`, `createdBy`, `notes` | não | Texto livre. `createdBy`: `claude`, `gpt`, `editor` ou `humano` |
| `output.width`, `height`, `fps` | não (os três juntos) | Tamanho e fps do MP4. Largura e altura pares, de 16 a 7680; fps de 1 a 120. Sem `output`, vale o da 1ª mídia de vídeo |
| `media[].id`, `media[].path` | sim | Identificador e caminho (relativo, de preferência) |
| `media[].durationMs`, `sizeBytes`, `label` | não | Dicas; o editor confere a duração real com o ffprobe |
| `tracks[].id`, `kind`, `clips` | sim | Principal: `"video"`; as outras: `"any"` (v4; na v3 eram `"video"`, `"audio"` ou `"text"`) |
| `tracks[].main` | uma faixa | `true` na faixa principal |
| `tracks[].label`, `muted`, `hidden`, `locked`, `volume` | não | Nome, mudo, escondida, travada, volume da faixa |
| `clips[].id`, `mediaId`, `sourceInMs`, `sourceOutMs` | sim | Trecho do arquivo original |
| `clips[].timelineStartMs` | fora da principal | Onde o trecho começa na timeline. Proibido na faixa principal |
| `clips[].volume`, `label` | não | Volume (0 = mudo, 1 = original, até 100 = +40 dB na v14) e nome do trecho |
| `clips[].voice` | não (v14) | Efeito na voz: `effect` e `amount` (0 a 100). Só vídeo e som |
| `clips[].groupId` | não (v3) | Bloco a que o trecho pertence (fora da principal) |
| `clips[].color` | não (v4) | Ajustar cores: `exposure`, `contrast`, `saturation`, `temperature` (−100 a 100) e `transparency` (0 a 100); filtros (v10): `blur`, `sepia` (0 a 100) e `hue` (−180 a 180); v15: `vibrance`, `shadows`, `highlights`, `tint` (−100 a 100), `sharpness` e `vignette` (0 a 100) |
| `color` (raiz), `clips[].skipVideoColor` | não (v15) | Cor do vídeo todo, e o trecho que não usa ela |
| `clips[].zooms` | não (v15) | Zooms: `fromMs`, `toMs` (no arquivo original), `scale` e, se precisar, `x`, `y`, `inMs`, `outMs`. Só vídeo e imagem |
| `clips[].duck` | não (v15) | Quantos dB a música abaixa quando alguém fala. Só som das faixas extras |
| `clips[].speed` | não (v6) | Velocidade do trecho de vídeo ou som, de 0.25 a 100 (1 = normal; até a v15, 4; acima de 10, sem som). Na timeline o trecho dura `(sourceOutMs - sourceInMs) / speed` |
| `clips[].fadeInMs`, `fadeOutMs` | não (v7) | Fade de entrada e de saída (som e imagem), em ms da timeline (somados, no máximo a duração do trecho). Vídeo, imagem, som e texto |
| `clips[].transform` | não (v8) | Posição e tamanho da imagem: `x`, `y` (meio da imagem, fração do quadro), `scale`, `rotation` (graus), `flipH`, `flipV`. Só vídeo e imagem |
| trecho de texto: `id`, `timelineStartMs`, `durationMs`, `text.content` | sim (v3) | Texto na tela; `animIn`, `animOut` e o resto de `text` são opcionais |
| `groups[].id`, `label` | não (v3) | Blocos |
| `captions[].id`, `clipId`, `startMs`, `endMs`, `text` | sim | Legenda presa ao trecho |
| `markers[].id`, `atMs`, `note` | não (v5) | Marcador: pedido para a IA num instante da timeline; `durationMs`, `done` e `reply` são opcionais |

## O que o editor confere ao abrir e ao salvar

- Estrutura igual ao esquema v16 (ou v1 a v15, para arquivos antigos). Ao abrir um arquivo v1 a v3, as faixas de áudio vão para antes da principal e as de vídeo e texto para depois, todas viram `"any"` e os nomes automáticos ("Música", "Texto"…) saem.
- Texto: conteúdo, tamanho, posição, cores e tipos de animação válidos; `groupId` que existe em `groups` (bloco vazio gera aviso).
- IDs repetidos; `mediaId` e `clipId` que não existem.
- Uma, e só uma, faixa principal de vídeo.
- `timelineStartMs` só fora da faixa principal, e obrigatório lá; trechos da mesma faixa sem sobreposição.
- `sourceOutMs` maior que `sourceInMs`, e não passando da duração da mídia (imagens não têm duração).
- `endMs` maior que `startMs`, e a legenda terminando dentro da montagem.
- Volume do trecho de 0 a 100 (até a v13, 2) e da faixa de 0 a 2; efeito na voz conhecido, com força de 0 a 100, só em vídeo e som; `output` com tamanho par e fps de 1 a 120.
- Velocidade de 0.25 a 100 (até a v15, 4), e só em vídeo ou som (imagem com `speed` é erro). Trecho acelerado que dura menos de um quadro na timeline gera aviso.
- Fade não negativo e, somado, no máximo a duração do trecho.
- Posição: tamanho de 0,05 a 10, `x`/`y` de −0,5 a 1,5, giro de −360 a 360, só em vídeo e imagem; cantos de −1 a 2, sem se cruzar e sem perspectiva forte demais.
- Cores dentro dos limites; `color` da raiz sem `blur` nem `transparency`; texto ou som na faixa principal é erro.
- Zoom: `toMs` maior que `fromMs`, na ordem e sem se sobrepor, só em vídeo e imagem; `duck` só em som, fora da faixa principal.
- Caminho com `\` (erro) ou absoluto (aviso).
- Marcadores: pedido não vazio, `atMs` não negativo, `durationMs` maior que 0, IDs sem repetir; marcador depois do fim do vídeo gera aviso.
- Projeto sem trechos abre normalmente, com o aviso "projeto vazio" (é assim que um projeto novo começa). Só a exportação exige pelo menos um trecho.
- A prévia e o MP4 usam todas as faixas: vídeo e imagem das faixas depois da principal por cima (centralizados, encaixados no quadro), som de cada faixa misturado (volume da faixa × volume do trecho), texto animado e legendas por cima de tudo. Faixa oculta (`hidden`) não aparece (o som dela continua); faixa muda (`muted`) fica em silêncio. Trecho extra que passa do fim da faixa principal gera aviso: a parte que passa não toca nem entra no MP4.

Cada problema aponta o item, por exemplo: `tracks[0] (v1).clips[1] (c2): sourceOutMs (13000) passa da duração da mídia m1 (12000)`.

## Projetos da versão 1

Na v1 não existe `tracks`: os trechos ficam em `clips`, na raiz, e são a faixa principal. O editor abre esses arquivos normalmente. Na primeira vez que você salva, ele grava na v2 e guarda o arquivo original ao lado, como `projeto.newz.json.v1.bak` (uma vez só; não é trocado depois).

## Mudanças de versão

Campos novos só entram com `formatVersion` maior. O editor sempre grava o arquivo na versão mais nova que ele entende e não apaga nada que ele conheça.
