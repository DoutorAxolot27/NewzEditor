# NewzEditor: instruções para o Claude

Editor de vídeo da EMGN Studio / Gota Studio para revisar edições feitas pelo Claude ou pelo GPT. Fale em português do Brasil, simples e direto. Trabalhe só dentro desta pasta (fora dela, só **ler** as pastas vinculadas; ver abaixo).

**Toda mensagem sobre o editor termina com o comando para abri-lo**, num bloco `powershell` próprio: `.\gradlew.bat run`.

## Quando o usuário pedir para editar um vídeo

1. O vídeo é um projeto `.newz.json`. Projetos reais ficam em `projetos/<nome>/projeto.newz.json`, com as mídias em `projetos/<nome>/midia/`. Se o projeto não existir, crie a pasta e peça para o usuário colocar a mídia em `midia/`.
2. Siga **exatamente** o formato de `docs/FORMATO.md` (versão 11; esquema: `formato/newzeditor-projeto.v11.schema.json`):
   - tempos em milissegundos inteiros;
   - `tracks` com exatamente uma faixa `"main": true` de vídeo; nela, os trechos ficam na ordem da timeline, com `sourceInMs`/`sourceOutMs` **do arquivo original** e **sem** `timelineStartMs`;
   - as outras faixas são livres, `"kind": "any"` (vídeo, imagem, som e texto na mesma faixa): faixa **depois** da principal fica por cima; **antes** dela, só o som toca (música, narração);
   - texto na tela: numa faixa `any` depois da principal, trechos `{id, timelineStartMs, durationMs, text: {content, ...}}` (sem mídia), `animIn`/`animOut` opcionais; texto colorido (v11): `"colorCycle": {"mode": "rainbow" | "colors", "colors": [2 ou 3 #RRGGBB], "speed" 0.1 a 5 (padrão 0.5), "perLetter"}` dentro de `text`; blocos com `groups` na raiz e `groupId` nos trechos das faixas extras (ver `docs/FORMATO.md`);
   - trechos de outras faixas (música, vídeo por cima) **com** `timelineStartMs`, sem se sobrepor na mesma faixa (a prévia e o MP4 usam todas as faixas: vídeo e imagem por cima, música, texto e legendas; faixa oculta não aparece, faixa muda fica em silêncio);
   - cores do trecho (opcional): `"color": {"exposure", "contrast", "saturation", "temperature"}` de -100 a 100 e `"transparency"` de 0 a 100; filtros (v10) no mesmo `color`: `"blur"` (desfoque) e `"sepia"` (amarelar) de 0 a 100, `"hue"` (girar a cor) de -180 a 180;
   - marcadores (v5, opcional): `"markers": [{"id", "atMs", "note"}]` na raiz, com `durationMs`, `done` e `reply` opcionais (ver abaixo);
   - velocidade do trecho (v6, opcional, vídeo ou som): `"speed"` de 0.25 a 4 (sem o campo = 1); `sourceInMs`/`sourceOutMs` continuam do original e na timeline o trecho dura `(sourceOutMs - sourceInMs) / speed` (os trechos seguintes da principal andam; ajuste as legendas do trecho);
   - fade (v7, opcional, qualquer trecho: vídeo, imagem, som ou texto): `"fadeInMs"` (aparece e o som sobe do zero no começo) e `"fadeOutMs"` (some e o som desce até o zero no fim), em ms da timeline, somados no máximo a duração do trecho; sem o campo = sem fade; na principal a imagem vem do preto, por cima fica transparente; no texto, use isto em vez da animação `"fade"`;
   - posição e tamanho (v8, opcional, vídeo ou imagem): `"transform": {"x", "y", "scale", "rotation", "flipH", "flipV"}`: `x`/`y` = meio da imagem em fração do quadro (0,5 = meio), `scale` sobre o que cabe inteiro (1 = normal), `rotation` em graus no sentido do relógio, `flipH` espelha, `flipV` vira de cabeça para baixo; só os campos que mudam; perspectiva (v9): `"corners": [[x,y] × 4]` = onde fica cada canto em fração da imagem (em cima à esq., em cima à dir., embaixo à dir., embaixo à esq.; normal `[[0,0],[1,0],[1,1],[0,1]]`; "de lado" = `[[0,0],[1,0.15],[1,0.85],[0,1]]`), sem cruzar;
   - `captions` com `clipId`, e `startMs`/`endMs` contados do **início do trecho na timeline**;
   - caminhos relativos com `/`; nenhum campo fora do esquema; mantenha os IDs existentes (IDs de trecho únicos em todas as faixas).
   - Projeto antigo (`formatVersion` 1 a 10) pode ser editado na versão dele (marcadores só existem a partir da v5, velocidade na v6, fade na v7, posição/tamanho na v8 , cantos na v9, filtros e marcador pessoal na v10, texto colorido na v11: para usar, passe o arquivo para `"formatVersion": 11`); ao salvar, o editor passa para a v11 e guarda o original como `.vN.bak`.
