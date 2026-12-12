# Publicar en GitHub

Este repositorio está preparado para publicarse sin datos personales ni secretos.

## Qué no se sube

`.gitignore` excluye y el checker verifica:

- `keystore.properties`, `keystore/`, `*.jks`, `*.p12`, `*.pfx`, `*.pem`, `*.key`.
- `local.properties` (ruta del SDK de esta máquina).
- `reports/` (capturas, logs, `getprop`, datos del dispositivo).
- `app/src/main/assets/vocabulary.local.txt` (vocabulario privado opcional).
- `app/libs/*.aar`, los pesos de Whisper y `silero_vad.onnx` (binarios grandes; se descargan con
  `tools/download-models.ps1`).
- Builds, `.gradle`, `.kotlin`, `.idea`, APK/AAB y logs.

## Antes de cada push

```powershell
powershell -ExecutionPolicy Bypass -File tools\check-public.ps1
```

Si el checker falla, **no hagas push**. Revisa la ruta indicada.

> **Antes de publicar un APK:** elimina o renombra `app/src/main/assets/vocabulary.local.txt`.
> Git no lo sube, pero los assets sí se empaquetan dentro del APK y ese archivo contiene tu
> vocabulario privado.

## Publicar el APK de descarga

El APK público de esta release se generó sin `vocabulary.local.txt` y se firmó con el keystore
público local `.private/voiceflow-public.jks` (ignorado por Git). Guarda ese keystore y su
`.private/voiceflow-public.properties` para firmar futuras actualizaciones; si se pierden, los
usuarios tendrán que desinstalar e instalar de nuevo.

**Cambio de firma en 0.1.6:** el keystore público se regeneró. Las instalaciones anteriores
(firmadas con el keystore antiguo) deben desinstalarse una vez; a partir de 0.1.6 las siguientes
actualizaciones se instalan encima con normalidad.

```powershell
# 1. Compila sin el vocabulario privado
Move-Item app\src\main\assets\vocabulary.local.txt .private\vocabulary.local.txt -Force
.\gradlew.bat clean assembleRelease

# 2. Firma con el keystore público (los valores están en .private\voiceflow-public.properties)
#    Usa apksigner del build-tools 35.0.0. Sin keystore.properties Gradle genera *-unsigned.apk.
apksigner sign --ks .private\voiceflow-public.jks --ks-key-alias voiceflow `
  --ks-pass pass:<storePassword> --key-pass pass:<keyPassword> `
  --out dist\VoiceFlow-Android-0.1.6-public.apk `
  app\build\outputs\apk\release\app-release-unsigned.apk

# 3. Comprueba que el APK solo lleva el vocabulario de ejemplo
#    (assets/vocabulary.txt, sin assets/vocabulary.local.txt)

# 4. Restaura tu vocabulario para tus builds locales
Move-Item .private\vocabulary.local.txt app\src\main\assets\vocabulary.local.txt -Force

# 5. Publica el asset con el nombre exacto del README
gh release create v0.1.6 dist\VoiceFlow-Android-0.1.6-public.apk `
  --title "VoiceFlow Android 0.1.6" `
  --notes "Transcripción incremental por pausas. Cambio de firma: desinstala versiones anteriores."
```

Después, sustituye `TU_USUARIO` y el nombre del repositorio en `README.md`. El enlace
`releases/latest/download/VoiceFlow-Android-0.1.6-public.apk` funcionará cuando el asset exista.

## Ajustar los enlaces del README

Cuando crees el repositorio, sustituye el usuario y el nombre del repo:

```powershell
$user = "tu-usuario"
$repo = "voiceflow-android"
$text = Get-Content README.md -Raw
$text = $text.Replace("TU_USUARIO", $user).Replace("voiceflow-android", $repo)
Set-Content README.md $text -Encoding UTF8
```
## Primera publicación

```powershell
git init -b main
git add .
powershell -ExecutionPolicy Bypass -File tools\check-public.ps1
git status --short
git commit -m "VoiceFlow Android spike"
git remote add origin https://github.com/<usuario>/<repositorio>.git
git push -u origin main
```

No uses `git add -f` sobre rutas ignoradas. Si ya publicaste una versión con secretos, rota la
contraseña del keystore y los tokens afectados: borrar el archivo en un commit posterior no los
elimina del historial.

## Clonar y compilar

```powershell
powershell -ExecutionPolicy Bypass -File tools\download-models.ps1
powershell -ExecutionPolicy Bypass -File tools\build.ps1
```

Sin `keystore.properties`, `assembleRelease` genera un APK sin firmar. Para firmar, copia
`keystore.properties.example`, crea tu propio keystore y no lo subas.
