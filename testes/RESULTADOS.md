# Resultados dos testes

## 05/12/2026 (noite): altura das faixas e barra de rolagem da timeline

- **O que mudou:**
  - faixas da timeline com altura ajustável, de 100% a 300%: régua ↕ ao lado do zoom, Alt+roda do mouse ou Shift+↑/↓;
  - a altura fica guardada; se as faixas não cabem, a timeline cresce sozinha (até 75% da janela);
  - a divisória entre prévia e timeline agora sobe até 20% (antes, 30%);
  - a barra de rolagem da timeline ganhou trilho visível, então dá para ver onde a bolinha está.
- **Testes automáticos:** todos passaram.
- **Autoteste:** PASSOU. Faixa principal de 56 para 112 px com a régua em 2.0; print `testes/visual-faixas-altas.png`, com zoom 4× e a barra de rolagem.

## 05/12/2026 (noite): cores mais suaves e estilos APSO e EMGN

- **O que mudou:**
  - todas as cores de destaque com menos saturação; as cores guardadas nas preferências viram a versão suave sozinhas;
  - trechos da timeline mais discretos (vídeo, áudio, imagem e vídeo por cima);
  - estilo **APSO**: amarelo, com legendas e vídeo por cima em ciano, sobre cinza neutro;
  - estilo **EMGN**: verde, com legendas e vídeo por cima em azul, sobre preto e cinza escuro;
  - cores novas no menu: Amarelo APSO e Ciano APSO.
- **Testes automáticos:** todos passaram (incluindo `IdiomaTest`, com os nomes novos em inglês e espanhol).
- **Autoteste:** PASSOU. Prints `testes/visual-apso.png`, `visual-emgn.png` e `visual-emgn-claro.png`.

## 05/12/2026 (noite): idiomas e Configurações

- **O que mudou:**
  - português, inglês e espanhol: 417 textos da janela passam por `t("...")`; as traduções ficam em `src/main/resources/idiomas/`;
  - aba **Configurações** (engrenagem embaixo, na barra da direita; no início, no topo): idioma com "Reabrir agora", tema, estilo, cor, vídeo com vários áudios, arquivo de outra pasta, atalhos e pasta dos projetos;
  - na primeira vez, o idioma segue o do Windows.
- **Testes automáticos:** todos passaram, com o novo `IdiomaTest` (todo texto marcado tem tradução em inglês e espanhol, com os mesmos `{0}`; trocar de idioma e preencher `{0}`).
- **Autoteste:** em português, PASSOU (todas as fases). Em inglês e em espanhol (`--idioma=en`, `--idioma=es`), PASSOU:
  - não sobra "Trechos" nem "Legendas" na janela;
  - a engrenagem abre Configurações;
  - o comando do "Reabrir agora" roda o editor;
  - prints `testes/idioma-en-*.png` e `idioma-es-*.png`.
- **Ainda em português:** mensagens técnicas da lista de problemas, erros do ffmpeg na exportação e o pedido copiado para a IA.
- **Não testado:** clicar em "Reabrir agora" de verdade (o autoteste só roda o mesmo comando com `validar`).

## 05/12/2026 (tarde): arrasto acompanhando o mouse

- **Problema:** o trecho ficava atrás do mouse ao arrastar.
- **Medida (autoteste, por quadro):** a regra do arrasto levava menos de 1 ms, mas **pintar** a timeline levava ~10 ms. Quase todo esse tempo vinha dos recortes (`clip`) da tela de desenho: no JavaFX, cada desenho dentro de um recorte (as barrinhas da forma de onda, as miniaturas) fica muito mais lento.
- **O que mudou:**
  - nenhum recorte na timeline: as miniaturas e a onda já são desenhadas só dentro do trecho, a última miniatura é cortada pela imagem, os textos são encurtados com "…", os cabeçalhos e a régua são pintados por cima do que passa da borda e os cantos arredondados são pintados com a cor da faixa;
  - os tempos do arrasto aparecem numa etiqueta junto ao mouse; a barra de status só muda quando a mensagem muda (mudar ela reorganiza a janela toda).
- **Resultado:** pintura de ~10 ms para ~2 ms por quadro (V1: 0,6 regra + 1,8 layout + 2,2 pintura). O autoteste agora mede isso e falha se passar de 10 ms.
- **Testes automáticos:** todos passaram. **Autoteste:** PASSOU; a timeline ficou igual no print.
- **Não medido:** no seu monitor e com o projeto guloso. Arraste os trechos curtos com e sem zoom.

