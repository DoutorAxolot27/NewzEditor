# NewzEditor: planejamento

**Objetivo:** abrir e revisar uma edição de vídeo preparada pelo Claude ou pelo GPT, conferir cada corte e legenda na timeline, ajustar e exportar.

**Marca:** EMGN Studio / Gota Studio.
**Base técnica:** Java 17 + JavaFX + Gradle (mesma base do Peppa Client). O ffmpeg/ffprobe lê as mídias e exporta o MP4.

## Estrutura da pasta

| Pasta / arquivo | O que tem |
| --- | --- |
| `LEIA-ME.md` | Como abrir o editor e onde está cada coisa |
| `CLAUDE.md` | Regras para o Claude editar vídeos e mexer no código |
| `docs/PLANEJAMENTO.md` | Este arquivo: entregas e status |
| `docs/FORMATO.md` | Formato de projeto (v4) |
| `formato/` | Esquema JSON e prompt para as IAs |
| `exemplos/corte-simples/` | Projeto de exemplo + clipe de teste de 12 s |
| `projetos/` | Projetos de vídeo reais |
| `src/` | Código do app |
| `testes/` | Resultados e prints de cada entrega |

---

## Já entregue

| Código | Entrega | Status |
| --- | --- | --- |
| **1A** | Formato v1: esquema JSON, exemplo, prompt para as IAs | feito |
| **1B** | Núcleo: abrir, validar e salvar o JSON; testes | feito |
| **1C** | Prévia com áudio, pulando trechos removidos; cursor e timeline | feito |
| **1D** | Edição de cortes e legendas, desfazer, JSON editável, relocalizar mídia | feito |
| **1E** | Prova: dois trechos, legenda após o corte, salvar e reabrir | feito |
| **1F** | Integração com o Claude: `CLAUDE.md`, recarregar sozinho, aba Mudanças | feito |
| **2A** | Exportar MP4 igual à prévia + janela de progresso | feito |
| extra | Design simples: ícones, tema escuro/claro, 4 cores; corte suave na prévia; fade de 10 ms no MP4 | feito |
| extra | Menu inicial com cartões de projetos, novo projeto, recentes, arrastar arquivos; mídia de qualquer pasta ou disco (copiar ou usar de onde está) | feito |
| **F1** | Formato v2 com faixas, `output` e volume; v1 abre e vira v2 ao salvar (original em `.v1.bak`) | feito |
| **D1** | Janela em 4 áreas com divisores que lembram o tamanho; menus Arquivo/Editar/Exibir; nome do projeto + "salvo" no topo | feito |
| **D8** (adiantada) | Teclas de atalho (J/K/L, S, I/O, T, Delete, ↑↓, Ctrl+Y…), tela F1, tecla em cada menu e dica de botão | feito |
| **D8** (resto) | Teclas configuráveis: trocar na tela F1, sem duas ações na mesma tecla, voltar ao padrão; menus e dicas acompanham | feito |
| **D5** | Timeline com várias faixas: cabeçalho com olho, cadeado, mudo e solo; volume, renomear e apagar faixa (botão direito); cores por tipo; miniaturas e forma de onda (em `.newz-cache/`); zoom, rolagem e "ver tudo" | feito |
| **F3** | Prévia com várias faixas: músicas e vídeo/imagem por cima tocando no tempo certo, mudo, solo e volume; corte suave mantido. Música importada (MP3/WAV/M4A) vai para uma faixa de áudio | feito |
| extra | Logo temporária (desenho recortado) no topo, no menu inicial e no ícone da janela | feito |
| **D6** (parte) | Arrastar na timeline: mover trechos (na principal muda a ordem; nas outras muda o instante e a faixa), puxar as bordas para cortar, mover e esticar legendas; gruda no cursor e nas bordas (Alt solta); não deixa sobrepor; faixa travada não mexe; Ctrl+Z desfaz | feito |
| **D6** (mais) | Mover para qualquer faixa como num editor livre: sair e entrar na principal, trocar de faixa, faixa nova criada sozinha (em cima de outro trecho, acima ou abaixo de tudo); cortes param no vizinho | feito |
| extra | Vídeo com vários áudios: pergunta (com "lembrar minha resposta") e separa cada áudio (arquivos .m4a em midia/, que ficam na biblioteca, o vídeo não muda) | feito |
| extra | Estilos prontos (Padrão, Estúdio roxo, Meia-noite, Grafite, Floresta), escuro e claro, no botão da paleta | feito |
| extra | Aparência no jeito do Clipchamp: barras de ícones dos dois lados, prévia em cima da timeline, controles de tocar na barra da timeline, painéis arredondados, trechos arredondados com contorno branco ao escolher; "Estúdio roxo" vira o estilo padrão | feito |
| extra | Painel Claude (vê quando o Claude está editando, com histórico); miniaturas na biblioteca; arrasto mais leve (um desenho por quadro); Ctrl+Z também com o cursor numa caixa de texto de uma linha | feito |
| extra | Agulha e arrasto acompanham o mouse (sem recortes no desenho; busca no vídeo no máximo a cada 60 ms); dividir corta todas as faixas no cursor (Alt+S só o escolhido) | feito |
| extra | Idiomas (português, inglês, espanhol) e aba Configurações (idioma, aparência, perguntas lembradas, atalhos, pasta) | feito |

---

## Próximo bloco: editor completo (antes do 2B e do 3A)

A referência de design tem 4 áreas: **biblioteca** (esquerda), **prévia** (centro), **detalhes** (direita) e **timeline com várias faixas** (embaixo). Para isso o projeto precisa de faixas, então o formato vai para a **v2**. As etapas estão em 4 grupos:

- **F**: formato e motor
- **D**: design (seguindo a referência)
- **R**: revisão do que a IA fez
- **Q**: processos de qualidade

Cada etapa termina com testes automáticos, uma fase no autoteste com prints e uma linha em `testes/RESULTADOS.md`.

### F: formato e motor

