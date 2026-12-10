@echo off
setlocal
title Wipe all bots
set "BIN=C:\Program Files\MySQL\MySQL Server 9.4\bin"

powershell -NoProfile -Command "if (Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Where-Object { $_.CommandLine -like '*Cosmic-live.jar*' }) { exit 1 }"
if errorlevel 1 (echo The game server is running. Stop it first.& goto :end)

set /p ANSWER=type YES to wipe all bots: 
if not "%ANSWER%"=="YES" (echo Cancelled.& goto :end)

for /f %%t in ('powershell -NoProfile -Command "Get-Date -Format yyyyMMdd-HHmmss"') do set "STAMP=%%t"
set "DUMP=D:\games\MapleStory\Server\cosmic-before-bot-wipe-%STAMP%.sql"
echo Backing up to %DUMP%.gz ...
"%BIN%\mysqldump.exe" -uroot -proot --single-transaction --quick --result-file="%DUMP%" cosmic
if errorlevel 1 (echo Backup failed, nothing wiped.& goto :end)
powershell -NoProfile -Command "$in=[IO.File]::OpenRead('%DUMP%'); $out=New-Object IO.Compression.GZipStream([IO.File]::Create('%DUMP%.gz'),[IO.Compression.CompressionMode]::Compress); $in.CopyTo($out); $out.Close(); $in.Close()"
if errorlevel 1 (echo Compressing the backup failed, nothing wiped.& goto :end)
del "%DUMP%"

"%BIN%\mysql.exe" -uroot -proot cosmic < "%~dp0src\main\resources\db\wipe-bots.sql"
if errorlevel 1 (echo Wipe failed, restore from %DUMP%.gz& goto :end)
if exist "%~dp0bots" rmdir /s /q "%~dp0bots"

echo done: start the server and 2300 fresh bots will be created
:end
pause
