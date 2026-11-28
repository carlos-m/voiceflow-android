param(
    [switch]$AllFiles
)
$ErrorActionPreference = "Stop"
$project = Split-Path $PSScriptRoot -Parent
Set-Location $project

function Get-Files {
    if (-not $AllFiles -and (Test-Path ".git")) {
        $tracked = & git ls-files
        if ($LASTEXITCODE -eq 0) { return @($tracked) }
    }
    return Get-ChildItem -Recurse -File | Where-Object {
        $_.FullName -notmatch '\\(\.git|\.gradle|\.kotlin|build|reports|keystore)\\' -and
        $_.FullName -notmatch '\\app\\build\\'
    } | ForEach-Object { $_.FullName.Substring($project.Length + 1).Replace('\','/') }
}

$files = Get-Files
$errors = New-Object System.Collections.Generic.List[string]

$forbiddenPaths = @(
    'keystore.properties',
    'local.properties',
    'app/src/main/assets/vocabulary.local.txt',
    'app/libs/sherpa-onnx.aar',
    'app/src/main/assets/whisper-base/base-encoder.int8.onnx',
    'app/src/main/assets/whisper-base/base-decoder.int8.onnx',
    'app/src/main/assets/whisper-base/base-tokens.txt'
)
foreach ($f in $files) {
    foreach ($p in $forbiddenPaths) {
        if ($f -eq $p) { $errors.Add("Ruta prohibida versionada: $f") }
    }
    if ($f -match '(^|/)(keystore|reports)/' -or $f -match '\.(jks|keystore|p12|pfx|pem|key)$') {
        $errors.Add("Material sensible versionado: $f")
    }
}

$rules = @(
    @{ Name = 'Ruta de usuario de Windows'; Pattern = 'C:\\Users\\' },
    @{ Name = 'Cuenta AzureAD'; Pattern = 'AzureAD\\' },
    @{ Name = 'IP privada'; Pattern = '192\.168\.\d{1,3}\.\d{1,3}' },
    @{ Name = 'Serial ADB'; Pattern = 'adb-[a-z0-9]{10,}' },
    @{ Name = 'Token OpenAI'; Pattern = 'sk-[A-Za-z0-9]{16,}' },
    @{ Name = 'Bearer largo'; Pattern = 'Bearer\s+[A-Za-z0-9._-]{20,}' },
    @{ Name = 'Token GitHub'; Pattern = '(ghp_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{30,})' },
    @{ Name = 'Token Slack'; Pattern = 'xox[baprs]-[A-Za-z0-9-]{10,}' },
    @{ Name = 'Clave Google'; Pattern = 'AIza[0-9A-Za-z_-]{35}' },
    @{ Name = 'Clave privada'; Pattern = '-----BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY-----' },
    @{ Name = 'Password de keystore'; Pattern = '(store|key)Password\s*=\s*(?!change-me|<)[^\s#]+' }
)

$textExtensions = @('.md','.kt','.kts','.java','.xml','.json','.txt','.ps1','.bat','.cmd','.sh','.properties','.yml','.yaml','.gitignore','.example')
foreach ($f in $files) {
    if ($f -eq 'tools/check-public.ps1') { continue }
    $ext = [System.IO.Path]::GetExtension($f).ToLowerInvariant()
    if ($textExtensions -notcontains $ext -and [System.IO.Path]::GetFileName($f) -notmatch '^\.') { continue }
    $path = Join-Path $project $f
    if (-not (Test-Path $path)) { continue }
    $lineNo = 0
    foreach ($line in [System.IO.File]::ReadLines($path)) {
        $lineNo++
        foreach ($rule in $rules) {
            if ($rule.Name -eq 'Password de keystore' -and $f -notmatch '\.(properties|example)$') {
                continue
            }
            if ($line -match $rule.Pattern) {
                $errors.Add("$($rule.Name): ${f}:$lineNo")
            }
        }
    }
}

if ($errors.Count -gt 0) {
    Write-Host "Se encontraron posibles datos privados:" -ForegroundColor Red
    $errors | Sort-Object -Unique | ForEach-Object { Write-Host "  $_" }
    exit 1
}

Write-Host "OK: no se detectaron secretos, rutas personales ni binarios privados." -ForegroundColor Green
