# Resultados dos testes

## 30/12/2026 (62): velocidade até 100× (etapa 6 da lista de 28/12, formato v16)

Vídeo de 10 minutos em 1080p60 a 100× (6 s na timeline), com outro a 50× por cima e um corte depois:

| O quê | Resultado |
| --- | --- |
| Prévia tocando, na janela de verdade | 10 min em 6 s, sem voltar e sem pular; o corte entra na hora, com e sem a cópia leve pronta |
| Maior atraso da imagem (de 4× a 100×, medido em tempo de tela) | 17 ms |
| MP4 em 1 s, 3 s e 5,5 s | 1:40, 5:00 e 9:10 do original, como deve ser |
| Som do MP4 | mudo no trecho a 100×, normal no seguinte |
| Tempo para exportar | 71 s: o original inteiro precisa ser lido |

**Por que a prévia não atrasa.** Lendo todos os quadros, a cópia leve não passa de uns 35× e o original de uns 9×. A partir de 15× (8× no modo Leve) só os quadros-chave são lidos, um a cada 0,5 s na cópia: chega a uns 250×. Parado, a imagem é a do instante exato.

**Som.** Até 10× acompanha, sem mudar o tom. Acima disso o trecho fica mudo na prévia e no MP4, e o editor diz isso no painel Velocidade, no Áudio e na timeline ("sem som").

**Trecho curto.** 100× num trecho de 4 s vai só até 40×, para durar 0,1 s em vez de sumir, e o editor avisa. O `validar` avisa quando um arquivo passa disso.

**Defeito antigo achado no caminho.** Apagar um trecho muito curto (44 ms) com desfoque por cima deixava a cópia do desfoque para trás, em cima da seguinte, e o projeto ficava com erro. Quem achou foi o teste de edições ao acaso, que agora também usa velocidades altas. Corrigido, com teste próprio.

**Projetos de verdade (só lidos).** Os 15 projetos e os 11 modelos abrem iguais na v16, sem erro.

**Testes.** 300 automáticos, 0 falhas (7 novos). Autoteste completo, em três grupos ao mesmo tempo: 725 conferências certas e 4 falhas, em `velocidade` e `faixas`. As duas partes foram repetidas sozinhas e passaram inteiras.

## 30/12/2026 (61): desfoque de uma parte (etapa 5 da lista de 28/12)

Cortes em 4 s e 7 s; o desfoque vai de 0 a 4 s:

| O quê | Antes | Agora |
| --- | --- | --- |
| Puxar o fim até 9 s | voltava para 4 s | vai até 9 s, por cima dos dois cortes |
| Levar para 2 s | encolhia (2 a 4 s) | do mesmo tamanho (2 a 6 s) |
| Na timeline | miniatura e nome do vídeo | uma faixa azul, "Desfoque" |

**A causa.** O desfoque é uma cópia do trecho, e acabava onde o trecho acaba. Agora ele tem uma cópia por trecho, encostadas, e o editor trata todas como um item só. O formato do arquivo não mudou.

**Nenhum quadro à mostra.** Exportado com e sem o desfoque, comparado quadro a quadro, com cortes em tempos quebrados e velocidades de 0,37x a 3,1x: 0 quadros sem desfoque em 265 (12 cortes) e em 1.667 (70 cortes). Na prévia tocando por cima do corte: 0 de 58 quadros. Com três autotestes ao mesmo tempo no PC, ele chegou a sumir por 9 quadros na prévia; agora segura a última imagem desfocada até a nova chegar.

**Projetos de verdade (só lidos, 15).** Nenhum muda sozinho ao abrir. No que tem 17 desfoques, esticar em 20 s funciona nas três faixas (feito na memória).

**Desempenho.** Projeto exagerado (70 cortes cobertos por um desfoque, mais 300 sons), por quadro do arrasto: esticar 2 ms, levar 10 a 12 ms.

**Testes.** 293 automáticos, 0 falhas (10 novos, um deles com 7.500 puxões e arrastos ao acaso; o desfoque também entrou no teste de edições ao acaso, onde achou 1 defeito). Autoteste completo, em três grupos ao mesmo tempo: 715 conferências certas e 8 falhas de tempo. As partes delas (`tocar`, `faixas`, `camadas`, `desfoque`) foram repetidas sozinhas e passaram; em `tocar` foi preciso repetir duas vezes, porque numa delas outra conferência de tempo falhou.

## 29/12/2026 (60): biblioteca (etapa 4 da lista de 28/12)

Medido na janela de verdade, com a mesma prova antes e depois:

| O quê | Antes | Agora |
| --- | --- | --- |
| Escolher vários arquivos na biblioteca | só um | Ctrl, Shift e Ctrl+A, em Mídias e em Pastas |
| Cena 1, 2 e 3 soltas de uma vez na principal | entravam 3, 2, 1 | 1, 2, 3, sem buraco |
| Áudio separado na lista de mídias | aparecia, misturado | não aparece; o vídeo diz "+ 1 áudio separado" |
| 3 vídeos "usados de onde estão" na timeline | 0 áudios separados junto | 3, embaixo de cada um e vinculados |
| Outro "cena 1.mp4", de outra pasta | nunca ganhava o áudio dele | ganha o dele |
| Projeto fechado no meio da separação | o que faltava se perdia | termina sozinho ao abrir de novo |

**Tirar e pôr de volta.** Tirar o vídeo da biblioteca tira o áudio separado junto. Áudio apagado da timeline volta pelo botão direito no vídeo, alinhado e vinculado. Um Ctrl+Z desfaz cada coisa inteira.

**O vídeo cujo áudio nunca apareceu.** Foram achadas três causas possíveis (as três últimas linhas da tabela), e o disco cheio de 28/12 é outra. Não dá para saber qual foi a do vídeo do usuário.

**Desempenho.** O primeiro jeito de esconder os áudios gastava de 6 a 16 s por atualização numa biblioteca de 300 arquivos; o que ficou gasta de 0,1 a 0,4 s.

**Testes.** 283 automáticos, 0 falhas (5 novos, e duas operações novas no teste de edições ao acaso). Autoteste completo, com a parte nova `varios`: 690 conferências certas e 6 falhas de tempo, com outro programa ocupando o PC. As partes delas (`tocar`, `som` e `desfoque`) foram repetidas sozinhas e passaram inteiras.

## 29/12/2026 (59): tamanho e zoom da timeline (etapa 3 da lista de 28/12)

Medido na janela de verdade, com a mesma prova antes e depois:

| O quê | Antes | Agora |
| --- | --- | --- |
| Ctrl+roda para trás com tudo na tela | não afastava (100% da largura) | afasta até o vídeo ter 10% da largura |
| Área da timeline com as faixas no máximo e de volta | 318 → 744 → 743 px (não voltava) | 312 → 738 → 312 px |
| 8 faixas que não cabem, 10% mais altas | a área crescia 104 px | cresce 26 px |
| Tamanho escolhido na divisória, depois de a janela mudar e voltar | 673 → 849 px | 242 → 242 px |
| Espessura da divisória da timeline | 0 px | 12 px, com marquinha |
| Espessura das laterais | 6 px, sem marquinha | 12 px, com marquinha |

**Causas achadas.** O JavaFX usa o espaço dos lados como espessura também na divisória deitada: com o estilo antigo, ela tinha 0 px. A altura escolhida não era guardada, porque a divisória das laterais, que fica por fora, atendia no lugar dela. E o JavaFX repartia a altura do jeito dele quando a janela mudava de tamanho.

**Mudou junto.** Item solto num lugar que já aparece não faz mais a tela pular. Projeto aberto pela primeira vez mostra tudo, e não o zoom do projeto anterior (esta parte não tem prova automática).

**Testes.** 278 automáticos, 0 falhas (2 novos). Autoteste completo: 672 conferências certas, 0 falhas, com a parte nova `tamanho`.

**Testes mais rápidos.** Os automáticos rodam várias classes por vez (1min31; em fila, uns 4min40). O autoteste escondido aceita `-Nome`, e o completo pode ir em três grupos ao mesmo tempo (2min26).

## 29/12/2026 (58): versão 0.5.0 para baixar

Leva as etapas 1 e 2 da lista de 28/12 (disco e travadas; timeline). O formato do projeto continua o v15.

- 276 testes automáticos, 0 falhas.
- `.zip` (231 MB) e instalador (162 MB): 6.338 itens vasculhados, nenhum dado pessoal; Defender sem ameaças nos dois e no programa instalado.
- `.zip` extraído numa pasta vazia, com o PATH só do Windows (sem Java nem ffmpeg): autoteste completo no próprio `NewzEditor.exe`, numa área de trabalho separada, com 646 conferências certas e nenhuma falha.
- Instalador: instalou em 21 s numa pasta de teste, com os mesmos arquivos do `.zip`; validou e exportou um projeto e desinstalou sem deixar nada. O editor feito do código não foi tocado.

## 28/12/2026 (57): cortar, arrastar e inserir na timeline (etapa 2 da lista de 28/12)

**Tesoura no escolhido.** Com algo escolhido, S corta só isso e o que está vinculado; sem nada escolhido, corta tudo. Escolhido fora da agulha: não corta nada e avisa. Esc tira a escolha.

**A tela não volta sozinha para a agulha.** Causa confirmada: ela pulava a cada edição e quando uma cópia da prévia ficava pronta. Agora só acompanha tocando ou quando você move a agulha.

**Mover entre faixas.** A faixa debaixo do mouse fica marcada e nenhuma nova nasce no caminho. Ocupada: encosta no espaço livre ao lado (até 120 pixels) ou fica vermelha e não vai. Faixa nova só soltando fora das que existem.

**Inserir e apagar na principal levam junto o que vem depois**, em todas as faixas destravadas, com os marcadores. O que atravessa o ponto fica inteiro. Ao apagar, o que estava em cima do trecho continua; a música que atravessa acaba antes se a seguinte encostar nela.

**Passou do fim do arquivo.** Encurtado sozinho ao abrir, recarregar ou trocar a mídia, com aviso. Não marca "não salvo", e o Ctrl+Z volta.

**Prova em cópias dos 15 projetos de verdade.** Pôr um vídeo e apagar em seguida, em 531 lugares (até 80 por projeto): tudo volta idêntico, e nenhum item fica por cima de outro. 8 ms por exclusão num projeto de 562 itens.

**Defeitos antigos achados por essa prova, corrigidos.**
- Som com acerto fino em relação ao vídeo (33 ms em mais de 200 trechos de um projeto): qualquer edição, em qualquer lugar, apagava o acerto.
- Dois trechos emendados quase no mesmo ponto do arquivo: o áudio era ligado ao vizinho, e apagar o vizinho levava o áudio errado junto.

**O autoteste não toma mais a frente.** Mesmo no modo quieto, a janela dele ficava na frente do que o usuário estava usando por uns 5 s (medido). `testes/autoteste-escondido.ps1` roda numa área de trabalho separada do Windows: medido de novo, a janela da frente não mudou.

**Testes.** 276 automáticos, 0 falhas (17 novos). Autoteste completo: 645 conferências certas e 2 falhas na parte `tocar` (som e imagem a 266 ms, com limite de 250, e o quadro nítido lido duas vezes). Repetida três vezes sozinha, a parte passou inteira nas três; a causa das duas falhas não foi confirmada.

## 28/12/2026 (56): disco cheio e travadas (etapa 1 da lista de 28/12)

**O editor enchia o disco.** O som pronto da prévia agora é comprimido sem perda: em 9 sons de verdade, ficou com 18% do tamanho. Limpeza sozinha das cópias leves e do som pronto: projeto exportado e parado há 2 dias, qualquer um parado há 14 dias, e um limite para todos (10 GB, dá para mudar). Nunca apaga projeto, mídia nem o que não foi salvo (`recuperar-*`), nem mexe no projeto aberto.

**Onde ficam os arquivos.** Grupo novo nas Configurações: projetos, arquivos de trabalho, modelos e vídeos exportados, cada um com a pasta, o espaço livre, "Escolher pasta…" e "Padrão". Ao trocar a pasta dos projetos, pergunta se leva os que já existem: copia, confere byte por byte e só então tira do lugar antigo. Cancelar no meio deixa a antiga inteira. Disco desligado avisa e não cria pasta vazia.

**Disco cheio.** Uma janela só, em português, com o disco, quanto falta, o que não coube e o botão "Liberar espaço"; liberou, faz de novo sozinho. Para salvar o projeto, o editor apaga antes arquivos de trabalho.

**Janela parada 15 s.** Com uma gravação presa de propósito, a janela responde em menos de 0,2 s (antes esperava a gravação acabar). A lista do menu inicial, que parava a janela 1,4 s ao abrir, é lida fora dela.

**Vídeo de 80 min.** Gerado um de verdade: onda inteira (480 mil pontos) e mais de 470 miniaturas. Com o disco cheio, a onda aparece mesmo sem poder guardar, as miniaturas mostram "preparando…" e vêm quando há espaço, sem reabrir.

**Lixeira.** Voltar ao início e excluir logo depois de tocar: 0,26 s, sem erro.

**Defeitos achados no caminho.**
- Ao levar os projetos, um ficava para trás: o menu inicial estava lendo o vídeo dele para fazer a capa. Agora as capas esperam enquanto leva ou exclui.
- Um ffmpeg que estava abrindo bem na hora de soltar os arquivos escapava e continuava segurando o vídeo.

**Ver em tela cheia deixa usar o Alt+Tab** (pedido durante a etapa). A janela era marcada no Windows como "sempre no topo", e nenhum outro programa passava na frente. Agora é uma janela sem bordas do tamanho do monitor: mesma imagem, e a marca foi conferida no Windows antes (sim) e depois (não).

**Limite do teste.** O disco cheio é imitado (o editor acredita que só há 50 MB): nenhum disco foi enchido de verdade. Levar para outro disco também foi testado forçando a cópia, no mesmo disco.

**Testes.** 259 automáticos, 0 falhas. Autoteste completo: 617 conferências certas e 3 falhas (tela cheia, arrasto e vídeos por cima), com o usuário usando o computador: o mouse dele passou pela tela cheia. Repetidas depois, com tudo pronto, as cinco partes (tela cheia, faixas, camadas, espaço e janelas) passaram.

## 25/12/2026 (55): versão 0.4.0 para baixar

- 237 testes automáticos, todos passaram.
- `.zip` e instalador: sem dados pessoais dentro, Defender sem ameaças.
- `.zip` extraído numa pasta vazia, com o PATH só do Windows: autoteste (cores, zoom, fala, projeto e exportar) no próprio `NewzEditor.exe`. Na 1ª rodada, com o PC ocupado (instalador rodando junto), 4 falhas de imagem que ainda não tinha aparecido na prévia (47 de 175 quadros sem imagem nos itens colados por cima). Repetido sozinho 3 vezes, do zero (cores e zoom): nenhuma falha, 0 quadros sem imagem. Fica anotado que, com o PC muito ocupado, a prévia ainda pode piscar.
- Instalador: instalou numa pasta de teste, validou e exportou um projeto e desinstalou sem deixar nada.

## 25/12/2026 (54): cor do vídeo todo, zoom de verdade, música que abaixa na fala e exportar só um pedaço (formato v15)

Pedido: a lista escrita depois de editar um vídeo de verdade (15 itens). Feitos todos, menos a roda de cores, curvas e LUT (item 8), que ficou anotada.

**Cores.** "Vídeo todo" no painel Cores (a cor própria do trecho vence); copiar e colar só a cor (Shift+C, Shift+V); "Minhas cores" com nome, para todos os projetos; vibração, sombras, realces, matiz, nitidez e vinheta; "Ver sem a cor" (segurar). `ColorParityTest`: cada régua nova sai igual na prévia e no MP4. `ExportZoomColorTest`: a cor do vídeo todo chega aos trechos e à cópia por cima, e não chega ao trecho que não a usa.

**Zoom no trecho.** Painel Zoom (tecla Z): entra, fica e sai, com um quadrinho para escolher a parte. O tempo é o do arquivo original, então cortar não tira o zoom da cena. O MP4 segue a mesma conta da prévia: em 36 quadros conferidos, no máximo 4 níveis de brilho (de 255) de diferença.

