$ErrorActionPreference = "Stop"

$env:JAVA_HOME = "$env:LOCALAPPDATA\Android\jdk17"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME

$emulator = "$env:ANDROID_HOME\emulator\emulator.exe"
$adb = "$env:ANDROID_HOME\platform-tools\adb.exe"
$avdmanager = "$env:ANDROID_HOME\cmdline-tools\latest\bin\avdmanager.bat"
$avdName = "Harkenizer_TestPhone"
$apkPath = Join-Path $PSScriptRoot "app\build\outputs\apk\debug\app-debug.apk"

if (-not (Test-Path $emulator)) {
    throw "Android Emulator not found at $emulator"
}
if (-not (Test-Path $apkPath)) {
    throw "APK not found at $apkPath. Run .\build-and-install.ps1 first."
}

# Create virtual phone if needed
$existing = & $emulator -list-avds
if ($existing -notcontains $avdName) {
    Write-Host "Creating virtual Android phone '$avdName'..." -ForegroundColor Cyan
    "no" | & $avdmanager create avd --force --name $avdName --package "system-images;android-35;google_apis;x86_64" --device "pixel_7"
}

# Start emulator if not already running
$running = (& $adb devices) | Select-String "emulator-"
if (-not $running) {
    Write-Host "Launching Android Emulator window on your PC..." -ForegroundColor Cyan
    Start-Process -FilePath $emulator -ArgumentList @("-avd", $avdName, "-allow-host-audio", "-netdelay", "none", "-netspeed", "full")
}

Write-Host "Waiting for virtual phone to finish booting..." -ForegroundColor Cyan
& $adb wait-for-device
do {
    Start-Sleep -Seconds 2
    $booted = (& $adb shell getprop sys.boot_completed 2>$null).Trim()
} while ($booted -ne "1")

Write-Host "Installing Harkenizer onto the virtual phone..." -ForegroundColor Cyan
& $adb install -r $apkPath

Write-Host "Launching Harkenizer..." -ForegroundColor Green
& $adb shell am start -n "com.harkenizer.app/.MainActivity"
Write-Host "Harkenizer is running! Tap 'Test with Mic (Virtual Omi Pendant)' on the virtual phone to try it with your PC mic." -ForegroundColor Green