### Dividir corta todas as faixas

- **Pedido:** ao cortar o vídeo, a outra faixa (áudio separado, música) não era cortada.
- **O que mudou:** S (tesoura) divide todos os trechos debaixo do cursor nas faixas sem cadeado, num passo só de desfazer. A segunda metade herda nome e volume. Alt+S divide só o trecho escolhido.
- **Testes:** 2 testes novos (todas as faixas, cadeado, só o escolhido, em cima de um corte não muda nada) e o autoteste (S com a principal travada corta só a música; S normal corta vídeo + música; um Ctrl+Z desfaz tudo). Todos passaram.

### Agulha atrás do mouse (gravação de tela do usuário, 13 s, 30 fps)

- **Visto quadro a quadro:** ao arrastar a agulha pela régua num projeto de 12:54, o mouse ia na frente e a linha branca chegava depois.
- **Causa:** cada evento do mouse fazia 3 buscas (vídeo principal, player reserva do próximo corte, música) e redesenhava tudo; o mouse manda bem mais eventos que a tela mostra.
- **O que mudou:**
  - a agulha é tratada uma vez por quadro da tela;
  - o vídeo busca no máximo a cada 60 ms;
  - a música e o vídeo por cima buscam junto com o vídeo;
  - o player reserva só é preparado ao soltar, quando vem uma busca exata.
- **Medida (autoteste, 8 eventos por quadro):** 2,85 ms por quadro. Ao soltar, a agulha fica exatamente onde o mouse soltou.
- **Não medido:** com o vídeo de 12:54, em que cada busca é mais pesada que no clipe de teste.

## 05/12/2026 (madrugada): painel Claude, prévia das mídias, arrasto mais leve e Ctrl+Z

- **O que mudou:**
  - **Arrasto:** antes, cada movimento do mouse copiava o projeto, recalculava os pontos de ímã, redesenhava a timeline e mudava a barra de status, que reorganiza a janela inteira. Agora a timeline redesenha no máximo uma vez por quadro, os pontos de ímã são calculados uma vez por arrasto e a barra de status só muda quando o texto muda. Ao soltar, vale a posição exata do mouse.
  - **Ctrl+Z / Ctrl+Y:** funcionam com o cursor numa caixa de uma linha (Entrada, Saída…). No texto da legenda e no JSON continuam desfazendo a digitação.
  - **Biblioteca:** miniatura com a duração por cima, nome e pasta.
  - **Painel Claude:** lê `.newz-claude.json` a cada segundo, acende enquanto o Claude edita e guarda o histórico com o que mudou.
- **Testes automáticos:** 38 de 38 passaram.
- **Autoteste com a janela:** 3 de 3 passaram, com a fase nova CL:
  - aviso "editando": o painel acende e abre sozinho;
  - a mensagem entra no histórico;
  - aviso "pronto": o painel mostra "terminou";
  - print `testes/prova-claude.png`.
- **Não medido:** o tempo do arrasto no seu projeto de 4:45 (o autoteste usa o clipe de 12 s). Teste arrastando os trechos curtos do começo, de preferência com zoom.


## 05/12/2026: aparência no jeito do Clipchamp

- **O que mudou:**
  - barras de ícones à esquerda (Mídia, Música, Por cima, Texto, Gravar em breve) e à direita (Trechos, Legendas, JSON, Mudanças);
  - prévia em cima da timeline, com os controles de tocar no meio da barra da timeline;
  - painéis e trechos arredondados; o trecho escolhido ganha contorno branco;
  - "Estúdio roxo" virou o estilo padrão quando você ainda não escolheu nenhum.