**Piscada entre dois itens colados por cima.** Causa: no MP4, o último quadro de cada item acabava antes da hora e deixava ver o vídeo de baixo (10 quadros, com 9 itens colados em 2,5 s). Agora são 0, com vídeo e com foto; na prévia, também 0.

**Abaixar quando alguém fala.** A voz é achada pelo tom que desliza. Medido com 3 frases da voz do Windows e 15 sons (1 fundo feito para o teste e 14 músicas de estilos variados):

| | Resultado |
|---|---|
| Só a música, sem ninguém falando | 0 % de engano em 10 dos 15; de 2 a 11 % em 4; 35 % em 1 |
| Voz sobre a música bem baixa (jogo) | acha de 63 a 97 % da fala, quase sempre mais de 80 % |
| Voz sobre a música alta | acha de 37 a 95 % |

A primeira versão confundia nota de piano com fala; por isso o critério mudou. A descida e a subida saem iguais na prévia e no MP4 (diferença menor que 0,8 dB a cada 50 ms).

**Exportar.** Só um pedaço (na janela e com `--de` e `--ate`); o teste vai para `exportado/` do projeto, com "-teste" no nome; uma exportação de cada vez no computador; falta de memória tenta de novo com menos trabalho ao mesmo tempo e, se não der, é dita com todas as letras.

**Defeitos achados no caminho.**
- Legenda presa a um item por cima sumia no MP4 de vídeo comprido (feito em pedaços). Já existia antes; consertado e com teste.
- O painel Cores novo impedia o editor de abrir (usava os atalhos antes de eles existirem). Pego pelo autoteste, antes de sair daqui.
- Mensagens da tela ainda mostravam o código do trecho em vez do nome.

**Testes.** 237 automáticos, todos passaram. No terminal: `--teste --de=0:01 --ate=0:05.5` gravou 4,5 s em `exportado/`, com "-teste" no nome; pedaço de trás para a frente foi recusado; três exportações juntas saíram uma de cada vez.

Autoteste completo na janela, duas vezes (600 conferências): cada rodada teve uma falha que não se repetiu.
- Na 1ª, a janela não encolheu para os três tamanhos de "tela pequena". Passou nas 5 rodadas seguintes; causa não encontrada.
- Na 2ª, uma parada de 444 ms arrastando um áudio com o vídeo tocando. O diário mostra a janela esperando a placa de vídeo desenhar. Repetido com o PC livre: 47 ms.

Depois disso, só mudou uma coisa: se `cores-salvas.json` estiver com erro, o que estava lá vai para um `.bak` antes de salvar uma cor nova (com teste).

Não provado: a detecção com a voz do usuário numa gravação de verdade; a falta de memória de verdade (só o texto do erro e o caminho no código); PC fraco.

## 23/12/2026 (53): exportar num arquivo só, valores diferentes, voltar um ajuste e distorcer na foto

Pedido: avisar quando os itens escolhidos têm valores diferentes; um botão para voltar só um ajuste; ver a timeline além do fim do vídeo; achatar a foto nela mesma, sem cortar; a janela de exportar ilegível (print); e exportar sem criar pedaços nem som na pasta.

**Exportar num arquivo só.** Antes, um vídeo comprido deixava na pasta de saída, enquanto exportava, `.newz-trabalho-…` com `pedaco-000.mov` em diante e o `som.mkv`. Agora só nasce o próprio vídeo, do começo ao fim: os pedaços passam pela memória (`io/PieceBelt.java`, até 160 MB) para um ffmpeg só, e o volume é medido antes, então o som também é gravado uma vez só.

| Vídeo (cópia, 1080p60, placa NVIDIA) | 0.2.0 | Agora |
|---|---|---|
| 4:20, 59 trechos, 134 itens nas outras faixas | 110 s | 86 s |
| 6:15, 64 trechos, uma imagem atravessando tudo (blocos) | 203 s | 153 s |
| 16:47, 174 trechos, 388 itens nas outras faixas | 461 s | 459 s |

As duas versões do vídeo de 16:47 foram medidas uma logo depois da outra. O ganho aparece nos vídeos menores; no comprido, quem manda é a codificação dos pedaços, que não mudou.

- Os ffmpeg ocupam mais memória juntos do que antes (2,2, 2,5 e 3,3 GB, na ordem da tabela; antes, 1,9, 1,3 e 3,0 GB), porque o final trabalha junto com os pedaços.
- Ler as mídias e medir o volume do vídeo de 16:47 levava 124 s na primeira versão desta entrega e caiu para 51 s: as mídias são lidas várias ao mesmo tempo e o som da principal é adiantado em blocos. Os sons de cada faixa extra são emendados num só (`Exporter.Lane`) em vez de somados um a um: o som sai idêntico, amostra por amostra, ao da soma (`ExportLanesTest` prova o instante de cada som, também depois de um vídeo cujo som acaba antes da imagem).
- Defeito evitado na revisão: a medida da voz (efeitos) podia ser lida pela metade quando dois processos pediam ao mesmo tempo; agora é feita uma vez só (`VoiceFilters.loudness`).

- Comparado com o MP4 da 0.2.0 (vídeo de 4:20): mesma quantidade de quadros, 15.532 de 15.605 idênticos e os outros a 83 dB (invisível); som na mesma amostra e no mesmo volume. Nos outros dois vídeos da tabela, também a mesma quantidade de quadros e nenhum abaixo de 35 dB.
- `ExportPiecesTest` olha a pasta de saída a cada 5 ms durante a exportação (vídeo em pedaços, em blocos e só o áudio): só aparece o vídeo. Também confere cada quadro, a música sem buraco nem estalo e o som em −16 LUFS. `PieceBeltTest` prova a ordem, o limite de memória, recomeçar um pedaço e soltar todo mundo quando algo falha. Cancelar não deixa nada para trás.
- As pastas `.newz-trabalho-…` que sobraram de exportações antigas interrompidas são apagadas na próxima exportação para a mesma pasta.

**Janela de exportar.** Com o tema escuro ela tinha fundo branco e letra clara: defeito da 0.2.0 (a área que rola virou a raiz da janela, sem cor de fundo). Consertada, junto com uma frase cortada, a barra de rolar à toa e o ícone. A parte `janelas` do autoteste mede o contraste de cada letra das janelas nos três temas, claro e escuro, e acusa o defeito quando ele é posto de volta.

**Valores diferentes (≠) e ↺.** Cada régua (cores, volume, velocidade, fade e texto) mostra ≠ quando os itens escolhidos têm valores diferentes, com a faixa do menor ao maior pintada, e um ↺ que volta só aquele ajuste (`ui/Adjust.java`). Defeito achado no caminho: com vários itens escolhidos, mexer numa régua copiava **todas** as cores (ou os dois fades) de um para os outros; agora muda só o campo da régua.

**Timeline além do fim.** Dá para rolar até o fim do vídeo ficar no meio da tela; a parte depois do fim é apagada, com uma linha, e aceita mídia solta ali.

**Distorcer na foto.** As alças dos lados achatam ou esticam a imagem sem cortar, e uma barrinha embaixo dela escolhe o que os cantos fazem (Tamanho, Distorcer, Perspectiva) e tira a distorção. O MP4 sai igual (`FormatV9Test.mp4Achatado`).

**Testes.** `gradlew test`: 220 passaram, 0 falhas (1 min 55 s, em três grupos ao mesmo tempo). Autoteste, todas as partes, em quatro rodadas: na primeira passagem falharam 2 itens, e as partes deles passaram ao repetir.

- "a agulha anda no ritmo do relógio" (`som`): o defeito era do teste, que contava como atraso o tempo de abrir o vídeo (492 ms); depois da partida, 1510 ms de vídeo em 1521 ms de relógio. Agora são dois itens: o play começa em menos de 1,5 s, e o ritmo com folga de 0,1 s.
- "renomear muda o nome e a pasta" (`projeto`): falhou uma vez (o nome mudou, a pasta não: o Windows não deixa mover uma pasta em uso) e passou na repetição, sem mudança no código. Causa não confirmada.

Não provado: exportar em PC fraco ou sem placa NVIDIA com um vídeo comprido (só os testes curtos usam o x264).

## 23/12/2026 (52): instalador, computador fraco, tela pequena, nome do arquivo e prévia antes de pôr

Pedido: depois de testar no computador de outra pessoa (mais fraco e com tela menor): o play não saía direito, a janela não cabia, o painel Posição não rolava até "Desfocar uma parte", e faltava um instalador. Na edição: mostrar o nome do arquivo em vez do código (c47), marcar na biblioteca a mídia do item escolhido e ver ou ouvir um arquivo antes de pôr.

**Play em computador fraco.** Imitado com 4 threads e sem placa de vídeo (vídeo 1080p60, primeira vez que abre): o primeiro quadro aparece em 1,3 a 2 s, depois 22 a 24 quadros por segundo, som e imagem separados por no máximo 17 ms, nenhuma parada (17 por segundo e uma parada de 0,3 s com a janela desenhada sem placa nenhuma). Com 2 threads, antes ficava em 0 quadros para sempre; agora toca a 18 por segundo, mas ainda com pequenas paradas. Causas:

- O leitor era recomeçado antes de terminar de abrir, sem parar (21 vezes em 12 s). Agora tem até 8 s para abrir, e no play o som espera o primeiro quadro (até 4 s), com o aviso "Abrindo o vídeo…".
- O ffmpeg analisava 5 MB do arquivo em cada abertura (0,8 a 1 s). Com `-probesize 1M`, abre logo; arquivo que não abre assim é lido do jeito comum.
- A cópia leve, a onda, as miniaturas e o som disputavam o processador com a prévia: agora rodam em prioridade baixa (`io/Background.java`), e a cópia espera os rápidos.
- Placa de som que para de responder prendia o play no mesmo ponto: agora a prévia segue pelo relógio do computador.

**Tela pequena.** Testado em 1366x720, 1093x566 (notebook com zoom de 125 %) e 900x520: todos os painéis rolam até o fim, "Desfocar uma parte" é clicável, e nenhum botão das barras, dos ícones ou da biblioteca fica cortado (`ui/Fit.java`).

**Edição.** Os trechos mostram o nome do arquivo ou o texto escrito; o código está no botão direito. O arquivo do item escolhido ganha um contorno na biblioteca e nas pastas. Clicar na miniatura (ou no ▶) abre um cartão com o som e a onda, o vídeo, o GIF ou a imagem, sem mudar nada no projeto (`ui/MediaPreview.java`, `io/FileSound.java`).

**Instalador.** `.\gradlew.bat instalavel` gera `NewzEditor-0.2.0-setup.exe` (161 MB; o .zip tem 230). Provado numa pasta de teste: instala em 20 s sem administrador, aparece em Aplicativos do Windows, atualizar por cima tira os arquivos velhos, não desinstala com o editor aberto, desinstala tudo sem tocar nos projetos e se recusa a gravar por cima do editor feito do código. O programa instalado abriu, tocou e exportou com o PATH sem Java nem ffmpeg.

Não testado: outro computador de verdade e uma tela pequena de verdade. O instalador não tem assinatura digital: o Windows pode mostrar um aviso.

## 22/12/2026 (51): programa para qualquer pessoa baixar

Pedido: o NewzEditor na página de Lançamentos do GitHub, funcionando em um PC sem Java, sem ffmpeg e sem a pasta do código, sem levar nada deste computador.

- `.\gradlew.bat baixavel` gera `build\baixavel\NewzEditor-0.1.0-windows.zip` (230 MB): programa, Java (Eclipse Temurin 21, só as partes que o editor usa), ffmpeg e ffprobe (build do gyan.dev, GPL 3) e as licenças. O `-Duser.dir` com a pasta do código só entra no programa deste computador (`instalador`), que continua igual.
- `io/AppFolder.java`: no programa baixado, projetos, modelos, pastas vinculadas e diários ficam em `Vídeos\NewzEditor`, e as preferências ficam separadas. O ffmpeg de dentro do programa vem antes do PATH; se faltar, o editor avisa ao abrir e diz como instalar.
- "Reabrir agora" (troca de idioma) no NewzEditor.exe passava as opções do Java como se fossem do editor: arrumado.
- Teste com o arquivo final, extraído em uma pasta vazia fora do projeto, com o PATH só do Windows: autoteste no próprio `NewzEditor.exe`, com criar projeto, importar, cortar, legenda e exportar em MP4.
- Defender: nenhuma ameaça. Busca nos 12.562 itens de dentro do arquivo (nome de usuário, nome do PC, caminhos, projetos, e-mails e chaves): nada.
- Não testado: um computador de outra pessoa, sem placa NVIDIA. O aviso do Windows para programa sem assinatura é esperado.

## 22/12/2026 (50): volume em decibéis até +40, efeitos na voz e botão Selecionar

Pedido: aumentar o som bem além do limite antigo (200 % = +6 dB), em decibéis com o 0 no meio; efeitos na voz; e um botão para escolher uma área da timeline sem segurar Ctrl.

- **Volume** de −40 a +40 dB (formato v14). Acima do original os picos são segurados em −1 dB. Prévia × MP4: diferença de no máximo 0,8 dB (em +30 dB; nos outros, até 0,1) e 0 ms no tempo.
- **Efeitos** (11, com força de 0 a 100): os mesmos filtros na prévia e no MP4 (`io/VoiceFilters.java`), sem mudar o tempo do trecho.
- **Selecionar** (tecla A): a caixa começa até em cima de um trecho, o clique põe ou tira, Esc sai.
- O MP4 sai nivelado: aumentar todos os trechos juntos não deixa o vídeo mais alto.

## 22/12/2026 (49): "Failed to launch JVM" ao fechar o editor

O editor abria e funcionava, mas ao fechar aparecia "Failed to launch JVM". Defeito da entrega 48: o desligamento roda duas vezes (no X da janela e quando o JavaFX termina), e o `PcVolume` não aceitava ser fechado de novo. O erro solto fazia o programa terminar com código 1, e o lançador do Windows mostra essa mensagem para qualquer erro. Nada se perdia: a primeira passada já tinha desligado tudo.

- `EditorApp.shutdown` só vale uma vez, e uma parte que falhe não impede as outras (a música do PC volta primeiro). `PcVolume.close` pode ser chamado de novo.
- Por que passou nos testes: o autoteste terminava o programa à força (`System.exit`) antes da segunda passada. Agora ele desliga duas vezes e confere (`fechar o editor não dá erro`), e há um teste no `PcVolumeTest`.
- Prova abrindo e fechando pelo X: antes, código 1 com o erro; depois, código 0.

## 22/12/2026 (48): visor nítido tocando, projeto reabre onde parou, música do PC abaixa no play e barra de tarefas livre

Pedido: uma gravação da tela com o visor "pixelizando partes aleatórias"; botões quadrados demais na Película; o projeto voltava para o começo ao reabrir; abaixar a música do computador enquanto o vídeo toca; e, com o editor aberto, não apareciam notificações nem a barra de tarefas (que se esconde sozinha).

**Visor.** A gravação mostrou a grama virando borrão, e borrões diferentes a cada quadro. Causa: na cópia leve todo quadro era quadro-chave, e cada um tinha que caber sozinho em poucos bytes. Medido em 10 s do vídeo do carrinho (semelhança com o original, SSIM; quanto mais perto de 1, melhor):

| Receita da cópia | Semelhança | Tamanho por minuto |
| --- | --- | --- |
| antes: todo quadro é quadro-chave, `-cq 26` | 0,880 | 56 MB |
| agora: um quadro-chave a cada 15, `-cq 19` | 0,924 | 75 MB |

- No vídeo inteiro, a cópia passou de 539 para 749 MB (9 min). As duas gravações do projeto (13 min) ficaram prontas em cerca de 1 min, com a placa de vídeo.
- A cópia antiga toca até a nova ficar pronta e depois é apagada (`PreviewCopyTest`).
- Tocando a cópia do projeto do carrinho em 0:00 e 1:20 (14 s cada): imagem e som separados por no máximo 17 ms, nenhuma parada.

**Projeto reabre onde parou.** A agulha volta para onde estava, junto com o zoom.

