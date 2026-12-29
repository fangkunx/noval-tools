@echo off
chcp 936 >nul
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0package.ps1" %*
if errorlevel 1 (
    echo.
    echo [´íÎó] ´ò°üÊ§°Ü
    pause
    exit /b 1
)
pause
exit /b 0
