@echo off
setlocal
set "PROJ=%~dp0"
set "JAVA_HOME=%LOCALAPPDATA%\Programs\Android Studio\jbr"
set "GRADLE=%USERPROFILE%\gradle-9.9.4\bin\gradle.bat"
set "APK=%PROJ%app\build\outputs\apk\debug\AutoSplit-debug.apk"

if not exist "%JAVA_HOME%\bin\javac.exe" goto nojava
if not exist "%GRADLE%" goto nogradle

echo JAVA_HOME = %JAVA_HOME%
echo GRADLE    = %GRADLE%
echo.

call "%GRADLE%" --stop
cd /d "%PROJ%"
call "%GRADLE%" assembleDebug --no-daemon --console=plain

if exist "%PROJ%app\build\outputs\apk\debug\app-debug.apk" (
  if exist "%APK%" del /q "%APK%"
  copy /Y "%PROJ%app\build\outputs\apk\debug\app-debug.apk" "%APK%" >nul
)

echo.
echo ==================================================
if exist "%APK%" goto ok
echo [FAIL] no apk generated
goto end

:ok
echo [OK] APK: %APK%
goto end

:nojava
echo [ERR] JDK not found: %JAVA_HOME%
goto end

:nogradle
echo [ERR] Gradle not found: %GRADLE%
goto end

:end
echo ==================================================
pause