3. Descubra a duração real da mídia antes de cortar:
   `ffprobe -v error -show_entries format=duration -of csv=p=0 "projetos\<nome>\midia\arquivo.mp4"`
4. Mude **só** o que foi pedido. Ponha `"createdBy": "claude"`.
5. Valide antes de entregar:
   `.\gradlew.bat run -q --args="validar projetos\<nome>\projeto.newz.json"` (precisa sair `OK`).
6. Se o editor estiver aberto com esse projeto, ele **recarrega sozinho** e mostra o que mudou na aba **Mudanças**. Diga ao usuário quais trechos e legendas mudaram, com os instantes da timeline (o `validar` imprime a tabela).
7. Nunca altere, mova ou recodifique os arquivos de mídia.

### Estilo do canal

Se o usuário pedir para editar "no meu estilo" ou "no estilo do canal", use a skill `estilo-doutoraxolot` (`%USERPROFILE%\.claude\skills\estilo-doutoraxolot\SKILL.md`): ritmo de cortes, texto meme, efeitos, música com placa da jukebox, intro e tela final.

### Marcadores (pedidos deixados no vídeo)

- O usuário põe marcadores na timeline (bandeirinhas numeradas na régua, tecla padrão B, painel **Marcadores**) com um pedido em cada: ficam em `markers` no JSON. "Marcador 2" = o 2º da lista (não o ID).
- Quando ele pedir "faz os marcadores" (ou citar um marcador): leia os marcadores **sem `done`** e **sem `"personal": true`** (esses são anotações do usuário para ele mesmo; não mexa), descubra o que está no instante `atMs` da timeline (o `validar` imprime a tabela dos trechos) e faça cada pedido, seguindo as regras de cima.
- Em cada um que fez: `"done": true` e `"reply"` curto com o que mudou (IDs e instantes). Se não der (ex.: efeito que o editor ainda não tem), deixe sem `done`, explique em `reply` e diga no chat. Nunca mude `note`, não apague e não crie marcadores sem o usuário pedir.
- Na resposta do chat, liste cada marcador (número, instante, o que fez).

### Pastas vinculadas (ex.: Músicas)

- O usuário pode vincular pastas que valem para **todos** os projetos. A lista fica em `pastas-vinculadas.json`, na raiz do editor: `{"format": "newzeditor-pastas", "pastas": [{"nome": "Músicas", "caminho": "G:/Musicas"}]}`.
- Pode **ler** essas pastas e as subpastas (fora desta pasta, só para isso) para achar músicas e vídeos. Nunca crie, mude, mova ou apague nada nelas.
- Para usar um arquivo delas num projeto, ponha em `media` o **caminho completo com `/`** (ex.: `"G:/Musicas/Calmas/piano.mp3"`), sem copiar para `midia/`. Descubra a duração com `ffprobe` antes.
- Para vincular uma pasta a pedido do usuário, acrescente-a no mesmo arquivo (UTF-8); o editor relê ao voltar para a janela.

### Modelos (blocos prontos)

