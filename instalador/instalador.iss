; Instalador do NewzEditor para qualquer pessoa: .\gradlew.bat instalavel   ->   build\baixavel\NewzEditor-<versao>-setup.exe
; Quem chama e o build.gradle, com /DVersao=... /DOrigem=<pasta do programa> /DSaida=<pasta do .exe>. Precisa do Inno Setup 6.
; Instala so para o usuario (sem pedir administrador). Os projetos ficam em Videos\NewzEditor e nunca sao apagados.
#define Nome "NewzEditor"

[Setup]
AppId={{7C0C2B0E-5E0B-4B7F-9A53-6E1C2F5A9D41}
AppName={#Nome}
AppVersion={#Versao}
AppVerName={#Nome} {#Versao}
AppPublisher=EMGN Studio
AppPublisherURL=https://emgngroup.com/newz-creator/
AppSupportURL=https://github.com/DoutorAxolot27/NewzEditor
AppUpdatesURL=https://github.com/DoutorAxolot27/NewzEditor/releases/latest
VersionInfoVersion={#Versao}
VersionInfoDescription=Instalador do NewzEditor
VersionInfoProductName={#Nome}
PrivilegesRequired=lowest
DefaultDirName={localappdata}\Programs\EMGN Studio\{#Nome}
DisableDirPage=no
DisableProgramGroupPage=yes
DisableReadyPage=yes
ShowLanguageDialog=auto
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
SetupMutex=NewzEditorInstalador
CloseApplications=yes
RestartApplications=no
UninstallDisplayIcon={app}\{#Nome}.exe
UninstallDisplayName={#Nome}
SetupIconFile=newzeditor.ico
WizardStyle=modern dynamic
WizardSmallImageFile=newzeditor-512.png
Compression=lzma2/max
SolidCompression=yes
LZMANumBlockThreads=4
OutputDir={#Saida}
OutputBaseFilename={#Nome}-{#Versao}-setup

[Languages]
Name: "pt"; MessagesFile: "compiler:Languages\BrazilianPortuguese.isl"
Name: "en"; MessagesFile: "compiler:Default.isl"
Name: "es"; MessagesFile: "compiler:Languages\Spanish.isl"

[Messages]
pt.FinishedLabel=O NewzEditor está instalado. Abra pelo atalho na Área de Trabalho ou no Menu Iniciar.%n%nSeus projetos ficam na pasta Vídeos\NewzEditor.
en.FinishedLabel=NewzEditor is installed. Open it from the desktop or Start menu shortcut.%n%nYour projects are kept in the Videos\NewzEditor folder.
es.FinishedLabel=NewzEditor está instalado. Ábrelo desde el acceso directo del escritorio o del menú Inicio.%n%nTus proyectos se guardan en la carpeta Vídeos\NewzEditor.

[CustomMessages]
pt.Descricao=Editor de vídeo
en.Descricao=Video editor
es.Descricao=Editor de vídeo
pt.PastaDoCodigo=Esta pasta tem o NewzEditor feito a partir do código. Escolha outra pasta, para não apagar aquele.
en.PastaDoCodigo=This folder holds a NewzEditor built from the source code. Choose another folder, so that one is not replaced.
es.PastaDoCodigo=Esta carpeta tiene el NewzEditor hecho a partir del código. Elige otra carpeta para no borrar ese.
pt.FecheAntes=O NewzEditor está aberto. Salve seu projeto, feche o editor e clique em Repetir.
en.FecheAntes=NewzEditor is open. Save your project, close the editor and click Retry.
es.FecheAntes=NewzEditor está abierto. Guarda tu proyecto, cierra el editor y haz clic en Reintentar.

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"

[InstallDelete]
; versao antiga deste mesmo instalador: sai antes, para nao sobrar arquivo velho misturado
Type: filesandordirs; Name: "{app}\app"; Check: JaInstalado
Type: filesandordirs; Name: "{app}\runtime"; Check: JaInstalado

[Files]
Source: "{#Origem}\*"; DestDir: "{app}"; Excludes: "LEIA-ME.txt"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\{code:NomeDoAtalho}"; Filename: "{app}\{#Nome}.exe"; WorkingDir: "{app}"; Comment: "{cm:Descricao}"
Name: "{autodesktop}\{code:NomeDoAtalho}"; Filename: "{app}\{#Nome}.exe"; WorkingDir: "{app}"; Comment: "{cm:Descricao}"; Tasks: desktopicon

[Run]
Filename: "{app}\{#Nome}.exe"; Description: "{cm:LaunchProgram,{#Nome}}"; WorkingDir: "{app}"; Flags: nowait postinstall skipifsilent

[Code]
// O programa feito a partir do codigo (instalar.ps1) guarda no .cfg a pasta do codigo; o de baixar, nao.
function DoCodigo(Pasta: String): Boolean;
var Texto: AnsiString;
begin
  Result := LoadStringFromFile(AddBackslash(Pasta) + 'app\{#Nome}.cfg', Texto) and (Pos('-Duser.dir=', String(Texto)) > 0);
end;

function JaInstalado: Boolean;
begin
  Result := FileExists(ExpandConstant('{app}\unins000.exe')) and FileExists(ExpandConstant('{app}\app\{#Nome}.cfg')) and not DoCodigo(ExpandConstant('{app}'));
end;

// Quem ja tem o editor feito do codigo tem um atalho "NewzEditor": o deste instalador ganha outro nome.
function NomeDoAtalho(Param: String): String;
begin
  if DoCodigo(ExpandConstant('{localappdata}\Programs\{#Nome}')) then Result := '{#Nome} {#Versao}' else Result := '{#Nome}';
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
begin
  if DoCodigo(ExpandConstant('{app}')) then Result := CustomMessage('PastaDoCodigo') else Result := '';
end;

function NextButtonClick(CurPageID: Integer): Boolean;
begin
  Result := True;
  if (CurPageID = wpSelectDir) and DoCodigo(WizardDirValue) then begin
    SuppressibleMsgBox(CustomMessage('PastaDoCodigo'), mbError, MB_OK, IDOK);
    Result := False;
  end;
end;

// Um .exe aberto nao pode ser aberto para escrita.
function Aberto: Boolean;
var Arquivo: TFileStream;
begin
  Result := False;
  if not FileExists(ExpandConstant('{app}\{#Nome}.exe')) then exit;
  try
    Arquivo := TFileStream.Create(ExpandConstant('{app}\{#Nome}.exe'), fmOpenReadWrite);
    Arquivo.Free;
  except
    Result := True;
  end;
end;

function InitializeUninstall: Boolean;
begin
  Result := True;
  while Aberto do
    if SuppressibleMsgBox(CustomMessage('FecheAntes'), mbError, MB_RETRYCANCEL, IDCANCEL) = IDCANCEL then begin
      Result := False;
      exit;
    end;
end;
