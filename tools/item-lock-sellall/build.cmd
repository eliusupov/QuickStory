@echo off
REM Builds item-lock-sellall.dll (x86). Copy it into the client's edits\ folder.
if "%VCVARS32%"=="" set "VCVARS32=C:\Program Files (x86)\Microsoft Visual Studio\2022\BuildTools\VC\Auxiliary\Build\vcvars32.bat"
call "%VCVARS32%" >nul || exit /b 1
cd /d "%~dp0"
cl /nologo /LD /O2 /GS- /MT /DNDEBUG item_lock_sellall.cpp /link /OUT:item-lock-sellall.dll kernel32.lib oleaut32.lib || exit /b 1
del /q item_lock_sellall.obj item-lock-sellall.exp item-lock-sellall.lib 2>nul
