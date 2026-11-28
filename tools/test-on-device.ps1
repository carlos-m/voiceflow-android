param(
    [string]$Serial = "",
    [switch]$SkipInstall
)
$ErrorActionPreference = "Stop"

$adbCandidates = @()
if ($env:ANDROID_HOME) { $adbCandidates += Join-Path $env:ANDROID_HOME "platform-tools\adb.exe" }
if ($env:ANDROID_SDK_ROOT) { $adbCandidates += Join-Path $env:ANDROID_SDK_ROOT "platform-tools\adb.exe" }
$adbCandidates += Join-Path $env:LOCALAPPDATA "AndroidDev\sdk\platform-tools\adb.exe"
$adbCandidates += Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
$adb = $adbCandidates | Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
if (-not $adb) {
    $adb = (Get-Command adb -ErrorAction SilentlyContinue).Source
}
if (-not $adb) { throw "No se encontro adb. Instala platform-tools o define ANDROID_HOME." }
$project = Split-Path $PSScriptRoot -Parent
$reports = Join-Path $project "reports"
New-Item -ItemType Directory -Force -Path $reports | Out-Null
$stamp = Get-Date -Format "yyyyMMdd-HHmmss"

$target = @()
if ($Serial) { $target = @("-s", $Serial) }

& $adb @target wait-for-device
$model = (& $adb @target shell getprop ro.product.model).Trim()
$release = (& $adb @target shell getprop ro.build.version.release).Trim()
$sdk = (& $adb @target shell getprop ro.build.version.sdk).Trim()
if (-not $model) { throw "No hay dispositivo ADB conectado/autorizado." }

if (-not $SkipInstall) {
    & (Join-Path $PSScriptRoot "install-device.ps1") -Serial $Serial -Variant debug -Launch
}

$infoFile = Join-Path $reports "device-$stamp.txt"
@(
    "date=$(Get-Date -Format o)"
    "model=$model"
    "android=$release"
    "api=$sdk"
    "soc=$((& $adb @target shell getprop ro.soc.model).Trim())"
    "soc_manufacturer=$((& $adb @target shell getprop ro.soc.manufacturer).Trim())"
    "abi=$((& $adb @target shell getprop ro.product.cpu.abi).Trim())"
    "build=$((& $adb @target shell getprop ro.build.display.id).Trim())"
    "wm_size=$((& $adb @target shell wm size).Trim())"
    "wm_density=$((& $adb @target shell wm density).Trim())"
) | Set-Content -Encoding UTF8 $infoFile

& $adb @target logcat -c
& $adb @target shell am start -n com.voiceflow.spike/.MainActivity | Out-Null

Write-Host ""
Write-Host "==== PRUEBAS MANUALES ===="
Write-Host "1) Onboarding: activa accesibilidad (y Allow restricted settings en Android 13+)."
Write-Host "2) Comprueba burbuja: arrastrar, tocar para grabar/parar, long-press para log."
Write-Host "3) En la app: enfoca 'Texto normal', pulsa 'Insertar prueba'. Repite en el campo password."
Write-Host "4) Pulsa 'Benchmark 5/10/20 s' y espera a que termine."
Write-Host "5) WhatsApp: abre un chat, enfoca el mensaje, dicta 5/10/20 s, comprueba insercion."
Write-Host "6) Chrome: busca un campo de texto (barra o formulario) y repite."
Write-Host "7) Notas: crea una nota, dicta y comprueba seleccion/reemplazo."
Write-Host "8) Login real: enfoca una contrasena; debe bloquear y NO copiar."
Write-Host "9) Fallbacks: en VoiceFlow cambia el modo a 'Forzar pegado' y 'Solo portapapeles'."
Write-Host ""
Read-Host "Pulsa Enter cuando hayas terminado"

$logFile = Join-Path $reports "logcat-$stamp.txt"
& $adb @target logcat -d -v time -s VoiceFlowSpike:I > $logFile
$memFile = Join-Path $reports "meminfo-$stamp.txt"
& $adb @target shell dumpsys meminfo com.voiceflow.spike > $memFile
$accFile = Join-Path $reports "accessibility-$stamp.txt"
& $adb @target shell dumpsys accessibility > $accFile
$screenFile = Join-Path $reports "screen-$stamp.png"
& $adb @target exec-out screencap -p > $screenFile

Write-Host ""
Write-Host "Informe: $infoFile"
Write-Host "Logcat: $logFile"
Write-Host "Memoria: $memFile"
Write-Host "Accesibilidad: $accFile"
Write-Host "Captura: $screenFile"
Write-Host ""
Write-Host "Lineas METRIC/BENCH:"
Get-Content $logFile | Select-String -Pattern "METRIC|BENCH|INSERCION|ASR listo|ERROR" | ForEach-Object { $_.Line }
