@echo off
title Life Admin - Stop Services
echo Stopping Life Admin API ...
taskkill /IM life-api.exe /F >nul 2>&1
if errorlevel 1 (echo API was not running.) else (echo API stopped.)
echo.
echo Redis (gm-redis) is shared with APP_01 and is left running.
ping -n 6 127.0.0.1 >nul
