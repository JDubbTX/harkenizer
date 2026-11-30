param(
    [string]$OutFile = "harkenizer-upload.jks",
    [string]$Alias = "harkenizer-upload",
    [string]$DName = "CN=Harkenizer, OU=Mobile, O=Harkenizer, L=Austin, ST=TX, C=US"
)

$ErrorActionPreference = "Stop"

$jdkBin = Join-Path $env:LOCALAPPDATA "Android\jdk17\bin"
$keytool = Join-Path $jdkBin "keytool.exe"
if (-not (Test-Path $keytool)) {
    $keytool = "keytool"
}

if (Test-Path $OutFile) {
    Write-Host "Using existing keystore: $OutFile" -ForegroundColor Yellow
} else {
    $pw = Read-Host -Prompt "Enter a strong keystore password (remember it for KEYSTORE_PASSWORD & KEY_PASSWORD)"
    if ([string]::IsNullOrWhiteSpace($pw)) {
        throw "Password cannot be blank."
    }

    & $keytool -genkeypair `
        -v `
        -keystore $OutFile `
        -alias $Alias `
        -keyalg RSA `
        -keysize 2048 `
        -validity 10000 `
        -storepass $pw `
        -keypass $pw `
        -dname $DName

    if ($LASTEXITCODE -ne 0) {
        throw "keytool failed with exit code $LASTEXITCODE"
    }
    Write-Host "`nGenerated upload keystore at: $OutFile (git-ignored)" -ForegroundColor Green
}

$bytes = [System.IO.File]::ReadAllBytes((Resolve-Path $OutFile))
$b64 = [System.Convert]::ToBase64String($bytes)

Write-Host "`n=== GitHub Secrets to Add (Settings -> Secrets and variables -> Actions) ===" -ForegroundColor Cyan
Write-Host "KEY_ALIAS        = $Alias"
Write-Host "KEYSTORE_BASE64  = (copied to clipboard!)"
Set-Clipboard -Value $b64
Write-Host "Back up $OutFile safely outside this repo (e.g. password manager / encrypted drive)!" -ForegroundColor Yellow