**Música do PC.** Deu play, os outros programas ficam com 20 % do volume que tinham (muda em Configurações > Música do computador, dá para desligar); pausou, voltam em uns 0,6 s. É o volume por programa do Windows; o som do editor e os avisos do Windows não mudam. Quem mexe é um ajudante de 12 KB (`ajudantes/SomDoPC.cs`). `PcVolumeTest`, com um programa de teste mudo no misturador de verdade: abaixa e volta; play e pausa rápidos; editor cai; ajudante fechado à força; programa fecha no meio e abre de novo. Quem mexer no volume à mão com o vídeo tocando fica com o que escolheu.

**Barra de tarefas e notificações.** Com a barra que se esconde, a área livre é a tela inteira, e a janela maximizada ficava do tamanho exato dela: tela cheia para o Windows. Agora sobram 2 pixels embaixo.
Provado com o Windows: com a versão antiga na frente ele respondia "tela cheia" (estado 2, janela de 2560×1080); com a nova, "notificações liberadas" (estado 5, 2560×1078).

**Película.** Cantos de 6 px nos botões, caixas e painéis e de 4 nas peças pequenas; o botão de tocar virou um retângulo baixo (42×32). O botão "Faixa" da timeline não aparece mais cortado ("Fai…").

**No caminho.** O ajudante, testado à mão sem o limite "só este programa", mexeu por uns 3 s no volume de dois programas abertos de verdade e devolveu os dois a 100 %. No `PcVolumeTest` ele só mexe no programa de teste.

197 testes automáticos OK (9 novos). Autoteste completo da versão final: 438 OK, nenhuma falha (na rodada anterior, com outro teste rodando ao mesmo tempo, um item dos vídeos por cima com a agulha parada falhou; sozinho passou nas duas vezes). Não testado: mouse de verdade na barra de tarefas e uma música tocando de verdade no Spotify ou no navegador.

## 22/12/2026 (47): tema Película, botão Temas, projetos já editados, última pasta e agulha que rola a timeline

Pedido: um design próprio (o 3º desenho, "Película") sem perder o original, com um botão de temas e os modos claro e escuro; marcar no menu inicial o que já foi editado e falta exportar; as janelas de arquivo abrirem na última pasta usada ou em Vídeos, nunca na do projeto; e a timeline andar junto quando a agulha chega na beirada.

- **Tema Película**: a faixa principal é uma fita de filme (furinhos presos à timeline, emenda clara no corte), a agulha é a claquete da logo, que bate em cada corte; cantos retos, papel e tinta. Tudo sai da posição da agulha, sem temporizador novo. A faixa principal cresce de 56 para 72 px e as miniaturas ficam do mesmo tamanho. Letra Bahnschrift, que já vem no Windows 10 e 11 (sem ela, Segoe UI).
- **Botão Temas** (editor e menu inicial): Original, Película e Clássico, com claro/escuro, estilo e cor; não fecha ao escolher. Cada tema lembra as suas cores.
- **Já editados**: botão direito (ou •••) no cartão > "Editado, falta exportar" ou "Exportado". O cartão desce para "Já editados". Exportar o MP4 passa de um para o outro. A marca fica ao lado do projeto e acompanha a pasta ao renomear.
- **Última pasta**: abrir projeto, importar mídia, achar mídia sumida, exportar e vincular pasta. Para mídia, uma pasta de dentro do editor não conta como última. A janela de exportar deixou de começar em `exportado/` do projeto (pelo terminal continua lá).
- **Agulha na beirada**: com zoom, segurar a agulha a menos de 36 px da beirada rola a timeline para a frente ou para trás, mais rápido quanto mais para fora. Ao soltar, a tela não pula.
- **Achados no caminho**: o tempo total aparecia cortado com "…" quando faltava espaço, e o nome "NewzEditor" ficava no alto da barra, não no meio. O autoteste mexia nas cores guardadas do usuário (e as deixava trocadas se fosse interrompido): agora usa preferências só na memória. `NEWZ_AUTOTESTE_QUIETO=1` roda com a janela fora da tela e sem som.

188 testes automáticos OK (6 novos: marca do projeto, última pasta, pasta Vídeos pelo registro, velocidade na beirada, claquete no corte). Autoteste completo: 433 OK, nenhuma falha; partes `visual` e `projeto` também no `NewzEditor.exe` final. Não testado: mouse de verdade, as janelas de arquivo do Windows abertas e a Película num projeto comprido.

## 22/12/2026 (46): uma imagem com defeito pequeno derrubava a exportação inteira (bug 11)

Pedido: exportar com a logo do iFood (um WebP com nome de `.png` e EXIF estragado, que abre normal), dizer o nome do arquivo quando uma mídia não puder ser lida e fazer o `validar` avisar.

**Causa.** O `ffprobe` responde certo e solta um aviso; o editor lia os dois misturados e a leitura quebrava (`MalformedJsonException`, sem o nome do arquivo). A leitura da duração tinha o mesmo defeito, calada. Agora os dois usam um leitor só (`MediaInfo.ask`), com os avisos numa thread própria.

| Imagem por cima do vídeo | `validar` antes | exportar antes | `validar` agora | exportar agora |
| --- | --- | --- | --- | --- |
| logo do iFood (arquivo original) | OK | erro do Java | OK | até o fim, com a logo na tela |
| PNG cortado (20, 60 e 95 % do arquivo) | OK | erro do Java | ERRO com o nome | para na hora, com o nome |
| texto com nome de `.png` | OK | erro do Java | ERRO com o nome | para na hora, com o nome |
| som com nome de `.png` | OK | erro do ffmpeg, sem o nome | ERRO com o nome | para na hora, com o nome |
| arquivo vazio | OK | para, com o nome | ERRO com o nome | para na hora, com o nome |
| imagem estragada só na biblioteca, sem uso | OK | erro do Java | AVISO | exporta normal |

- Um PNG cortado no meio diz o tamanho certo, então o `validar` abre o quadro da imagem em vez de confiar só no tamanho. JPG e GIF cortados abrem (com um pedaço faltando) e continuam passando.
- Os 9 projetos de `projetos/` dão no `validar` novo exatamente o mesmo resultado de antes.
- Imagem estragada impede de exportar, mas não de salvar (dá para trocar depois).
- **Achado no caminho**: a prévia, a timeline e a biblioteca não mostravam WebP com nome de `.png` (o JavaFX não abre). Agora, quando ele não abre, o ffmpeg lê.
- Varredura de 1349 mídias (projetos e pasta de memes): só a logo do iFood dá aviso, nenhuma deixa de ser lida.
- `BrokenMediaTest`: com os avisos misturados, o teste da logo falha; sem ler os avisos à parte, o de muitos avisos (mais de 70 KB) trava.

**O que acompanha um corte na faixa principal** (só conferido, nada mudou). Encurtar pelas bordas, apagar (Delete) ou acelerar um trecho puxa para trás os próximos trechos da principal, as legendas deles e o áudio vinculado. Memes, textos, sons soltos e marcadores ficam parados no mesmo instante. Dividir não anda nada. "Apagar tudo neste pedaço" (Shift+Delete) puxa tudo, menos faixa travada.

182 testes automáticos OK. Autoteste completo no `NewzEditor.exe` final: 416 OK, nenhuma falha. As 229 imagens dos projetos e da pasta de memes passam na checagem nova. Não testado: mouse de verdade e o projeto comprido com a logo original (ele usa a cópia limpa).

## 22/12/2026 (45): vídeos por cima no leitor novo e o que a pesquisa nos outros editores mostrou

Pedido: passar os vídeos por cima para o leitor da principal e fazer uma pesquisa grande (repositórios, notas de versão, fóruns) para usar no nosso. Olhados: OpenCut, LosslessCut, Concat, Cap, FilmCraft, Shotcut, Olive, OpenShot, Kdenlive, FreeCut, MasterSelects e o Blender (código, issues ou notas de versão).

**Vídeos por cima** (`LayerPlayer` reescrito, sem o player do JavaFX). Vídeo de barras com o número do quadro na imagem, 3 faixas por cima, 5 trechos (parte nova `camadas`):

| | antes | depois |
| --- | --- | --- |
| 90 % das leituras, distância do som | 77 a 117 ms | até 17 ms |
| pior leitura | 127 ms | 17 ms |
| parado no lugar errado | 3 vezes | 0 |
| maior parada da janela | 60 ms | 22 ms |

- **Quadros 8x mais rápidos do ffmpeg para o editor**: o cano que o Java abre no Windows tem 4 KB; um quadro de 1280x720 levava 34 ms para passar (o quadro fica 33 ms na tela), e a prévia inteira vivia no limite. Pela conexão interna (127.0.0.1) leva 4,4 ms, com quadros idênticos (`FrameReaderTest`). Fase `fimdetrecho` com 3 codificações pesadas ao mesmo tempo: 186 e 158 leituras fora do lugar antes (a versão instalada, 132 e 379), 0 depois. O cano ficou de reserva.
- **Achado no caminho**: parado, a imagem de cima podia chegar depois das alças, e elas não apareciam até mexer em algo. O player agora avisa. A versão sem o conserto falha na mesma sequência do autoteste.

**Defeitos dos outros editores que também eram nossos** (todos provados antes de arrumar):
1. **Fundo transparente** (WebM VP8/VP9) saía preto na prévia e no MP4. Agora transparente nos dois, também em ProRes 4444 e "animation".
2. **Vídeo de celular em pé**: o tamanho do MP4 saía deitado (640x360 em vez de 360x640).
3. **Quadros variáveis**: um corte no meio de um buraco entre quadros adiantava a imagem 3 quadros (0,1 s); imagem que começa 0,5 s depois do som saía 0,5 s adiantada no MP4. Os 9 vídeos dos projetos de hoje são todos comuns.
4. **Fechar do nada perdia tudo**: agora o que não foi salvo fica guardado 2 s depois de mexer e é oferecido ao abrir.

**Timeline com edições ao acaso** (`TimelineFuzzTest`: 400 rodadas de 40 edições, conferindo o projeto depois de cada uma). Achou 5 defeitos, arrumados:
1. "Desfocar uma parte" de um item de baixo podia cair na faixa principal e dar erro.
2. Juntar em bloco mudava item de faixa travada.
3. Puxar a borda de um pedaço menor que 0,1 s fazia ele crescer por cima do vizinho.
4. Levar para o fim (ou encurtar) um trecho com legenda comprida deixava a legenda passar do fim, e o projeto não exportava.
5. Em câmera lenta, o arredondamento fazia "Apagar tudo neste pedaço" não apagar nada e deixava itens alguns ms por cima do outro.

Conferido e já certo no nosso: Espaço com lista escolhida, ímã com zoom longe, colar vários de uma vez, gravação do projeto sem deixar arquivo pela metade. Não mexido: som mono 3 dB mais baixo (igual na prévia e no MP4; nenhum dos 81 sons dos projetos é mono) e atraso de fone Bluetooth (sem como medir aqui).

**Só tela cheia, sem prévia** (pedido no mesmo dia). "Ver em tela cheia" montava o vídeo em pedaços antes de tocar ("Preparando a prévia…"), guardava tudo em `.newz-cache/previa/montagem` (570 MB num projeto só) e usava o player do JavaFX, que numa rodada do autoteste não parou no fim. Tudo isso saiu: agora é o próprio visor do editor ocupando a tela.

| | antes | depois |
| --- | --- | --- |
| começar a tocar (projeto de exemplo) | 2,1 s | 0,3 s |
| vídeo pronto guardado no disco | sim | nenhum (o antigo é apagado ao abrir o projeto) |
| área do vídeo | sem a faixa dos botões | a tela toda; os botões somem com o mouse parado |
| 4 vídeos ao mesmo tempo em 2560x1080 | não medido | 90 % das leituras até 17 ms do som, nenhum some |

Em troca: tocando, a imagem em tela cheia vem da cópia leve (até 1280 de largura; antes, no perfil Máximo, o pedaço era 1080p). Parada, vem do arquivo original.

178 testes automáticos OK. Autoteste completo no `NewzEditor.exe` final: 414 OK, nenhuma falha. Memória do editor parado, duas cópias de cada versão abertas juntas: 274 a 281 MB na nova, 277 e 278 MB na anterior (igual). Não testado: mouse de verdade, ouvir o som, fone Bluetooth e a tela cheia num projeto comprido de verdade.

## 21/12/2026 (44): os 10 bugs do teste com um vídeo de 17 min e a exportação demorada

Provado numa cópia do projeto (16:47, 174 trechos, 1080p60, 24 textos, 14 efeitos), com hard link das mídias.

1. **Prévia atrás do som** (até 5,9 s): todo vídeo da principal agora pede a cópia leve (só os de cima pediam), e se a imagem ficar mais de 0,35 s atrás por 0,4 s o leitor recomeça lá na frente. Medido em 1:00, 5:00, 14:20 (o trecho 4x) e 16:10: 90 % das leituras até 17 ms, pior caso 20 ms. Sem espaço em disco (menos de 4 GB) a cópia não é feita.
2. **`.jfif` sumia**: lista única de imagens em `MediaPaths` (PNG, JPG, JPEG, JFIF, JPE, WebP, BMP), usada pela prévia, pelo MP4, pela biblioteca e pelo `validar`.
3. **Fase `congela` passava com atraso**: reprova quando 90 % das leituras passam de 200 ms. A imagem parada (tela final) não conta como atraso.
4. **Texto comprido cortado**: quebra nas palavras e, se ainda não couber, diminui; igual na prévia e no MP4. O `validar` avisa.
5. **Fonte que não existe**: o `validar` avisa, com a lista dos textos (nos projetos de hoje, só a "Luckiest Guy").
6. **GIF repete** até o fim do trecho, na prévia, na timeline e no MP4.
7. **Emoji colorido** no MP4 e na prévia (camadas da fonte de emoji do Windows).
8. **Aviso de espaço**: separa o tamanho do vídeo do espaço dos arquivos temporários.
9. **`validar` no terminal**: acentos certos (testado em 65001 e 850), seta `->` e o texto no lugar de `null`.
10. **Janela parada lendo a duração**: o ffprobe roda à parte (1 ms na janela).

- **Exportação**: 16 min 51 s → **5 min 31 s** no mesmo projeto. Sai em pedaços prontos, codificados uma vez só, dois ao mesmo tempo. Conferido no MP4: 60.437 quadros (os 16:47 exatos), 20 cortes contra os originais, 16 deles com imagem em movimento e no máximo 1 quadro (17 ms) de diferença; −16,2 LUFS, pico −1,4 dBFS; textos e imagens no lugar. O "antes" foi medido por outra sessão, com um autoteste rodando por 3 min.
- **Achado no caminho**: soltar uma imagem do Windows no editor era ignorado (qualquer formato, até PNG). Corrigido; a parte `biblioteca` confere `.jfif` e GIF na janela.
- `gradlew test`: 169 testes OK. Autoteste completo no `NewzEditor.exe`: 395 itens OK. Numa rodada anterior (pelo Java) o vídeo apareceu pausado depois de soltar um item na parte `faixas`; não se repetiu em 4 rodadas seguidas, e a causa não foi confirmada (o autoteste agora anota quem pausou).

## 21/12/2026 (43): desfocar uma parte, tirar mídia, prévia ao soltar, visual novo, tela cheia, visor nítido, memória e autoteste em partes