| Código | Etapa | Detalhes |
| --- | --- | --- |
| **F1** | Formato v2 com faixas | `tracks` (vídeo, imagem, áudio, texto). A faixa principal continua "magnética" (trechos em sequência, sem buraco), como hoje. As outras faixas têm posição explícita na timeline (`timelineStartMs`). `output` com largura, altura e fps (ex.: 1080×1920, 60 fps). Volume por trecho. Projetos v1 abrem e são convertidos sozinhos; o original v1 vira `.v1.bak`. Esquema, prompt e `CLAUDE.md` atualizados juntos. |
| **F2** | Imagens e música | PNG/JPG como trecho com duração (ex.: o logo por cima). Áudio só (MP3/WAV) em faixa própria. Formatos que o JavaFX não toca (MKV, WebM, HEVC) ganham uma cópia de prévia gerada pelo ffmpeg. |
| **F3** | Prévia com várias faixas | Vídeo da faixa principal + imagens por cima + legendas; várias músicas tocando juntas no tempo certo; mudo, solo e volume por faixa; o corte suave continua valendo. |
| **F4** ✅ | Exportar com várias faixas (feito no M3) | ffmpeg com sobreposição de imagem, mistura de áudios e tamanho/fps do projeto (vertical 9:16 incluso). Testes comparando prévia × MP4 em cada faixa. |
| **F5** | Tempo em quadros | Timecode `00:00:00:00` (horas:min:seg:quadro) na tela; cortes encaixam no quadro. No arquivo continua ms. |

### D: design seguindo a referência

| Código | Etapa | Detalhes |
| --- | --- | --- |
| **D1** | Estrutura da janela | Menu Arquivo / Editar / Exibir. Nome do projeto + "salvo" no topo. Exportar no canto. 4 áreas com divisores que lembram o tamanho. Mantém o tema escuro/claro e as 4 cores. |
| **D2** | Biblioteca de mídia | Botão Importar (copia o arquivo para `midia/`; o original fica onde está). Grade com miniatura e duração. Filtros Todas / Vídeo / Áudio / Imagens. Arrastar para a timeline. Abas Mídia e Texto primeiro; Áudio, Transições e Efeitos entram quando existirem. |
| **D3** | Prévia | Cabeçalho com tamanho e fps. Timecode. Botões início, quadro anterior, tocar, próximo quadro e fim. Qualidade inteira/metade. Tela cheia. Vídeo vertical bem enquadrado. |
| **D4** | Painel Detalhes | Sem seleção: projeto (nome, pasta), timeline (quadro, fps, duração) e contagens. Com um trecho ou legenda selecionado: as propriedades editáveis dele. Substitui as abas da direita; JSON e Mudanças vão para um painel embaixo, aberto pelo menu Exibir. |
| **D5** | Timeline profissional | Várias faixas com cabeçalho (cadeado, olho, mudo, ⋯). Trechos coloridos por tipo (vídeo, imagem, áudio, texto), com miniaturas e forma de onda. Régua em timecode. Zoom (+/−, Ctrl+roda), rolagem e "ajustar à tela". |
| **D6** | Ferramentas da timeline | Feito: dividir (S), aparar arrastando a borda, mover arrastando (inclusive entre faixas), ímã, desfazer e refazer. Falta: seleção múltipla, mover vídeo e seus áudios separados juntos (grupo) e buracos na faixa principal (hoje ela é sempre encostada). |
| **D7** | Medidor de som | Medidor L/R ao lado da timeline e volume por faixa. |
| **D8** | Atalhos | Tela de atalhos, dicas em todos os botões e teclas iguais às dos editores comuns (Espaço, J/K/L, S, Delete). |

### R: revisão do que a IA fez

| Código | Etapa | Detalhes |
| --- | --- | --- |
| **R1** | Modo revisão | Quando o Claude ou o GPT mudam o projeto, a timeline destaca o que mudou (trecho novo, corte movido, legenda editada) e a prévia pula para cada mudança. |
| **R2** | Aceitar ou recusar | Aceitar ou desfazer cada mudança da IA separadamente, sem perder os seus ajustes. |
| **R3** | Prompt v2 e `CLAUDE.md` v2 | Instruções para as IAs usarem faixas, imagens e música; exemplos novos; o `validar` mostra a tabela por faixa. |

### Q: processos de qualidade

| Código | Etapa | Detalhes |
| --- | --- | --- |
| **Q1** | Rascunho automático | Salva um rascunho a cada poucos segundos em `.newz-cache/`. Se o editor fechar de repente, oferece recuperar. |
| **Q2** | Cópias leves para a prévia | Vídeos pesados (4K, 60 fps, longos) ganham uma cópia menor só para a prévia, gerada em segundo plano. O MP4 final sempre usa o original. |
| **Q3** | Medir desempenho | Tempo para abrir, pular no corte e exportar, guardado a cada entrega para ver se melhorou ou piorou. |
| **Q4** | Versão executável | `NewzEditor.exe` com instalador (jpackage). Abre `.newz.json` com dois cliques e confere se o ffmpeg está instalado. |
| **Q5** | Registro de erros | Arquivo de log e mensagem clara quando algo falha; "Copiar relatório" para você me mandar. |
| **Q6** | Projeto de teste maior | Exemplo com vídeo vertical, várias faixas, imagem por cima e música, usado no autoteste de todas as etapas. |

### Depois do bloco

| Código | Entrega |
| --- | --- |
| **2B** | Teste cruzado: uma IA monta, você ajusta uma legenda, a outra IA muda só o 2º corte; comparar prévia × MP4 (já com o formato v2) |
| **3A** | Linux e macOS: caminhos, ffmpeg e fontes por sistema; mesma pasta de projeto nos três sistemas |
| **IDEIA** | Janela montável (ideia do usuário em 15/12/2026, ainda sem decidir): poder mover e redimensionar as partes do editor como quiser, por exemplo deixar a timeline bem maior e tirar a prévia de cima para outro lugar. Combinar antes como vai ser. |

### Ordem sugerida

| Passo | Etapas | Por quê |
| --- | --- | --- |
| 1 ✓ | **F1** + **D1** (+ atalhos da **D8**) | Base: formato com faixas e a janela em 4 áreas |
| 2 ✓ | **D5** + **F3** (+ teclas configuráveis) | Timeline de várias faixas e a prévia que toca todas |
| 3 | **D2** + **F2** | Importar, miniaturas, imagens e música |
| 4 | **D6** + **D4** | Ferramentas de edição e painel Detalhes |
| 5 | **F4** + **Q6** | MP4 com várias faixas, testado no projeto maior |
| 6 | **R1** + **R2** + **R3** | Revisar o que a IA mudou, o objetivo principal do app |
| 7 | **D3** + **F5** + **D7** | Acabamento da prévia, timecode e medidor (os atalhos da D8 já entraram no passo 1) |
| 8 | **Q1** + **Q2** + **Q5** + **Q3** | Segurança e velocidade |
| 9 | **Q4** | Executável |
| 10 | **2B**, depois **3A** | Prova final com as duas IAs e nos outros sistemas |

