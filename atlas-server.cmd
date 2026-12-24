@echo off
rem Starts Crypto Atlas at http://localhost:8787. Needs Java 25.
setlocal
set "SERVER=%~dp0server\target\atlas-server.jar"
if not exist "%SERVER%" (
  echo Crypto Atlas is not built yet. Run "mvnw.cmd package" in %~dp0 first. 1>&2
  exit /b 1
)
set "JAVA=java"
if defined JAVA_HOME set "JAVA=%JAVA_HOME%\bin\java"
"%JAVA%" -jar "%SERVER%" "--atlas.worker.jar=%~dp0worker\target\atlas-worker.jar" %*
exit /b %ERRORLEVEL%