- **Testes automáticos:** 38 de 38 passaram.
- **Autoteste com a janela:** 2 de 2 passaram. Antes disso, uma rodada falhou só no teste do estilo, porque a cor de fundo do "Estúdio roxo" mudou de propósito (#1b1b26 → #1a1a20); o valor esperado foi atualizado.
- **Não testado:** cliques do mouse nos ícones das barras.


## 04/12/2026 (noite, 3): mover para qualquer faixa, faixa nova sozinha, vídeo com vários áudios e estilos

### Testes automáticos: `.\gradlew.bat test`: 38 de 38 passaram

`ClipEditTest` mudou e ganhou testes:

| Teste | Resultado |
| --- | --- |
| Em cima de outro trecho | Antes recusava; agora vai para uma faixa nova, no mesmo instante, que aparece no lugar da faixa de baixo na tela |
| Esticar para no vizinho | Esticar o fim para encostado no próximo trecho; puxar o começo para no anterior |
| Entrar e sair da principal | c1 sai para uma faixa de vídeo nova em cima de todas; a última da principal não sai; volta para a principal no começo e a legenda continua certa; áudio não entra em faixa de vídeo; áudio novo vai para baixo de todas |

### Autoteste com a janela: 3 de 3 passaram (fase G ampliada e fase E com estilo)

- Arrastar o c1 para a linha das legendas cria a faixa V3 em cima de todas, e o c1 sai da principal. Ctrl+Z volta.
- Arrastar a música para baixo de tudo cria a faixa A2.
- Arrastar o vídeo por cima para a principal faz ele entrar no começo: [c4, c1, c2].
- Vídeo gerado com 2 áudios, o 2º chamado "Microfone": vira a faixa de áudio "Microfone", começando junto com o vídeo (7,8 s). O arquivo `.m4a` fica em `midia/` e o vídeo original continua lá. Ctrl+Z 2× tira tudo.
  - Na 1ª rodada o nome não apareceu: o ffmpeg guarda o nome na tag `name`, e não em `title`. Agora são lidas `title`, `name` e `handler_name`, ignorando nomes genéricos como "SoundHandler".
- Estilo "Estúdio roxo": fundo #1a1a20 e destaque #7c5cff. Print `testes/visual-estudio-roxo.png`.
- Prints: `testes/prova-faixa-nova.png` e `testes/prova-dois-audios.png`.

Não testado: a janela da pergunta "separar os áudios?" clicada de verdade (o autoteste responde sozinho), gravações reais do OBS e vídeos longos.


## 04/12/2026 (noite, 2): arrastar na timeline (parte da D6)

### Testes automáticos: `.\gradlew.bat test`: 36 de 36 passaram

6 novos em `ClipEditTest`:

| Teste | Resultado |
| --- | --- |
| Mudar a ordem na faixa principal | c2 vai para o começo; a legenda anda junto com o trecho dela |
| Mover na faixa extra e trocar de faixa | +500 ms; A1 → A2; para a faixa de vídeo não deixa |
| Não sobrepor | Em cima de outro trecho (mover ou esticar o fim): recusa, diz qual trecho e o projeto fica igual |
| Cortar pelas bordas | Começo +500 ms (a legenda fica no mesmo pedaço do vídeo); o fim não passa da mídia; mínimo de 100 ms; na faixa extra o começo anda junto (o som fica no lugar) e não volta antes de 0 |
| Faixa travada | Não muda |
| Legendas | Esticar o fim, puxar o começo (para em 0) e arrastar para outro trecho (troca o `clipId`) |

### Autoteste com a janela: 3 de 3 passaram (fase nova G, com eventos de mouse de verdade na timeline)

- Música arrastada 1 s; Ctrl+Z desfaz.
- Solta a 3 px do começo do vídeo por cima e gruda nele (2,000 s).
- Borda direita puxada 1 s: original 7 s → 6 s.
- Arrastar para baixo leva a música para a faixa A2, no mesmo instante.
- c2 arrastado para o começo: ordem c2, c1.
- Borda esquerda do c1 +500 ms: original 0 → 0,5 s.
- Legenda arrastada 300 ms.
- Clique sem arrastar só leva o cursor.
- Faixa travada não mexe.
- Depois de desfazer tudo, o projeto é idêntico.
- Print `testes/prova-arrastar.png` no meio de um arrasto.

Não testado: arrastar com o mouse físico (o autoteste manda os mesmos eventos), o cursor do mouse mudando (mão e setas) e projetos longos.


## 04/12/2026 (noite): passo 2 (D5 timeline com várias faixas + F3 prévia com várias faixas), teclas configuráveis e logo

### Testes automáticos: `.\gradlew.bat test`: 30 de 30 passaram

7 novos:

| Teste | Resultado |
| --- | --- |
| `ShortcutsTest`: teclas na tela | "Ctrl+S", "Ctrl+Shift+Z ou Ctrl+Y", "Espaço", "←", "Alt+↓" |
| `ShortcutsTest`: trocar e guardar | Salvar vira S: "Dividir" perde o S e a mensagem avisa; abrindo de novo continua assim; "voltar todas" apaga o que foi guardado |
| `ShortcutsTest`: sem tecla / voltar uma | Fica sem tecla e isso é guardado; ↺ volta só aquela |
| `ShortcutsTest`: preferência estragada | Não quebra (fica sem tecla) |
| `MediaCacheTest`: picos | Um valor a cada 10 ms, certo |
| `MediaCacheTest`: clipe de teste | Forma de onda de 12 s = 1200 blocos, com som; 24 miniaturas (uma a cada 0,5 s); na 2ª vez lê do disco; a mídia não muda |
| `MediaCacheTest`: intervalo | 0,5 s (12 s) · 3 s (10 min) · 10 s (4 h) |

### Autoteste com a janela: as 6 rodadas finais passaram (fases A, B, C, K, F, E, H, D); antes delas, 10 de 10 com quase tudo

Fase **K** ganhou as teclas configuráveis: trocar "Dividir" para P (S para de dividir, P divide), clicar na tecla e apertar G, Ctrl sozinho continua esperando, Esc cancela, G em "Pausar" tira o G de "Tocar", "voltar todas ao padrão".

Fase nova **F** (`prova-faixas.png`, `prova-faixas-zoom.png`):

| Item | Resultado |
| --- | --- |
| Música | Um m4a (só áudio) importado com o cursor em 1 s entra na faixa A1 em 1 s; a música inteira avisa que passa do fim; cortada para 2–7 s do original, o aviso some |
| Sincronia da música | Tocando 0–7 s: a música fica a **30–80 ms** do vídeo (mediana) e parada fora do trecho |
| Defeito do player na música | O autoteste joga o player da música para o fim do arquivo em 3 s: ele percebe e volta à sincronia antes de 4,5 s em todas as rodadas |
| Mudo, solo, volume | M deixa A1 muda; Ctrl+Z desfaz; Shift+S (solo) cala o vídeo principal; volume da faixa em 50 % |
| Vídeo por cima | Faixa V2 de 2–4 s: em 3 s aparece e mostra o ponto certo do original (9 s), em 0,1–0,3 s; olho fechado some; fora do trecho não aparece |
| Cadeado | Faixa principal travada: S não divide |
| Zoom | = aproxima 1,5×; − até ver tudo; Shift+Z ajusta à tela |
| Final | Reaberto do disco: nada do teste ficou salvo |

**Problemas achados e corrigidos no caminho:**

- Quando a prévia se recuperava do "pulo para o fim" trocando de player, às vezes pegava o player reserva do próximo corte. Aí o corte não era suave (256 ms). Agora o reserva é preparado de novo no outro player: o corte voltou a 42–65 ms em todas as rodadas.
- Depois de uma busca, o player da música volta a tocar ~200 ms atrasado. Agora ele aprende esse atraso e busca um pouco à frente (atraso caiu de ~200 para ~50 ms).
- O JavaFX às vezes falha ao abrir um arquivo (ERROR_MEDIA_INVALID), mais quando o mesmo arquivo está aberto em 3–4 players. O player de faixa extra agora abre de novo sozinho, com uma pequena espera, até 3 vezes.
- A tela F1 mostrava "↺ padrão" em teclas que não tinham mudado. Corrigido.
- As miniaturas e a forma de onda não começam a ser geradas enquanto a prévia toca.

### Ainda não testado

- Clicar com o mouse nos botões do cabeçalho das faixas e no menu do botão direito (o autoteste chama as mesmas funções).
- Músicas e vídeos longos de verdade (só o clipe de 12 s).
- Faixas extras no MP4: chega na F4.
- Imagem por cima: toca na prévia, mas importar imagem pela janela só chega na F2.

## 04/12/2026 (tarde): passo 1 (F1 formato v2 + D1 janela em 4 áreas) e teclas de atalho

### Testes automáticos: `.\gradlew.bat test`: 23 de 23 passaram

4 novos em `FormatV2Test`:

| Teste | Resultado |
| --- | --- |
| Projeto v1 abre e vira v2 | Abre sem problemas, legenda em 4200 ms; ao salvar grava v2 (passa no esquema v2) e guarda o original idêntico em `.v1.bak`; salvar de novo não troca o `.bak` |
| Faixas extras, saída e volume | Faixa de áudio com `timelineStartMs`, faixa de vídeo escondida/travada, `output` 1080×1920 a 29,97 fps, volumes: passam no esquema, ida e volta do JSON sem perder nada; montagem termina em 10500 ms (a música passa do vídeo); a aba Mudanças conta posição e mudo |
| Erros de faixa | Pega sobreposição, falta de `timelineStartMs`, `timelineStartMs` na principal, duas principais, sem principal, `kind` inválido, volume 3, largura ímpar, fps 0, `clips` na raiz de um v2, `formatVersion` 3 |
| Legenda em outra faixa | Legenda presa a um trecho da faixa v2 em 6000 ms aparece em 6500 ms |

Os 19 anteriores continuam passando (o exemplo agora é v2; uma cópia v1 fica em `src/test/resources/`).

### Autoteste com a janela: PASSOU 10 de 10 rodadas seguidas (fases A, B, C, K, E, H, D)

Fase nova **K** (`prova-janela.png`, `prova-atalhos.png`):

| Item | Resultado |
| --- | --- |
| 4 áreas | Biblioteca 435 px, detalhes 665 px, janela 2560 px; timeline embaixo |
| ↑ ↓ Home → Shift+→ | Corte anterior/próximo, início, 1 quadro (33 ms), 1 segundo |
| S, Ctrl+Z, Ctrl+Y, Ctrl+Shift+Z | Divide sem mudar a duração; desfaz; refaz; sem nada para refazer não muda |
| I / O | Cortam o começo / fim do trecho no cursor |
| Delete | Apaga a legenda escolhida; Ctrl+Z traz de volta |
| Caixa de texto | Com o cursor na legenda, S e T não mexem na timeline |
| Ctrl+1 | Esconde e mostra a biblioteca |
| F1 / Esc | Abrem e fecham a tela de atalhos |
| Fim da fase | Depois de desfazer tudo, o projeto é idêntico ao do começo |

**Problema achado e corrigido:** em ~1 de 3 rodadas a prévia parava no corte (tocava 4,1 s de 9 s). O player do JavaFX às vezes "pula" sozinho para o fim do arquivo (12000 ms em vez de ~7000): parado, esperando o corte, ou logo depois de começar a tocar. A prévia achava que a montagem tinha acabado. Agora:

- enquanto o trecho toca, ela confere a cada 0,2 s se o player reserva continua parado no ponto certo, e recoloca se não;
- tocando, compara o tempo do player com o relógio: se ele pulou mais de 1 s para a frente, busca o ponto certo; se não resolver em 0,15 s, troca para o outro player da mesma mídia. Nunca mais para a prévia por causa disso.

Para provar, a fase A agora **imita o defeito** em toda rodada (joga o player para o fim do arquivo 0,3 s depois do corte). Nas 10 rodadas finais, a prévia percebeu e seguiu em todas: legenda no instante certo (0–10 ms), corte em 37–49 ms, montagem tocada até o fim (9,2–9,6 s de relógio para 9 s).

### Ainda não testado

- Os menus clicados com o mouse (o autoteste usa as mesmas funções pelas teclas).
- Faixas extras tocando e no MP4 (chega na F3/F4: por enquanto ficam salvas, validadas e com aviso).
- O corte em vídeos reais seus (só o clipe de teste).

## 04/12/2026 (meio-dia): menu inicial e mídia de qualquer pasta

### Testes automáticos: `.\gradlew.bat test`: 19 de 19 passaram

5 novos em `ProjectStoreTest`:

| Teste | Resultado |
| --- | --- |
| Nome da pasta | "Meu Vídeo #1" → `meu-video-1`; nome repetido vira `meu-video-2` |
| Projeto novo vazio | Abre sem erro, com aviso "projeto vazio"; salva |
| Mídia de outro disco (copiar) | Clipe em C: entra num projeto em E: como `midia/meu clipe.mp4`; o original fica; a mesma mídia de novo não duplica; outro arquivo com o mesmo nome vira `-2` |
| Mídia usada de onde está | Caminho absoluto com `/`, resolve certo, salva com aviso "só funciona neste computador", reabre igual |
| Lista de projetos | Acha projetos em subpastas, lê título, duração (9000 ms) e trechos; gera capa; projeto vazio fica sem capa |

### Autoteste com a janela: PASSOU (fases A, B, C, E, H, D)

Fase nova **H**: o menu inicial mostra o projeto novo como cartão (`prova-inicio.png`); o projeto vazio abre sem erro; um clipe de C: arrastado para ele é copiado para `midia/`, vira um trecho de 12 s e salva (`prova-midia-de-fora.png`). O original continua onde estava. O autoteste usa uma pasta de projetos própria e não mexe na sua lista de recentes.

### Ainda não testado

- Arrastar de verdade com o mouse (o autoteste chama a mesma função que o arrastar usa).
- A pergunta "Copiar ou usar de onde está" na tela (no autoteste ela responde Copiar sozinha).

## 04/12/2026 (tarde): 2A exportar MP4, design com temas, corte suave

Windows 11, Java 17.0.12, JavaFX 17.0.13, ffmpeg 9.1.

### Testes automáticos: `.\gradlew.bat test`: 14 de 14 passaram

Além dos 8 da manhã, 6 novos comparam a **prévia com o MP4 exportado** (`testes/exportacao-resultado.txt`):

| Teste | Resultado |
| --- | --- |
| Duração | Montagem 9000 ms → MP4 9000 ms |
| Som vem do trecho certo | O clipe toca 300 + 100 × segundo Hz. Em 4,5 s da timeline o MP4 tocou 998 Hz (esperado 1000 = original 7,5 s); em 7,5 s, 1298 Hz (esperado 1300). Todos os 7 pontos batem (±25 Hz). |
| Imagem vem do ponto certo | Diferença para o quadro certo do original: 0,03–0,04 (de 255); para um ponto errado: 4,5–11,7 |
| Legenda queimada | Só aparece entre 4,2 s e 6,5 s (faixa de baixo muda 10–11 durante e 0,1 fora) |
| Corte sem estalo | Maior salto do som no corte: 759 (seno normal vai até ~1500). Fade de 10 ms em cada lado do corte. |
| Originais intactos | Tamanho da mídia igual antes e depois |

Exportação do exemplo (9 s, 1280×720): cerca de 1 s.

### Autoteste com a janela: PASSOU (fases A, B, C, E, D)

| Item | Resultado |
| --- | --- |
| Corte suave na prévia | O próximo trecho fica carregado num 2º player, parado na entrada. No corte, o novo trecho começa a andar em **41–48 ms** (~1 quadro). Antes, a busca no arquivo atrasava ~0,3 s. |
| Duração tocada | 9,15 s de relógio para 9,0 s de montagem (antes: 9,4 s) |
| Legenda logo após o corte | Esperada em 4,200 s; apareceu em 4,200–4,210 s |
| Tema claro / escuro | Fundo aplicado `#f4f4f4` / `#141619`; prints `visual-claro-roxo.png` e `visual-escuro-azul.png` |
| Exportar pela janela | MP4 com a mesma duração da prévia (7800 ms após as edições) |
| Player com erro | Em 1 de ~8 rodadas, o JavaFX falhou ao abrir o vídeo recém-copiado (`ERROR_MEDIA_INVALID`). Agora o player é recriado sozinho e volta ao mesmo ponto (até 3 vezes). Nas rodadas seguintes não houve falha. |

Observação: o "print" interno do JavaFX fica desatualizado depois que uma janela modal (Exportar) fecha. Isso não aparece na tela de verdade, que conferi uma vez. Por isso o autoteste tira os prints de tema antes da exportação.

### Ainda não testado

- Ouvir o corte suave e o fade em caixas de som.
- Vídeos seus reais (outros codecs, vertical 1080×1920, 60 fps, longos).
- Edição feita de verdade pelo Claude e pelo GPT (2B) e Linux/macOS (3A).

---

## 04/12/2026 (madrugada): entregas 1A a 1F

| Teste | O que prova |
| --- | --- |
| exemploPassaNoEsquemaJson | O exemplo passa no esquema; o esquema rejeita `sourceIn` no lugar de `sourceInMs` |
| exemploAbreSemProblemasComDuracaoReal | Abre sem problemas; duração real (ffprobe) 12000 ms |
| timelinePulaOTrechoDoMeio | 3999 ms → original 3999; 4000 ms → original 7000; legenda em 4200 ms = original 7200 |
| salvarEReabrirMantemOAjusteNoMesmoInstante | Ajustes continuam no mesmo instante após reabrir; mídia intacta |
| salvarComCorteInvalidoNaoGravaEApontaOTrecho | Nada é gravado e o erro aponta `clips[1] (c2)` |
| errosComunsDeIA | Campo inventado, ms com vírgula e JSON quebrado são apontados |
| midiaQueMudouDePastaEhDetectada | Mídia movida aparece como "não encontrada" |
| resumeOQueOClaudeMudou | Aba Mudanças: "Trecho c2: saída 12000 → 11000" |

Autoteste: prévia pulou 4 s → 7 s; legenda em 4,200 s (0 ms de diferença); salvar/reabrir manteve tudo; o editor recarregou sozinho em ~0,3 s quando o arquivo mudou por fora.
