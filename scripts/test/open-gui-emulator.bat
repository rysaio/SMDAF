@echo off
setlocal
echo Launching SMDAF Android 16 GUI Emulator...
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0open-gui-emulator.ps1" %*
if errorlevel 1 (
    echo.
    echo [ERROR] Failed to launch emulator. Check the messages above or .tmp\emulator-gui.err.log
    pause
    exit /b 1
)
echo.
echo [OK] SMDAF is running in the emulator window.
timeout /t 3 >nul
