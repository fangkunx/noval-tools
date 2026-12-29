@echo off
chcp 936 >nul
setlocal
title Noval Gateway 卸载
echo ==========================================================
echo   Noval Gateway 卸载
echo ==========================================================
powershell -NoProfile -ExecutionPolicy Bypass -Command "$n=0; foreach($d in @([Environment]::GetFolderPath('Desktop'),[Environment]::GetFolderPath('Programs'))){ $p=Join-Path $d 'Noval Gateway.lnk'; if(Test-Path $p){ Remove-Item $p -Force; Write-Host ('Removed: ' + $p); $n++ } }; if($n -eq 0){ Write-Host 'No shortcuts found.' }"
echo.
echo 快捷方式已清理。如需彻底卸载:
echo   1. 先停止正在运行的 gateway (关闭启动窗口或 Ctrl+C)
echo   2. 手动删除安装目录，默认 %%LOCALAPPDATA%%\NovalGateway
echo 注意: data 目录内是数据库文件，删除后数据不可恢复。
echo.
pause
exit /b 0
