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
exit /b %ERRORLEVEL%
