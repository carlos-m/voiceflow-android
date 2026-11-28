param(
    [string]$Serial = "",
    [ValidateSet("debug", "release")]
    [string]$Variant = "debug",
    [switch]$EnableAccessibility,
    [switch]$Launch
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
$apk = Join-Path $project "app\build\outputs\apk\$Variant\app-$Variant.apk"

if (-not (Test-Path $apk)) {
    throw "No existe $apk. Ejecuta primero tools\build.ps1"
}

$target = @()
if ($Serial) { $target = @("-s", $Serial) }

& $adb @target wait-for-device
$model = (& $adb @target shell getprop ro.product.model).Trim()
$release = (& $adb @target shell getprop ro.build.version.release).Trim()
$sdk = (& $adb @target shell getprop ro.build.version.sdk).Trim()
if (-not $model) { throw "No hay dispositivo ADB conectado/autorizado." }

Write-Host "Instalando $Variant en $model (Android $release / API $sdk)"
& $adb @target install -r -g $apk
if ($LASTEXITCODE -ne 0) { throw "adb install falló" }

# Permisos runtime (en API < 33 POST_NOTIFICATIONS no existe; se ignora el error).
& $adb @target shell pm grant com.voiceflow.spike android.permission.RECORD_AUDIO 2>$null
& $adb @target shell pm grant com.voiceflow.spike android.permission.POST_NOTIFICATIONS 2>$null

if ($EnableAccessibility) {
    Write-Host "Activando el servicio por ADB (puede estar bloqueado por restricted settings)."
    & $adb @target shell settings put secure enabled_accessibility_services `
        "com.voiceflow.spike/com.voiceflow.spike.VoiceFlowAccessibilityService"
    & $adb @target shell settings put secure accessibility_enabled 1
    Write-Host "Si en Android 13+ no arranca: Ajustes > Apps > VoiceFlow Spike > menu > Allow restricted settings."
}

if ($Launch) {
    & $adb @target shell monkey -p com.voiceflow.spike -c android.intent.category.LAUNCHER 1 | Out-Null
}

Write-Host ""
Write-Host "Siguiente:"
Write-Host "  1. Abre VoiceFlow Spike y concede micrófono/notificaciones."
Write-Host "  2. Ajustes > Accesibilidad > VoiceFlow: burbuja de dictado > Activar."
Write-Host "  3. Prueba en WhatsApp, Chrome y Notas; usa tools\test-on-device.ps1 para recoger logs."