- **Desfocar uma parte** (a caixa não ia para onde o usuário arrastava): movia a imagem da cópia junto com o recorte. Agora é uma janelinha (`model/BlurRegion`): o que se move é o recorte, os cantos mudam o tamanho e ela segue o original em cortes, velocidade, posição e perspectiva. `BlurRegionTest`; parte `desfoque`.
- **Tirar mídia da biblioteca**: lixeira na linha, botão direito e Delete; se ela está na timeline, pergunta antes. O arquivo no disco não é tocado.
- **Prévia de onde vai cair**: o item aparece no lugar, com o tamanho, a imagem (ou onda) e o começo; na principal os trechos seguintes já abrem espaço; faixa nova abre o vão dela.
- **Visual novo** (sem degradê, roxo da EMGN) e **Clássico** em Configurações > Aparência > Visual. Defeito achado na revisão: trocar de visual e voltar perdia a cor de destaque escolhida; corrigido e com prova.
- **Tela cheia**: saiu o botão "Prévia"; o botão ao lado do tempo (e Ctrl+P) abre direto em tela cheia; Esc, F ou duplo clique voltam.
- **Visor ruim**: os quadros tinham 960 px e eram esticados para uns 1.350. Tocando, agora vêm na largura do visor (até 1280); parado, o visor mostra o quadro do **arquivo original** no tamanho da tela (ideia do Concat). SSIM contra o original (8 s do projeto dublado, visor de 1354 px): 0,881 antes, 0,889 tocando.
- **Imagem atrás do som depois de recomeçar a leitura**: 320 a 370 ms; o leitor novo agora começa à frente o tanto que ele demora a abrir: 22 a 55 ms (até 135 ms com o computador ocupado).
- **Memória** (pedido: "quase 1 GB sem fazer nada"): do print de 812 MB, uns 470 MB eram do Gradle, que ficava aberto depois do `gradlew run`; agora ele fecha em 1 min. O editor, com o mesmo projeto parado: 295 → 243 MB; em uso (partes tocar, som, texto): média 400 → 329 MB, pico 517 → 449 MB. Parado 2 min, o ffmpeg da prévia (uns 90 MB) também é fechado.
- **Nome e logo no Windows**: `.\gradlew.bat run` abre o `NewzEditor.exe` (antes era o `java.exe`, "OpenJDK Platform binary").
- **Autoteste em partes** (`--partes=`), cada uma com a cópia limpa e o próprio tempo. A medida do arrasto refazia o estilo da janela inteira a cada passo, o que o programa não faz; agora mede um quadro de verdade (uns 5 ms no total).
- `gradlew test`: 152 testes OK. Autoteste completo pelo Java: PASSOU (390 itens OK). Depois do último ajuste (o ffmpeg parado fecha com 2 min), completo no `NewzEditor.exe`: 389 OK e 1 falha, a medida do arrasto (11 ms, limite 10), com outro programa ocupando o computador; a parte `faixas` repetida 4 vezes no mesmo `.exe` passou nas 4 (4,5 a 9,8 ms).

## 21/12/2026 (42): caça de bugs (imagem atrasando no MP4, janela parada esperando o disco)

- Pesquisa nos defeitos comuns de editores abertos (fórum do Shotcut, Kdenlive, OpenShot "Start of image sequence is shown at end", ffmpeg trac 6664): perda de sincronia em vídeo VFR, cortes andando, fim de trecho aparecendo no lugar do próximo. Os vídeos dos projetos do usuário são todos de quadros fixos (30/60); os 270 pares de áudio vinculado do projeto dublado e do projeto da gravação estão alinhados.
- **MP4 com a imagem atrasando (o "quadro do começo aparecendo no fim")**: no projeto dublado, o último quadro do c57 ficava parado 0,3 s depois do corte e o c59 entrava atrasado. Medida pelas trocas de cena do MP4: +17 ms no começo, crescendo até +296 ms no último corte; o `-t` do fim escondia isso (cortava o último trecho), por isso o MP4 tinha o tamanho certo. Duas causas: (1) cada trecho guardava até um quadro a mais (`trim=duration`): agora a imagem vai do quadro do começo ao do fim na régua da timeline inteira (`Exporter.frameEnd`, `frameBaseMs` nos blocos e na Prévia do vídeo inteiro); (2) o concat só começa o próximo trecho quando o mais comprido (imagem ou som) acaba, e o som era cortado no tempo exato: agora o som de cada trecho tem o tamanho da imagem em quadros (`Exporter.audioLen`). Depois: todos os cortes do projeto dublado a até meio quadro (−15 a +17 ms; c59 em −4 ms).
- Teste novo `ExportDriftTest.cadaQuadroNoLugarCerto`: mídia com o número do quadro no brilho, 40 cortes; confere que todo quadro do MP4 é o quadro pedido (±1). Sem a correção ele falha.
- Janela parando para perguntar ao disco se o arquivo existe (timeline e vídeos por cima, achado em `travadas.log`): `io/FileExists` reconfere por fora e avisa quando muda.
- Abrir projeto com mídias sumidas: a procura roda por fora e mostra um aviso só com a lista (antes, uma janela por arquivo, com a janela parada).
- Pastas vinculadas na biblioteca listam por fora.
- Fase nova do autoteste `fimdetrecho` com o projeto `testes/fim-de-trecho/`: a camada por cima segue a agulha e some no fim; a principal mostra o trecho certo e nunca volta. Passou no projeto de teste e numa cópia do projeto dublado.
- `gradlew test` OK; autoteste completo PASSOU (360 itens OK; a prova da pasta vinculada agora espera a pasta ser lida por fora).

## 21/12/2026 (41): prévia em blocos com "Ajustar cores"

- Problema: com saturação (ou outra cor) na principal, a prévia mostrava pedaços de quadros velhos misturados e cores erradas (sol rosa), até em trechos sem cor. Causa: o efeito do JavaFX por cima da imagem escrita pelo leitor não acompanhava os quadros novos.
- Correção: na principal as cores vêm pintadas nos quadros pelo próprio ffmpeg (`Exporter.previewColorFilters`, as mesmas contas do MP4); a imagem da principal não usa mais efeito do JavaFX (só a transparência, como opacidade). Mexendo na régua, o leitor recomeça no mesmo ponto no máximo a cada 70 ms.
- Prova (fase `cores`): quadro parado com cores R 122 G 121 B 109, igual ao ffmpeg no mesmo quadro (R 122 G 121 B 109); 75 quadros/s tocando com e sem cor; sem efeito na principal. Autoteste completo: PASSOU (360 itens OK).

## 21/12/2026 (40): lerdeza ao cortar, Delete, copiar/colar, cores na prévia e recorte (v13)

- Lerdeza (pedido do usuário, `travadas.log` com paradas de 3 a 5 s ao dividir, apagar e arrastar): era o `LinkedAudio.find` refazendo contas de arquivo para cada par. Com cache por par e por arquivo: no projeto da gravação (273 itens, 156 vínculos) achar os vínculos leva 3 ms e dividir + seguir, 15 ms.
- "Seleciono um vídeo e apaga tudo": a escolha antiga de vários itens continuava depois de um clique simples. Agora o clique deixa só aquele item (e o bloco dele). Apagar um vídeo numa cópia em memória: some só ele e os sons vinculados.
- Som com o mesmo tamanho do vídeo e alinhado já vem vinculado (inclusive a dublagem); desvincular pelo botão direito ou Ctrl+L. Testes atualizados.
- Imagem pode ir para a faixa principal arrastando.
- Copiar, colar e duplicar (Ctrl+C, Ctrl+V, Ctrl+D e botão direito): `ClipEdit.paste`, `ColarTest` (vídeo duplicado ganha o som vinculado, e o que vem depois anda junto; texto colado duas vezes não se sobrepõe).
- Prévia com cores (saturação etc.) parecia travada: o redesenho forçado só valia para o player antigo. Fase "cores" do autoteste: com cores, 75 quadros/s, a imagem mudou 63 vezes, igual a sem cor, e houve 413 redesenhos em 6 s.
- Corte da prévia: o vigia não compara mais o tempo de quadros de arquivos diferentes.
- Formato v13: `transform.crop`. Prévia com recorte no nó, MP4 com `crop` + `pad` transparente (conferido no ffmpeg: a parte fica no lugar e o resto fica transparente). Painel Posição com "Recortar" e "Desfocar uma parte". `FormatV13Test`.
- `gradlew test` OK; autoteste completo PASSOU.

## 17/12/2026 (39): imagem da prévia pelo ffmpeg (etapa B da prévia nova)

- Defeito do usuário (projeto da gravação, 1080p60 com quadro-chave a cada 4,2 s): a imagem travava, repetia e pulava 4 s. Reproduzido numa cópia: parada de 5,9 s num corte e mais 3 perto de 1 s, com o MediaPlayer do JavaFX.
- `io/FrameReader`: ffmpeg lê da cópia leve (ou do original enquanto ela não fica pronta) a partir do ponto, em BGRA até 960 px de largura, 30 quadros/s, fila de 12 quadros à frente. `PreviewPlayer` foi refeito: sem MediaPlayer na principal; a cada quadro da tela a agulha vem do relógio do som e a imagem é a do instante certo (quadro atrasado é pulado). Próximo trecho lido 1,5 s antes do corte; leitor sem quadro por 0,7 s é recomeçado (anota no diário).
- O teste de parada comparava a imagem em miniatura e acusava parada falsa em gravação de tela parada; agora confere se chegou quadro novo (instante do original mostrado).
- Cópia do projeto da gravação, 60 s do começo: 0 paradas; som × imagem mediana 7 ms, pior 17 ms. Autoteste completo PASSOU (corte para c2 com imagem em 0 ms); `gradlew test` OK.

## 16/12/2026 (38): motor de som da prévia (etapa A da prévia nova)

- `io/AudioEngine`: cada arquivo com som vira PCM 48 kHz estéreo em `.newz-cache/pcm/` (trecho com velocidade: pedaço próprio com `atempo`), mapeado na memória; uma `SourceDataLine` soma tudo (volume da faixa e do trecho, fade, mudo, solo na hora da soma); o relógio é `getLongFramePosition` (folga medida da placa: ~100–120 ms, já fora do relógio).
- Os players do JavaFX ficam mudos; sons sem imagem (música, voz, som do jogo) nem abrem player (`LayerPlayer.setEngineSound`). A agulha anda pelo relógio do som em todo quadro.
- Tentativa descartada: acelerar a imagem com `setRate` para alcançar o som deixou o tempo do vídeo aos trancos (diferença subindo e descendo 70–100 ms). Sem ela, tocando direto a imagem fica 20–30 ms atrás do som.
- Depois de cada corte a imagem ficava ~0,19 s atrás: o reserva agora arranca 200 ms antes do corte (`PREROLL_MS`). Imagem a mais de 0,25 s do som é recolocada (no máx. a cada 1,5 s).
- Defeito achado e corrigido no caminho: com a imagem presa num corte, a agulha parava junto (andou 2 s em 40 s); agora anda sempre pelo relógio do som.
- Fase "congela" numa cópia do projeto dublado (40 s a partir de 0:15): agulha 39,97 s em 40 s; som × imagem mediana 50 ms, 90 % até 190 ms, pior 350 ms; 1 parada de imagem de 1,1 s na passagem da intro para o vídeo (já existia antes); 4 recolocações.
- Autoteste: fase nova "MOTOR DE SOM" (relógio nunca volta, anda no ritmo) e música pelo motor (soa no trecho todo, calada fora, sem player próprio); a prova do pulo agora aceita até 0,25 s (vem logo após um defeito imitado). Completo PASSOU; `gradlew test` OK.

## 16/12/2026 (37): cópia "intra" para todo vídeo, clicar no texto da prévia e diário da prévia

- Pesquisa: Kdenlive (prévia renderizada em pedaços, proxies) e o Concat (github.com/jub0t/Concat, AGPL; só a ideia, nenhum código): proxy de **todo** vídeo com todo quadro como quadro-chave, e um único relógio de som. Seguido aqui: `PreviewCopies.heavy` vale para todo vídeo, `-g 1`, até 720p 30 quadros, `COPY_TAG` "-p3" (as cópias "" e "-p2" são apagadas). Teste de 60 s do vídeo do usuário: 5,8 Mbps a 540p.
- `travadas.log` do PC do usuário: depois da instalação só travadas na abertura (a janela não trava tocando); a trava é da imagem do player.
- Diário da prévia: imagem parada ≥ 0,5 s tocando vai para `previa-travadas.log` (hora, instante, trecho, mídia), sem o usuário precisar gravar.
- Clicar num texto da prévia escolhe ele e abre o painel Texto (`TextRenderer.bounds`, `TextLayer.textAt`); vídeo e imagem já eram escolhidos pelo clique.
- Mão "bugada" (print): comparada no original e na cópia: o borrado já está na gravação; a cópia fica só um pouco mais macia. O MP4 sai do original.
- Autoteste completo: 1ª rodada falhou só em "tocar de novo no fim volta do começo" (oscila); 2ª com a cópia nova PASSOU. Fase "congela" numa cópia do projeto dublado, 40 s a partir de 0:15: uma parada de 895 ms na passagem da intro para o vídeo (0:15,8); depois disso 0 paradas acima de 0,5 s.

## 16/12/2026 (36): cópia leve antiga refeita e painéis valendo para vários itens

- Gravação do usuário (27 s, projeto dublado): tocou liso de 0:34,8 a 0:43,9 (o usuário pausou); ao clicar em 0:17 a prévia mostrou por ~0,25 s a imagem antiga e depois a certa; tocou até 0:28,8 com 2 paradas de imagem de ~0,5 s (0:26 e 0:28) no meio do trecho c5. Causa: o projeto usava uma cópia leve feita antes da correção (1280×720, **60 quadros**); a cópia existente é reaproveitada.
- A cópia de vídeo agora tem nome novo (`…-p2.mp4`, `PreviewCopies.COPY_TAG`): a antiga é refeita no jeito novo (30 quadros, chave a cada 0,5 s) e apagada.
- Fade, Cores/filtros e Velocidade valem para todos os itens escolhidos (como o volume); os painéis mostram "N itens escolhidos".
- Autoteste: 4 itens novos (fade, cores, velocidade dos 3 escolhidos e os Ctrl+Z); completo PASSOU; `gradlew test` OK.
- Alças roxas da prévia fora do lugar (print do usuário): só se ajustavam quando a agulha andava. Agora acompanham a imagem quando ela muda de lugar ou de tamanho (`TransformHandles.watch`). Autoteste: 2 itens novos (depois do Ctrl+Z e com a janela mudando de tamanho, 0,0 px fora). 1ª rodada falhou em 2 itens de tempo do fim do vídeo (7500 ms); a 2ª PASSOU inteira.

## 15/12/2026 (35): desvincular áudio e vídeo (formato v12), Apagar tudo neste pedaço e corte de texto

- Formato v12: `"unlinked": true` no trecho de um áudio separado ("… (áudio N).m4a") faz ele andar sozinho. No editor: botão direito no item > Desvincular / Vincular áudio e vídeo (atalho Ctrl+L). Os itens vinculados ganham uma correntinha na timeline.
- Dois jeitos de apagar (botão direito no item): Apagar (Delete: o item e o que está vinculado a ele) e Apagar tudo neste pedaço (Shift+Delete: tudo no tempo do item, em todas as faixas destravadas; o que vem depois, como textos, música, efeitos e marcadores, anda para trás junto).
- Defeito antigo: dividir no cursor em cima de um texto deixava a 2ª metade sem o texto. Agora as duas metades ficam com o texto (a animação de saída vai com o fim).
- `gradlew test` OK (teste novo `FormatV12Test`); autoteste completo PASSOU (Shift+Delete com o texto de depois andando junto, e Ctrl+Z); o projeto dublado valida OK.

## 15/12/2026 (34): a dublagem não vai junto, Shift+clique, volume de vários e barra das faixas

- Apagar o som do jogo apagava também a Voz (dublagem do usuário, "voz.m4a"): ela tem o mesmo tamanho do vídeo e a regra da mesma duração ligava qualquer som. Agora só liga o áudio com nome "… (áudio N).m4a" (o que o separador cria) e mesmo tamanho; um som seu anda sozinho. Teste novo `dublagemComOMesmoTamanhoNaoAndaJunto`.
- Shift+clique num item escolhe do último item clicado até ele (na mesma faixa, ou nas faixas entre os dois).
- Volume no painel Áudio com vários itens escolhidos: vale para todos (um passo do desfazer); o painel mostra "N itens escolhidos".
- A barrinha de 4 px à direita das faixas virou uma barra de verdade (14 px) que dá para arrastar.
- Desempenho numa cópia do projeto dublado (192 itens): 73 quadros/s tocando, timeline em 2,5 ms.
- Autoteste: fase nova "SHIFT+CLIQUE, VOLUME DE VÁRIOS E BARRA DAS FAIXAS"; completo PASSOU (uma rodada antes falhou em 2 itens de tempo da prévia com outras janelas do editor abertas); `gradlew test` OK.

## 15/12/2026 (33): prévia travando com vídeo 1080p 60 quadros

