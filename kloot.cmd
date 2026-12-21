@echo off
setlocal
cd /d "%~dp0"
set "JAVA_HOME=%LOCALAPPDATA%\Android\jdk-21"
set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
set "OUT=%LOCALAPPDATA%\Android\Kloot\relay-build\stage"
call gradlew.bat -p client stage --quiet
if errorlevel 1 exit /b 1
if "%~1"=="" (
  "%JAVA_HOME%\bin\java.exe" -cp "%OUT%;%OUT%\*" Kloot --test
) else (
  "%JAVA_HOME%\bin\java.exe" -cp "%OUT%;%OUT%\*" Kloot %*
)
