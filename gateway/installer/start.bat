@echo off
chcp 936 >nul
setlocal EnableExtensions
cd /d "%~dp0"
title Noval Gateway

rem ==========================================================
rem  Noval Gateway 启动器
rem  用法:  start.bat           弹出菜单选择环境
rem         start.bat dev       直接以开发环境启动
rem         start.bat prod      直接以生产环境启动
rem  配置:  config\application*.yml  外部配置文件
rem         config\env.*.bat         可选的环境变量覆盖
rem ==========================================================

set "PROFILE="
if /i "%~1"=="dev"   set "PROFILE=dev"
if /i "%~1"=="--dev" set "PROFILE=dev"
if /i "%~1"=="prod"  set "PROFILE=prod"
if /i "%~1"=="--prod" set "PROFILE=prod"

if not "%~1"=="" if not defined PROFILE goto :bad_arg
if not defined PROFILE goto :menu
goto :start_profile

:bad_arg
echo [错误] 未知环境参数: %~1
echo 用法: start.bat [dev^|prod]
pause
exit /b 2

:menu
cls
echo ==========================================================
echo   Noval Gateway 启动器 - 选择运行环境
echo ==========================================================
echo    [1] dev  - 开发环境  (数据库 gateway-db-dev, 详细日志)
echo    [2] prod - 生产环境  (数据库 gateway-db)
echo.
set "CHOICE="
set /p "CHOICE=请输入 1 或 2 [默认 2]: "
if not defined CHOICE set "CHOICE=2"
if "%CHOICE%"=="1" set "PROFILE=dev"
if "%CHOICE%"=="2" set "PROFILE=prod"
if defined PROFILE goto :start_profile
echo [错误] 无效选择: %CHOICE%
pause
exit /b 2

:start_profile
if not exist "%~dp0app\gateway.jar" (
    echo [错误] 未找到 app\gateway.jar，安装包可能不完整。
    pause
    exit /b 4
)
if not exist "data" mkdir "data"
if not exist "logs" mkdir "logs"

set "ENV_FILE=%~dp0config\env.%PROFILE%.bat"
if not exist "%ENV_FILE%" goto :no_env
echo [env] 加载环境变量: %ENV_FILE%
call "%ENV_FILE%"
goto :find_java

:no_env
echo [env] 未找到 %ENV_FILE%，使用 config\application*.yml 与 jar 内置配置

:find_java
set "JAVA_EXE="
if exist "%~dp0jre\bin\java.exe" set "JAVA_EXE=%~dp0jre\bin\java.exe"
if defined JAVA_EXE goto :java_ready
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA_EXE=%JAVA_HOME%\bin\java.exe"
if defined JAVA_EXE goto :java_ready
for /f "delims=" %%J in ('where java.exe 2^>nul') do if not defined JAVA_EXE set "JAVA_EXE=%%J"
if defined JAVA_EXE goto :java_ready
echo.
echo [错误] 未找到 Java。请安装 Java 8 或更高版本并加入 PATH，
echo        或设置 JAVA_HOME，或把 JRE 放到本目录的 jre\ 子目录。
pause
exit /b 3

:java_ready
if not defined JAVA_OPTS set "JAVA_OPTS=-Xms256m -Xmx1024m"
set "PORT_ARGS="
if defined GATEWAY_PORT set "PORT_ARGS=--server.port=%GATEWAY_PORT%"

echo ----------------------------------------------------------
echo   环境 : %PROFILE%
echo   Java : %JAVA_EXE%
if not defined GATEWAY_PORT goto :banner_cfg
echo   端口 : %GATEWAY_PORT%  (环境变量覆盖)
echo   地址 : http://localhost:%GATEWAY_PORT%/swagger-ui.html
goto :banner_done
:banner_cfg
echo   端口 : 见 config\application.yml
echo   地址 : http://localhost:8082/swagger-ui.html
:banner_done
echo   配置 : config\application*.yml  ^(改完重启即生效^)
echo   停止 : Ctrl+C
echo ----------------------------------------------------------
echo.

"%JAVA_EXE%" -Dfile.encoding=UTF-8 %JAVA_OPTS% -jar "%~dp0app\gateway.jar" --spring.profiles.active=%PROFILE% %PORT_ARGS%
set "RC=%ERRORLEVEL%"

echo.
echo [gateway] 已退出，返回码 %RC%
pause
exit /b %RC%
