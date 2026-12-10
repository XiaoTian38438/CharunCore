@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"
where java >nul 2>nul
if errorlevel 1 (
  echo [错误] 找不到 java，请安装 JDK 21 或把 bin 目录加入 PATH。
  pause
  exit /b 1
)
java -jar CharunLauncher.jar %*
if errorlevel 1 pause
