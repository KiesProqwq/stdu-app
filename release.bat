@echo off
setlocal
chcp 65001 >nul
title STDU Campus Release Publisher

set "ROOT=%~dp0"
set "PS_SCRIPT=%ROOT%scripts\release.ps1"

if not exist "%PS_SCRIPT%" (
    echo [ERROR] Missing script: "%PS_SCRIPT%"
    pause
    exit /b 1
)

powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%PS_SCRIPT%" %*
set "EXIT_CODE=%ERRORLEVEL%"

echo.
if not "%EXIT_CODE%"=="0" (
    echo [FAILED] Release exited with code %EXIT_CODE%.
) else (
    echo [DONE] Release finished.
)

REM Keep window open when double-clicked from Explorer (no CLI args + /c).
if "%~1"=="" (
    echo %CMDCMDLINE% | find /i "/c" >nul
    if "%ERRORLEVEL%"=="0" pause
)

exit /b %EXIT_CODE%
