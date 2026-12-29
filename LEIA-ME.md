# NewzEditor

Editor de vídeo da EMGN Studio / Gota Studio para **revisar edições feitas pelo Claude ou pelo GPT**. A IA escreve um projeto `.newz.json`; você abre, vê cada corte e legenda na timeline, ajusta e salva.

## Abrir o editor

No PowerShell, dentro desta pasta:

```powershell
.\gradlew.bat run
```

**Sem o gradlew (programa no computador):** gere uma vez com `.\gradlew.bat instalador` e depois rode `powershell -ExecutionPolicy Bypass -File instalador\instalar.ps1`. Aparece o atalho **NewzEditor** na Área de Trabalho e no Menu Iniciar (os projetos continuam nesta pasta).

Ele abre no **menu inicial**: seus projetos em cartões (com capa e duração), os usados por último primeiro. Um clique abre; a casinha no canto volta para o menu.

- **Novo projeto**: dá um nome e ele cria a pasta em `projetos\<nome>\` com `midia\` dentro.
- **Arraste um vídeo** para a janela: no menu, vira um projeto novo; dentro de um projeto, entra no corte mais perto do cursor (no começo, entre dois trechos ou no fim). Arrastar um `.newz.json` abre o projeto.
- **Vídeo de qualquer pasta ou disco**: o editor pergunta *Copiar para o projeto* (recomendado: a pasta fica completa e pode ir para outro PC) ou *Usar de onde está* (não ocupa espaço, mas só funciona neste PC). Dá para marcar "Lembrar minha escolha". O original nunca é alterado.
- **Abrir outro…** abre um projeto que está em qualquer lugar; ele passa a aparecer no menu. Botão direito num cartão: "Mostrar na pasta" ou "Tirar da lista de recentes".

O editor lembra o tamanho da janela, a aba, o divisor e o tema.

Outros comandos:

```powershell
.\gradlew.bat run --args="validar exemplos\corte-simples\projeto.newz.json"
```

```powershell
.\gradlew.bat run --args="exportar exemplos\corte-simples\projeto.newz.json"
```

```powershell
.\gradlew.bat run --args="autoteste exemplos\corte-simples\projeto.newz.json"
```

```powershell
.\gradlew.bat test
```

Precisa de: Java 17 e ffmpeg/ffprobe no PATH. Quem só quer usar baixa o instalador, com tudo dentro, em [Lançamentos](https://github.com/DoutorAxolot27/NewzEditor/releases/latest).

## Usando

A janela segue o jeito dos editores de vídeo do Windows (como o Clipchamp):

- **Barra de ícones à esquerda:** Mídia (mostra ou esconde a biblioteca), Música, Por cima, Texto (nova legenda) e Gravar (em breve).
- **Biblioteca** ao lado dela. Embaixo, **PASTAS**: o + vincula uma pasta (ex.: Músicas) que aparece em todos os projetos, com as subpastas. Clique duplo num arquivo põe no projeto sem copiar. A lista fica em `pastas-vinculadas.json`, e o Claude usa as mesmas pastas.
- No meio, a **prévia** em cima da **timeline**. Os controles de tocar ficam no meio da barra da timeline, com dividir e apagar à esquerda e faixa e zoom à direita.
- **Painel de detalhes** à direita, aberto pelos ícones Legendas, Áudio (do trecho escolhido) e Claude (com JSON e Mudanças em botões no topo), e o Config embaixo. Clicar no ícone que já está aberto esconde o painel. Mídia que a prévia não toca (MKV, WebM, MOV…) ganha sozinha uma cópia leve em `.newz-cache/previa/`; o original não muda.

**Tela pequena:** a janela cabe em qualquer tela. Se faltar espaço, os nomes dos ícones somem, os painéis rolam e as barras escondem primeiro o que também está nos menus.

Os divisores lembram o tamanho. Ctrl+1 e Ctrl+2 escondem ou mostram a biblioteca e os detalhes. O estilo padrão é o "Estúdio roxo"; os outros estão no botão da paleta.

| Onde | O que faz |
| --- | --- |
| Barra de cima | Casinha = menu inicial. Menus **Arquivo**, **Editar** e **Exibir** (cada item mostra a tecla). Disquete = salvar, setas = desfazer e refazer. No meio, o nome do projeto e "salvo" / "não salvo". Copiar = pedido para IA. Meio círculo = tema escuro/claro. Paleta = cor de destaque (Azul EMGN, Verde EMGN, Roxo APSO, Rosa APSO). Teclado = tela de atalhos (F1). |
| Biblioteca | Mídias do projeto, na ordem em que foram importadas, e se o arquivo foi encontrado. **Vários de uma vez:** Ctrl ou Shift escolhe vários e Ctrl+A, todos (também nas Pastas); arraste para a timeline e eles entram um depois do outro, na ordem da lista. **Ver ou ouvir antes de pôr:** clique na miniatura (ou no ▶, também nas Pastas): abre um cartão que toca o som com a onda, o vídeo, o GIF, ou mostra a imagem, com o botão **Pôr na timeline**. Espaço pausa, Esc fecha. O arquivo do item escolhido na timeline fica com um **contorno** na lista. **Importar** (Ctrl+I) traz um vídeo de qualquer pasta (MP3/WAV/M4A entram como música). **Música** e **Por cima** põem a mídia escolhida numa faixa extra, a partir do cursor. **Relocalizar** ou **Procurar automaticamente** quando a mídia mudou de pasta. **MODELOS**: blocos prontos guardados em `modelos`, os mesmos em todos os projetos. Escolha itens na timeline e clique em **+** (ou Editar › Salvar como modelo) para guardar; as mídias são copiadas para a pasta do modelo. Clique duplo põe o modelo no cursor, ou arraste para a timeline; ele entra como um bloco. Botão direito: apagar o modelo. |
| Prévia | Toca a montagem com áudio, pulando os trechos removidos, junto com as músicas e o vídeo por cima das outras faixas. A legenda aparece por cima de tudo. Botões: início, corte anterior, tocar, próximo corte. |
| Timeline | Uma linha por faixa: legendas, vídeos (a de cima cobre a de baixo) e áudios, com miniaturas e forma de onda. Cada item mostra o **nome do arquivo** (ou o texto escrito). O código para falar com a IA (c47) está no botão direito, em *Copiar o código para a IA*. No cabeçalho de cada faixa: olho (esconder), cadeado (travar), **M** (mudo) e **S** (solo, só na prévia). Botão direito no nome: volume, renomear, nova faixa, apagar faixa. Zoom: **−**, **+**, **Tudo** ou Ctrl+roda do mouse. **Altura das faixas**: régua ↕ ao lado do zoom, Alt+roda do mouse ou Shift+↑/↓ (a timeline cresce para caber; a divisória entre prévia e timeline também pode ser arrastada). Clique ou arraste no vazio ou na régua para mover o cursor. **Arraste um trecho** para qualquer lugar: na faixa principal ele entra na posição e o resto encosta; nas outras faixas fica no instante solto. Pode trocar de faixa (vídeo com vídeo, áudio com áudio), sair da principal ou entrar nela. Soltar em cima de outro trecho, na linha das legendas (vídeo) ou abaixo de tudo (áudio) **cria uma faixa nova sozinho**. **Puxe a borda** de um trecho ou legenda para cortar ou esticar (para encostado no vizinho). O arrasto gruda no cursor e nas bordas dos outros itens (segure Alt para não grudar); Ctrl+Z desfaz. **Da biblioteca para a timeline:** arraste uma mídia (ou um arquivo das pastas vinculadas) e solte onde quiser: em cima da faixa principal entra no corte mais perto (uma linha mostra onde); numa faixa de cima começa no ponto do mouse; se ali já tem algo, ou se soltar nas legendas, cria uma faixa nova. Enquanto arrasta, a timeline mostra onde vai cair, como no Clipchamp: na principal, uma linha roxa no corte; numa faixa, o contorno roxo do item; faixa nova, uma faixa roxa tracejada com "+". Sem faixa de áudio, aparece embaixo da principal a faixa tracejada **+ Adicionar áudio** (clique para escolher uma música, ou solte uma ali). Item novo muito curto (uma imagem de 5 s num vídeo longo, por exemplo) faz a timeline aproximar nele, para dar para pegar; item fininho continua fácil de pegar com o mouse. Imagem sempre entra com 5 s, por cima. O tamanho da biblioteca, dos detalhes e da timeline fica guardado (em pixels, mesmo com a janela maximizada), e cada projeto abre com o zoom que tinha. **Blocos:** **Selecionar** (botão da timeline ou tecla A): arraste para escolher uma área, mesmo começando em cima de um trecho; clique põe ou tira um item; Esc sai. Sem ele, Ctrl+clique escolhe vários itens e Shift+arrastar no vazio faz a caixa; Ctrl+G junta os itens das faixas de cima num bloco (andam juntos, cada um na sua faixa), clique duplo entra no bloco para mexer num item sozinho, Ctrl+Shift+G desfaz o bloco. Delete apaga todos os escolhidos. Clique num trecho ou legenda para editar. Item com erro fica vermelho. |
| Detalhes › Trechos (sem ícone; os botões estão na timeline) | Trechos de todas as faixas. Entrada/saída em ms do original, "Na timeline" (onde começa a música ou o vídeo por cima), volume em dB, cortar começo/fim no cursor, dividir no cursor, excluir, mudar a ordem. |
| Detalhes › Legendas | Trecho, início/fim (ms a partir do início do trecho), texto, nova legenda no cursor. |
| Detalhes › JSON | O mesmo JSON que a IA escreve. Dá para mexer e **Aplicar JSON**. |
| Detalhes › Mudanças | Histórico do que mudou, por você ou fora do editor. |

## Teclas de atalho

**F1** mostra todas na tela, e ali dá para **trocar qualquer tecla**: clique na tecla e aperte a nova (Esc cancela). Se outra ação usava essa tecla, ela fica sem. "↺ padrão" volta uma; "Voltar todas ao padrão" volta tudo. Menus e dicas dos botões mostram sempre a tecla atual. As teclas padrão:

| Tecla | Faz |
| --- | --- |
| Espaço | Tocar / pausar (L toca, K pausa, J volta 1 s) |
| ← → | 1 quadro para trás / para frente (com Shift, 1 segundo) |
| ↑ ↓ | Corte anterior / próximo corte |
| Home / End | Início / fim da montagem |
| S | Dividir no cursor: corta todas as faixas debaixo do cursor (vídeo, música, áudios separados). Faixa com cadeado fica inteira. |
| Alt+S | Dividir só o trecho escolhido |
| A | Selecionar: liga e desliga o modo de escolher uma área arrastando (Esc sai) |
| I / O | Cortar o começo / o fim do trecho no cursor |
| T | Nova legenda no cursor |
| Delete | Apagar o trecho ou a legenda que você escolheu (ou todos os itens escolhidos) |
| Ctrl+G / Ctrl+Shift+G | Juntar os itens escolhidos num bloco / desfazer o bloco |
| Editar › Salvar como modelo | Guarda os itens escolhidos (ou o bloco) como modelo, para usar em qualquer projeto (sem tecla; dá para pôr uma na tela F1) |
| Alt+↑ / Alt+↓ | Mover o trecho para antes / depois |
| Ctrl+Z / Ctrl+Y | Desfazer / refazer (Ctrl+Shift+Z também refaz) |
| Ctrl+S, Ctrl+E | Salvar, exportar MP4 |
| Ctrl+N, Ctrl+O, Ctrl+W | Novo projeto, abrir, fechar (voltar ao início) |
| Ctrl+I | Importar mídia |
| F5 | Recarregar do disco |
| (sem tecla) | Áudio separado junto com o vídeo: liga / desliga (também na tela F1) |
| = / − | Aproximar / afastar a timeline (Shift+Z: ver tudo) |
| Shift+↑ / Shift+↓ | Faixas mais altas / mais baixas |
| Ctrl+← / Ctrl+→ | Voltar / avançar 5 segundos |
| M / Shift+S | Mudo / solo na faixa escolhida na timeline |

Com o cursor numa caixa de texto, as teclas sem Ctrl escrevem normalmente; só os atalhos com Ctrl (e F1, F5) funcionam.

| Mais | O que faz |
| --- | --- |
| Exportar MP4 (Ctrl+E) | Gera um MP4 igual à prévia, com todas as faixas (vídeo e imagem por cima, música, texto animado) e as legendas no vídeo, em `exportado\`. Mostra o progresso; no fim, "Abrir vídeo" ou "Mostrar na pasta". Exporta o que está na prévia, mesmo sem salvar. "Só um pedaço" exporta de um tempo até outro; o teste rápido fica sempre em `exportado\`, com "-teste" no nome. |
| Cor do vídeo todo | No painel Cores, "Vídeo todo" vale para todos os trechos; o trecho que tem cor própria usa a dele. "Minhas cores" guarda uma cor com nome para usar em qualquer projeto. |
| Zoom | No painel Zoom, "Pôr zoom na agulha": a imagem se aproxima, fica e volta. Cortar o trecho não tira o zoom da cena. |
| Abaixar quando alguém fala | No painel Áudio de uma música: ela desce sozinha nas falas e volta depois. |
| Salvar | Valida antes. Se um corte ou legenda estiver errado, não grava e aponta o item. |
| Rodapé | "Sem problemas" ou a contagem de erros e avisos. Clique para abrir a lista. |
| Copiar pedido para IA | Copia regras, mídias com duração e o JSON atual para colar no Claude ou no GPT. |

Nos cortes, a prévia já deixa o próximo trecho carregado e troca sem travar. No MP4, cada corte ganha um fade de som de 10 ms para não estalar.

## Com o Claude (Claude Code nesta pasta)

1. Coloque o vídeo em `projetos\meu-video\midia\`.
2. Peça no Claude Code: *"no projeto meu-video, tira os primeiros dois segundos e coloca a legenda Olá"*.
3. Deixe o NewzEditor aberto no projeto: quando o Claude salvar, **ele recarrega sozinho** e a aba **Mudanças** mostra exatamente o que mudou.
4. Ajuste o que quiser e salve. O `CLAUDE.md` ensina o Claude a seguir o formato e validar antes de entregar.

Com o GPT: use **Copiar pedido para IA**, cole no GPT, troque "MEU PEDIDO" e salve a resposta por cima do `.newz.json`. O editor também recarrega.

## Pastas

| Pasta | Conteúdo |
| --- | --- |
| `docs/` | `PLANEJAMENTO.md` (entregas e status) e `FORMATO.md` (formato do projeto) |
| `formato/` | Esquema JSON e prompt para as IAs |
| `exemplos/corte-simples/` | Exemplo: clipe de 12 s em dois trechos, legenda logo após o corte |
| `projetos/` | Seus projetos de vídeo |
| `modelos/` | Seus modelos (blocos prontos), um por pasta, com as cópias das mídias |
| `src/` | Código do editor |
| `testes/` | Resultados e prints do autoteste |

### Volume e efeitos na voz

Escolha um trecho (ou vários) e abra o ícone **Áudio**:
- **Volume em decibéis:** 0 no meio é o som original; para a direita aumenta até +40 dB, para a esquerda abaixa até ficar mudo. Dá para escrever o número. A cada 10 dB o som parece dobrar ou cair pela metade. Alto não estoura: os picos são segurados.
- **Efeito na voz:** Voz limpa, Grossa, Fina, Monstro, Robô, Rádio, Megafone, Eco, Caverna, Debaixo d'água e Estourada, com a régua de força. Fica igual na prévia e no MP4.
- O MP4 sai nivelado no fim: aumentar todos os trechos juntos não deixa o vídeo mais alto; aumentar um deixa ele mais alto que os outros.

### Vídeo com vários áudios

Gravação com 2 ou mais áudios (por exemplo, microfone e som do PC separados): ao importar, o editor pergunta se quer **separar cada áudio numa faixa** da timeline, com a opção "Lembrar minha resposta". Para ele perguntar de novo, use **Configurações › Ao importar** (ou **Editar › Vídeo com vários áudios: perguntar de novo**). O 1º áudio continua junto com o vídeo. Os outros viram arquivos `.m4a` em `midia/`, com o nome da faixa quando a gravação tiver um. O vídeo original não muda. Eles **não aparecem na biblioteca**: a linha do vídeo diz "+ 1 áudio separado", eles entram na timeline junto com o vídeo, embaixo dele, e saem da biblioteca junto com ele. Apagou um da timeline? Botão direito no vídeo, **Pôr de volta o áudio separado**. Se o vídeo ainda não foi separado, botão direito nele na biblioteca, **Separar os áudios do vídeo**. Se você fechar o projeto no meio, a separação continua quando abrir de novo. Os áudios separados **andam junto com o vídeo** da faixa principal: ao mover, cortar, dividir ou apagar o trecho do vídeo, o áudio dele vai junto (se você mexer só no áudio, ele passa a andar sozinho). Para desligar, use a caixa no alto da tela de atalhos (F1), em **Configurações › Ao importar** ou **Editar › Áudio separado junto com o vídeo**.

### Estilos

O botão da paleta, no topo, tem **estilos prontos** (Padrão, Estúdio roxo, Meia-noite, Grafite, Floresta), cada um com versão escura e clara, e a **cor de destaque**. A escolha fica lembrada.

### Idiomas e Configurações

Ícone de **engrenagem** embaixo, na barra da direita (no início, no topo; ou **Exibir › Configurações**):
- **Idioma:** português, inglês ou espanhol. Na primeira vez, o editor usa o idioma do Windows (se não for nenhum desses, português). O idioma novo vale ao abrir o editor de novo; o botão **Reabrir agora** fecha e abre com o mesmo projeto.
- **Aparência:** tema escuro ou claro, estilo e cor de destaque.
- **Ao importar:** vídeo com vários áudios (perguntar, separar sempre ou nunca) e arquivo de outra pasta (perguntar, copiar ou usar de onde está).
- **Teclado e pastas:** atalhos (o mesmo do F1) e onde ficam os projetos novos.

Ainda em português: as mensagens técnicas da lista de problemas e o pedido copiado para a IA.

### Painel Claude

Ícone **Claude** na barra da direita. Quando o Claude (no Claude Code) começa a editar o projeto aberto, o ícone acende e o painel abre sozinho, com o que ele está fazendo. Quando ele salva, o editor recarrega e o que mudou entra no histórico; no fim aparece "Claude terminou". O aviso vem do arquivo `.newz-claude.json`, que o Claude grava ao lado do projeto.

A biblioteca mostra cada mídia com uma **miniatura** e a duração; música aparece com uma nota musical.
