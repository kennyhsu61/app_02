@echo off
setlocal EnableDelayedExpansion
title Life Admin - Start All Services
cd /d "%~dp0backend"

echo ==========================================================
echo   Life Admin (APP_02) - start all services
echo   Docker Desktop -^> Redis (gm-redis) -^> API :8081 / :8444
echo ==========================================================
echo.

REM ---------- 1. Docker Desktop ----------
docker info >nul 2>&1
if not errorlevel 1 goto docker_ok
echo [1/3] Starting Docker Desktop ...
set "DOCKER_EXE=%ProgramFiles%\Docker\Docker\Docker Desktop.exe"
if not exist "!DOCKER_EXE!" (
  echo [ERROR] Docker Desktop not found: !DOCKER_EXE!
  goto fail
)
start "" "!DOCKER_EXE!"
set /a tries=0
:wait_docker
set /a tries+=1
if !tries! gtr 60 (
  echo [ERROR] Docker did not become ready within 3 minutes.
  goto fail
)
ping -n 4 127.0.0.1 >nul
docker info >nul 2>&1
if errorlevel 1 goto wait_docker
:docker_ok
echo [1/3] Docker is running.

REM ---------- 2. Redis container ----------
docker start gm-redis >nul 2>&1
if errorlevel 1 (
  echo [2/3] Container gm-redis not found, creating it ...
  docker compose -f "%~dp0..\APP_01\backend\docker\docker-compose.yml" --env-file "%~dp0..\APP_01\backend\docker\.env" up -d
  if errorlevel 1 (
    echo [ERROR] Failed to create Redis container.
    goto fail
  )
)
echo [2/3] Redis gm-redis is running.

REM ---------- 3. API server ----------
netstat -ano | findstr /R /C:":8081 .*LISTENING" >nul
if not errorlevel 1 (
  echo [3/3] API is already running on :8081.
  goto health
)
if not exist "bin\life-api.exe" (
  echo [3/3] Building API ...
  set "GOPATH=%USERPROFILE%\go"
  set "GOMODCACHE=%USERPROFILE%\go\pkg\mod"
  go build -o bin\life-api.exe .\cmd\server
  if errorlevel 1 (
    echo [ERROR] Build failed.
    goto fail
  )
)
echo [3/3] Starting API (new window "Life Admin API" - close it to stop) ...
start "Life Admin API" cmd /k bin\life-api.exe -config config.yaml

REM ---------- health check ----------
:health
set /a tries=0
:wait_api
set /a tries+=1
if !tries! gtr 20 (
  echo [ERROR] API did not respond. Check the "Life Admin API" window for errors.
  goto fail
)
ping -n 2 127.0.0.1 >nul
curl -s http://127.0.0.1:8081/healthz | findstr /C:"\"code\":0" >nul
if errorlevel 1 goto wait_api

echo.
echo ==========================================================
echo   All services are up.
echo     HTTP  : http://127.0.0.1:8081   (test APK)
echo     HTTPS : https://127.0.0.1:8444  (release APK)
echo   To stop: run stop-all.bat or close the "Life Admin API" window.
echo ==========================================================
echo This window closes in 10 seconds.
ping -n 11 127.0.0.1 >nul
exit /b 0

:fail
echo.
echo Startup failed.
pause
exit /b 1