### No jeito do Clipchamp (a partir dos prints de 05/12/2026)

Já entrou: barra de cima integrada à janela (sem a faixa branca do Windows), faixas com altura ajustável, cores suaves, miniaturas nítidas, tocar/pausar no meio da linha da timeline com voltar e avançar 5 s.
**C1: começou** com o ícone **Áudio** (volume 0 a 200 % e mudo, com desfazer). Os outros ícones entram com C2 a C5.
Também entrou (além do Clipchamp): **pastas vinculadas** para todos os projetos e para o Claude; prévia de qualquer formato (cópia leve no cache); volume no MP4.

| Código | Entrega | Como no Clipchamp | Precisa de formato novo? |
| --- | --- | --- | --- |
| **C1** | Painel da direita por trecho | Ícones à direita: Áudio, Fade, Filtros, Efeitos, Ajustar cores, Velocidade; o painel mostra só o escolhido | não (só a tela) |
| **C2** | Fade in / fade out do trecho | Dois controles deslizantes em segundos | sim (`fadeInMs`, `fadeOutMs`) |
| **C3** | Velocidade | 0,1× a 16×, com marcas 1×, 2×, 4× | sim (`speed`) |
| **C4** ✅ | Ajustar cores (pronto em 06/12/2026) | Ícone **Cores**: exposição, contraste, saturação, temperatura, transparência e Redefinir; a prévia usa a mesma conta do MP4 (`ColorMath`) | v4 (`color`) |
| **C12** ✅ | Faixas livres (pronto em 06/12/2026) | Faixas sem tipo nem nome ("Faixa 1", "Faixa 2"…): vídeo, imagem, som e texto em qualquer faixa extra; faixa embaixo da principal só toca o som. "+ Faixa": nova em cima ou embaixo. Projetos v1 a v3 abrem já arrumados | v4 (`"kind": "any"`) |
| extra ✅ | Biblioteca com abas (06/12/2026) | Abas Mídias | Pastas | Modelos, Pesquisar em cima; tamanhos dos painéis só mudam quando você arrasta | não |
| extra ✅ | Faixas de texto e som mais baixas (07/12/2026) | Faixa só de texto ou de som com 55 % da altura da de vídeo; botões no meio | não |
| extra ✅ | Faixa nova entre faixas como linha fina (07/12/2026) | Ao arrastar, a faixa nova entre duas faixas aparece como linha no vão, sem tapar os itens | não |
| extra ✅ | Importar só põe na biblioteca (07/12/2026) | Vídeo e áudios separados ficam na biblioteca; o usuário arrasta para a timeline | não |
| extra ✅ | Onda do vídeo cresce com a faixa (07/12/2026) | A forma de onda embaixo das miniaturas acompanha a altura da faixa | não |
| extra ✅ | Renomear e excluir projeto (08/12/2026) | Botão ••• nos cartões do menu inicial: renomear (nome e pasta) e excluir (vai para a Lixeira) | não |
| **C5** | Filtros prontos | Lista com miniatura de cada filtro aplicada ao trecho | sim (`filter`) |
| **C6** | Transições entre trechos | Arrastar uma transição entre dois trechos (fade cruzado, escurecer, apagamento) | sim (`transition`) |
| **C7** | Texto com estilos | Textos prontos (título, caixa, contorno) como trechos de texto numa faixa | sim (faixa de texto) |
| **C8** | Tamanho do vídeo | 16:9, 9:16, 1:1, 4:5; cortar e girar o trecho na prévia | sim (`output`, `crop`, `rotate`) |
| **C9** ✅ | Linhas "+ Adicionar texto" e "+ Adicionar áudio" na timeline (pronto em 06/12/2026) | Linhas tracejadas: a de texto (acima dos vídeos) cria um texto no cursor; a de áudio (embaixo) abre a janela no filtro Áudio | não |
| **C11** ✅ | Exportar com qualidade (pronto em 06/12/2026) | Janela "Exportar vídeo": Original, 1080p, 720p, 480p ou Somente áudio (.m4a); a escolha fica guardada | não |
| **C10** | Desanexar áudio | Botão no painel Áudio (já temos "separar áudios" ao importar) | não |

Fora por agora: biblioteca de conteúdo e modelos (precisam de um acervo de mídias), aumentar resolução com IA e legendas automáticas (precisam de um serviço).
Cada item com formato novo vai junto para o esquema, `docs/FORMATO.md`, o pedido para a IA, a prévia e o MP4.

### Modelos salvos e texto animado (pedido de 05/12/2026)

Salvar itens escolhidos (imagem, texto animado, vídeo, música) como **modelo** e pôr em qualquer projeto como **um bloco só**, que abre com clique duplo para editar. Decidido com o usuário: salva os itens escolhidos; entra como bloco; o texto animado vem junto.

