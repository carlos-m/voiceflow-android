param(
    [switch]$Force
)
$ErrorActionPreference = "Stop"

# Descarga los binarios que no se versionan en Git por tamaño:
#   - sherpa-onnx AAR (52 MB)
#   - Whisper base int8 (161 MB en total)
#   - Silero VAD (0,6 MB)
# Verifica SHA-256 y no vuelve a descargar lo que ya esta correcto.

$project = Split-Path $PSScriptRoot -Parent
$libs = Join-Path $project "app\libs"
$whisper = Join-Path $project "app\src\main\assets\whisper-base"
$assets = Join-Path $project "app\src\main\assets"
New-Item -ItemType Directory -Force -Path $libs, $whisper | Out-Null

$files = @(
    @{
        Name = "sherpa-onnx.aar"
        Path = Join-Path $libs "sherpa-onnx.aar"
        Url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-2.0.3.aar"
        Hash = "4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50"
    },
    @{
        Name = "base-encoder.int8.onnx"
        Path = Join-Path $whisper "base-encoder.int8.onnx"
        Url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main/base-encoder.int8.onnx"
        Hash = "0b8fb1304b6109976038efff5ace81720e00386f3ff6b54ee8c75291ca0a1e11"
    },
    @{
        Name = "base-decoder.int8.onnx"
        Path = Join-Path $whisper "base-decoder.int8.onnx"
        Url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main/base-decoder.int8.onnx"
        Hash = "9759d217388a01b3a4c7c15533201067b48ae819c4daafc8624e64b9409dc02d"
    },
    @{
        Name = "base-tokens.txt"
        Path = Join-Path $whisper "base-tokens.txt"
        Url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main/base-tokens.txt"
        Hash = "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126"
    },
    @{
        Name = "silero_vad.onnx"
        Path = Join-Path $assets "silero_vad.onnx"
        Url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"
        Hash = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"
    }
)

function Test-Hash([string]$path, [string]$expected) {
    if (-not (Test-Path $path)) { return $false }
    $actual = (Get-FileHash $path -Algorithm SHA256).Hash.ToLowerInvariant()
    return $actual -eq $expected
}

foreach ($file in $files) {
    if (-not $Force -and (Test-Hash $file.Path $file.Hash)) {
        Write-Host "OK      $($file.Name)"
        continue
    }
    Write-Host "Bajando $($file.Name)..." -ForegroundColor Cyan
    $tmp = "$($file.Path).part"
    if (Test-Path $tmp) { Remove-Item $tmp -Force }
    Invoke-WebRequest -Uri $file.Url -OutFile $tmp -UseBasicParsing
    $actual = (Get-FileHash $tmp -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actual -ne $file.Hash) {
        Remove-Item $tmp -Force
        throw "SHA-256 incorrecto para $($file.Name): $actual"
    }
    Move-Item $tmp $file.Path -Force
    Write-Host "OK      $($file.Name)" -ForegroundColor Green
}

Write-Host ""
Write-Host "Binarios listos. Ya puedes compilar:" -ForegroundColor Green
Write-Host "  powershell -ExecutionPolicy Bypass -File tools\build.ps1"
