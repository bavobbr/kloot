@echo off
setlocal
cd /d "%~dp0"
set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
set "JAVA_HOME=%LOCALAPPDATA%\Android\jdk-21"
set "PATH=%ANDROID_HOME%\platform-tools;%JAVA_HOME%\bin;%PATH%"
if /i "%~1"=="pair" goto pair
if /i "%~1"=="run" goto run
echo Use watch.cmd pair IP:PAIRING_PORT or watch.cmd run IP:DEBUGGING_PORT
exit /b 1
:pair
adb pair "%~2"
exit /b %errorlevel%
:run
adb connect "%~2" || exit /b 1
adb -s "%~2" shell pm list features | findstr /x "feature:android.hardware.type.watch" >nul || exit /b 1
call gradlew.bat :app:assembleDebug || exit /b 1
adb -s "%~2" install --no-streaming -r "%LOCALAPPDATA%\Android\OrbitBuild\app\outputs\apk\debug\app-debug.apk" || exit /b 1
adb -s "%~2" shell am start -W -n dev.bavon.orbit/.MainActivity
