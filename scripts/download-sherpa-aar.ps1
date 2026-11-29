$ErrorActionPreference = "Stop"

$libsDir = Join-Path (Split-Path $PSScriptRoot -Parent) "app\libs"
New-Item -ItemType Directory -Force -Path $libsDir | Out-Null

$target = Join-Path $libsDir "sherpa-onnx-2.0.3.aar"
$url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-2.0.3.aar"

if (Test-Path $target) {
    Write-Host "Already present: $target" -ForegroundColor Green
    exit 0
}

Write-Host "Downloading sherpa-onnx-2.0.3.aar (~51 MB)..." -ForegroundColor Cyan
Invoke-WebRequest -Uri $url -OutFile $target -UseBasicParsing
Write-Host "Saved to $target" -ForegroundColor Green
