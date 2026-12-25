@echo off
setlocal
set "JAR=%~dp0cli\target\atlas.jar"
if not exist "%JAR%" (
  echo Crypto Atlas is not built yet. Run "mvnw.cmd package" in %~dp0 first. 1>&2
  exit /b 1
)
set "JAVA=java"
if defined JAVA_HOME set "JAVA=%JAVA_HOME%\bin\java"
"%JAVA%" --sun-misc-unsafe-memory-access=allow -jar "%JAR%" %*
set "CODE=%ERRORLEVEL%"
if "%CODE%"=="0" exit /b 0
"%JAVA%" --sun-misc-unsafe-memory-access=allow -version >nul 2>&1
if errorlevel 1 echo Crypto Atlas needs Java 25. Set JAVA_HOME to the folder of a JDK 25; it uses "%JAVA%" now. 1>&2
exit /b %CODE%
