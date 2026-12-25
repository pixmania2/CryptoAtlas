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
set "CODE=%ERRORLEVEL%"
if "%CODE%"=="0" exit /b 0
"%JAVA%" --sun-misc-unsafe-memory-access=allow -version >nul 2>&1
if errorlevel 1 echo Crypto Atlas needs Java 25. Set JAVA_HOME to the folder of a JDK 25; it uses "%JAVA%" now. 1>&2
exit /b %CODE%
