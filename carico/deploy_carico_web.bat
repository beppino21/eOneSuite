@echo off
rem Copia la build della webapp standard carico-web nel Tomcat di sviluppo (come deploy_ewfserver.bat di eWF).
rem Il Deploy del Toolset CaptainCasa non porta le classi e i jar costruiti da Maven: si usa questo.
rem Il file sta in C:\cc_eone\eOneSuite\carico\ : i percorsi sono relativi alla sua cartella.
setlocal
set SRC=%~dp0carico-web\target\carico-web
set DST=C:\CC_20261019_eOneSuite\server\tomcat\webapps\carico-web

if not exist "%SRC%\WEB-INF\classes" (
  echo Build non trovata in %SRC%: fare prima Maven clean install di carico-web.
  pause
  exit /b 1
)
echo Copio la build in Tomcat: %DST%

if exist "%DST%\" rmdir /s /q "%DST%"
if exist "%DST%" del /f /q "%DST%"

xcopy /E /I /Y /Q "%SRC%" "%DST%\"
echo.
echo Controllo (devono comparire AvvioCaricoWeb.class e carico-ui-*.jar):
dir /b "%DST%\WEB-INF\classes\it\eone\carico\web\avvio"
dir /b "%DST%\WEB-INF\lib\carico-ui-*.jar"
pause