- Ficam em `modelos/<nome>/modelo.newz.json` (raiz do editor, valem para todos os projetos), com as cópias das mídias em `modelos/<nome>/midia/`. É um projeto v11 com a principal vazia, `title` = nome, itens nas faixas extras a partir do 0 e, com 2+ itens, um bloco.
- Para usar um modelo num projeto ("põe a abertura no começo"): siga `docs/FORMATO.md`, seção "Modelos" (copiar as mídias para `midia/` do projeto, IDs novos, `timelineStartMs` + instante, faixa livre do mesmo lado da principal ou nova, bloco novo com o nome do modelo). Liste os modelos com `ls modelos`.
- Para criar um modelo a pedido do usuário: crie a pasta e o `modelo.newz.json` nesse formato, copiando as mídias para `midia/` do modelo, e valide com `validar`. Não mexa nos modelos que já existem sem o usuário pedir.

## Quando o usuário pedir para mexer no código do editor

- Java 17 + JavaFX 17 + Gradle 8.8. Rodar: `.\gradlew.bat run`. Testes: `.\gradlew.bat test`. Programa .exe: `.\gradlew.bat instalador` (jpackage, em `build\instalador\NewzEditor\`; a pasta do editor vai no `.cfg` como `user.dir`) e `instalador\instalar.ps1` (atalhos); a logo sai de `instalador\Logo.java`.
- Exportar pelo terminal: `.\gradlew.bat run -q --args="exportar projetos\<nome>\projeto.newz.json"` (gera `projetos\<nome>\exportado\projeto.mp4`, ou `<pasta>\<nome>.mp4` se o usuário escolheu a "Pasta dos vídeos exportados" nas Configurações). O som sai **nivelado** (−16 LUFS, pico −1,5 dBTP, `loudnorm` de 2 passadas em `Exporter.levelAudio`); `--sem-nivelar` deixa como está. Usa a placa de vídeo NVIDIA (`h264_nvenc`) quando existir; `--cpu` força o x264 e `--teste` faz um 720p30 rápido só para conferir. Com mais de 60 trechos na principal, exporta em blocos de 30 (.mkv leve, som sem perda) e junta antes de pôr as faixas extras por cima.
- Prova completa com a janela de verdade: `.\gradlew.bat run --args="autoteste exemplos\corte-simples\projeto.newz.json"` → grava `testes/autoteste-resultado.txt` e prints em `testes/`. Só o arrasto com o vídeo tocando, num projeto qualquer (cópia): `$env:NEWZ_AUTOTESTE_FASE="arrastar"` antes (opcional `$env:NEWZ_AUTOTESTE_ZOOM="2"`). Só tocar com e sem "Ajustar cores": `$env:NEWZ_AUTOTESTE_FASE="cores"`. Prévia congelando (imagem parada com a agulha andando): `$env:NEWZ_AUTOTESTE_FASE="congela"` (com `NEWZ_AUTOTESTE_DE` e `NEWZ_AUTOTESTE_SEG`). Medida de desempenho (quadros por segundo tocando, tempo de desenho da timeline, CPU por thread): `$env:NEWZ_AUTOTESTE_FASE="desempenho"` numa cópia de um projeto longo. Prévia do vídeo inteiro com pulos (confere se a imagem anda): `$env:NEWZ_AUTOTESTE_FASE="previa"`. Travadas da janela (acima de 0,3 s) ficam em `travadas.log`.
- Mapa do código (`src/main/java/com/emgn/newzeditor/`):
  - `model/Project.java`: dados do projeto · `model/Timeline.java`: timeline ↔ original · `model/ProjectDiff.java`: resumo de mudanças
  - `io/ProjectFile.java`: ler/gravar JSON (estrito) · `io/ProjectValidator.java`: regras · `io/MediaProbe.java`: ffprobe · `io/MediaPaths.java`, `io/MediaLocator.java`: caminhos (relativos ou absolutos com `/`) e relocalização · `io/ProjectStore.java`: criar projeto, listar projetos, capa, importar mídia (copiar ou usar de onde está) · `io/LinkedFolders.java` + `ui/FolderBrowser.java`: pastas vinculadas (todos os projetos) · `io/Models.java` + `ui/ModelBrowser.java`: modelos (salvar, listar, pôr no projeto como bloco) · `io/PreviewCopies.java`: cópias da prévia para formatos que o JavaFX não toca e para vídeos acima de 720p (`heavy`: a prévia travava a imagem no 1080p 60) · `io/PerfProfile.java`: desempenho (Leve/Normal/Máximo pelo computador ou nas Configurações; prévia, miniaturas e threads do ffmpeg de fundo perguntam aqui; `NEWZ_DESEMPENHO=leve` força no terminal) · `io/FullPreview.java` + `ui/FullPreviewWindow.java`: Prévia do vídeo inteiro (abre dentro da janela, por cima do vídeo do editor, em `EditorApp.previewArea`; tela cheia numa janela própria)
  - `io/Exporter.java`: MP4 com ffmpeg (trechos, legendas queimadas, fade de 10 ms nos cortes) · `io/MediaInfo.java`: faixas, tamanho e fps
  - `ui/EditorApp.java`: janela no jeito dos editores do Windows (ícones | biblioteca | prévia sobre a timeline | detalhes | ícones), menus, recentes, arrastar arquivos, desfazer/refazer · `ui/Shortcuts.java`: todas as teclas de atalho (a mesma lista alimenta o teclado, os menus e a tela F1) · `ui/HomeView.java`: menu inicial com cartões (botão ••• para renomear e excluir, que vai para a Lixeira) · `ui/PreviewPlayer.java`: prévia com 2 players por mídia (corte suave) · `ui/LayerPlayer.java`: faixas extras (música, vídeo por cima) seguindo o relógio da prévia · `ui/TextRenderer.java`: desenha o texto animado e o colorido (`cycleColor`; a mesma conta para a prévia e o MP4; `TextFramesFx` desenha todo quadro do texto colorido) · `ui/TextLayer.java`: textos por cima da prévia · `ui/TextPanel.java`: painel Texto · `ui/ColorPanel.java` + `ui/ColorEffect.java` + `model/ColorMath.java`: Ajustar cores e filtros v10 (desfoque, amarelar, girar a cor; mesma conta na prévia e no MP4, `Exporter.colorFilters`) · `ui/MarkerPanel.java`: painel Marcadores (as bandeirinhas são desenhadas em `TimelineView`) · `ui/AudioPanel.java`: painel Áudio (volume e mudo; acima de 100 % pelo equalizador em `ui/AudioGain.java`) · `ui/FadePanel.java`: aba Fade de qualquer item (`Project.Clip.fadeGain` dá a conta: volume na prévia, opacidade em `ColorEffect.setFade` / `LayerPlayer` / `TextRenderer.state`; no MP4 `Exporter.soundFades` com `afade` e `Exporter.imageFades` com `fade`; a rampa é desenhada em `TimelineView.drawFades`; texto antigo com animação "fade" vira fade em `Project.textAnimFadesToFades`) · `ui/PositionPanel.java` + `ui/TransformHandles.java` + `ui/PreviewFrame.java`: posição e tamanho (v8) e perspectiva / 4 cantos (v9, `Transform.corners`, `homography`, `cornersOk`; prévia com `PerspectiveTransform` em `ColorEffect.setCorners`, MP4 com `pad` + `perspective` em `Exporter.cornerFilters`): painel Posição, alças na prévia (arrastar, cantos em modo Tamanho/Perspectiva/Livre, Ctrl = livre, bolinha de girar; clicar numa imagem da prévia escolhe o trecho) e o quadro do vídeo na prévia (`PreviewFrame.apply` põe o `transform` no nó; no MP4 `Exporter.transformFilters` e `overlayXY`) · `ui/SoundPreview.java`: ouvir um som da biblioteca antes de pôr (botões Música e Por cima da esquerda filtram a biblioteca: `EditorApp.libraryMode` e `FolderBrowser.kindFilter`) · `ui/SpeedPanel.java`: painel Velocidade (o `speed` vale em `Timeline`, `ClipEdit`, `PreviewPlayer` e `LayerPlayer` com `setRate`, e no `Exporter` com `setpts`/`atempo`) · `ui/TimelineView.java`: timeline desenhada com várias faixas, zoom, miniaturas, forma de onda, arrasto, soltar mídia da biblioteca (`dropAt`) e seleção de vários itens / blocos · `model/LinkedAudio.java`: áudio separado e vídeo agem como um só (ligação deduzida pelo nome "vídeo (áudio N).m4a" ou pelo nome "… (áudio N).m4a" com a mesma duração; a dublagem "voz.m4a" não liga, e pelo alinhamento; apagar ou dividir um faz o mesmo no outro) · `model/ClipEdit.java`: regras do arrasto (mover entre faixas, faixa nova sozinha, `placeOnFreeTrack` para itens novos, cortar pelas bordas, legendas, blocos: `group`, `ungroup`, `MOVE_MANY`) · `io/AudioSplitter.java`: separar os áudios de um vídeo com várias faixas de som · `io/MediaCache.java`: miniaturas e forma de onda em `.newz-cache/` · `ui/ProjectWatcher.java`: recarregar quando o arquivo muda · `ui/ExportDialog.java`: janela de exportação · `ui/Theme.java` + `newzeditor.css`: estilos prontos, tema escuro/claro e cores · `ui/Icons.java`: ícones · `ui/SettingsPanel.java`: aba Configurações · `Idioma.java` + `resources/idiomas/*.json`: textos em outros idiomas · `ui/AutoTest.java`: autoteste
- Prints de teste: use só o snapshot da própria janela (nunca captura de tela: pode pegar outras janelas do usuário).
- Texto novo na tela: escreva em português dentro de `t("...")` (com `{0}`, `{1}` para as partes que mudam; `n(qtd, "1 forma", "{0} formas")` para plural; `k("...")` para nomes de atalho e de estilo, que são chaves) e ponha a tradução em `src/main/resources/idiomas/en.json` e `es.json`. O teste `IdiomaTest` falha se faltar alguma; a lista de textos sai em `build/idioma-chaves.txt`. Prova em outro idioma: `autoteste ... --idioma=en`.
- Atalho novo: cadastre em `EditorApp.registerShortcuts()` com a tecla padrão (aparece sozinho no menu e na tela F1, onde o usuário pode trocar; as trocas ficam nas preferências, nó `atalhos`). Botão com atalho: use `keyButton(...)` ou `keys.tip(...)`, para a dica mostrar a tecla atual. Nunca escreva a tecla fixa no texto.
- Ao mudar o formato, atualize juntos: esquema, `docs/FORMATO.md`, `formato/PROMPT-PARA-IA.md`, `ProjectFile`, `ProjectValidator` e os testes. Campo novo exige `formatVersion` maior.
- Planejamento e status das entregas: `docs/PLANEJAMENTO.md`. Ao terminar uma entrega, atualize o status e `testes/RESULTADOS.md`.
- Teste com uma pasta de cópia (o autoteste usa `testes/autoteste-trabalho/`), nunca com o projeto real do usuário.

## Git e GitHub

- Repositório privado: https://github.com/DoutorAxolot27/NewzEditor (ramo `main`).
- Fora do git (ver `.gitignore`): `projetos/` e `modelos/` (só o LEIA-ME entra), `.newz-cache/`, `exportado/`, `.v1.bak` e o que o autoteste gera (prints e `autoteste-trabalho/`).
- Commit e push só quando o usuário pedir.

## Avisar o editor quando estiver editando (painel Claude)

Ao editar um projeto, grave ao lado dele `projetos/<nome>/.newz-claude.json` (UTF-8, com a ferramenta de escrever arquivo):
- ao começar: `{"estado": "editando", "mensagem": "<o que vai fazer, curto>"}`;
- a cada passo importante, a mesma coisa com a mensagem nova;
- ao terminar (depois do `validar` dar OK): `{"estado": "pronto", "mensagem": "<resumo do que mudou>"}`.

O editor lê esse arquivo uma vez por segundo. Enquanto estiver "editando", o ícone **Claude** da direita acende e o painel abre com a mensagem. A mensagem também aparece por cima da prévia ("Claude está editando: ..."), e a cada vez que você salva o projeto o editor pisca na timeline o que mudou e leva a agulha até lá: o usuário vê a edição ao vivo, então salve em passos (um pedido de cada vez) com mensagens claras. Se ficar 15 min sem novidade, aparece como "parou". O arquivo fica em `projetos/`, que não vai para o git.
