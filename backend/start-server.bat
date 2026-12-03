@echo off
REM Start Life Admin API server (Ctrl+C to stop)
cd /d "%~dp0"
set "GOPATH=%USERPROFILE%\go"
set "GOMODCACHE=%USERPROFILE%\go\pkg\mod"
docker start gm-redis >nul 2>&1
if errorlevel 1 (
  echo [ERROR] Redis container gm-redis not running. Please start Docker Desktop first.
  pause
  exit /b 1
)
echo Starting server on :8081 HTTP and :8444 HTTPS ...
go run ./cmd/server -config config.yaml
pause
