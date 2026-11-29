param(
    [switch]$Install
)

$ErrorActionPreference = "Stop"

if (-not $env:JAVA_HOME -and (Test-Path "$env:LOCALAPPDATA\Android\jdk17")) {
    $env:JAVA_HOME = "$env:LOCALAPPDATA\Android\jdk17"
}
if (-not $env:ANDROID_HOME -and (Test-Path "$env:LOCALAPPDATA\Android\Sdk")) {
    $env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
}

$aarPath = Join-Path $PSScriptRoot "app\libs\sherpa-onnx-2.0.3.aar"
if (-not (Test-Path $aarPath)) {
    Write-Host "Sherpa-ONNX AAR missing — downloading automatically..." -ForegroundColor Yellow
    & "$PSScriptRoot\scripts\download-sherpa-aar.ps1"
}

Write-Host "Building Harkenizer debug APK..." -ForegroundColor Cyan
& "$PSScriptRoot\gradlew.bat" assembleDebug

$apkPath = Join-Path $PSScriptRoot "app\build\outputs\apk\debug\app-debug.apk"
if (-not (Test-Path $apkPath)) {
    throw "APK not found at $apkPath"
}

Write-Host "APK built successfully: $apkPath" -ForegroundColor Green

if ($Install) {
    $adb = if ($env:ANDROID_HOME) { "$env:ANDROID_HOME\platform-tools\adb.exe" } else { "adb" }
    Write-Host "Installing APK via adb..." -ForegroundColor Cyan
    & $adb install -r $apkPath
    Write-Host "Installed! Launch Harkenizer on your Android phone." -ForegroundColor Green
}