| Código | Entrega | O que faz | Formato |
| --- | --- | --- | --- |
| **M1** ✅ | Formato v3 (pronto em 05/12/2026) | Faixa de texto (`kind: "text"`): trecho com `text` (conteúdo, fonte, tamanho, cor, posição, caixa) e animação de entrada/saída (`fade`, `deslizar`, `digitar`, `zoom`, `pop`). `groups` na raiz e `groupId` nos trechos das faixas extras. Esquema, FORMATO, pedido para a IA, `ProjectFile`, `ProjectValidator`, testes; v2 continua abrindo | v3 |
| **M2** ✅ | Texto na prévia e na timeline (pronto em 05/12/2026) | Camada de texto por cima do vídeo, animada pelo relógio da prévia; ícone Texto cria um texto no cursor; painel Texto (conteúdo, estilo, animação) | — |
| **M3** ✅ | MP4 com várias faixas (= **F4**) + texto (pronto em 06/12/2026) | Vídeo/imagem por cima, mistura das músicas e o texto animado no MP4. O texto é desenhado pelo próprio editor quadro a quadro (igual à prévia) e sobreposto pelo ffmpeg | — |
| **M4** ✅ | Blocos na timeline (pronto em 06/12/2026) | Escolher vários itens (Ctrl+clique / arrastar uma caixa), agrupar e desagrupar; o bloco move junto; clique duplo entra no bloco para editar por dentro | — |
| **M5** ✅ | Modelos (pronto em 06/12/2026) | "Salvar como modelo": pasta global `modelos/<nome>/` (mídias copiadas + `modelo.newz.json`), seção MODELOS na biblioteca, clique duplo põe o bloco no cursor (ou arrastar para a timeline); o Claude também lê e usa (`docs/FORMATO.md`, "Modelos") | — |
| **M6** ✅ | Marcadores (pronto em 08/12/2026) | Bandeirinhas numeradas na régua com um pedido para o Claude (tecla B, painel Marcadores); o Claude lê os pendentes, faz, marca `done` e responde em `reply` | v5 |
| **M7** ✅ | Velocidade do trecho (pronto em 08/12/2026) | `speed` de 0,25× a 4× em vídeo e som: painel Velocidade, prévia com `setRate`, MP4 com `setpts`/`atempo`, legendas e áudio separado acompanham | v6 |
| **M8** ✅ | Ver o Claude editando ao vivo (pronto em 08/12/2026) | Ao recarregar, o que mudou pisca na timeline, a agulha vai até lá e a prévia mostra "Claude mudou" / "Claude está editando"; desliga em Configurações | — |
| **M9** ✅ | Timeline exata com zoom e aviso curto (pronto em 08/12/2026) | Miniaturas com o quadro exato do instante quando há zoom (vídeo longo); aviso de mudança externa mostra só o começo da lista | — |
| **M10** ✅ | Exportação rápida (pronto em 08/12/2026) | Placa de vídeo NVIDIA com reserva no x264, blocos para projetos com muitos cortes, teste rápido 720p30, vigia do ffmpeg e conferência de espaço | — |
| **M11** ✅ | Fade do som (pronto em 08/12/2026) | Formato v7 com fadeInMs/fadeOutMs; réguas no painel Áudio, rampa na timeline, prévia e MP4 iguais | — |
| **M12** ✅ | Aba Fade e biblioteca por tipo (pronto em 09/12/2026) | Fade de entrada e saída em qualquer item (imagem e som, prévia e MP4); Música e Por cima filtram a biblioteca, com ouvir antes de pôr | — |
| **M13** ✅ | Posição e tamanho na tela (pronto em 09/12/2026) | Formato v8 com transform; alças na prévia (mover, tamanho, girar), painel Posição (girar 90°, espelhar, de cabeça para baixo), MP4 igual | — |
| **M14** ✅ | Prévia inteira, som nivelado, pasta dos exportados e perspectiva (pronto em 09/12/2026) | Botão Prévia com pedaços em segundo plano e cache; nivelar −16 LUFS; pasta configurável com aviso de espaço; formato v9 com transform.corners | — |
| **M15** ✅ | Desempenho para PC fraco e forte (pronto em 09/12/2026) | `io/PerfProfile` (Automático/Leve/Normal/Máximo nas Configurações); agulha da timeline numa camada própria; checagem de arquivos guardada; JSON só com a aba aberta; lista de mídia sem piscar; Prévia em 540/720/1080p, 1 ou 2 pedaços ao mesmo tempo, ganho estável e erro do player refeito sozinho | — |
| **M16** ✅ | Prévia na janela, filtros e programa .exe (pronto em 14/12/2026) | Volume acima de 100 %; miniaturas 18× mais rápidas; Prévia do vídeo inteiro dentro do editor; Claude → IA; formato v10 (filtros e marcadores pessoais); logo nova; `gradlew instalador` + `instalador/instalar.ps1` | Animador e gravador de tela: projetos separados |
| **M17** ✅ | Áudio junto e texto colorido (pronto em 15/12/2026) | Áudio separado e vídeo agem como um só (liga também pela duração; apagar ou dividir um faz o mesmo no outro); sem aviso de caminho completo; formato v11: texto colorido (`text.colorCycle`: arco-íris ou 2–3 cores, velocidade, por letra) | Janela montável (ideia) |
| **M18** ✅ | Prévia lisa e áudio sob controle (pronto em 15/12/2026) | Cópia leve da prévia para vídeo acima de 720p (a imagem não congela mais); Ctrl+Z na caixa de texto; dublagem não anda junto; Shift+clique; volume de vários; barra de rolar as faixas; desvincular áudio e vídeo (formato v12); Apagar tudo neste pedaço; corte de texto mantém o texto | — |

Ordem: M1 → M2 → M3 → M4 → M5. Os blocos só valem nas faixas extras (a faixa principal continua magnética).

## Prévia nova (motor próprio, ideia do Concat) — etapa A (som) pronta em 16/12/2026; etapa B (imagem pelo ffmpeg na principal) pronta em 17/12/2026; em 21/12/2026: copiar/colar/duplicar, recorte (v13) e "Desfocar uma parte", cores redesenhando a prévia nova; em 22/12/2026: vídeos por cima no mesmo leitor

Por que: a prévia usa um player do JavaFX por mídia (2 por vídeo), cada um com o seu relógio e o seu som. As faixas extras
correm atrás do relógio da principal com `seek` quando passam de 250 ms (`LayerPlayer.DRIFT_MS`), até uma vez a cada 0,7 s:
é o "roll back" (imagem e som voltando para trás). O `seek` do JavaFX também segura a janela (visto em `travadas.log`).

Como o Concat faz (github.com/jub0t/Concat, AGPL: só as ideias, nenhum código):
1. **Um relógio só, o do som.** Cada trecho de som é decodificado uma vez para PCM cru no cache (arquivo mapeado na memória),
   já com velocidade e filtros; uma única saída de som soma tudo amostra por amostra (volume e fade na hora da soma). O relógio
   da prévia é o contador de amostras da placa de som; a imagem segue ele.
2. **Imagem decodificada por nós, à frente da agulha.** Um "leitor" por arquivo (FFmpeg) e threads que decodificam os próximos
   quadros antes da agulha chegar; o arquivo do próximo corte é aberto 1 s antes. Quadro atrasado é pulado, o som nunca espera.
3. **Proxy "intra" de todo vídeo** (já feito aqui: `-p3`).
4. **Quadro = plano + desenho**: o que aparece em cada instante é calculado sem tocar em pixels, e depois desenhado.

No NewzEditor (Java):
- Etapa A — som: `AudioEngine` (ffmpeg → PCM s16 48 kHz em `.newz-cache/pcm/`, `FileChannel.map`, mistura numa
  `SourceDataLine`, relógio = `getLongFramePosition`). Tira os players de som do JavaFX. Fim do "roll back" do som.
