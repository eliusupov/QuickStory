@echo off
@title Cosmic
if exist target\Cosmic-new.jar xcopy /d /y /q target\Cosmic-new.jar target\Cosmic.jar* >nul        
start "QuickStory Library" /min python website\serve.py
rem JAVA_HOME = Corretto 21; "java" on PATH may be Java 8   
if defined JAVA_HOME (set "JAVA=%JAVA_HOME%\bin\java.exe") else (set "JAVA=java")
"%JAVA%" -Xms8g -Xmx12g -Dwz-path=wz -jar target\Cosmic.jar
pause
