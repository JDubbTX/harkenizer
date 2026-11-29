@echo off
title Harkenizer PC Test Phone
set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
set "ANDROID_SDK_ROOT=%LOCALAPPDATA%\Android\Sdk"
set "ADB=%ANDROID_HOME%\platform-tools\adb.exe"
set "SCRCPY=%LOCALAPPDATA%\Android\scrcpy\scrcpy.exe"

echo Starting ADB...
"%ADB%" start-server >nul 2>&1

"%ADB%" devices | findstr /C:"emulator-" >nul
if errorlevel 1 (
    echo Starting virtual Android phone with PC microphone enabled...
    del /q "%USERPROFILE%\.android\avd\Harkenizer_TestPhone.avd\*.lock" 2>nul
    start "" /MIN cmd /c ""%ANDROID_HOME%\emulator\emulator.exe" -avd Harkenizer_TestPhone -no-window -gpu auto -allow-host-audio -no-snapshot-load -netdelay none -netspeed full > "%TEMP%\harkenizer_emu.log" 2>&1"
)

echo Waiting for virtual phone to be ready...
"%ADB%" wait-for-device
:waitloop
for /f "delims=" %%i in ('"%ADB%" shell getprop sys.boot_completed 2^>nul') do set "BOOT=%%i"
if not "%BOOT%"=="1" (
    timeout /t 2 /nobreak >nul
    goto waitloop
)

echo Opening Harkenizer...
"%ADB%" shell input keyevent KEYCODE_WAKEUP >nul 2>&1
"%ADB%" shell wm dismiss-keyguard >nul 2>&1
"%ADB%" shell am start -n "com.harkenizer.app/.MainActivity" >nul 2>&1

echo Launching interactive Harkenizer phone window...
set "ADB=%ADB%"
start "" "%SCRCPY%" --window-title "Harkenizer Test Phone" --max-size 1000 --stay-awake
