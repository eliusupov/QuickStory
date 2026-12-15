# Clean stop: an agent calls System.exit(0) inside the server, so its shutdown hook saves everyone (Ctrl+C is ignored when the console was started in its own process group).
$ErrorActionPreference = 'Stop'
$jb = 'C:\Program Files\Amazon Corretto\jdk21.0.8_9\bin'
$here = $PSScriptRoot
$out = Join-Path $env:TEMP 'cosmic-exit-agent'
New-Item -ItemType Directory -Force $out | Out-Null
$jar = Join-Path $out 'exit.jar'
if (-not (Test-Path $jar)) {
    & "$jb\javac.exe" -d $out (Join-Path $here 'ExitAgent.java')
    Set-Content -Encoding ascii (Join-Path $out 'm.txt') "Agent-Class: ExitAgent`n"
    & "$jb\jar.exe" cfm $jar (Join-Path $out 'm.txt') -C $out ExitAgent.class
}
$p = (Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object CommandLine -like '*Cosmic.jar*').ProcessId
if (-not $p) { 'not running'; exit 0 }
& "$jb\java.exe" (Join-Path $here 'Attach.java') $p $jar
while (Get-Process -Id $p -ErrorAction SilentlyContinue) { Start-Sleep 1 }
'stopped'
