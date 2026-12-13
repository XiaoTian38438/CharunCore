@echo off
rem console must be UTF-8: server logs are written as UTF-8
chcp 65001 >nul
rem ===========================================================================
rem  CharunCore launcher script (example)
rem
rem  Usage:
rem    start.bat                     normal start (auto download + verify)
rem    start.bat --force             force re-download the runtime package
rem    start.bat --no-update         skip update, start offline
rem    start.bat --check             install/verify only, do not start server
rem    start.bat -- --port 25560     args after "--" are passed to the server
rem
rem  Requires JDK 21+. If java is not on PATH, set JAVA_HOME first.
rem  Behind a proxy? uncomment and edit the line below (the launcher reads it):
rem    set "HTTPS_PROXY=http://127.0.0.1:7890"
rem ===========================================================================

setlocal
cd /d "%~dp0"

set "JAR=CharunLauncher.jar"

if not exist "%JAR%" (
  echo [ERROR] %JAR% not found in this folder.
  echo         Put CharunLauncher.jar next to this script.
  pause
  exit /b 1
)

rem ---- 1) pick java: JAVA_HOME first, then PATH ------------------------------
set "JAVA=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"

"%JAVA%" -version >nul 2>nul
if errorlevel 1 (
  echo [ERROR] java not found.
  echo         Install JDK 21+, add its bin folder to PATH, or set JAVA_HOME.
  pause
  exit /b 1
)

rem ---- 2) show java version (informational only) -----------------------------
"%JAVA%" -version 2>&1 | findstr /i "version"

rem ---- 3) JVM options (tune to your RAM) -------------------------------------
set "JVM=-Xms1G -Xmx4G"

rem ---- 4) start -------------------------------------------------------------
echo [CharunCore] launcher : %JAR%
echo [CharunCore] jvm args : %JVM%
"%JAVA%" %JVM% -jar "%JAR%" %*

set "CODE=%ERRORLEVEL%"
if not "%CODE%"=="0" (
  echo.
  echo [CharunCore] launcher exited, code=%CODE%
  pause
)
endlocal & exit /b %CODE%
