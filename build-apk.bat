@echo off
setlocal
cd /d "%~dp0"

set "JAVA_HOME=%~dp0tools\jdk17\jdk-17.0.21+9"
set "GRADLE_HOME=%~dp0tools\gradle\gradle-8.7"
set "GRADLE_USER_HOME=%~dp0.gradle-home"
set "ANDROID_USER_HOME=%~dp0.android-home"
set "TMP=%~dp0.build-tmp"
set "TEMP=%~dp0.build-tmp"
set "GRADLE_OPTS=-Dorg.gradle.native=false -Djava.io.tmpdir=%~dp0.build-tmp"

if not exist "%JAVA_HOME%\bin\java.exe" (
    echo [ERROR] Bundled JDK not found at %JAVA_HOME%
    exit /b 1
)
if not exist "%GRADLE_HOME%\bin\gradle.bat" (
    echo [ERROR] Bundled Gradle not found at %GRADLE_HOME%
    exit /b 1
)
if not exist "%~dp0.build-tmp" mkdir "%~dp0.build-tmp"

set "PATH=%JAVA_HOME%\bin;%PATH%"
call "%GRADLE_HOME%\bin\gradle.bat" --no-daemon --console=plain :app:assembleDebug
if errorlevel 1 (
    echo.
    echo [FAILED] See the Gradle output above.
    exit /b 1
)

copy /Y "%~dp0app\build\outputs\apk\debug\app-debug.apk" "%~dp0app-debug.apk" >nul
echo.
echo [OK] APK: %~dp0app-debug.apk
exit /b 0
