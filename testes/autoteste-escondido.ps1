# Roda o autoteste numa area de trabalho separada do Windows: nenhuma janela dele aparece, toma a frente ou recebe o seu mouse.
# Uso: powershell -ExecutionPolicy Bypass -File testes\autoteste-escondido.ps1 -Partes "montar,faixas"   (sem -Partes = todas)
# Varios ao mesmo tempo: de um -Nome a cada um (pasta testes\autoteste-<Nome> e area de trabalho so dele). Falha de tempo (som, quadros)
# com outros rodando junto so conta se repetir sozinha.
param([string]$Partes = "", [string]$Projeto = "exemplos\corte-simples\projeto.newz.json", [int]$Minutos = 8, [string]$Nome = "")
$raiz = Split-Path $PSScriptRoot
Add-Type -TypeDefinition @'
using System; using System.Runtime.InteropServices;
public static class Escondido {
  [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)] struct SI { public int cb; public string r, desktop, title; public int x, y, w, h, cx, cy, fill, flags; public short show, r2; public IntPtr r3, i, o, e; }
  [StructLayout(LayoutKind.Sequential)] struct PI { public IntPtr p, t; public int pid, tid; }
  [DllImport("user32.dll", CharSet = CharSet.Unicode, SetLastError = true)] static extern IntPtr CreateDesktop(string n, IntPtr d, IntPtr m, int f, uint a, IntPtr s);
  [DllImport("user32.dll")] static extern bool CloseDesktop(IntPtr h);
  [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)] static extern bool CreateProcess(string a, System.Text.StringBuilder c, IntPtr p, IntPtr t, bool i, uint f, IntPtr e, string d, ref SI s, out PI o);
  [DllImport("kernel32.dll")] static extern uint WaitForSingleObject(IntPtr h, uint ms);
  [DllImport("kernel32.dll")] static extern bool GetExitCodeProcess(IntPtr h, out int c);
  [DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr h);
  // -1 = nao abriu; -2 = passou do tempo (pid em Pid)
  public static int Pid;
  public static int Rodar(string comando, string pasta, uint ms, string area) {
    IntPtr d = CreateDesktop(area, IntPtr.Zero, IntPtr.Zero, 0, 0x10000000, IntPtr.Zero);
    if (d == IntPtr.Zero) return -1;
    var s = new SI(); s.cb = Marshal.SizeOf(typeof(SI)); s.desktop = "WinSta0\\" + area;
    PI p;
    if (!CreateProcess(null, new System.Text.StringBuilder(comando), IntPtr.Zero, IntPtr.Zero, false, 0x08000000, IntPtr.Zero, pasta, ref s, out p)) { CloseDesktop(d); return -1; }
    Pid = p.pid;
    int c = -2;
    if (WaitForSingleObject(p.p, ms) == 0) GetExitCodeProcess(p.p, out c);
    CloseHandle(p.p); CloseHandle(p.t); CloseDesktop(d);
    return c;
  }
}
'@
$env:NEWZ_AUTOTESTE_QUIETO = "1"
$area = "newz-autoteste" + $(if ($Nome) { "-$Nome" } else { "" })
$pasta = if ($Nome) { "testes\autoteste-$Nome" } else { "testes" }
$saida = Join-Path $env:TEMP "$area-saida.txt"
$arg = "autoteste $Projeto $pasta" + $(if ($Partes) { " --partes=$Partes" } else { "" })
# --no-daemon: o Gradle que ja esta aberto poria as janelas na sua area de trabalho
$cmd = "cmd.exe /s /c `"`"$raiz\gradlew.bat`" --no-daemon run --console=plain -q `"--args=$arg`" > `"$saida`" 2>&1`""
$antes = Get-Date
$codigo = [Escondido]::Rodar($cmd, $raiz, [uint32]($Minutos * 60000), $area)
$r = Join-Path $raiz "$pasta\autoteste-resultado.txt"
if ($codigo -eq -2) { Write-Output "NAO ACABOU em $Minutos min (processo $([Escondido]::Pid))" }
elseif (-not (Test-Path $r) -or (Get-Item $r).LastWriteTime -lt $antes) { Write-Output "NAO RODOU (codigo $codigo)"; Get-Content $saida -Encoding UTF8 -ErrorAction SilentlyContinue | Select-Object -Last 25 }
else { Get-Content $r -Encoding UTF8 | Where-Object { $_ -cmatch 'FALH|erro:|RESULTADO|TEMPO DE' }; "conferencias certas: " + @(Get-Content $r -Encoding UTF8 | Where-Object { $_ -match '\[OK\]' }).Count }
exit $codigo
