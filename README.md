<img src="instalador/newzeditor-512.png" alt="Logo do NewzEditor" width="96">

# NewzEditor

Editor de vídeo para Windows, feito para **revisar edições feitas por IA**. A IA (Claude, GPT ou outra) monta a edição em um arquivo de projeto; você abre, vê cada corte e cada legenda na timeline, ajusta o que quiser e exporta em MP4. Também dá para editar tudo à mão, sem IA nenhuma.

O NewzEditor faz parte do [Newz Creator](https://emgngroup.com/newz-creator/), do EMGN Studio, junto com o [NewzStudio](https://github.com/DoutorAxolot27/NewzStudio-App), que organiza os vídeos e envia para o YouTube. A [EMGN](https://emgngroup.com/) também é a casa da APSO Studio.

## Baixar

1. Baixe o `NewzEditor-…-setup.exe` na [página da versão mais nova](https://github.com/DoutorAxolot27/NewzEditor/releases/latest).
2. Abra e siga as telas. Ele instala só para você (não pede administrador), põe os atalhos no Menu Iniciar e na Área de Trabalho, e aparece em *Aplicativos* do Windows para desinstalar. O Java e o ffmpeg já vêm junto.
3. O programa ainda não tem assinatura digital, então o Windows pode mostrar um aviso: clique em *Mais informações* e em *Executar assim mesmo*. Baixe somente por aqui e, se quiser, confira o código SHA-256 que está na página da versão.

Para atualizar, é só abrir o instalador novo por cima. Se preferir não instalar, baixe o `NewzEditor-…-windows.zip`, extraia tudo para uma pasta sua e abra o `NewzEditor.exe`.

Funciona no Windows 10 e 11 de 64 bits. Os projetos ficam em `Vídeos\NewzEditor`: desinstalar não apaga nenhum, e os seus vídeos originais nunca são alterados.

## O que ele faz

- **Timeline com várias faixas:** vídeo, imagem, GIF, música, texto e legendas, com blocos e modelos prontos; pôr ou apagar um vídeo no meio leva junto tudo o que vem depois.
- **Edição com IA:** o botão *Copiar pedido para IA* leva as regras e o projeto para o chat que você usa. O editor recarrega sozinho quando o arquivo muda e mostra o que mudou.
- **Biblioteca:** ouça o som ou veja o vídeo, o GIF e a imagem antes de pôr na timeline; o arquivo do trecho escolhido fica marcado na lista.
- **Marcadores:** deixe um pedido em um ponto do vídeo para a IA fazer depois.
- **Som:** volume em decibéis, 11 efeitos na voz, fade, música que abaixa sozinha quando alguém fala, e o som do MP4 sai nivelado.
- **Imagem:** texto animado e colorido, velocidade, zoom, posição, recorte, perspectiva e desfoque só em uma parte.
- **Cores:** do trecho ou do vídeo todo de uma vez, com vibração, sombras, realces, nitidez e vinheta; dá para salvar uma cor com nome e usar em outros vídeos.
- **Espaço no disco:** os arquivos de trabalho são limpos sozinhos, e você escolhe a pasta (ou o disco) de cada coisa.
- **Exportar em MP4**, o vídeo inteiro ou só um pedaço, usando a placa de vídeo NVIDIA quando existe.
- Português, inglês e espanhol, com três temas em modo claro e escuro.

## O que ainda falta

- É uma versão inicial (0.5.0): guarde uma cópia do que for importante.
- Só existe para Windows.
- Não tem assinatura digital nem atualização automática.
- Ainda não tem transições entre trechos, animação por pontos (keyframes) nem importação de legendas SRT.
- Ainda não conversa direto com o NewzStudio.

Achou um problema? Conte em [Issues](https://github.com/DoutorAxolot27/NewzEditor/issues).

## Para quem quer o código

Java 17, JavaFX e Gradle. Precisa do ffmpeg no PATH (`winget install Gyan.FFmpeg`).

```powershell
.\gradlew.bat run
```

- Manual completo: [LEIA-ME.md](LEIA-ME.md)
- Formato do projeto: [docs/FORMATO.md](docs/FORMATO.md)
- Gerar o instalador (precisa do Inno Setup 6): `.\gradlew.bat instalavel`; só o .zip: `.\gradlew.bat baixavel`
- Licenças do que vai junto no programa: [LICENCAS.txt](instalador/baixavel/LICENCAS.txt)
