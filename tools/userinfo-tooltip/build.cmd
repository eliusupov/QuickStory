@echo off
REM Builds userinfo-tooltip.dll (x86). Copy it into the client's edits\ folder.
if "%VCVARS32%"=="" set "VCVARS32=C:\Program Files (x86)\Microsoft Visual Studio\2022\BuildTools\VC\Auxiliary\Build\vcvars32.bat"
call "%VCVARS32%" >nul || exit /b 1
cd /d "%~dp0"
cl /nologo /LD /O2 /GS- /MT /DNDEBUG userinfo_tooltip.cpp /link /OUT:userinfo-tooltip.dll kernel32.lib || exit /b 1
