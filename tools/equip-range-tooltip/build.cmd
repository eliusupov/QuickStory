@echo off
REM Builds equip-range-tooltip.dll (x86). Copy it into the client's edits\ folder.
if "%VCVARS32%"=="" set "VCVARS32=C:\Program Files (x86)\Microsoft Visual Studio\2022\BuildTools\VC\Auxiliary\Build\vcvars32.bat"
call "%VCVARS32%" >nul || exit /b 1
cd /d "%~dp0"
cl /nologo /LD /O2 /GS- /MT /DNDEBUG equip_range_tooltip.cpp /link /OUT:equip-range-tooltip.dll kernel32.lib || exit /b 1
del /q equip_range_tooltip.obj equip-range-tooltip.exp equip-range-tooltip.lib 2>nul
