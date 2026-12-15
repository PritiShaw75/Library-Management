@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\start-web.ps1" -OpenBrowser %*
