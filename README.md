# VoiceFlow Android Spike

[⬇️ **Descargar VoiceFlow Android (APK)**](https://github.com/carlos-m/voiceflow-android/releases/latest/download/VoiceFlow-Android-0.1.6-public.apk)

> **Cambio de firma:** esta versión usa un keystore público nuevo. Si tienes instalada una
> versión anterior, desinstálala antes de instalar 0.1.6 (los ajustes y la clave de IA se pierden).

- APK firmado, ~151 MB, Android 8.0+ (API 26+), arm64-v8a/armeabi-v7a.
- Incluye Whisper y funciona sin conexión. La IA es opcional y solo necesita red si la activas.
- El APK público usa el **vocabulario de ejemplo**, no un vocabulario privado.
- Necesita activar el servicio de Accesibilidad y conceder micrófono/notificaciones.
- Si Xiaomi desactiva Accesibilidad al reiniciar o actualizar, la app muestra un aviso que abre
  los ajustes con un toque.
- SHA-256 del APK: `819eb43ed6bc49860d1bb3e462984e03590b93c995a9ffeb92e6643374bde9dd`

> El enlace apunta a la release de este repositorio. El APK se publica como
> `VoiceFlow-Android-0.1.6-public.apk` (ver `PUBLISHING.md`).

¿Windows? [Descargar VoiceFlow Windows](https://github.com/carlos-m/voiceflow-windows/releases/latest)

Spike de 2 semanas para validar VoiceFlow en Android **sin teclado/IME**:

- Burbuja flotante creada por un `AccessibilityService` con `TYPE_ACCESSIBILITY_OVERLAY` (sin `SYSTEM_ALERT_WINDOW`).
- **Indicador de borde minimalista**: línea fina al 50 % de transparencia; al tocarla se expande a una pastilla con micro y **fondo al 50 % de transparencia**. Se arrastra, se ancla al borde izquierdo/derecho, el chevron apunta al borde y **no se cierra al terminar**. Se oculta si no hay un campo de texto enfocado y, al volver, recupera el estado que dejó el usuario (abierto o cerrado). **Sin mensajes de estado**: solo micro + onda al grabar y un badge “AI” al enviar a la IA.
- Toque = grabar/parar; onda mientras graba, pulso mientras transcribe y badge AI mientras la IA trabaja.
- `AudioRecord` 16 kHz mono PCM16; graba hasta que pulses stop (límite de seguridad de 10 min), sin guardar audio.
- ASR local con **sherpa-onnx v2.0.3 (AAR oficial) + Whisper base int8 multilingual + Silero VAD**. El audio largo se trocea en ventanas de 25 s con solape para que Whisper no corte el final. Además, **mientras grabas se van transcribiendo los trozos ya cerrados**: se cortan en pausas naturales a partir de 5 s (máximo 10 s), así al parar solo queda la última frase.
- **Corrección IA opcional solo texto** con OpenCode Go, xAI Grok, OpenAI o Anthropic Claude y el
  perfil Clarity de Windows. Guía de configuración: [`docs/PROVEEDORES_IA.md`](docs/PROVEEDORES_IA.md).
- **Edición por voz de una selección**: selecciona texto en un campo editable y toca el micro;
  lo que dictes se aplica como instrucción («traducir al inglés», «mejorar redacción», «acortar»…)
  y sustituye solo esa selección. Conserva el idioma del texto seleccionado y solo traduce si la
  instrucción lo pide. Si la IA falla o la selección cambia antes de insertar, el texto original
  no se toca.
- Inserción directa con `ACTION_SET_TEXT` + `ACTION_SET_SELECTION`; fallback portapapeles + `ACTION_PASTE`; último recurso: dejar el texto en el portapapeles.
- **Modo seguro**: oculta la burbuja en banca/pagos/seguridad y bloquea contraseñas sin leerlas, escribirlas, copiarlas ni enviarlas a la IA.
- Log en pantalla y logcat, sin telemetría. La app declara `INTERNET` **solo** para la corrección IA opcional; el audio nunca sale.

> Estado: **probado en un dispositivo real** (Android 14 / API 34, arm64-v8a) y en emulador
> Android 15. APK debug y release firmado. WhatsApp, Chrome, Notas, contraseña, selección, edición
> por voz de selección, banca, fallbacks, indicador de borde e **inferencia IA** verificados.
> Pendiente Android 13/15, más fabricantes y banca dentro de Chrome.

## Verificado en dispositivo real (Android 14)

- Android 14 / API 34, arm64-v8a.
- Carga del modelo: **~1,8 s** (mediana de 3 ejecuciones).
- ASR 5/10/20 s (3 ejecuciones): **1.383/2.431/2.570**, **1.445/2.766/2.886**,
  **1.406/2.674/2.884** ms → mediana **1.406 / 2.674 / 2.884 ms**.
- RSS 5/10/20 s: **552 / 580 / 732 MB**; PSS ~290–411 MB; en reposo ~385 MB.
- Inserción: WhatsApp **66–274 ms** (SET_TEXT, sin “Message”), Chrome **53–132 ms**,
  Notas MIUI **171 ms**, selección reemplazada **340 ms**.
- Contraseña: bloqueada en **124 ms**, `passwordBlocked=true`, `copied=false`.
- Foreground service de micrófono y Silero VAD funcionando en grabaciones reales.
- 4 hilos de ASR resultaron **más lentos** que 2 (se mantiene `numThreads=2`).
- **Indicador de borde**: línea de 28×76 dp al 50 %, expandida a 64×40 dp con **fondo al 50 %**; tap para abrir,
  tap en el micro para grabar, chevron para ocultar, arrastre vertical y cambio de borde.
  Funciona con `systemGestureExclusionRects` para que el gesto "atrás" no se coma el toque.
- **Edición de selección**: selección de «murciélago» + instrucción «traducir al inglés» →
  la IA devolvió «bat» en **1.463 ms**, `SET_TEXT` reemplazó la selección en **169 ms** y el campo
  quedó correcto. Con la selección cambiada durante la espera, la inserción se **abortó** y el
  texto editado se dejó en el portapapeles: el campo original no se modificó.
- **Modo seguro**: al abrir una app bancaria real la ventana de la burbuja desaparece (`0` overlays)
  y vuelve al salir; con el campo de contraseña enfocado, la grabación se bloquea antes de ASR
  (`SEGURIDAD: grabación bloqueada (campo de contraseña)`) y no se envía nada a la IA.
- **IA**: OpenCode Go + `glm-5.3-flash` + Clarity. `Probar IA` devuelve HTTP 200 y el catálogo de
  modelos; inferencia de 86 chars en **870–945 ms**. Pipeline WAV→ASR→IA→inserción: IA **1.250 ms**,
  `aiOk=true`; en vivo: IA **1.747 ms**, inserción 285 ms, `aiOk=true`. Si falla, se inserta el
  texto crudo.
- **UI minimalista**: sin toasts de “Grabando/Transcribiendo/Insertado”. Pastilla de **64×40 dp con fondo al 50 %**
  ajustada a micro + chevron. Máximo dos iconos: en reposo **micro + chevron**; al grabar **solo
  la onda** (el micro desaparece); al enviar a la IA **solo el badge “AI”**; al terminar queda
  abierta esperando otra frase **(sin autocierre)**. Se oculta con el chevron, al cambiar a una
  app sin campo de texto o al perder el foco; al volver recupera el estado anterior (abierto o
  cerrado). Los errores sí muestran un aviso breve.
- **Foreground mic separado** en `MicForegroundService`: el `AccessibilityService` ya no es FGS,
  así MIUI no lo destruye al parar la grabación (verificado: ASR/IA/inserción sin reconexión).
- La clave de IA se configura en la app y se guarda cifrada con Android Keystore.
- El texto “Message” era el placeholder de WhatsApp expuesto como `text`; corregido.
- `INTERNET` se usa **solo** para la IA; el audio sigue siendo local.

La evidencia de las pruebas (`reports/`) no se versiona: contiene capturas, logs y datos del
dispositivo. Se conserva solo en local.

## Verificado en emulador (API 35)

- Carga del modelo: 1,7–2,1 s en caliente (25,8 s en frío tras reiniciar el emulador).
- ASR 5/10/20 s: **809 / 1.371 / 1.659 ms** (x86_64; optimista frente a ARM).
- RSS 530/561/704 MB durante 20 s; ~355 MB en reposo.
- `ACTION_SET_TEXT` en app propia (412 ms), selección reemplazada (225 ms), contraseña bloqueada.
- `ACTION_PASTE` forzado (1.091 ms) y modo solo portapapeles (238 ms).
- Chrome omnibox y búsqueda web; Google Messages “To” y compose.
- Foreground service `microphone` arranca desde accesibilidad; Silero VAD y auto-stop por silencio.
- Incidencias corregidas: sherpa-onnx abortaba con `lang=auto`; Chrome insertaba detrás del hint;
  WebView duplicaba texto al hacer fallback por SET_TEXT asíncrono.

La evidencia del emulador (`reports/`) tampoco se versiona.

## Estructura

```
app/                        App Kotlin + Jetpack Compose
  libs/sherpa-onnx.aar      AAR oficial 2.0.3 (se descarga; no se versiona)
  src/main/assets/
    whisper-base/           encoder/decoder int8 + tokens (se descargan; no se versionan)
    silero_vad.onnx         VAD (se descarga; no se versiona)
    test_wavs/0.wav         WAV 16 kHz para benchmark offline
    vocabulary.txt          Vocabulario de ejemplo para la IA
    vocabulary.local.txt    Vocabulario privado opcional (ignorado por git)
  src/main/java/com/voiceflow/spike/
    MainActivity.kt                  Onboarding + estado + IA + pruebas + log
    VoiceFlowAccessibilityService.kt Indicador, grabación, ASR, IA e inserción
    MicForegroundService.kt          Foreground service de micrófono separado
    BubbleOverlay.kt / BubbleView.kt Indicador de borde colapsable y panel de log
    VoiceRecorder.kt                 AudioRecord + Silero VAD + fin de voz
    SherpaAsr.kt                     Whisper int8 con sherpa-onnx
    AiEnhancer.kt                    Cliente OpenCode Go (Clarity + selección)
    SelectionEditor.kt               Selección del campo enfocado y reemplazo seguro
    SecureStore.kt                   API key cifrada con Android Keystore
    SecurityPolicy.kt                Banca/pagos/contraseñas y bloqueo seguro
    TextInserter.kt                  SET_TEXT / PASTE / portapapeles
    WavIo.kt                         Lector WAV para benchmark
    SpikeLog.kt / DeviceInfo.kt / Prefs.kt
docs/INFORME.md             Informe técnico, resultados y plan MVP
docs/PROVEEDORES_IA.md      Configuración de OpenCode, Grok, OpenAI y Claude
tools/                      Build, descarga de binarios, instalación y pruebas
```

`reports/`, `keystore/`, `keystore.properties` y `local.properties` se quedan en local y están en
`.gitignore`.

## Entorno de compilación

Requisitos:

| Componente | Versión |
|---|---|
| JDK | Temurin 21 (o cualquier JDK 21) |
| Android SDK | platform `android-35`, build-tools `35.0.0`, platform-tools |
| Gradle | 8.10.2 (wrapper incluido) |
| AGP / Kotlin / Compose | 8.7.3 / 2.0.21 / BOM 2024.12.01 |

`tools\build.ps1` usa `ANDROID_HOME` y `JAVA_HOME` si están definidos; si no, busca una instalación
local habitual. No contiene rutas de ninguna máquina concreta.

## Compilar

Primero descarga los binarios que no se versionan (AAR + modelo Whisper + VAD):

```powershell
powershell -ExecutionPolicy Bypass -File tools\download-models.ps1
```

Después compila:

```powershell
powershell -ExecutionPolicy Bypass -File tools\build.ps1
```

Genera:

- `app\build\outputs\apk\debug\app-debug.apk`
- `app\build\outputs\apk\release\app-release.apk` (firmado solo si existe `keystore.properties`)

También se puede pedir una tarea concreta:

```powershell
powershell -ExecutionPolicy Bypass -File tools\build.ps1 -Tasks assembleDebug
```

### Firma release

Copia `keystore.properties.example` a `keystore.properties`, crea tu keystore en `keystore/` y
rellena los valores. Ambos quedan fuera de Git. Sin ese archivo, `assembleRelease` genera un APK
sin firmar.

```powershell
keytool -genkeypair -v -keystore keystore\voiceflow-release.jks `
  -alias voiceflow -keyalg RSA -keysize 4096 -validity 10000
```

## Instalar y probar

```powershell
# Instala debug, concede micrófono/notificaciones y abre la app
powershell -ExecutionPolicy Bypass -File tools\install-device.ps1 -Launch

# Opcional en equipos de laboratorio: intenta activar el servicio por ADB
powershell -ExecutionPolicy Bypass -File tools\install-device.ps1 -EnableAccessibility -Launch
```

Después:

1. En la app, concede **micrófono** y **notificaciones**.
2. Ajustes → Accesibilidad → **VoiceFlow: burbuja de dictado** → Activar.
3. Android 13+: si el interruptor está en gris, Ajustes → Apps → VoiceFlow Spike → ⋮ →
   **Allow restricted settings**, y vuelve a intentarlo.
4. Abre WhatsApp/Chrome/Notas, enfoca un campo, toca la burbuja para grabar y otra vez para parar.
5. Mantén pulsada la burbuja para abrir/cerrar el log sobre la app.

Si tras reiniciar o actualizar la app aparece la notificación **“Activa VoiceFlow para dictar”**,
toca la notificación: abre Accesibilidad. Xiaomi puede apagar el servicio y Android no permite
que una app lo reactive sola.

Para recoger evidencia (logcat + meminfo + captura) mientras haces las pruebas manuales:

```powershell
powershell -ExecutionPolicy Bypass -File tools\test-on-device.ps1
```

La evidencia se guarda en `reports/`, que está en `.gitignore` y no se publica.

Guía paso a paso y criterios de aceptación: `docs/GUIA_PRUEBAS_REALES.md`.

## Pruebas integradas en la app

- **Insertar prueba**: usa el mismo camino que el dictado sobre el campo que tenga el foco.
  Sirve para validar `ACTION_SET_TEXT` y el reemplazo de selección sin hablar.
- **Benchmark 5/10/20 s**: decodifica un WAV de assets repetido a 5, 10 y 20 s y registra
  latencia de ASR, RSS/PSS y texto. No necesita micrófono.
- **Modo de inserción**: `Auto`, `Forzar pegado`, `Solo portapapeles` para probar los fallbacks.
- **Corrección IA**: activa/desactiva, modelo, endpoint, API key cifrada y **Probar IA**.
  Solo se envía el texto; si falla, se inserta el texto crudo.
- **Vocabulario**: `assets/vocabulary.txt` es una lista de ejemplo. Para usar tu propio
  vocabulario sin publicarlo, crea `assets/vocabulary.local.txt`; la app lo prefiere y Git lo ignora.
  Si vas a compartir un APK, elimínalo antes de compilar: los assets se empaquetan en el APK.
  La IA recibe solo los términos relevantes para el texto (máx. 30): enviar la lista completa
  hacía que el modelo dejara de aplicar autocorrecciones.
- **Edición de selección**: selecciona texto en un campo editable y toca el micro. El micro se
  tiñe de violeta cuando hay una selección. La app incluye un botón de prueba
  «Probar edición de selección: traducir al inglés» sobre el campo de prueba.
- **Modo seguro**: prueba la política con apps de banca, PayPal, Bitwarden, WhatsApp, Chrome y Notas.
- **Indicador de borde**: línea colapsada, expansión al tocar, chevron para ocultar, arrastre y cambio de borde.
- **Campo de contraseña**: debe rechazarse sin leer ni copiar el contenido y sin llamar a la IA.
- **Idioma**: `Español` o `Inglés`. No hay `auto`: sherpa-onnx aborta con “Invalid language: auto”.

## Proveedores de IA

La app incluye presets editables y guarda una clave cifrada por proveedor:

| Proveedor | Endpoint | Modelo de ejemplo |
|---|---|---|
| OpenCode Go | `https://opencode.ai/inference/go` | `glm-5.3-flash` |
| xAI Grok | `https://api.x.ai/v1` | `grok-4.7` |
| OpenAI | `https://api.openai.com/v1` | `gpt-5.6-luna` |
| Anthropic Claude | `https://api.anthropic.com/v1` | `claude-sonnet-4-6` |

En **Corrección IA** elige el chip del proveedor, pega la clave, pulsa **Guardar** y usa
**Ver modelos del proveedor** para seleccionar el ID real de tu cuenta. Claude usa la Messages API
nativa; los demás usan Chat Completions compatible con OpenAI.

Guía completa, modelos, claves, costes y solución de problemas:
[`docs/PROVEEDORES_IA.md`](docs/PROVEEDORES_IA.md).

## Emulador y ganchos de prueba (solo debug)

El APK normal es ARM. Para emulador x86_64:

```powershell
.\gradlew.bat assembleDebug -PwithX86_64
```

Con el servicio de accesibilidad activo, en builds debug se puede disparar una prueba desde adb:

```powershell
# Benchmark ASR
adb shell am start -n com.voiceflow.spike/.MainActivity --es vf_cmd benchmark -f 0x20000000

# Insertar en el campo que tenga el foco (sin traer la Activity al frente)
adb shell am broadcast -n com.voiceflow.spike/.DebugCommandReceiver `
  -a com.voiceflow.spike.DEBUG_CMD --es cmd insert --es text "HOLA MENSAJE"

# Dictado simulado: 6 s del WAV -> ASR -> (IA si está activa) -> inserción
adb shell am broadcast -n com.voiceflow.spike/.DebugCommandReceiver `
  -a com.voiceflow.spike.DEBUG_CMD --es cmd dictate

# Probar la IA (consume una petición) y activar/desactivar
adb shell am broadcast -n com.voiceflow.spike/.DebugCommandReceiver `
  -a com.voiceflow.spike.DEBUG_CMD --es cmd ai_test
adb shell am broadcast -n com.voiceflow.spike/.DebugCommandReceiver `
  -a com.voiceflow.spike.DEBUG_CMD --es cmd ai_on

# Edición de selección sin micrófono:
# 1) selecciona "murciélago" en el campo enfocado
adb shell am broadcast -n com.voiceflow.spike/.DebugCommandReceiver `
  -a com.voiceflow.spike.DEBUG_CMD --es cmd select --es find "murciélago"
# 2) aplica una instrucción (delay opcional para probar selección obsoleta)
adb shell am broadcast -n com.voiceflow.spike/.DebugCommandReceiver `
  -a com.voiceflow.spike.DEBUG_CMD --es cmd edit --es instruction "traducir al inglés"
adb shell am broadcast -n com.voiceflow.spike/.DebugCommandReceiver `
  -a com.voiceflow.spike.DEBUG_CMD --es cmd edit --es instruction "mejorar redacción" --ei delay 5000
```

`DebugCommandReceiver` y los extras `vf_cmd` se ignoran en release (`FLAG_DEBUGGABLE`).

## Limitaciones conocidas del spike

- La IA está implementada (OpenCode Go, solo texto), pero historial, ajustes completos, teclado y
  actualizador siguen fuera de alcance.
- Whisper base int8 ocupa 153,2 MB en assets; el APK pesa ~158 MB release.
- El modelo se carga desde assets comprimidos con `AssetManager`; la primera carga tarda más.
- En el dispositivo Android 14 de referencia, 10 s de audio tardan ~2,7 s en transcribir (objetivo
  2 s, límite 3 s). 4 hilos empeora; se mantiene 2.
- La IA añade red y latencia: ~0,9–1,3 s por corrección en las pruebas; si falla, se inserta el crudo.
- La edición de selección **necesita la IA activada y una clave**: sin IA no hay transformación y
  la selección queda intacta. Solo funciona en campos editables accesibles (EditText, Compose,
  inputs de WebView); el texto seleccionado en una página web no editable no se puede leer con
  `AccessibilityNodeInfo`. Máximo 7.000 caracteres por instrucción. Para dictar normal sobre un
  campo con selección, deselecciona primero.
- Si la selección o la app cambian mientras la IA trabaja, no se escribe nada: el resultado va al
  portapapeles. Es una decisión deliberada para no sustituir texto equivocado.
- El foreground service `microphone` funciona en Android 14 y 15 (emulador), pero falta validar
  pantalla apagada, Android 13 y apps que bloquean el micrófono en segundo plano.
- Apps con `FLAG_SECURE`, anti-cheat, banca o campos no accesibles pueden ocultar la ventana
  o bloquear la accesibilidad. Ver `docs/INFORME.md`.
- La banca dentro de Chrome no se detecta por dominio; sí se bloquean sus campos de contraseña.
- Algunas apps exponen el placeholder como texto (WhatsApp “Message”, Chrome “Search…”).
  Hay una lista de placeholders que habrá que mantener por app/idioma.

## Licencia

MIT. Consulta [LICENSE](LICENSE).