- Gravação do usuário (projeto dublado): a agulha andava e a imagem ficava parada de 1 a 2,5 s (ex.: 0:41,4 a 0:43,9 e 1:00,4 a 1:02,6) e depois pulava. O vídeo principal é 1080p 60 quadros, 18 Mbps, com quadro-chave a cada ~4 s, cortado em ~60 trechos: a cada corte o player lia desde o último quadro-chave.
- Agora vídeo maior que 1280×720 (principal ou por cima) toca na prévia por uma cópia leve em `.newz-cache/previa/` (até 720p, 30 quadros, quadro-chave a cada 0,5 s; pela placa NVIDIA quando existe, ~35 s para 5 min de vídeo). O MP4 continua saindo do original. `PreviewCopies.heavy`.
- Fase "congela" na cópia do projeto (a partir de 0:38, 40 s): maior parada da imagem 399 ms, nenhuma acima de 0,5 s, PASSOU. A fase agora espera a cópia leve ficar pronta (`waitCopies`).
- `gradlew test` OK; autoteste completo PASSOU.

## 15/12/2026 (32): Ctrl+Z tira o texto e a legenda recém-criados

- Criar um texto (ou uma legenda) põe o cursor na caixa de escrever, e ali o Ctrl+Z só desfazia a digitação da caixa: o texto criado não saía. Agora o Ctrl+Z da caixa do painel Texto e da caixa da legenda desfaz o projeto (`Shortcuts.PROJECT_UNDO`); o que estava sendo digitado vira um passo antes. A caixa do JSON continua desfazendo a própria digitação.
- Autoteste: 2 itens novos ("texto novo: Ctrl+Z com o cursor na caixa..." e "legenda nova: ..."), completo PASSOU; `gradlew test` OK.

## 15/12/2026 (31): texto colorido (formato v11)

- Formato v11: `text.colorCycle` = `{mode: rainbow | colors, colors: 2 ou 3 #RRGGBB, speed: voltas/s de 0,1 a 5 (padrão 0,5), perLetter}`. O texto troca de cor sozinho o tempo todo na tela; o contorno fica com a cor dele. Painel Texto: grupo "Colorido" (Arco-íris / Entre 2 cores / Entre 3 cores, Velocidade, Por letra).
- A mesma conta (`TextRenderer.cycleColor`) na prévia e no MP4; no MP4 o texto colorido tem todos os quadros desenhados (até 30 por segundo). As cores escolhidas se misturam pela roda de cores (azul → amarelo não passa pelo cinza).
- Conferido: "Sneaky Snitch - Kevin MacLeod" num `exportar --teste --cpu` (arco-íris por letra e 3 cores) e na prévia (`prova-texto-colorido.png`; cor média do texto amarela → azul em 1 s).
- `gradlew test` OK (teste novo `FormatV11Test`); autoteste completo PASSOU.

## 15/12/2026 (30): áudio separado e vídeo como uma coisa só, sem aviso de caminho completo

- Áudio separado com outro nome (o vídeo veio de outro arquivo, como "Video carro1 1.mp4" com "video modia 1 (1) (áudio 2).m4a") não andava com o vídeo. Agora também liga pelo tamanho: arquivo só de som com a mesma duração do vídeo (até 0,2 s de diferença) e alinhado com até 0,1 s.
- O que se faz no áudio vale para o vídeo: apagar o áudio apaga o trecho do vídeo e a principal fecha o buraco; dividir só o áudio divide o vídeo no mesmo ponto (`LinkedAudio.reverse`).
- Saiu o aviso "caminho completo: só funciona neste computador".
- `gradlew test` OK (3 testes novos em `LinkedAudioTest`). Autoteste completo: 2 rodadas falharam em itens de tempo da prévia (fim da Prévia, arrasto leve, vídeo por cima) com o editor do usuário aberto ao mesmo tempo; com ele fechado, PASSOU.

## 14/12/2026 (29): volume acima de 100 %, miniaturas rápidas, Prévia dentro da janela, IA, filtros (v10), marcadores pessoais, logo e programa .exe

- Volume: o player do JavaFX para em 100 %; acima disso o equalizador sobe o resto (até +12 dB, `AudioGain`). Saíram a régua de volume das faixas e o botão Gravar.
- Miniaturas: num vídeo de 30 min 1080p60, de 83 s para 4,6 s (vídeo longo: só os quadros-chave e a placa de vídeo). A onda do som tem fila própria (1,2 s) e não espera as miniaturas. Importar vídeo não trava mais a janela (o ffprobe dos áudios roda por fora; antes 2 a 5 s em `travadas.log`).
- Prévia do vídeo inteiro dentro da janela, por cima do vídeo do editor (tela cheia continua com F), sem a contagem "Preparando X de Y"; Esc ou "Voltar a editar" deixa a agulha onde parou. Corrigido: logo depois de um pulo o player ainda dizia o tempo antigo e a agulha voltava (5 s → 2,4 s).
- "Claude" virou "IA" nos textos da tela.
- Formato v10: filtros em `color` (`blur`, `sepia`, `hue`; botões Esquentar, Amarelar, Desfocar, Preto e branco, Frio) e marcador pessoal (`personal`). A tecla do marcador marca na hora uma anotação sua (azul); "Pedido para a IA" vira pedido (laranja). Conferido num MP4 de teste com amarelar + desfoque + girar cor e no print `prova-cores.png`.
- Os modelos de música e "texto-meme" foram criados por outro chat de IA (`"createdBy": "claude"`, 08/12); o editor não salva modelo sozinho.
- Logo nova (claquete com a parte de cima em fita de filme; `instalador/Logo.java` refaz os PNGs e o .ico). `gradlew instalador` gera `build/instalador/NewzEditor/NewzEditor.exe` (162 MB, Java dentro); aberto de outra pasta, o autoteste completo passou e gravou na pasta do editor.
- `gradlew test` OK (teste novo `FormatV10Test`); autoteste completo PASSOU (uma vez, numa rodada anterior, a Prévia demorou 60 s para começar e não repetiu em 4 rodadas seguidas).

## 10/12/2026 (28): Prévia do vídeo inteiro com imagem parada (análise das gravações do usuário)

- Gravações quadro a quadro: na janela da Prévia, depois de pular (0:20 → 0:14 → 0:13) o relógio e o som andaram de 0:13 a 0:21, mas a imagem ficou no 1º quadro do pedaço (a placa "Sneaky Snitch"); depois ficou preta na troca de pedaço. O pedaço gravado estava certo (conferido no cache: 0:13–0:19 mostra o personagem). Era o player do JavaFX parando de mandar quadros, o mesmo defeito que a prévia normal já vigiava.
- Correção: vigia da imagem na janela (olha a imagem 3×/s; parada 1,2 s com o vídeo andando 1 s = player novo no ponto; no máximo 2 vezes por pedaço, recomeça a contar a cada pulo). Com perfil Máximo, o 2º ajudante só começa depois que o pedaço da agulha fica pronto (antes os dois dividiam o processador e a prévia demorava até 26 s para começar).
- Autoteste novo `$env:NEWZ_AUTOTESTE_FASE="previa"` (cópia do axolote; `NEWZ_AUTOTESTE_CHEIA=1` abre em tela cheia; `NEWZ_SEM_VIGIA_IMAGEM=1` desliga o vigia): repete os pulos do usuário e confere a imagem a cada 0,4 s. Aqui o defeito não apareceu em 4 rodadas (com e sem tela cheia); todas OK. Medida: 720p e 1080p levam quase o mesmo tempo (o peso é ler o original e montar as camadas).
- `gradlew test` OK; autoteste completo 4 de 4 PASSOU (o vigia da imagem não disparou à toa).

## 09/12/2026 (27): desempenho para PC fraco e forte, Prévia melhor e lista de mídia sem piscar

- Medida nova: autoteste `$env:NEWZ_AUTOTESTE_FASE="desempenho"` numa cópia do axolote (514 itens, 15:44; 12 núcleos, 16 GB, RTX 2060 SUPER, perfil Máximo). Antes → depois:
  - desenho da timeline inteira: 31 ms → 9 ms (checar se cada arquivo existe ficava 500 idas ao disco por desenho; agora guardado por 10 s);
  - tocando 10 s: 37 → 67 quadros/s; pior travada 892 ms → 432 ms; a timeline gastava 509 ms por segundo redesenhando tudo a cada quadro, agora 5 ms (a agulha fica numa camada própria);
  - CPU do editor tocando: 553% → 372% de um núcleo (o resto é o player de vídeo do JavaFX; a tela e o desenho somam 30%).
- Travadas do `travadas.log` do uso real (1 a 2,5 s): miniatura da biblioteca lida na hora (agora em segundo plano), JSON inteiro reescrito a cada edição (agora só com a aba JSON aberta), checagem de arquivos no desenho da timeline (guardada).
- Lista de mídia piscando: cada miniatura/onda pronta refazia a lista inteira e cada edição também. Agora só refaz quando uma mídia ganha miniatura ou a lista muda.
- `io/PerfProfile`: Automático (até 4 núcleos ou menos de 7 GB = Leve; 8+ núcleos e 12+ GB = Máximo), Leve, Normal ou Máximo nas Configurações (grupo Desempenho). Muda a altura da Prévia (540/720/1080p), pedaços ao mesmo tempo (1/1/2), threads do ffmpeg de fundo, miniaturas exatas ao mesmo tempo (1/2/3) e miniaturas guardadas na memória.
- Prévia do vídeo inteiro: qualidade crf 20 (era 28) e 1080p no perfil Máximo (2,8× o tempo real por pedaço na placa de vídeo, 11 Mbps). O ganho do som só muda com 2 dB de diferença (antes refazia o som do mesmo pedaço até 6 vezes, trocando o arquivo enquanto tocava); erro do player (ERROR_MEDIA_INVALID) tenta de novo, depois refaz o pedaço, e só mostra o erro na 4ª vez. Leituras do disco na tela guardadas na memória.
- `gradlew test`: tudo OK (teste novo `PerfProfileTest`). Autoteste completo: PASSOU 2 de 2.

## 09/12/2026 (26): prévia do vídeo inteiro, som nivelado, pasta dos exportados e perspectiva (formato v9)

- **Prévia do vídeo inteiro** (botão Prévia em cima, ao lado de Exportar; Ctrl+P): player com tocar/pausar, barra com arrasto que mostra em cinza o que já carregou, tela cheia (F ou duplo clique) e ← → de 5 s. Os pedaços são feitos em segundo plano pelo próprio exportador (540p, 30 fps, placa de vídeo quando tem) a partir da agulha, e guardados em `.newz-cache/previa/montagem/` com o nome tirado do conteúdo: o que não mudou é reaproveitado e, com a janela aberta, editar um trecho só refaz o pedaço dele. Os pedaços acabam só em cortes da principal, nunca no meio de texto, imagem/vídeo por cima, legenda ou fade (som comprido é cortado na emenda).
- Comando `previa <projeto> [quantos]` no terminal faz os pedaços e mede o tempo. Projeto grande (cópia do axolote, 231 trechos, 15:44): 52 pedaços, cada um em ~5 s (3x mais rápido que o tempo real).
- **Nivelar o som** (janela de exportação, ligado por padrão; terminal `--sem-nivelar`): loudnorm de 2 passadas no fim (−16 LUFS, pico −1,5 dBTP), só o som é refeito. Som baixo com picos: −16,1 LUFS, pico −0,9 dBFS. Na prévia: o volume dos pedaços dá o ganho, com limitador nos picos.
- **Pasta dos vídeos exportados** (Configurações): padrão `exportado/` de cada projeto; com outra pasta (ex.: Z:\Exportados) o vídeo leva o nome da pasta do projeto. A pasta de trabalho fica no disco da saída e é apagada no fim (erro e cancelar inclusos; sobras de exportação interrompida são apagadas depois de 6 h). Antes de exportar, avisa se o disco tem menos de 3x o tamanho estimado.
- **Perspectiva e 4 cantos** (formato **v9**, `transform.corners`): no painel Posição, "Cantos da imagem na prévia": Tamanho, Perspectiva (puxar um canto para cima/baixo deixa de lado; para os lados, deita para trás) ou Livre (cada canto onde quiser; Ctrl também). Prévia com `PerspectiveTransform`, MP4 com borda transparente + `perspective` (a mesma conta). Validador recusa cantos cruzados e perspectiva forte demais.
- Testes novos: `ExportLevelTest`, `ExportFolderTest`, `FormatV9Test` (MP4 "de lado" de verdade), `FullPreviewTest` (pedaços juntos = MP4 inteiro na imagem, duração e volume; editar um trecho só muda o pedaço dele). Autoteste: perspectiva e janela da Prévia (tocar, pular, parar no fim, tocar de novo), 4 rodadas seguidas OK nessas checagens. O player do JavaFX às vezes demora a abrir um arquivo: a janela tem um vigia que reabre (esperando 1, 2, 4 s) e não deixa ele pular para o fim; os pedaços têm um quadro-chave por segundo (`-g 30` nas exportações rápidas). `gradlew test`: 115 testes, PASSOU. O teste antigo "a prévia percebe a imagem parada" falhou em 3 de ~14 rodadas hoje (é da prévia normal, roda antes da janela nova).

## 09/12/2026 (25): posição e tamanho da imagem na tela (formato v8)

- Pedido: mexer na imagem direto na tela: redimensionar, virar de lado, de cabeça para baixo, mudar de lugar.
- Formato **v8**: `transform` no trecho de vídeo ou imagem (`x`, `y` = meio da imagem no quadro, `scale`, `rotation` em graus, `flipH`, `flipV`). Esquema `newzeditor-projeto.v8.schema.json`, `FORMATO.md`, `PROMPT-PARA-IA.md`, `CLAUDE.md`, `ProjectFile` e `ProjectValidator` atualizados (som com `transform` é erro; limites de tamanho, lugar e giro).
- Prévia: **alças** em volta da imagem do trecho escolhido (arrastar por dentro move e gruda no meio; os cantos mudam o tamanho; a bolinha de cima gira, grudando em 0/90/180, Shift de 15 em 15°). Clicar numa imagem da prévia escolhe o trecho dela (a de cima primeiro) e abre o painel.
- Painel **Posição**: réguas Tamanho, Horizontal, Vertical e Giro; botões Girar 90°, Espelhar, De cabeça para baixo, Centralizar e Restaurar. Tudo com desfazer (um passo por arrasto).
- O vídeo por cima agora cabe no **quadro do vídeo** na prévia (antes cabia na área inteira da prévia; no MP4 já era o quadro), e o que sai do quadro é cortado, como no MP4.
- MP4: na principal, a imagem vai sobre um fundo preto no lugar pedido; por cima, `scale`/`hflip`/`vflip`/`rotate` com fundo transparente e `overlay` no lugar. Mesma ordem da prévia (escala e espelho, depois giro).
- Testes: `FormatV8Test` novo (ida e volta, esquema, erros, corte mantém a posição, filtros, MP4 de verdade com a imagem encolhida no canto e outra espelhada). `gradlew test`: PASSOU.

## 09/12/2026 (24): aba Fade para tudo e Música/Por cima como abas da biblioteca

- Pedido (gravação de tela): fade de entrada e saída para tudo (áudio, música, texto...) numa aba só, como no Clipchamp, tirando o do painel Texto; e o botão Música parecia repetir a Mídia.
- **Aba Fade** (ícone na direita, vale para qualquer item): réguas "Fade de entrada" e "Fade de saída" (até 10 s), com desfazer. Usa os mesmos `fadeInMs`/`fadeOutMs` da v7, agora também na imagem:
  - vídeo/imagem na principal: vem do preto e volta ao preto; por cima: fica transparente e deixa ver o de baixo; som: volume; texto: aparece e some;
  - prévia (`ColorEffect.setFade`, opacidade da camada, `TextRenderer`) e MP4 (`fade` / `fade ... alpha=1`) com a mesma conta.
