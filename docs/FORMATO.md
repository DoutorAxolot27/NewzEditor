# Formato de projeto NewzEditor, versão 3

Um projeto é **um arquivo `.newz.json`** dentro de uma pasta, com as mídias ao lado (normalmente em `midia/`).

```
meu-video/
├── projeto.newz.json
└── midia/
    └── clipe.mp4
```

Esquema: `formato/newzeditor-projeto.v3.schema.json`. A v3 é a v2 mais **texto animado** e **blocos** (veja [Texto animado e blocos](#texto-animado-e-blocos-v3)). As versões 1 e 2 (`newzeditor-projeto.v1.schema.json`, `v2`) continuam abrindo; ao salvar, o editor grava na v3.

## Regras principais

1. **Unidade de tempo:** milissegundos inteiros. O arquivo declara isso com `"timeUnit": "ms"`. 2,5 s = `2500`.
2. **Mídias** (`media`): cada uma tem um `id` e um `path`, sempre com `/`. O normal é **relativo à pasta do `.newz.json`** (ex.: `midia/clipe.mp4`): assim a pasta do projeto pode ser movida ou levada para outro PC. Caminho absoluto com `/` (ex.: `D:/Videos/bruto.mp4`) também abre, mas gera um aviso: só funciona neste computador. `\` é erro.
3. **Faixas** (`tracks`): cada uma tem `id`, `kind` (`"video"`, `"audio"` ou `"text"`) e `clips`. A ordem da lista é a ordem das camadas: as que vêm depois ficam por cima (como V1, V2…).
4. **Faixa principal:** exatamente uma faixa tem `"main": true`, e ela é de vídeo. Nela, a **ordem dos trechos é a ordem na timeline**, sem buracos, como na v1. A posição não é escrita: o 1º trecho começa em 0 e cada um começa onde o anterior terminou.
5. **Outras faixas** (música, vídeo por cima): cada trecho diz onde começa na timeline (`timelineStartMs`). Na mesma faixa, dois trechos não podem ocupar o mesmo tempo.
6. **Trecho:** aponta para uma mídia (`mediaId`) e diz onde começa e termina **dentro do arquivo original** (`sourceInMs` e `sourceOutMs`; a saída é exclusiva). Para imagem (PNG, JPG), `sourceOutMs − sourceInMs` é o tempo na tela.
7. **Legendas** (`captions`): cada uma fica presa a um trecho de qualquer faixa (`clipId`). `startMs` e `endMs` contam a partir do **início daquele trecho na timeline**. A legenda pode passar do fim do trecho, mas não do fim da montagem.
8. **IDs** são curtos: `m1`, `v1`, `a1`, `c1`, `t1`… Letras, números, `_` e `-`. Os IDs de trecho são únicos no projeto inteiro (as legendas apontam para eles).
9. **Campos desconhecidos são erro.** Isso pega erros de digitação das IAs (ex.: `sourceIn` em vez de `sourceInMs`).

## Texto animado e blocos (v3)

**Faixa de texto** (`"kind": "text"`): cada trecho é um texto na tela, sem mídia. Ele tem `timelineStartMs`, `durationMs` e o objeto `text`:

```json
{ "id": "tx1", "kind": "text", "label": "Texto", "clips": [
  { "id": "x1", "timelineStartMs": 500, "durationMs": 3000, "groupId": "g1",
    "text": { "content": "Inscreva-se!", "sizePct": 10, "color": "#ffcc00", "bold": true, "x": 0.5, "y": 0.85,
              "outlineColor": "#000000", "background": "#00000099" },
    "animIn": { "type": "slide-up", "durationMs": 400 },
    "animOut": { "type": "fade", "durationMs": 300 } } ] }
```

- `content`: o texto (uma quebra de linha vira linha nova). Obrigatório.
- `sizePct`: altura da letra em % da altura do vídeo (1 a 50; padrão 8). `x` e `y`: centro do texto no quadro, de 0 a 1 (padrão 0,5 e 0,5; `y` 0 = topo).
- `font` (padrão Segoe UI), `bold`, `italic`, `align` (`left`, `center`, `right`).
- Cores `#RRGGBB` ou `#RRGGBBAA` (as duas últimas letras são a transparência): `color` (padrão branco), `outlineColor` (contorno), `background` (caixa atrás do texto).
- `animIn` começa no início do trecho; `animOut` termina no fim. Tipos: `fade`, `slide-up`, `slide-down`, `slide-left`, `slide-right`, `zoom`, `pop`, `typewriter` (digitando).
- A faixa de texto nunca é a principal. Pode haver várias; as de depois ficam por cima.

**Blocos** (`groups`): itens das faixas extras que andam juntos (por exemplo, um título com fundo e música, vindo de um modelo). A raiz tem `"groups": [{ "id": "g1", "label": "Abertura" }]` e cada trecho do bloco tem `"groupId": "g1"`. Trecho da faixa principal não entra em bloco.

## Modelos (blocos prontos)

Um modelo fica em `modelos/<nome>/modelo.newz.json`, na pasta do editor (vale para todos os projetos), com as cópias das mídias em `modelos/<nome>/midia/`. O arquivo é um **projeto v3 comum** com a faixa principal vazia (`"clips": []`) e `title` com o nome do modelo. Os itens ficam nas faixas extras, com `timelineStartMs` contado do **começo do modelo** (o 1º item começa em 0); com 2 ou mais itens, todos ficam num bloco (`groups` com um item, `label` = nome do modelo).

Para pôr um modelo num projeto a partir do instante `T` (ms):

1. copie as mídias de `modelos/<nome>/midia/` para `midia/` do projeto (se já existe um arquivo igual, use ele) e acrescente em `media` com IDs novos;
2. copie cada item com **ID novo** (único no projeto todo), `mediaId` trocado e `timelineStartMs` = `T` + o do modelo;
3. cada faixa do modelo vai numa faixa extra do mesmo tipo que esteja livre de `T` até o fim do item, ou numa faixa nova;
4. crie um bloco novo em `groups` (ID livre, `label` = nome do modelo) e ponha o `groupId` nos itens.

O editor faz isso no clique duplo do modelo (seção MODELOS da biblioteca) ou ao arrastar o modelo para a timeline.

## Posição no arquivo × posição na timeline

| Trecho | Faixa | No arquivo original | Na timeline |
| --- | --- | --- | --- |
| c1 | v1 (principal) | 0 → 4000 | 0 → 4000 |
| c2 | v1 (principal) | 7000 → 12000 | 4000 → 9000 |
| s1 | a1 (`timelineStartMs: 1000`) | 0 → 9500 | 1000 → 10500 |

O trecho de 4000 a 7000 do arquivo foi removido. Uma legenda com `clipId: "c2"` e `startMs: 200` aparece aos **4200 ms da timeline**, que corresponde a 7200 ms no arquivo original. A montagem termina no maior fim entre as faixas (aqui, 10500 ms por causa da música).

## Exemplo

```json
{
  "format": "newzeditor-project",
  "formatVersion": 3,
  "timeUnit": "ms",
  "title": "Corte simples (exemplo)",
  "output": { "width": 1080, "height": 1920, "fps": 30 },
  "media": [ { "id": "m1", "path": "midia/clipe-teste.mp4", "durationMs": 12000 } ],
  "tracks": [
    { "id": "v1", "kind": "video", "main": true, "clips": [
      { "id": "c1", "mediaId": "m1", "sourceInMs": 0, "sourceOutMs": 4000 },
      { "id": "c2", "mediaId": "m1", "sourceInMs": 7000, "sourceOutMs": 12000 } ] },
    { "id": "a1", "kind": "audio", "label": "Música", "volume": 0.5, "clips": [
      { "id": "s1", "mediaId": "m1", "timelineStartMs": 1000, "sourceInMs": 0, "sourceOutMs": 9500 } ] }
  ],
  "captions": [ { "id": "t1", "clipId": "c2", "startMs": 200, "endMs": 2500, "text": "Pulamos 3 segundos!" } ]
}
```

## Campos

| Campo | Obrigatório | Descrição |
| --- | --- | --- |
| `format` | sim | Sempre `"newzeditor-project"` |
| `formatVersion` | sim | `3` nesta versão (1 e 2 também abrem) |
| `timeUnit` | sim | Sempre `"ms"` |
| `title`, `createdBy`, `notes` | não | Texto livre. `createdBy`: `claude`, `gpt`, `editor` ou `humano` |
| `output.width`, `height`, `fps` | não (os três juntos) | Tamanho e fps do MP4. Largura e altura pares, de 16 a 7680; fps de 1 a 120. Sem `output`, vale o da 1ª mídia de vídeo |
| `media[].id`, `media[].path` | sim | Identificador e caminho (relativo, de preferência) |
| `media[].durationMs`, `sizeBytes`, `label` | não | Dicas; o editor confere a duração real com o ffprobe |
| `tracks[].id`, `kind`, `clips` | sim | Faixa: `"video"`, `"audio"` ou `"text"` (v3) |
| `tracks[].main` | uma faixa | `true` na faixa principal |
| `tracks[].label`, `muted`, `hidden`, `locked`, `volume` | não | Nome, mudo, escondida, travada, volume da faixa |
| `clips[].id`, `mediaId`, `sourceInMs`, `sourceOutMs` | sim | Trecho do arquivo original |
| `clips[].timelineStartMs` | fora da principal | Onde o trecho começa na timeline. Proibido na faixa principal |
| `clips[].volume`, `label` | não | Volume (0 = mudo, 1 = original, 2 = dobro) e nome do trecho |
| `clips[].groupId` | não (v3) | Bloco a que o trecho pertence (fora da principal) |
| trecho de texto: `id`, `timelineStartMs`, `durationMs`, `text.content` | sim (v3) | Texto na tela; `animIn`, `animOut` e o resto de `text` são opcionais |
| `groups[].id`, `label` | não (v3) | Blocos |
| `captions[].id`, `clipId`, `startMs`, `endMs`, `text` | sim | Legenda presa ao trecho |

## O que o editor confere ao abrir e ao salvar

- Estrutura igual ao esquema v3 (ou v1/v2, para arquivos antigos).
- Texto: conteúdo, tamanho, posição, cores e tipos de animação válidos; `groupId` que existe em `groups` (bloco vazio gera aviso).
- IDs repetidos; `mediaId` e `clipId` que não existem.
- Uma, e só uma, faixa principal de vídeo.
- `timelineStartMs` só fora da faixa principal, e obrigatório lá; trechos da mesma faixa sem sobreposição.
- `sourceOutMs` maior que `sourceInMs`, e não passando da duração da mídia (imagens não têm duração).
- `endMs` maior que `startMs`, e a legenda terminando dentro da montagem.
- Volume de 0 a 2; `output` com tamanho par e fps de 1 a 120.
- Caminho com `\` (erro) ou absoluto (aviso).
- Projeto sem trechos abre normalmente, com o aviso "projeto vazio" (é assim que um projeto novo começa). Só a exportação exige pelo menos um trecho.
- A prévia e o MP4 usam todas as faixas: vídeo e imagem por cima (centralizados, encaixados no quadro), som de cada faixa misturado (volume da faixa × volume do trecho), texto animado e legendas por cima de tudo. Faixa oculta (`hidden`) não aparece (o som dela continua); faixa muda (`muted`) fica em silêncio. Trecho extra que passa do fim da faixa principal gera aviso: a parte que passa não toca nem entra no MP4.

Cada problema aponta o item, por exemplo: `tracks[0] (v1).clips[1] (c2): sourceOutMs (13000) passa da duração da mídia m1 (12000)`.

## Projetos da versão 1

Na v1 não existe `tracks`: os trechos ficam em `clips`, na raiz, e são a faixa principal. O editor abre esses arquivos normalmente. Na primeira vez que você salva, ele grava na v2 e guarda o arquivo original ao lado, como `projeto.newz.json.v1.bak` (uma vez só; não é trocado depois).

## Mudanças de versão

Campos novos só entram com `formatVersion` maior. O editor sempre grava o arquivo na versão mais nova que ele entende e não apaga nada que ele conheça.
