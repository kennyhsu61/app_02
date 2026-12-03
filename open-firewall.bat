@echo off
REM Opens inbound TCP 8081/8444 for Life Admin API (run once, needs admin)
net session >nul 2>&1
if errorlevel 1 (
  echo Requesting administrator permission ...
  powershell -NoProfile -Command "Start-Process -Verb RunAs -FilePath '%~f0'"
  exit /b
)
netsh advfirewall firewall delete rule name="Life Admin API" >nul 2>&1
netsh advfirewall firewall add rule name="Life Admin API" dir=in action=allow protocol=TCP localport=8081,8444 profile=any
if errorlevel 1 (echo [ERROR] Failed to add firewall rule.) else (echo Firewall rule "Life Admin API" added: TCP 8081, 8444 allowed.)
ping -n 6 127.0.0.1 >nul
