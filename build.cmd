@echo off
chcp 65001 >nul
rem ============================================================
rem  N1遥控器 一键打包
rem  双击本文件即可，产物在 out\ 目录
rem  实际逻辑在 build.ps1，本文件只负责以放行策略调用它
rem ============================================================
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build.ps1"
echo.
pause
