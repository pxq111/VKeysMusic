@echo off
setlocal
cd /d "%~dp0"
set "ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
if not exist "%ADB%" (
    set "ADB=adb"
)
echo Checking connected Android device...
"%ADB%" devices
echo.
echo Installing app-debug.apk ...
"%ADB%" install -r "%~dp0app-debug.apk"
if errorlevel 1 (
    echo.
    echo [FAILED] Install failed. Enable USB debugging and unlock the phone, then retry.
    exit /b 1
)
echo.
echo [OK] Installed. Launching VKeys Music...
"%ADB%" shell am start -n com.vkeys.music/.MainActivity
exit /b 0