- Saiu o fade do painel Áudio (só volume e mudo) e o "Esmaecer" do painel Texto; textos antigos com a animação "fade" viram fade da aba ao abrir (mesmo resultado). Texto novo já vem com 0,3 s de fade.
- Validador: imagem e texto agora podem ter fade (antes era erro). Esquema v7, `FORMATO.md`, `PROMPT-PARA-IA.md` e `CLAUDE.md` atualizados.
- **Música** e **Por cima** (esquerda) agora mostram a biblioteca filtrada: só sons, ou só vídeos e imagens, na lista do projeto e nas pastas vinculadas; som tem botão ▶ para ouvir antes de pôr. Clicar no botão aceso esconde a biblioteca.
- Defeito achado pelo teste e corrigido: no MP4, o texto com fade novo saía invisível (o quadro parado do meio era desenhado no instante 0).
- Testes: `FormatV7Test` (imagem e texto com fade, conversão do "Esmaecer", MP4 com a imagem vindo do preto e voltando ao preto), `TextRendererTest` (texto novo com fade e quadros do MP4). `gradlew test`: PASSOU.

## 08/12/2026 (23): fade do som (formato v7)

- Pedido: fade de áudio nos trechos.
- Formato **v7**: `fadeInMs` (sobe do zero no começo) e `fadeOutMs` (desce até o zero no fim), em ms da timeline, em trechos de vídeo e som; somados no máximo a duração do trecho. Esquema `newzeditor-projeto.v7.schema.json`, `docs/FORMATO.md`, `PROMPT-PARA-IA.md`, `ProjectFile` e `ProjectValidator` atualizados; projeto v1–v6 continua abrindo e vira v7 ao salvar.
- Painel **Áudio**: grupo "Fade do som" com as réguas Entrada e Saída (até 10 s), com desfazer. Timeline: rampa desenhada no começo e no fim do trecho.
- Prévia: volume × rampa (principal e faixas extras). MP4: `afade` no trecho (o fade de 10 ms do corte fica de fora quando o do trecho é maior).
- Cortar, aparar e mudar a velocidade ajustam o fade (o pedaço da direita fica com o fade de saída); o áudio separado acompanha. De quebra: o 2º pedaço do corte agora mantém as cores.
- Testes: `FormatV7Test` novo (ler/gravar, validador, rampa, corte, MP4 de verdade com o som subindo e descendo). `gradlew test`: PASSOU.
- Autoteste completo: PASSOU, com a parte nova **FADE DO SOM** (1,5 s pela régua; prévia a 0,22 no começo e 1,00 depois; Ctrl+Z tira).
- Não feito: fade de imagem (escurecer o vídeo), só o som.

## 08/12/2026 (22): exportação rápida com a placa de vídeo, em blocos e sem travar

- Revisada e testada a mudança do outro chat no `Exporter` (projeto de 22 min → 15:44 com 231 trechos):
  - linha de comando grande: as mídias entram pelo grafo (`movie`) e o grafo vai num arquivo (`-/filter_complex`);
  - mais de 60 trechos: blocos de 30, juntados sem recodificar, e uma segunda passada com faixas extras, textos e legendas;
  - imagem na principal com `-loop 1` (antes saía um quadro só).
- Acrescentado:
  - **placa de vídeo** (`h264_nvenc`) quando existir, com o x264 de reserva; opção na janela de exportação (ligada) e `--cpu` no terminal; qualidade da placa = número do x264 + 3 (com o mesmo número saía 27 Mbps; agora ~18);
  - **Teste rápido** (720p, 30 fps) na janela e `--teste` no terminal;
  - blocos leves: `.mkv` com som PCM (sem passar duas vezes pelo AAC), NVENC `constqp 16` ou x264 `superfast crf 15`; os blocos são apagados assim que juntados;
  - **fade de 10 ms na emenda entre blocos** (antes faltava ali);
  - arquivos de trabalho **ao lado do MP4** (não no C:, que encheu: "No space left on device") e conferência de espaço antes de começar, com aviso claro;
  - **vigia do ffmpeg**: na 1ª exportação real um bloco ficou 53 min girando sem gravar nada; agora, 90 s sem avançar → encerra e refaz o passo (a 3ª vez sem a placa).
- Ler o bruto na placa (`-hwaccel cuda`) não compensa: 60 s do bruto em 3,9 s no processador e 4,7 s na placa.
- Testes novos: `ExportChunksTest` (72 trechos: duração do vídeo e do som, som de cada trecho, imagem na principal o tempo todo, emenda dos blocos sem estalo, faixa extra na segunda passada), `ExportGraphFileTest` (grafo em arquivo, sem nenhum `-i`), `ExportStallTest` (ffmpeg que gira sem gravar é encerrado e refeito). `gradlew test`: PASSOU.
- Cópia do projeto real: **12 min 14 s** (antes 28 min); vídeo 944,017 s e som 944,020 s (15:44); tela final com o fundo verde e o meme no meio; nada sobrou da pasta de trabalho.
- Não feito (do documento do outro chat): nivelar volume e limitador, fade de áudio nos trechos, posição/tamanho de imagem por cima, modelos na principal, aviso do validador em modelos, `sizeBytes` velho, áudio vinculado mixado junto.

## 08/12/2026 (21): prévia congelando com a agulha andando

- Pedido: só deixando o vídeo tocar, a imagem da prévia parava e a timeline seguia.
- Reproduzido numa cópia do projeto real com o teste novo `NEWZ_AUTOTESTE_FASE=congela` (toca `NEWZ_AUTOTESTE_SEG` segundos a partir de `NEWZ_AUTOTESTE_DE` e compara a imagem da prévia de 100 em 100 ms): em 2 de 6 rodadas, um dos dois players do vídeo (sempre o mesmo, ex.: m1/0) continuou andando (tempo e som) **sem mandar mais quadros**: imagem parada até 12 s, um trecho sim, outro não. Nas outras rodadas, nada. É defeito do player do JavaFX, intermitente.
- Correção: um **vigia** na prévia. Tocando, olha a imagem 3 vezes por segundo (cópia de 24 px, conta rápida); se ela fica igual por mais de 1 s com a agulha andando, joga fora aquele player e continua do mesmo ponto com um novo (no máximo uma vez por trecho, para uma cena parada de verdade não ficar trocando).
- Autoteste completo: PASSOU, com a parte nova **IMAGEM CONGELADA** (imita o defeito: a prévia percebe e volta a mostrar o player que toca). `gradlew test`: PASSOU.
- Cópia do projeto real, 2 × 60 s depois da correção: nenhuma parada e nenhuma troca à toa.
- Não provado: o vigia destravando o defeito de verdade (ele não apareceu nessas 2 rodadas).

## 08/12/2026 (20): agulha "se perdendo" em vídeo longo e aviso gigante

- Pedido: com zoom, a agulha parecia não bater com a prévia. Causa: num vídeo longo (22 min) a timeline tinha **uma miniatura a cada ~7 s**, então perto da agulha aparecia um quadro de segundos antes ou depois (ex.: a tela de opções), enquanto a prévia estava certa.
- Agora, com zoom, a timeline pede o **quadro exato** de cada miniatura (de 250 em 250 ms, guardado em `.newz-cache/miniaturas-180/<vídeo>/exatas/`, 2 de cada vez, parado enquanto toca). Enquanto não fica pronta, mostra a comum; com as comuns ainda sendo geradas, as exatas já aparecem.
- Aviso "Projeto alterado fora do editor" (o Claude salvou e você tinha mudanças não salvas): mostra só as 6 primeiras mudanças; a lista toda fica nos detalhes (com rolagem) e na aba Mudanças. Antes listava centenas de linhas e passava da tela.
- Prova numa cópia do projeto real (`NEWZ_AUTOTESTE_FASE=velocidade`, c1 a 4×, zoom de ~8 s): tocando, a agulha andou 6,965 s em 8,1 s sem voltar; pausado em 0:00.236 / 0:00.500 / 0:03.000 o player estava exatamente no instante esperado do original; print `prova-vel-busca-4.png` com a miniatura do c1 igual à prévia. PASSOU.
- Autoteste completo e `gradlew test`: PASSOU.
- Não testado: o aviso curto com a janela de verdade (só compilação e testes).

## 08/12/2026 (19): ver o Claude editando ao vivo

- Quando o projeto muda por fora (o Claude salvou), o editor recarrega como antes e agora também:
  - **pisca na timeline** (5 s, na cor de destaque) só os trechos e legendas novos ou alterados; trecho que só andou porque outro mudou antes dele não pisca;
  - **leva a agulha** até a primeira mudança e rola a timeline até ela (se não estiver tocando; tocando, a agulha fica onde estava);
  - mostra por cima da prévia, no canto de cima, **"Claude mudou: ..."** com a primeira mudança da lista.
- Enquanto o Claude avisa que está editando (`.newz-claude.json` com "editando"), a mesma faixa da prévia mostra **"Claude está editando: <mensagem>"**; some quando ele avisa "pronto".
- Dá para desligar em Configurações, grupo **Claude**: "Ver o Claude editando ao vivo".
- Autoteste completo: PASSOU, 293 checagens. Novas: só o trecho mudado (c2) pisca, a agulha foi até ele (0:03.800), a prévia mostra "Claude mudou: Trecho c2: saída 12000 → 11000 (+1)", a prévia mostra o que o Claude está fazendo e a faixa some quando ele termina. Print: `prova-integracao.png`.
- Não testado: com o outro Claude editando um projeto de verdade, várias mudanças seguidas.

## 08/12/2026 (18): velocidade do trecho (formato v6)

- **Formato v6:** `"speed"` no trecho de vídeo ou som, de 0.25 a 4 (sem o campo = 1). `sourceInMs`/`sourceOutMs` continuam do original; na timeline o trecho dura `(sourceOutMs - sourceInMs) / speed`. Imagem com `speed` é erro. Esquema `newzeditor-projeto.v6.schema.json`, `docs/FORMATO.md`, `PROMPT-PARA-IA.md` e `CLAUDE.md` atualizados.
- **Na janela:** ícone **Velocidade** à direita (aceso com um trecho de vídeo ou som escolhido): régua de lento a rápido, botões 0,25× a 4× e quanto o trecho fica na timeline. O trecho mostra "2×" ao lado do ID. Dividir e cortar pelas bordas respeitam a velocidade; as legendas do trecho acompanham; o áudio separado do vídeo muda junto; numa faixa extra, se o trecho crescer em cima do próximo, vai para uma faixa livre.
- **Prévia:** o player toca com `setRate` (também nas faixas extras) e a agulha anda no tempo da timeline. **MP4:** `setpts` no vídeo e `atempo` (encadeado) no som, sem mudar o tom.
- Testes: `.\gradlew.bat test` passou, com `FormatV6Test` novo (ida e volta, conta da timeline, dividir e cortar, erros, Mudanças, filtros do ffmpeg).
- Exportação de verdade (cópia do exemplo com c1 a 2× e c2 a 0,5×): MP4 de 12,0 s (2 s + 10 s), som também com 12,0 s; quadro em 1,5 s mostra o "3" do original e em 6,5 s mostra o "9" (`prova-velocidade-mp4.png`).
- Autoteste completo: PASSOU, 288 checagens. Novas: 2× deixa o c1 com metade do tempo, painel mostra 2×, JSON grava `speed`, tocando a 2× a agulha anda junto com o relógio (1010 ms em 1008 ms), Ctrl+Z volta. Print: `prova-velocidade.png`.
- Não testado: ouvir o som acelerado na prévia (o JavaFX pode mudar o tom na prévia; no MP4 o tom fica igual).

## 08/12/2026 (17): "+ Adicionar texto" só no rótulo e áudio separado junto com o vídeo

- A linha tracejada "+ Adicionar texto" ocupava a largura toda da timeline: clicar em qualquer ponto dela, só para mover a agulha, criava um texto. Agora só o rótulo ("T + Adicionar texto", 170 px) cria o texto, e a mãozinha aparece só nele. O resto da linha move a agulha. Mesma regra para "+ Adicionar áudio".
- Áudio separado: importar continua pondo o vídeo e os áudios só na biblioteca. Mas, ao arrastar o vídeo da biblioteca para a faixa principal, os áudios separados dele ("vídeo (áudio N).m4a") entram juntos, alinhados embaixo da principal, num passo só do desfazer. Vale também para soltar o arquivo direto na timeline e para o clique duplo na aba Pastas.
- Autoteste completo: PASSOU, 283 checagens. Novas: "clicar no meio da linha + Adicionar texto não cria texto", "importar não põe nem o vídeo nem o áudio na timeline", "o vídeo arrastado da biblioteca entrou no fim da principal" e "o 2º áudio entrou junto" (alinhado em 0:07.800).
- Não testado: arrastar com o mouse de verdade (o autoteste chama o mesmo código do soltar).

## 08/12/2026 (16): marcadores (pedidos para o Claude) e formato v5

- **Formato v5:** `markers` na raiz, cada um com `{id, atMs, note}` e, opcionais, `durationMs`, `done` e `reply`. Arquivo v1 a v4 continua abrindo; ao salvar vira v5 e o original fica em `.vN.bak`. Esquema `newzeditor-projeto.v5.schema.json`, `docs/FORMATO.md`, `PROMPT-PARA-IA.md` e `CLAUDE.md` atualizados.
- **Na janela:** tecla B (ou "Marcador aqui" no painel) cria um marcador na agulha e pergunta o pedido. A bandeirinha numerada fica na régua, laranja quando pendente e verde quando feita. Clicar nela escolhe o marcador e abre o painel; arrastar muda o instante. O painel **Marcadores** (ícone da bandeirinha, à direita) lista todos e deixa editar o pedido, mover para a agulha, valer por um trecho, marcar "Feito", ver a resposta do Claude e apagar. Tudo entra no desfazer.
- **Para o Claude:** o `validar` imprime os marcadores (número, instante, PENDENTE/feito, pedido, resposta). A aba Mudanças mostra marcador adicionado, feito, movido e apagado.
- Testes: `.\gradlew.bat test` passou, com `FormatV5Test` novo (ida e volta, esquema, erros, Mudanças, v4 → v5 com `.bak`).
- Autoteste completo: PASSOU, 281 checagens. Novas: dois marcadores criados e listados, bandeirinha na régua, clique escolhe e abre o painel, arrasto muda o instante para 0:04, Ctrl+Z volta, pedido editado, pedido vazio recusado, "Feito" marca, `validar` mostra os pendentes, apagar tira, desfazer tudo volta ao original. Print: `prova-marcadores.png`.
- Não testado: o Claude fazendo os marcadores de um projeto de verdade; a janela de "Novo marcador" aberta pela tecla B (o autoteste cria pelo código).

## 08/12/2026 (15): "•••" nos cartões de projeto: renomear e excluir

- Cada cartão do menu inicial tem um botão "•••" no canto da capa (o mesmo menu do botão direito): Abrir, Renomear…, Mostrar na pasta, Tirar da lista de recentes (só se estiver nos recentes) e Excluir….
- **Renomear:** muda o nome do projeto e, se a pasta é só dele dentro da pasta de projetos, renomeia a pasta também (ex.: "Casa Nova Teste" → `casa-nova-teste/`). Se a pasta estiver em uso, muda só o nome. Os recentes passam a apontar para o caminho novo.
- **Excluir:** pede confirmação dizendo o que vai: a pasta inteira (com quantos arquivos e MB de `midia/`) ou, se o projeto está fora da pasta de projetos, só o `.newz.json`. Vai para a **Lixeira do Windows** (nunca apaga de vez). Mídia usada de onde está não é tocada.
- Autoteste: PASSOU, 268 checagens. Novas: botão em cada cartão, renomear muda nome e pasta, a mídia vai junto, excluir manda a pasta para a Lixeira (no teste, a "Lixeira" só apaga a cópia de teste), o cartão some, e projeto de fora leva só o arquivo. Print: `prova-inicio-menu.png`.
- Ajuste: o menu e o botão estavam miúdos. Agora o botão tem 44×30 px e o menu 236 px de largura, com letra de 14 px. O autoteste abre o menu e tira o print só dele (`prova-inicio-menu-aberto.png`); 269 checagens, PASSOU.
- Não testado: a Lixeira de verdade.

## 07/12/2026 (14): medidas de velocidade do autoteste estáveis

- A medida da agulha e a do arrasto faziam a média dos quadros, então um único engasgo do Windows ou do coletor de lixo (quadros isolados de 40 a 200 ms) fazia falhar às vezes. Agora usam a **mediana** (a agulha também descarta 10 quadros de aquecimento). O resultado mostra ainda a média e o pior quadro da agulha.
- 3 rodadas seguidas do autoteste completo: PASSOU nas 3. Arrasto V1 ≈ 6 ms por quadro somando as partes; agulha 0,45 a 0,53 ms de mediana. Pior quadro da agulha: 46, 89 e 2 ms (engasgos raros, que vale olhar se aparecer travada de verdade ao arrastar a agulha).

