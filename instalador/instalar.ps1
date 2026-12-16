# Instala o NewzEditor neste computador (sem precisar do gradlew):
#   1) gera o programa:  .\gradlew.bat instalador
#   2) roda este script: powershell -ExecutionPolicy Bypass -File instalador\instalar.ps1
# Copia o programa para %LOCALAPPDATA%\Programs\NewzEditor e cria os atalhos na Área de Trabalho e no Menu Iniciar.
# Os projetos continuam na pasta do editor (a pasta de onde você rodou o script).
$ErrorActionPreference = 'Stop'
$raiz = Split-Path -Parent $PSScriptRoot
$origem = Join-Path $raiz 'build\instalador\NewzEditor'
if (-not (Test-Path (Join-Path $origem 'NewzEditor.exe'))) {
    Write-Host 'Primeiro gere o programa: .\gradlew.bat instalador' -ForegroundColor Yellow
    exit 1
}
$destino = Join-Path $env:LOCALAPPDATA 'Programs\NewzEditor'
# com o editor instalado aberto, os arquivos estão em uso: apagar no meio deixaria o programa pela metade
$aberto = Get-Process -Name 'NewzEditor' -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "$destino*" }
if ($aberto) {
    Write-Host 'Feche o NewzEditor (ele está aberto) e rode de novo.' -ForegroundColor Yellow
    exit 1
}
if (Test-Path $destino) { Remove-Item -Recurse -Force $destino }
New-Item -ItemType Directory -Force (Split-Path $destino) | Out-Null
Copy-Item -Recurse $origem $destino
$exe = Join-Path $destino 'NewzEditor.exe'
$shell = New-Object -ComObject WScript.Shell
$menu = Join-Path ([Environment]::GetFolderPath('Programs')) 'NewzEditor.lnk'
$mesa = Join-Path ([Environment]::GetFolderPath('Desktop')) 'NewzEditor.lnk'
foreach ($lnk in @($menu, $mesa)) {
    $s = $shell.CreateShortcut($lnk)
    $s.TargetPath = $exe
    $s.WorkingDirectory = $raiz
    $s.IconLocation = "$exe,0"
    $s.Description = 'NewzEditor: editor de vídeo'
    $s.Save()
}
Write-Host "Pronto! O NewzEditor está em $destino" -ForegroundColor Green
Write-Host 'Abra pelo atalho na Área de Trabalho ou no Menu Iniciar.'
