@echo off
@title Cosmic
if exist target\Cosmic-new.jar xcopy /d /y /q target\Cosmic-new.jar target\Cosmic.jar* >nul        
rem Use JAVA_HOME (Corretto 21) - bare "java" on PATH may be Java 8, which cannot run this jar (class version 65.0).
if defined JAVA_HOME (set "JAVA=%JAVA_HOME%\bin\java.exe") else (set "JAVA=java")
"%JAVA%" -Xms8g -Xmx12g -Dwz-path=wz -jar target\Cosmic.jar
pause
