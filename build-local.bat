@echo off
setlocal
echo ===============================================================
echo  Testing & Building Linkly Windows Agent + Agent.Sim (.NET 8)
echo ===============================================================

where dotnet >nul 2>nul
if errorlevel 1 (
  echo [ERROR] .NET 8 SDK not found. Install from https://dotnet.microsoft.com/download/dotnet/8.0
  pause
  exit /b 1
)

pushd "%~dp0windows-agent"
dotnet test Tests\LinklyAgent.Tests.csproj -c Release
if errorlevel 1 (
  popd
  echo [FAILED] Unit tests failed.
  pause
  exit /b 1
)

dotnet publish LinklyAgent.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -o "%~dp0dist"
if errorlevel 1 (
  popd
  echo [FAILED] Linkly-Windows-Agent.exe publish failed.
  pause
  exit /b 1
)

dotnet publish Agent.Sim\Agent.Sim.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -o "%~dp0dist"
set SIM_EXIT=%errorlevel%
popd

if not "%SIM_EXIT%"=="0" (
  echo [FAILED] Linkly-Agent-Sim.exe publish failed.
  pause
  exit /b %SIM_EXIT%
)

echo.
echo [SUCCESS] Built:
echo   "%~dp0dist\Linkly-Windows-Agent.exe"
echo   "%~dp0dist\Linkly-Agent-Sim.exe"
pause