- Etapa B — imagem: `FrameEngine` (JavaCV/FFmpeg dentro do programa, ou ffmpeg em processo lendo quadros crus), quadros
  da cópia intra no tamanho da prévia, decodificados à frente; um `ImageView` por camada no lugar do `MediaView`, com os
  efeitos de hoje (cores, posição, cantos, fade). Parado: 1 quadro na hora (newest wins).
- Etapa C — tirar `PreviewPlayer`/`LayerPlayer` antigos, autoteste novo de "quadros no tempo" (como o `playback_feel`).

## Caça de bugs e design novo (pedido de 21/12/2026, nesta ordem)

1. **Bugs** (feito em 21/12/2026, ver `testes/RESULTADOS.md` (42)): MP4 com a imagem atrasando a cada corte (régua de
   quadros + som do tamanho da imagem), janela parada esperando o disco (`io/FileExists`), aviso único de mídias sumidas,
   pastas vinculadas listando por fora, fase `fimdetrecho`. Falta: os bugs da timeline que o usuário ainda vai detalhar.
2. **Design novo único** (feito em 21/12/2026, `testes/RESULTADOS.md` (43)): botões, réguas, caixas e listas num visual só,
   sem degradê, com as cores do site da EMGN (roxo #7F47FF, fundo #121212, cantos de 8 px). O de antes está em
   Configurações > Aparência > Visual > Clássico.
3. **Pedidos de 21/12/2026** (feitos, (43)): desfocar uma parte acompanha o mouse, tirar mídia da biblioteca, prévia de onde o
   item vai cair, tela cheia direta no lugar do botão Prévia, visor nítido, autoteste em partes, memória menor, nome e
   logo no Windows.
4. **Lista de bugs do teste com um vídeo de 17 min** (feita em 21/12/2026, (44)): prévia acompanha o som, `.jfif`, texto
   comprido, fonte que falta, GIF repetindo, emoji colorido, avisos do `validar`, janela sem parar ao importar e exportação
   em pedaços prontos (16:51 → 5:31).
5. **Vídeos por cima no leitor novo e pesquisa grande nos editores abertos** (feito em 22/12/2026, (45)): mesmo leitor da
   principal, quadros 8x mais rápidos do ffmpeg para o editor, fundo transparente, celular em pé, quadros variáveis,
   recuperação do que não foi salvo e 5 defeitos da timeline achados com edições ao acaso. No mesmo dia, a pedido do
   usuário, a prévia feita em pedaços saiu de vez: "Ver em tela cheia" é o próprio visor ocupando a tela.
6. **Imagem com defeito derrubava a exportação** (feito em 22/12/2026, (46)): avisos do `ffprobe` separados da resposta, `validar` e
   exportação dizem qual mídia não pode ser lida, e a prévia mostra WebP com nome de `.png`. Conferido, sem mudar: ao cortar a
   principal, memes, textos, sons soltos e marcadores ficam parados (só o "Apagar tudo neste pedaço" puxa tudo).
7. **Tema próprio e três pedidos** (feito em 22/12/2026, (47)): tema Película (fita de filme e claquete, claro e escuro) e botão Temas;
   se o usuário gostar, vira o principal e o Original sai. Marca "Editado, falta exportar" no menu inicial, janelas de arquivo na
   última pasta usada e agulha que rola a timeline na beirada. Guardado para depois: ligar com o NewzStudio (ele ainda está
   fazendo o programa).
8. Próximo: os bugs da timeline que o usuário ainda vai detalhar. Ideias da pesquisa, só quando ele pedir: fechar buraco ao
   apagar nas faixas extras, apagar à esquerda/direita da agulha, tocar mais rápido (J-K-L), animação por pontos, baixar a
   música sozinha quando há voz, importar legendas SRT. Anotado: som mono sai 3 dB mais baixo (igual na prévia e no MP4;
   nenhum som dos projetos de hoje é mono) e a prévia não desconta o atraso de fone Bluetooth.

8. **Visor nítido e pedidos de quem está editando** (feito em 22/12/2026, (48)): cópia da prévia "-p5" (quadro-chave a cada 15,
   sem os borrões), projeto reabre onde a agulha estava, música do PC abaixa no play (`ajudantes/SomDoPC.cs`), janela maximizada
   não esconde mais a barra de tarefas nem as notificações, e cantos arredondados na Película.
9. **Update de áudio e botão Selecionar** (feito em 22/12/2026, (50)): formato v14, volume em dB até +40 com os picos segurados, onze
   efeitos na voz iguais na prévia e no MP4, e o modo de escolher uma área arrastando (tecla A).
10. **Programa para baixar** (feito em 22/12/2026, (51)): `gradlew baixavel` gera o .zip com Java e ffmpeg dentro; no programa baixado
    tudo fica em `Vídeos\NewzEditor` (`io/AppFolder.java`). Lançamentos em https://github.com/DoutorAxolot27/NewzEditor/releases.
    Falta: assinatura digital e atualização automática.
11. **Instalador, computador fraco e tela pequena** (feito em 23/12/2026, (52)): `gradlew instalavel` gera o `-setup.exe` (Inno Setup);
    o play espera o vídeo abrir e o trabalho de fundo tem prioridade baixa; a janela cabe a partir de 900x520; nome do arquivo nos
    trechos, contorno na biblioteca e cartão para ver ou ouvir antes de pôr.
12. **Valores diferentes, voltar só um ajuste, timeline além do fim e distorcer na foto** (feito em 23/12/2026, (53)): ≠ nas réguas
    quando os itens escolhidos têm valores diferentes, ↺ em cada régua, a timeline rola até o fim do vídeo ficar no meio, e a
    foto achata ou estica puxando os lados dela na prévia.
    Junto: a janela de exportar voltou a dar para ler no tema escuro, e a exportação grava **um arquivo só** na pasta de saída
    (os pedaços passam pela memória). O usuário só quer pedaço ou som separado se pedir; o som sozinho é o "Só o áudio".
13. **Anotado, para fazer quando o usuário pedir:**
    - **Roda de cores, curvas e LUT (.cube)** (item 8 da lista de 25/12/2026, "só se quiser ir mais longe"): também brancos e
      pretos e granulado. O resto das "cores mais completas" foi feito na entrega 14. Muda o formato do projeto (versão nova) e
      precisa sair igual na prévia (`ui/ColorPixels.java`) e no MP4 (`Exporter`). Régua nova entra no `ui/ColorPanel.java` com
      `row(...)`: o ≠ e o ↺ já vêm juntos.
    - **Tradução** (ideia do usuário em 23/12/2026): a tela já tem português, inglês e espanhol. Falta decidir se é traduzir a
      legenda do vídeo; antes disso o editor precisaria escrever a legenda sozinho a partir da fala.
    - **Escolher o disco de cada coisa** (pedido em 24/12/2026; FEITO em 28/12, item 15, 1.2). Exemplo dele: não encher o C,
      arquivos no disco Z e vídeos exportados no G.
      - Já existe: Configurações > Pasta dos vídeos exportados (`Exporter.PREF_FOLDER`); o instalador deixa escolher a pasta do
        programa; ao importar, "Usar de onde está" não copia a mídia.
      - Falta na tela: escolher a pasta dos projetos. O código já lê a preferência `pastaProjetos` (`EditorApp.projectsFolder`),
        mas nenhum botão grava nela. Mídias copiadas e temporários (`.newz-cache`) ficam dentro de cada projeto e vão junto.
      - Falta também: modelos, pastas vinculadas e diários, que ficam sempre em `AppFolder.dir()` (no programa baixado,
        `Vídeos/NewzEditor`, quase sempre no C).
      - Ideia de tela: um grupo "Onde ficam os arquivos" nas Configurações, com Projetos, Modelos e Vídeos exportados, cada um com
        "Escolher pasta…", "Padrão" e o espaço livre do disco.
      - Cuidados: perguntar antes de levar os projetos que já existem (copiar, conferir e só então tirar do lugar antigo); disco
        desligado avisa e não cria pasta vazia no lugar; os recentes e os caminhos completos das mídias continuam abrindo;
        conferir se o texto de ajuda da pasta de exportados ainda diz o lugar certo dos arquivos de trabalho.

14. **Lista de melhorias depois de editar um vídeo de verdade** (pedida em 25/12/2026, feita no mesmo dia, (54), formato v15):
    - Cores: cor do vídeo todo (a do trecho vence), copiar e colar só a cor, cores salvas com nome (`cores-salvas.json`), vibração,
      sombras, realces, nitidez, vinheta, matiz e "Ver sem a cor".
    - Zoom no trecho (painel Zoom, tecla Z), preso ao arquivo original: acompanha o corte. Emenda de itens por cima sem piscar.
    - A música abaixa sozinha quando alguém fala.
    - Exportar só um pedaço, teste fora da pasta dos vídeos prontos, uma exportação de cada vez e aviso de falta de memória.

15. **Lista de 28/12/2026 (etapas 1 e 2 FEITAS em 28/12, (56) e (57); publicadas na 0.5.0 em 29/12, (58); etapas 3 e 4 FEITAS em 29/12, (59) e (60), e etapas 5 e 6 em 30/12, (61) e (62), ainda não publicadas: lista completa).** Pedidos do usuário editando na 0.4.0. Ele pediu para anotar e
    organizar primeiro. "Causa" = visto no código ou nos diários; "a conferir" = palpite, reproduzir antes de mexer.

    **Etapa 1 — Disco cheio e travadas (é o que impede de trabalhar): FEITA**
    - [x] **1.1 O editor enche o disco.** Medido em 28/12: 34 GB na pasta de projetos, 28 GB são arquivos de trabalho que o editor
      refaz sozinho: cópias leves da prévia 19,2 GB (`.newz-cache/previa`) e som pronto 8,7 GB (`.newz-cache/pcm`, sem compressão:
      uns 11,5 MB por minuto de cada som; um vídeo de 80 min com 2 áudios passa de 1,8 GB). Fazer: limpeza sozinha (projeto já
      exportado ou parado há dias, com um limite total), botão "Liberar espaço" nas Configurações mostrando quantos GB, e som
      menor. Nunca apagar `recuperar-*` (o que não foi salvo).
      Em 28/12, com o ok dele, `previa` e `pcm` foram esvaziadas à mão (27,9 GB). Isso não resolve: cada projeto aberto refaz as
      cópias dele e o disco volta a encher até esta parte ficar pronta.
      Feito: limpeza sozinha (exportado e parado há 2 dias, qualquer um parado há 14, e o limite, 10 GB de fábrica), botão "Liberar
      espaço" e som pronto comprimido sem perda (`io/WorkFiles.java`, `io/PackedSound.java`).
    - [x] **1.2 Escolher o disco de cada coisa:** é o pedido do item 13, que agora ficou urgente. Os arquivos de trabalho também
      precisam poder ficar em outro disco.
      Em 28/12 ele disse que queria mudar tudo para o disco Z. Sem os arquivos de trabalho, a pasta de projetos tem 5,4 GB.
      Feito: grupo "Onde ficam os arquivos" nas Configurações. Quem leva os projetos para o Z é ele, por lá. O lugar de cada coisa
      fica também em `onde-ficam.json`, na raiz do editor, para a IA achar os projetos.
    - [x] **1.3 Aviso de disco cheio.** Apareceram "No space left on device" (texto do ffmpeg, ao separar os áudios, uma janela por
      vídeo) e "Espaço insuficiente no disco" (ao salvar). Fazer: conferir o espaço antes, um aviso só, em português, com o disco,
      quanto falta e o botão "Liberar espaço". Salvar o projeto tem que ter prioridade sobre os arquivos de trabalho.
    - [x] **1.4 Janela parada 15 s** (`travadas.log`, 27/12 às 17:03). Causa: `Recovery.generation()` divide a mesma trava com
      `Recovery.write`, que grava no disco; com o disco lento ou cheio, a janela espera (`EditorApp.guardSoon`). Usar um número
      atômico, sem trava. É uma parte das "travadinhas"; olhar as outras do diário.
      Feito; a outra do diário era o menu inicial lendo a lista de projetos (1,4 s ao abrir), que agora é lida fora da janela.
    - [x] **1.5 Vídeo de 80 min sem onda e sem miniaturas, e miniatura que falta com muitos arquivos.** Causa provável, o disco cheio:
      em `MediaCache.loadWave` a onda já pronta é jogada fora se não der para gravar, e `loadThumbs` guarda lista vazia. A falha
      nunca é tentada de novo até reabrir. Fazer: usar o que ficou pronto mesmo sem gravar, tentar de novo, mostrar "preparando".
      Provar com um vídeo de 80 min de verdade (gerado), com e sem espaço no disco.
    - [x] **1.6 "Não consegui mandar para a Lixeira… feche programas que estejam usando".** Quem segura é o próprio editor. Causa: o som
      pronto fica mapeado na memória (`AudioEngine`, `ch.map`), e no Windows isso prende o arquivo; `showHome` não solta o som nem os
      leitores da prévia. Fazer: soltar tudo ao voltar ao início (som, `FrameReader`, ffmpeg de fundo) e só então mandar.

    **Etapa 2 — Cortar, arrastar e inserir na timeline: FEITA**
    - [x] **2.1 Cortar só o escolhido.** Com algo selecionado, a tesoura (S) corta só a seleção e o que está vinculado a ela (vídeo e o
      áudio dele), nada mais. Sem seleção, corta tudo, como hoje. Causa: `splitAtCursor` chama `split(null)` e ignora a seleção; só o
      Alt+S olha para ela. Vale para vários itens escolhidos.
      Feito. Escolhido fora da agulha: não corta nada e avisa. Esc tira a escolha (contorno grosso = escolhido; tracejado = só no painel).
    - [x] **2.2 A timeline volta sozinha para a agulha.** Com a agulha parada, ele quer andar por qualquer lugar da timeline sem a tela
      pular. Causa: `TimelineView.setPosition` puxa a tela até a agulha sempre que ela está fora da vista, mesmo com o vídeo parado
      (o comentário diz "tocando", mas o código não confere). A conferir: se é este o "acaba bugando e o vídeo volta".
      Feito. A tela pulava também a cada edição e quando a cópia leve ficava pronta. Agora só acompanha tocando ou quando ele move a agulha.
    - [x] **2.3 Mover entre camadas sem criar camada nova no caminho.** Ele tentou pôr uma música no lugar e ela ficava indo para cima e
      para baixo. Causa: em `ClipEdit` (MOVE), cair em cima de outro item cria uma faixa nova já durante o arrasto. Fazer: marcar a
      camada debaixo do mouse e deixar escolher; se estiver ocupada, encaixar no espaço livre mais perto dela; camada nova só se soltar
      fora das que existem.
      Feito. Encaixa até 120 pixels ao lado; mais longe que isso, fica vermelho e não vai.
    - [x] **2.4 Inserir na principal empurra o que vem depois.** Vídeo posto na principal: tudo depois dele anda junto, nas camadas de
      cima e de baixo (músicas, textos, efeitos, legendas, marcadores). Item posto em outra camada (um título, por exemplo) não
      empurra nada. Hoje só andam a principal, as legendas dela e o áudio vinculado. Perguntar: apagar da principal também deve puxar
      tudo? (hoje isso é o Shift+Delete). Item que atravessa o ponto da inserção: decidir se fica ou se divide.
      Decidido com ele em 28/12: o que atravessa fica inteiro; apagar da principal também puxa tudo (o que estava em cima do trecho
      não é apagado). Trocar a ordem, aparar a borda e mudar a velocidade continuam mexendo só na principal.
    - [x] **2.5 Som ou vídeo que passa do fim do arquivo: cortar sozinho.** Hoje dá "ERRO … sourceOutMs (162158) passa da duração da
      mídia (133759)" e o item fica vermelho. Fazer: ao abrir, trocar de mídia ou recarregar, encurtar até onde o arquivo vai e avisar.
      Feito. O que está inteiro depois do fim do arquivo continua com o erro: não há o que mostrar.

    **Etapa 3 — Tamanho e zoom da timeline: FEITA**
    - [x] **3.1 Ctrl+rodinha afasta mais que "tudo na tela".** O vídeo pode ficar menor que a largura da timeline. Causa: `zoomAt` não
      deixa passar de `fitPx()`.
      Feito. Afasta até o vídeo ter um décimo da largura; passando por "tudo na tela", para nele uma volta da roda. Vale para a roda,
      os botões e as teclas.
    - [x] **3.2 A área da timeline cresce e não volta.** Causa: `rowScaleChanged` sobe a divisória quando as faixas crescem e nunca
      desce; `applyDividers` mexe de novo quando a janela muda de tamanho. Fazer: o tamanho que ele escolheu manda; se crescer
      sozinha, volta sozinha.
      Feito. Havia mais duas causas: o tamanho escolhido na divisória não era guardado (a divisória das laterais, que fica por fora,
      atendia no lugar dela), e o JavaFX repartia a altura do jeito dele quando a janela mudava (`ui/SteadySplit.java`).
    - [x] **3.3 Lugar de puxar muito fino.** A divisória entre a prévia e a timeline (e as dos lados) precisa de uma área maior para
      pegar, uns 10 a 12 px, com o cursor certo e uma marquinha, nos três temas.
      Feito: 12 px. A da timeline tinha 0 px de espessura (as laterais, 6).

    **Etapa 4 — Biblioteca: FEITA**
    - [x] **4.1 Escolher vários arquivos e arrastar todos de uma vez** para a timeline (Ctrl, Shift e Ctrl+A), entrando um depois do
      outro na ordem da lista. Hoje a lista só escolhe um. Vale para Mídias e Pastas.
      Feito. Na principal entram os vídeos; som e imagem que vão junto começam no mesmo ponto, numa faixa cada. Em faixa extra, todos
      na mesma. Vários arquivos soltos direto do Windows entravam ao contrário; agora entram na ordem. Um Ctrl+Z tira todos.
    - [x] **4.2 Áudio separado não aparece na biblioteca,** só na timeline (foi uma das duas opções dele; a outra era apagar junto).
      Fazer as duas: esconder, e ao tirar o vídeo da biblioteca tirar também os áudios separados dele. Já existe `LinkedAudio.splitsOf`.
      Precisa de um jeito de pôr o áudio de volta se ele for apagado da timeline.
      Feito. A linha do vídeo diz "+ 1 áudio separado". Botão direito no vídeo (na biblioteca ou na timeline): "Pôr de volta o áudio
      separado". O áudio entra na timeline junto com o vídeo, embaixo dele.
    - [x] **4.3 Bagunça com muitos arquivos:** vídeos e áudios misturados fora da ordem (cada áudio entra quando fica pronto) e um vídeo
      cujo áudio nunca apareceu (a conferir: disco cheio). Ordem fixa, a da importação.
      Feito. Três causas achadas para o áudio que some: com "usar de onde está" ele não ia para a timeline com o vídeo; dois vídeos com o
      mesmo nome disputavam o mesmo áudio; e fechar o projeto no meio da separação perdia o que faltava (agora continua ao abrir). O disco
      cheio de 28/12 também impediu separações. Não dá para provar qual delas foi a do vídeo dele. Projeto antigo que ficou sem o áudio: botão direito no vídeo, "Separar os áudios do vídeo".

    **Etapa 5 — Desfoque de uma parte: FEITA**
    - [x] **5.1 Dá para esticar e encurtar o desfoque na timeline.** A conferir: `BlurRegion.follow` acaba com ele no fim do trecho que
      borra e pode desfazer o ajuste das bordas.
      Feito. Era isso mesmo: o desfoque não passava do corte, e puxar a borda não fazia nada. Num projeto dele havia 17 desfoques, um
      por corte, refeitos à mão. Agora ele continua por cima dos cortes, do tamanho que for puxado, e age como um item só: escolher,
      levar, mudar a janelinha, a força, o fade e apagar valem para ele inteiro. No arquivo é uma cópia por trecho (o formato não mudou).
    - [x] **5.2 Desfoque fácil de reconhecer na timeline:** azul, escrito "Desfoque", em vez da miniatura e do nome do vídeo.
      Feito, igual nos três temas. Faixa só de desfoque fica baixa, como a de texto.

    **Etapa 6 — Velocidade até 100x: FEITA (formato v16)**
    - [x] **6.1 Até 100×** (era 4×), com botões 5×, 10×, 20×, 50× e 100×. De 0,25× a 4× a régua continua a mesma e ocupa dois terços
      dela; de 4× a 100× fica no último terço.
    - [x] **6.2 Trecho curto não some.** 3 s a 100× durariam menos de um quadro: o trecho vai até onde ainda dura 0,1 s, e o editor avisa.
    - [x] **6.3 Som até 10×;** acima disso o trecho fica mudo na prévia e no MP4, com aviso nos painéis e "sem som" na timeline.
    - [x] **6.4 Prévia sem atrasar.** Lendo todos os quadros, a cópia leve não passa de uns 35× e o original de uns 9×. A partir de 15×
      (8× no modo Leve) só os quadros-chave são lidos.
    - Fica assim: um trecho acelerado muito comprido demora para exportar, porque o original inteiro precisa ser lido (10 min de 1080p60
      a 100× = 71 s). Só com os quadros-chave seria rápido, mas a imagem do MP4 pularia (as gravações têm um a cada 4 s).

    **Ideia guardada (29/12/2026, fazer só quando ele pedir): abrir mais rápido e sem abrir dois.** Ele clicou, nada apareceu, achou
    estranho e abriu de novo. No diário daquele momento: programa aberto às 10:52:29 e a janela ainda montando às 10:53:03, uns 35 s,
    com o computador carregado (dois Minecraft de teste e um vídeo sendo gerado). Falta medir com o computador livre.
    - [ ] **Mostrar na hora do clique que está abrindo.** Hoje não aparece nada até a janela inteira ficar pronta (`EditorApp.start`).
    - [ ] **Abrir de novo traz a janela que já está aberta,** em vez de abrir outro editor. Hoje não há nenhuma trava para isso.
      Cuidado para não atrapalhar `validar`, `exportar`, o autoteste, nem o programa baixado junto com o do código.
    - [ ] **Tirar o que atrasa.** Visto em `travadas.log`: ler o CSS inteiro e carregar as classes dos .jar enquanto monta a tela toda do
      editor, mesmo quando só o menu inicial vai aparecer. O Java que vai no programa está sem o arquivo de classes prontas (CDS,
      `classes.jsa`). A conferir: quanto se ganha gerando esse arquivo e montando o editor só quando um projeto abre.

    **Depois da versão 1.0 (nesta ordem):** vídeo de apresentação; Mac e Linux; celular. Ele quer os ports junto com a 1.0 ou logo
    depois. Hoje presos ao Windows: `ajudantes/SomDoPC.cs`, `WindowChrome`, fontes e emoji do Windows, o instalador e o ffmpeg que vai junto.

    **Não é defeito:** "3 horas de vídeo" era 3 min 20 s (`3:20.316`); ele mesmo disse para ignorar.

## Decisões tomadas

- **Tempo em milissegundos inteiros** no arquivo. A tela pode mostrar quadros (F5).
- **Faixa principal magnética**: a ordem da lista é a ordem na timeline, como na v1. Isso continua fácil para as IAs.
- **Legenda presa ao trecho** (`clipId`), para acompanhar o corte.
- **Caminhos relativos com `/`**; mídias nunca são alteradas; importar copia para `midia/`.
- **Chaves do JSON em inglês**, documentação em português.
- **Design:** 4 áreas como na referência, tema escuro/claro com branco suave, cor de destaque à escolha, sem brilho nem degradê.

## Riscos conhecidos

- O JavaFX só toca bem MP4 com H.264 + AAC; o resto precisa de cópia de prévia (F2/Q2).
- Várias faixas no JavaFX: medido na F3 com o clipe de teste, a música fica a ~30–70 ms do vídeo (o player aprende a própria demora e compensa). Falta medir em vídeos longos; se piorar, a prévia passa a usar uma mistura gerada pelo ffmpeg.
- O JavaFX às vezes falha ao abrir um arquivo (ERROR_MEDIA_INVALID), mais quando o mesmo arquivo está aberto em vários players ao mesmo tempo. A prévia abre de novo sozinha (até 3 vezes).
- O volume do trecho vai até +40 dB (v14), igual na prévia e no MP4. Como o MP4 sai nivelado, ele só muda um trecho em relação aos outros.
- Imagem por cima já toca na prévia, mas importar imagens pela janela só chega na F2.
- Miniaturas e formas de onda de vídeos longos levam tempo: gerar em segundo plano e guardar em cache (D2/D5).
- O print interno do JavaFX fica desatualizado depois de uma janela modal. Os autotestes tiram os prints antes delas.
- O player do JavaFX às vezes pula sozinho para o fim do arquivo perto de um corte. A prévia agora confere o reserva antes do corte e compara o tempo com o relógio depois; o autoteste imita o defeito em toda rodada. Ver se acontece em vídeos reais (mais longos que o clipe de teste).
