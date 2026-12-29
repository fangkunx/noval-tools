@echo off
chcp 936 >nul
setlocal EnableExtensions
cd /d "%~dp0"
title Noval Gateway 安装程序

set "APP_NAME=Noval Gateway"
if not defined LOCALAPPDATA set "LOCALAPPDATA=%USERPROFILE%\AppData\Local"
set "DEFAULT_DIR=%LOCALAPPDATA%\NovalGateway"

echo ==========================================================
echo   %APP_NAME% 安装程序
echo ==========================================================
echo   程序文件将复制到本地目录，并为当前用户创建快捷方式。
echo   不需要管理员权限。
echo.
set "TARGET="
set /p "TARGET=安装目录 [默认 %DEFAULT_DIR%]: "
if not defined TARGET set "TARGET=%DEFAULT_DIR%"
if "%TARGET:~-1%"=="\" set "TARGET=%TARGET:~0,-1%"
if not defined TARGET goto :bad_target

if exist "%TARGET%\start.bat" goto :confirm
goto :do_copy

:bad_target
echo [错误] 安装目录无效。
pause
exit /b 1

:confirm
echo.
echo [提示] %TARGET% 下已存在安装，继续将覆盖程序文件（不会删除 data 目录）。
set "CONFIRM="
set /p "CONFIRM=继续? [y/N]: "
if /i "%CONFIRM%"=="y" goto :do_copy
echo 已取消。
pause
exit /b 1

:do_copy
echo.
echo 正在复制到: %TARGET%
if not exist "%TARGET%" mkdir "%TARGET%"
if errorlevel 1 (
    echo [错误] 无法创建安装目录。
    pause
    exit /b 4
)
robocopy "%~dp0." "%TARGET%" /E /NFL /NDL /NJH /NJS /XF install.bat package.ps1 package.bat >nul
set "RC=%ERRORLEVEL%"
if %RC% GEQ 8 (
    echo [错误] 文件复制失败，robocopy 返回码 %RC%
    echo        如果程序正在运行，请先停止后再试。
    pause
    exit /b 5
)
if not exist "%TARGET%\data" mkdir "%TARGET%\data"
if not exist "%TARGET%\logs" mkdir "%TARGET%\logs"

rem ---------- 检查 Java ----------
set "HAS_JAVA="
where java.exe >nul 2>nul && set "HAS_JAVA=1"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "HAS_JAVA=1"
if exist "%TARGET%\jre\bin\java.exe" set "HAS_JAVA=1"
if defined HAS_JAVA goto :make_shortcuts
echo.
echo [警告] 未检测到 Java 8+。请先安装 JRE/JDK，或把 JRE 放到 %TARGET%\jre 目录。
echo        否则 start.bat 无法启动程序。

:make_shortcuts
echo.
echo 正在创建快捷方式...
powershell -NoProfile -ExecutionPolicy Bypass -Command "$ws=New-Object -ComObject WScript.Shell; foreach($d in @([Environment]::GetFolderPath('Desktop'),[Environment]::GetFolderPath('Programs'))){ $sc=$ws.CreateShortcut((Join-Path $d 'Noval Gateway.lnk')); $sc.TargetPath='%TARGET%\start.bat'; $sc.WorkingDirectory='%TARGET%'; $sc.IconLocation='%SystemRoot%\System32\shell32.dll,137'; $sc.Description='Noval Gateway'; $sc.Save() }"
if errorlevel 1 echo [警告] 快捷方式创建失败，可手动运行 %TARGET%\start.bat

echo.
echo 安装完成。
echo   启动: 双击桌面 "Noval Gateway"，或运行 %TARGET%\start.bat
echo   环境: 启动时可选择 dev / prod
echo   卸载: 运行 %TARGET%\uninstall.bat 清理快捷方式
echo.
pause
exit /b 0