## 07/12/2026 (13): onda do vídeo cresce com a faixa

- A forma de onda embaixo das miniaturas do vídeo tinha 18 px fixos: ao aumentar a "Altura das faixas", só as miniaturas cresciam. Agora a onda ocupa 30 % da altura do trecho (mínimo 18 px). Em 200 %, passa de 18 para cerca de 33 px (print `visual-faixas-altas.png`).
- Autoteste completo: PASSOU, 261 checagens. Na primeira rodada falhou de novo a medida da agulha (16 ms com só 8 amostras; o desenho do arrasto mediu 0,76 ms); na segunda deu 1,9 ms. Essa medida está instável.

## 07/12/2026 (12): importar só põe na biblioteca

- Importar (botão Importar, ou arrastar arquivos para a biblioteca ou para a janela) agora só põe a mídia na biblioteca, já selecionada. Nada entra na timeline até o usuário arrastar.
- Vídeo com vários áudios: os áudios separados (`(áudio N).m4a`) também ficam só na biblioteca.
- Continua pondo na timeline: soltar arquivos na própria timeline, clique duplo na aba Pastas e arrastar um vídeo no menu inicial (cria o projeto já com ele).
- Autoteste: PASSOU, 261 checagens. Checagens novas: "o 2º aparece na biblioteca", "e não entra sozinho na timeline" e "importar só põe na biblioteca: a timeline continua vazia".

## 07/12/2026 (11): faixa nova entre duas faixas vira linha fina

- Antes, ao arrastar para criar uma faixa nova entre duas faixas, aparecia uma tira roxa de 26 px por cima dos itens das duas. Agora aparece só uma linha fina no vão (mais grossa no trecho onde o item vai ficar), com a bolinha "+". A tira continua só onde há espaço vazio ("+ Adicionar áudio", "+ Adicionar texto").
- Checagem nova: "faixa nova encostada em outra faixa: só uma linha fina no vão" (print `prova-soltar-faixa-nova.png`).
- Autoteste completo: PASSOU, 259 checagens. Na primeira rodada falhou a medida de tempo da agulha (12,6 ms, PC ocupado, sem relação); na segunda deu 3,4 ms.

## 07/12/2026 (10): faixas de texto e de som mais baixas

- Faixa só de texto ou só de som agora tem 55 % da altura da faixa de vídeo (mínimo 30 px) e acompanha o "Altura das faixas". Antes era 40 contra 56. Faixa com vídeo continua alta.
- Nas faixas baixas, os botões (olho, cadeado, M, S) ficam no meio da altura e o nome ("Faixa 2") para antes deles.
- Autoteste completo: PASSOU, 258 checagens. Na primeira rodada falhou de novo o player do vídeo por cima demorando a abrir, sem relação com esta mudança; na segunda passou. Print: `prova-blocos.png` (Faixa 2 de texto e Faixa 4 de som baixas, Faixas 1 e 3 de vídeo altas).

## 06/12/2026 (9): biblioteca com abas e tamanhos guardados de verdade

- **Pedido do usuário:** guardar os tamanhos que ele deixa (a biblioteca voltava estreita); tirar os 2 botões de baixo da lista de mídias; pesquisa em cima; Pastas e Modelos ao lado de Mídias.
- **Tamanhos:** antes, o editor guardava a largura toda vez que o divisor mudava, inclusive quando a própria janela empurrava o divisor (janela menor, painel da direita mais largo). Aí o tamanho guardado encolhia sozinho (estava guardado 369 px, aparecia ~240). Agora só guarda quando você solta um divisor que arrastou; quando a janela muda de tamanho, volta ao que você deixou (e, se a janela estiver estreita, encolhe só naquela vez). Vale para a biblioteca, os detalhes e a altura da timeline.
- **Biblioteca:** abas **Mídias | Pastas | Modelos** no topo (a escolhida fica guardada) e **Pesquisar** logo abaixo, valendo para a aba aberta, sem ligar para maiúsculas e acentos (Esc limpa). Nas Pastas, a pesquisa procura nos arquivos das pastas vinculadas e subpastas (em segundo plano, até 300). Relocalizar e Procurar pelo nome saíram de baixo e foram para o botão direito numa mídia. Salvar um modelo abre a aba Modelos.
- **Autoteste:** aba Pastas mostra só as pastas; "PIA" acha piano.m4a na subpasta; "abertúra" na aba Mídias mostra só abertura.mp4; trocar de aba tira a pesquisa da anterior; apagar a pesquisa mostra tudo. Prints: `testes/prova-pastas.png`, `testes/prova-biblioteca.png`. Testes de unidade e autoteste completo: PASSOU (258 checagens; numa 1ª rodada o vídeo por cima da fase F não abriu a tempo, e passou na seguinte). O arrasto dos divisores com o mouse de verdade não é testado: falta o usuário confirmar.

## 06/12/2026 (8): vídeo travando com "Ajustar cores"

- **Pedido do usuário:** gravação de 33 s, "tá lagando quando mudo a saturação ou cor".
- **O que a gravação mostrou:** com cor no trecho, a imagem da prévia só mudava a cada ~0,5 s (15 quadros da gravação iguais seguidos), enquanto o tempo andava normal. Medido com a diferença entre quadros vizinhos da área da prévia.
- **Causa:** o JavaFX não redesenha na tela um vídeo (MediaView) que tem efeito a cada quadro novo; só quando outra coisa perto muda. O vídeo em si andava (61 de 66 olhadas mudaram, com e sem cor).
- **Correção** (`ui/ColorEffect.java`): enquanto um vídeo com cor toca, um ajuste invisível no efeito a cada quadro da janela obriga o redesenho (vale para a principal e para vídeo por cima).
- **Autoteste fase X** (`$env:NEWZ_AUTOTESTE_FASE="cores"`, numa cópia do projeto aaa2): sem cor 72 quadros/s na janela; com cores fortes 73 quadros/s, agulha sem empacar, imagem anda igual, redesenho forçado 436 vezes em 6 s. Testes de unidade e autoteste completo: PASSOU. Falta o usuário confirmar na tela dele.
- **Ícone na barra de tarefas** (print do usuário: botão com o ícone padrão do Windows): a janela tem o logo (pedido ao Windows: `WM_GETICON` grande e pequeno com o mesmo ícone; o java.exe tem a xícara do Java). Provável causa: a barra pede o ícone quando a janela aparece, com o editor ainda ocupado abrindo. Agora o editor manda o ícone de novo 1,5 s e 5 s depois de abrir. **O usuário confirmou: o logo aparece na barra.**

## 06/12/2026 (7): Ajustar cores e faixas livres (formato v4)

- **Pedido do usuário:** "Ajustar cores" como no Clipchamp, e poder pôr qualquer coisa em qualquer faixa, com faixas sem tipo e sem nome.
- **Formato v4:** faixas extras com `"kind": "any"`; o tipo vem de cada trecho (texto, som ou vídeo/imagem). Faixa antes da principal fica atrás dela (só o som); depois, por cima. `color` no trecho: `exposure`, `contrast`, `saturation`, `temperature` (−100 a 100) e `transparency` (0 a 100). v1 a v3 abrem já convertidos (áudios embaixo, vídeos e textos em cima, nomes automáticos saem); ao salvar fica `.v3.bak`. Esquema `newzeditor-projeto.v4.schema.json`, `docs/FORMATO.md`, pedido para a IA e `CLAUDE.md` atualizados.
- **Timeline:** cabeçalhos "Faixa 1", "Faixa 2"… (de cima para baixo) e "Vídeo principal"; soltar e arrastar qualquer item em qualquer faixa extra (texto e som não entram na principal); "+ Faixa" tem "Nova faixa em cima" e "Nova faixa embaixo".
- **Painel Cores** (ícone da direita): 5 réguas e Redefinir; a prévia muda enquanto arrasta e vira um passo só do desfazer ao soltar. Clique duplo no número volta a régua para 0.
- **Testes de unidade:** novo `FormatV4Test` (faixa com vídeo, texto e som ida e volta; erros que a IA pode cometer; v3 abre como faixas livres; cores no MP4 iguais à conta: diferença 2,5 contra 27 sem o ajuste). Os outros testes foram atualizados para as faixas livres. Todos passam.
- **Autoteste fase C4:** prévia = conta do MP4 em 4 combinações (pior diferença 2 de 255); saturação −100 deixa cinza; réguas gravam o `color`; Redefinir; Ctrl+Z; texto solto na faixa de um vídeo entra nela; vídeo e texto na mesma faixa passam na validação; a faixa aparece como "Faixa 1". Prints: `testes/prova-cores.png`, `testes/prova-faixa-livre.png`. **Autoteste completo:** PASSOU (252 checagens).

## 06/12/2026 (6): vídeo do Clipchamp quadro a quadro, "+ Adicionar texto" e qualidade da exportação

- **Pedido do usuário:** gravação de 61 s do Clipchamp, "analisa frame a frame". Vista inteira (2 quadros por segundo, e quadros grandes da timeline e do painel da direita).
- **"+ Adicionar texto":** sem faixa de texto, aparece a linha tracejada "T + Adicionar texto" logo acima dos vídeos (como no Clipchamp); o clique cria um texto de 3 s no cursor e abre o painel Texto.
- **Exportar com qualidade:** antes de escolher o arquivo, a janela "Exportar vídeo" pergunta a qualidade: Original, 1080p (padrão), 720p, 480p ou Somente áudio (.m4a). Diminui mantendo a proporção; a escolha fica guardada.
- **Testes de unidade:** `ExportTest.qualidadeMenorESomenteAudio` (1280x720 → 640x360 com a proporção certa; .m4a sem vídeo, com 9000 ms e o som do trecho certo). Todos passam.
- **Autoteste:** "sem faixa de texto: aparece + Adicionar texto acima dos vídeos", "janela de exportar: escolhe a qualidade", "o .m4a só tem som", duração do .m4a = prévia (7800 ms). Prints: `testes/prova-adicionar-audio.png` (as duas linhas), `testes/prova-exportar-qualidade.png`. **Autoteste completo:** PASSOU.

## 06/12/2026 (5): dica de soltar no jeito do Clipchamp e "+ Adicionar áudio"

- **Pedido do usuário** (prints do Clipchamp): em vez da caixa com nome, tempo e "faixa nova", mostrar onde vai cair como no Clipchamp.
- **Agora:** sem texto. Faixa principal: linha roxa no corte com bolinha "+". Faixa que já existe: contorno roxo do item. Faixa nova: faixa roxa tracejada da largura da timeline, no lugar onde ela vai nascer, com "+" no ponto do mouse. Projeto sem faixa de áudio: faixa tracejada "♫ + Adicionar áudio" embaixo da principal (clique abre a janela já no filtro Áudio; soltar música ali cria a faixa).
- **Autoteste:** "soltar nas legendas mostra a faixa nova", "sem faixa de áudio: aparece + Adicionar áudio", "Ctrl+Z traz a música de volta". Prints: `testes/prova-soltar-faixa-nova.png`, `testes/prova-soltar-principal.png`, `testes/prova-adicionar-audio.png`. Testes de unidade e autoteste completo: PASSOU.

## 06/12/2026 (4): áudio separado junto com o vídeo, imagem de 40 ms e tamanhos guardados

- **Pedidos do usuário:** botão na F1 para escolher se os áudios separados andam junto com o vídeo da faixa principal; imagem continuava fininha; guardar o tamanho das coisas.
- **Áudio junto com o vídeo** (`model/LinkedAudio.java`, sem campo novo no formato): áudio "vídeo (áudio N).m4a" alinhado ao trecho do vídeo segue o trecho ao mover, cortar, dividir (inclusive Alt+S) e apagar. Se você mexe só no áudio, ele anda sozinho. Liga/desliga na tela F1 (OPÇÕES), em Configurações › Ao importar e em Editar (sem tecla; dá para pôr uma). Padrão: ligado.
- **Imagem fininha:** a importação gravava a duração que o ffprobe lê de uma foto (1 quadro = 40 ms). Agora imagem sempre entra por cima, com 5 s, e a duração gravada de imagem é ignorada. Projetos que já têm o item de 40 ms: apague e ponha de novo (ou puxe a borda).
- **Tamanhos guardados:** largura da biblioteca e dos detalhes e altura da timeline ficam em pixels (antes eram proporção da janela, que muda ao abrir pequena e maximizar). O zoom da timeline fica guardado por projeto.
- **Testes de unidade:** novo `LinkedAudioTest` (achar, trocar a ordem, cortar, apagar, dividir só o vídeo, áudio mexido anda sozinho); todos passam.
- **Autoteste:** "mover o vídeo para o começo leva o áudio separado junto", "a tela F1 mostra a caixa marcada", "desmarcar na F1 desliga", "desligado: o áudio fica onde estava". Print: `testes/prova-f1-opcoes.png`. **Autoteste completo:** PASSOU.

## 06/12/2026 (3): M5 modelos, item fininho e filtro da janela de mídia

- **Pedido do usuário:** imagem solta na timeline ficava fininha (5 s num vídeo longo, com a timeline afastada) e não dava para mexer; e seguir para o M5.
- **Item fininho:** item novo (soltar, música, por cima, texto, modelo) com menos de 48 px faz a timeline aproximar nele (~180 px) e rolar até ele. Item com menos de 10 px na tela é desenhado com 6 px e pega numa área de 10 px em volta do meio (mover; as bordas voltam quando ele fica largo).
- **Janela Adicionar mídia:** abre em "Todas as mídias compatíveis" (vídeo, áudio e imagem); filtros Vídeo, Áudio, Imagem e Todos os arquivos.
- **M5 modelos:** Editar › Salvar como modelo (ou + na seção MODELOS) guarda os itens escolhidos (ou o bloco) em `modelos/<nome>/modelo.newz.json` (projeto v3 com a principal vazia, itens a partir do 0, bloco com o nome) e copia as mídias para `modelos/<nome>/midia/`. Clique duplo põe no cursor; arrastar põe no ponto do mouse; entra como um bloco novo, em faixas livres do mesmo tipo ou faixas novas, com as mídias copiadas para `midia/` do projeto. Botão direito: apagar (pergunta antes). "Copiar pedido para IA" lista os modelos; `CLAUDE.md` e `docs/FORMATO.md` explicam como o Claude usa e cria modelos.
- **Testes de unidade:** novo `ModelsTest` (salvar, copiar mídia, pôr em outro projeto, sem sobrepor, trocar e apagar); os 63 passam. **Autoteste completo:** PASSOU.
- **Autoteste fase M5:** item fininho pega com o mouse e a timeline aproxima nele; salvar modelo de 2 itens (2 s), mídia copiada, aparece em MODELOS; arrastar entra no ponto do mouse (6000); pôr em 6 s com bloco "Abertura teste"; Ctrl+Z volta tudo; apagar tira a pasta. Print: `testes/prova-modelos.png`. Usa a pasta `testes/autoteste-modelos/`, nunca a sua `modelos/`.

## 06/12/2026 (2): arrastar da biblioteca para a timeline e M4 blocos

