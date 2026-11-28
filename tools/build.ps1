param(
    [string[]]$Tasks = @("assembleDebug", "assembleRelease")
)
$ErrorActionPreference = "Stop"

function Find-AndroidSdk {
    foreach ($candidate in @(
        $env:ANDROID_HOME,
        $env:ANDROID_SDK_ROOT,
        (Join-Path $env:LOCALAPPDATA "AndroidDev\sdk"),
        (Join-Path $env:LOCALAPPDATA "Android\Sdk")
    )) {
        if ($candidate -and (Test-Path (Join-Path $candidate "platform-tools"))) {
            return (Resolve-Path $candidate).Path
        }
    }
    return $null
}

function Find-Jdk {
    if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
        return $env:JAVA_HOME
    }
    $dev = Join-Path $env:LOCALAPPDATA "AndroidDev"
    if (Test-Path $dev) {
        $jdk = Get-ChildItem $dev -Directory -Filter "jdk-21*" -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending | Select-Object -First 1
        if ($jdk) { return $jdk.FullName }
    }
    return $null
}

$project = Split-Path $PSScriptRoot -Parent
Set-Location $project

$sdk = Find-AndroidSdk
if (-not $sdk) {
    throw "No se encontro el Android SDK. Define ANDROID_HOME o instala el SDK."
}
$jdk = Find-Jdk
if (-not $jdk) {
    throw "No se encontro JDK 21. Define JAVA_HOME o instala Temurin 21."
}

$env:JAVA_HOME = $jdk
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
$env:Path = "$jdk\bin;$sdk\platform-tools;$sdk\build-tools\35.0.0;$env:Path"

$missing = @()
if (-not (Test-Path (Join-Path $project "app\libs\sherpa-onnx.aar"))) {
    $missing += "app\libs\sherpa-onnx.aar"
}
foreach ($name in @("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt")) {
    if (-not (Test-Path (Join-Path $project "app\src\main\assets\whisper-base\$name"))) {
        $missing += "app\src\main\assets\whisper-base\$name"
    }
}
if ($missing.Count -gt 0) {
    Write-Host "Faltan binarios que no se versionan en Git:" -ForegroundColor Yellow
    $missing | ForEach-Object { Write-Host "  $_" }
    Write-Host "Ejecuta: powershell -ExecutionPolicy Bypass -File tools\download-models.ps1" -ForegroundColor Yellow
    exit 2
}

if (-not (Test-Path (Join-Path $project "local.properties"))) {
    "sdk.dir=$($sdk.Replace('\','\\'))" | Set-Content -Encoding ASCII (Join-Path $project "local.properties")
}

Write-Host "JAVA_HOME=$jdk"
Write-Host "ANDROID_HOME=$sdk"
Write-Host "Gradle tasks: $($Tasks -join ', ')"
& "$project\gradlew.bat" --no-daemon @Tasks
exit $LASTEXITCODE