- **Pedido do usuário:** "por que não consigo arrastar de mídias para onde eu quero na timeline?" Antes, a mídia só entrava pelo botão ou clique duplo, no corte mais perto do cursor.
- **Arrastar para a timeline:** mídias da biblioteca, arquivos das pastas vinculadas e arquivos do Windows. Em cima da principal entra no corte mais perto do mouse (linha mostra onde); numa faixa de cima do mesmo tipo começa no mouse (gruda nos cortes e no cursor); se o lugar está ocupado, faixa nova logo acima; nas legendas, faixa nova de vídeo por cima; imagem nunca vai para a principal. A timeline mostra o fantasma com nome, tempo e faixa. A duração de um arquivo de pasta é lida em segundo plano (o arrasto não trava). Corrigido no caminho: soltar depois do último trecho quebrava (posição do fim).
- **Autoteste fase B:** principal em 0:01 → 1º trecho; perto do fim → no fim; nas legendas em 0:02 → faixa nova começando em 2000 ms; em cima de trecho ocupado → faixa nova logo acima; espaço livre → a própria faixa; música em 0:01,5 → faixa de áudio em 1500 ms; sem erro de validação; Ctrl+Z volta tudo. Print: `testes/prova-soltar-biblioteca.png`.
- **M4 blocos:** Ctrl+clique e Shift+caixa escolhem vários; Ctrl+G junta os itens das faixas de cima num bloco (`groups` + `groupId`, v3); arrastar um item leva o bloco todo, cada um na sua faixa (para não cair em cima de outro trecho, o bloco não anda); clique duplo entra no bloco (contorno tracejado) e o item anda sozinho; clique fora sai; Ctrl+Shift+G desfaz; Delete apaga todos os escolhidos; dividir mantém as duas metades no bloco; bloco que fica com 1 item se desfaz.
- **Autoteste fase M4** (eventos de mouse de verdade): 15 itens OK, entre eles "arrastar um item do bloco leva os dois (texto 2000, vídeo 2000)" e "dentro do bloco, o texto anda sozinho (texto 2500, vídeo 2000)". Print: `testes/prova-blocos.png`.
- **Testes de unidade:** novo `blocoAndaJuntoEDesagrupa`; todos passam. **Autoteste completo:** PASSOU.

## 06/12/2026: M3 MP4 com todas as faixas e texto animado

- **O que entrou no MP4:** vídeo e imagem por cima (centralizados, encaixados no quadro, só no intervalo deles), som de todas as faixas misturado (volume da faixa × trecho; faixa muda fica fora), texto animado desenhado pelo editor (mesma conta da prévia; só os quadros das animações são desenhados um a um, o meio parado é uma imagem só) e as legendas por cima de tudo. Faixa oculta não aparece. O MP4 continua com a duração da faixa principal.
- **Novo teste `ExportLayersTest`** (exemplo + imagem vermelha 1–2 s, vídeo por cima do original 8–9 s em 2,5–3,5 s, texto "TESTE" com caixa preta 6,6–8,6 s, tom de 2000 Hz numa faixa de música a partir de 7 s): exportou em 3,6 s; duração 9000 ms; centro vermelho rgb[251,1,0] em 1,5 s e normal em 2,2 s; vídeo por cima difere 0,04 do original 8,5 s (o de baixo, 5,20) e some em 3,7 s; texto no meio da tela 0,0 antes, 17,0 entrando, 43,4 inteiro, 0,0 depois; tom de 2000 Hz 1446 em 7,5 s e 0 em 5 s; em 3,25 s o som principal e o do vídeo por cima com a mesma força (2896 e 2896).
- **Avisos antigos tirados:** "ainda não entra no MP4" (validação e painel Áudio). O aviso de trecho que passa do fim da faixa principal continua.
- **Testes de unidade:** 61, todos passam. **Autoteste completo:** PASSOU.

## 05/12/2026 (noite, 10): travada ao entrar no projeto

- **Pista do usuário:** "acho que é só quando entra e tem que esperar". A caixa-preta mostrou, ao abrir, o `ffprobe` de cada mídia rodando na thread da tela (até 1 s cada, com os vídeos de 9 min).
- **Correção:** a validação na tela não espera mais o `ffprobe`: usa a duração escrita no projeto, roda o `ffprobe` em segundo plano (`MediaProbe.Ffprobe.later`) e valida de novo quando ele termina. Ao abrir a cópia do aaa2, o `ffprobe` sumiu das travadas.
- **Nova fase Y do autoteste** (`$env:NEWZ_AUTOTESTE_FASE="tocar"`, opcionais `NEWZ_AUTOTESTE_ESPERA` e `NEWZ_AUTOTESTE_TEXTO`): toca 10 s e mede se a agulha empaca. Na cópia do aaa2, tocando logo ao entrar e com um texto entrando: andou 9,7 s em 10 s, agulha parada no máximo 359 ms (a partida), janela no máximo 127 ms, nenhuma busca repetida do reserva.
- **Autoteste completo:** PASSOU. Testes de unidade passam.
- **Ainda não repetido:** a travada longa que o usuário viu tocando. A janela dele não parou acima de 0,3 s naquela hora, então a suspeita é o player de vídeo empacar.

## 05/12/2026 (noite, 9): arrastar com o vídeo tocando

- **Pedido:** "tentei mover o vídeo ou texto com o vídeo aberto e travou".
- **Nova fase Z do autoteste:** arrasta como a mão (um passo por quadro, 45 quadros) com o vídeo tocando: texto, vídeo por cima, áudio e trecho principal. Mede a maior parada da janela arrastando, ao soltar e depois.
- **Medido numa cópia do projeto aaa2** (vídeos de 9 min e 1,2 GB; só o JSON copiado, mídias só lidas), sem zoom, com zoom 2× e 20×: arrastando no máximo 46 ms por quadro; soltar até 186 ms (trecho principal, que precisa reposicionar o vídeo); o vídeo continua tocando. Não repetiu a travada.
- **Caixa-preta mais sensível:** agora grava paradas a partir de 0,3 s (antes 1 s), para pegar engasgos curtos seguidos; passa de 1 MB e vira `travadas.old.log`.
- **Para medir de novo:** `$env:NEWZ_AUTOTESTE_FASE="arrastar"` (e opcional `$env:NEWZ_AUTOTESTE_ZOOM="2"`) antes do `autoteste <projeto>`: roda só a fase Z numa cópia.
- **Autoteste completo:** PASSOU.

## 05/12/2026 (noite, 8): régua do texto sem travar e faixa vazia some sozinha

- **Travada na régua Horizontal:** a caixa-preta (`travadas.log`) mostrou a causa: cada mudança no texto refazia a prévia principal, que buscava o vídeo de novo (até 2 s parada). Agora a prévia principal só se refaz quando a faixa principal muda de verdade; arrastando a régua, só o texto é redesenhado. Medido: 0,44 ms por passo arrastando; 48 ms num clique com o vídeo tocando (e ele continua tocando).
- **Faixa vazia some:** a faixa extra que tinha itens e ficou sem nada (apagou ou arrastou o último para fora) sai sozinha, como no Clipchamp. Faixa criada vazia pelo **+ Faixa** fica até receber algo. Ctrl+Z traz de volta.
- **Testes:** `FormatV3Test.faixaQueFicaVaziaSome` passa.
- **Autoteste:** PASSOU (novos: régua horizontal leve, clique tocando sem travar, faixa TX2 some ao apagar o único texto).

## 05/12/2026 (noite, 7): M2 texto animado na prévia, painel Texto e faixa automática

- **Ícone Texto (à esquerda, ou Shift+T):** cria um texto animado de 3 s no cursor. Se já tem texto naquele pedaço, vai para uma **faixa de texto nova sozinho** (como no Clipchamp), em vez de ficar um por cima do outro. A legenda (tecla T, painel Legendas) continua existindo.
- **Prévia:** os textos aparecem por cima do vídeo (acima do vídeo por cima, abaixo da legenda), com as animações (esmaecer, subir, descer, deslizar, zoom, pop, máquina de escrever). A conta fica em `TextRenderer`, para o MP4 (M3) sair igual.
- **Painel Texto (ícone Texto à direita; abre ao clicar num texto):** conteúdo, fonte, negrito/itálico, tamanho, cor, contorno, caixa atrás, alinhamento, posição e animação de entrada/saída. Muda na prévia na hora; cada mudança vira um passo do Ctrl+Z (a digitação vira um passo depois de uma pausa).
- **Legendas:** legenda nova com o cursor em cima de outra entra logo depois dela, e para antes da próxima.
- **Testes:** `TextRendererTest` (animações e cores) e `FormatV3Test` (texto por cima de outro cria faixa nova) passam.
- **Autoteste:** PASSOU (nova fase "M2) TEXTO ANIMADO NA PRÉVIA E PAINEL TEXTO", print `prova-texto-previa.png`). Agulha: 0,82 ms por quadro.
- **Ainda não:** o texto não sai no MP4 (M3).

## 05/12/2026 (noite, 6): M1 formato v3, volume ao vivo e caixa-preta das travadas

- **M1 (formato v3):** faixa de texto (`kind: "text"`) com conteúdo, fonte, tamanho, cor, posição, contorno, caixa e animação de entrada/saída (fade, slide-*, zoom, pop, typewriter); `groups` na raiz e `groupId` nos trechos das faixas extras. O editor lê v1 a v3 e grava v3. Esquema `formato/newzeditor-projeto.v3.schema.json`, `docs/FORMATO.md` e o pedido para a IA atualizados. Na timeline o texto aparece numa faixa rosa "Texto" por cima; na prévia ainda não (é o M2).
- **Volume ao vivo:** arrastar o volume (do trecho ou da faixa) já muda o som na hora; soltar vira um passo só de desfazer.
- **Caixa-preta:** se a janela travar mais de 1 s, o editor grava o que estava fazendo em `travadas.log` (fora do git).
- **Testes:** `FormatV3Test` (ida e volta, esquema, v2 recusa texto e blocos, mensagens de erro, texto cresce para a esquerda) e os demais passam.
- **Autoteste:** PASSOU (novo: fase "M1) TEXTO ANIMADO NO FORMATO v3", print `prova-texto-timeline.png`; checa o volume ao vivo). Agulha: 0,98 ms por quadro.

## 05/12/2026 (noite, 5): vídeo e imagem entram no cursor

- **O que mudou:** importar, arrastar para a janela ou clicar duas vezes num vídeo das pastas agora põe o trecho no **corte mais perto do cursor** (começo, entre dois trechos ou fim), em vez de sempre no fim. Nunca divide um trecho; a agulha vai para o começo do trecho novo.
- **Autoteste:** PASSOU (novo: com o cursor em 0:00.300, o vídeo entra no começo).
- **Plano novo:** modelos salvos + texto animado (M1 a M5) em `docs/PLANEJAMENTO.md`.

## 05/12/2026 (noite, 4): pastas vinculadas (ex.: Músicas) para todos os projetos e para o Claude

- **O que mudou:**
  - seção **PASTAS** na biblioteca: + vincula uma pasta; ela aparece em todos os projetos, com as subpastas (abrem ao clicar);
  - clique duplo num arquivo põe no projeto **sem copiar** (caminho completo com /): música vai para uma faixa de áudio no cursor; vídeo, no corte mais perto do cursor. Botão direito: pôr como música, pôr por cima, mostrar no Explorador, desvincular;
  - a lista fica em `pastas-vinculadas.json`, ao lado do editor (fora do git). O Claude lê o mesmo arquivo (regras no `CLAUDE.md`), e o "Copiar pedido para IA" inclui as pastas, as subpastas e os arquivos;
  - o editor relê as pastas ao abrir um projeto e ao voltar para a janela.
- **Testes automáticos:** novo `LinkedFoldersTest` (gravar/ler, subpastas primeiro, só mídias, arquivo com defeito). **Autoteste:** nova fase P (pasta e subpasta na biblioteca, música pelo caminho completo sem cópia, no cursor, Ctrl+Z). Usa um arquivo de pastas só do teste. Print: `testes/prova-pastas.png`.
- **Não testado:** pastas enormes (milhares de arquivos) e pastas em drive de rede.

## 05/12/2026 (noite, 3): vídeo em qualquer formato na prévia, volume no MP4 e barra da direita mais enxuta

- **O que mudou:**
  - mídia que a prévia não toca (MKV, WebM, MOV, AVI, OGG, FLAC ou vídeo num codec que o JavaFX não abre) ganha uma cópia leve em `.newz-cache/previa/` (H.264 + AAC, mesmos tempos), feita sozinha em segundo plano; a barra de baixo avisa. O original não muda, e o MP4 sai do original;
  - o MP4 agora aplica o volume da faixa principal × o do trecho (antes ignorava os dois);
  - o painel Áudio mostra o volume total quando a faixa também tem volume, e avisa quando o trecho está numa faixa que ainda não vai para o MP4;
  - JSON e Mudanças ficaram dentro do ícone **Claude** (botões no topo do painel), e o Claude foi para baixo, logo acima do Config;
  - o ícone **Trechos** saiu da barra; clicar num trecho não troca mais o painel aberto;
  - miniaturas que terminam de carregar juntas viram um desenho só da timeline (antes era um por miniatura: podia dar travadinha ao rolar);
  - o autoteste usa sempre as larguras padrão dos painéis, e não as que você deixou.
- **Testes automáticos:** ver abaixo. **Autoteste:** novo item: vídeo MKV por cima, que ganha a cópia e aparece na prévia em ~1 s sem mudar o original. Print: `testes/prova-mkv-por-cima.png`.
- **Não testado:** o vídeo exato do gatinho (o projeto não foi salvo com ele) e a travadinha com o seu projeto de 12 min (no autoteste a agulha leva menos de 1 ms por quadro).

## 05/12/2026 (noite, 2): painel Áudio (C1), miniaturas nítidas e tocar no meio da linha

- **O que mudou:**
  - ícone **Áudio** na barra da direita (acende com um trecho escolhido): volume de 0 a 200 % e botão de mudo; cada mudança é um passo do desfazer;
  - miniaturas geradas com 180 px de altura (antes bem menores) e carregadas no tamanho real da tela; o cache antigo é refeito em `.newz-cache/miniaturas-180`;
  - tocar/pausar fica no meio da linha da timeline, com voltar 5 s e avançar 5 s ao lado (Ctrl+← e Ctrl+→, trocáveis no F1);
  - com a janela estreita o cabeçalho esconde, em degraus, o texto do trecho, a régua de altura, os botões de corte e o zoom: a janela cabe a partir de 982 px;
  - ao abrir, a janela já nasce no tamanho final, então biblioteca e detalhes não ficam espremidos.
- **Testes automáticos:** todos passaram. **Autoteste:** PASSOU (novos: painel Áudio com volume 50 %, mudo e Ctrl+Z; tocar a 1 px do centro; voltar/avançar 5 s 0:06 → 0:01 → 0:06; larguras biblioteca 347 px e detalhes 610 px). Print: `testes/prova-painel-audio.png`.
- **Não testado:** nitidez das miniaturas numa tela com escala maior que 100 %; a prévia toca até 100 % (acima disso só no MP4).

## 05/12/2026 (noite): janela sem a barra branca do Windows

- **O que mudou:**
  - a barra do editor (e a do início) virou a barra da janela, com minimizar, maximizar/restaurar e fechar no canto direito;
  - arrastar o vazio da barra move a janela; clique duplo maximiza; soltar no topo da tela maximiza; arrastar a janela maximizada restaura;
  - as bordas redimensionam;
  - o cabeçalho da timeline esconde a régua de altura e o texto do trecho quando a janela é estreita: tudo cabe em 1280 px (mínimo 1182 px; antes 1337 px, que cortava os lados).
- **Autoteste mais firme:**
  - começa sempre com as faixas em 100% e a janela maximizada, sem gravar nas suas preferências;
  - um erro num passo agora encerra o teste com o motivo (antes ficava parado);
  - os cliques simulados na timeline usam as coordenadas da janela.
- **Testes automáticos:** todos passaram. **Autoteste:** PASSOU (novos: 3 botões na barra, maximizar/restaurar, cabe em 1280 px).
- **Não testado:** maximizar com a barra de tarefas em outro lado da tela ou com dois monitores; o atalho do Windows (Win+setas) não vale para esta janela.

## 05/12/2026 (noite): forma de onda em decibéis

- **Problema:** com a faixa de som mais alta, a forma de onda continuava pequena. A escala era linear, então um pico alto no arquivo achatava o resto (fala e música baixas).
- **O que mudou:** a altura da onda agora segue os decibéis, de 0 até −42 dB do maior pico (como nos editores de áudio). Som baixo aparece e o chiado continua quase reto. Vale para as faixas de áudio e para a onda embaixo dos vídeos.
- **Testes automáticos:** todos passaram, com o novo `WaveLevelTest`:
  - som a −20 dB ocupa mais da metade da altura (antes, 10%);
  - silêncio e chiado ficam em zero.
- **Autoteste:** PASSOU. O som de teste é um tom constante, então o print não mostra diferença; falta conferir com um projeto de verdade.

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
