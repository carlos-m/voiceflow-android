# VoiceFlow Android · Informe del spike

Fecha de implementación: 2026-11-28
Estado: **APK debug y release firmado compilados. Probado en un dispositivo real
(Android 14 / API 34) y en emulador Android 15 (API 35).** Incluye indicador de borde,
modo seguro de banca/contraseñas y corrección IA solo texto. Pendiente Android 13/15 y más
fabricantes.

El entorno de compilación se instaló sin administrador y se validó el flujo completo en un emulador
Android 15 y después en un móvil real. Este informe separa:

- lo verificado en **build** (compilación, firma, contenido del APK, tamaño de modelos);
- lo verificado en **emulador** (smoke test y casos límite);
- lo verificado en **dispositivo real** (ASR, indicador, foreground mic, WhatsApp/Chrome/Notas,
  contraseña, selección, banca, IA);
- lo que queda pendiente (Android 13/15, otras ROMs, banca dentro de Chrome, `FLAG_SECURE`).

---

## 1. Resumen ejecutivo

Se construyó una app Android independiente (`com.voiceflow.spike`) que demuestra el camino
completo del producto sin teclado:

1. Un `AccessibilityService` dibuja un **indicador de borde** con `TYPE_ACCESSIBILITY_OVERLAY`:
   línea fina al 50 %, se expande a una pastilla con micro, se arrastra y se ancla al borde.
2. Al tocar el micro graba 16 kHz mono PCM16 con `AudioRecord` y Silero VAD; la grabación termina cuando pulsas stop (límite de seguridad de 10 min).
3. Al parar, transcribe en local con sherpa-onnx + Whisper base int8.
4. Opcionalmente corrige el texto con **OpenCode Go / glm-5.3-flash** (perfil Clarity, solo texto).
5. Localiza el nodo editable con `FOCUS_INPUT`, lee texto y selección, aplica
   `ACTION_SET_TEXT` + `ACTION_SET_SELECTION`.
6. Si falla, usa portapapeles + `ACTION_PASTE`; si también falla, deja el texto copiado y avisa.
7. **Modo seguro**: oculta el indicador en banca/pagos/seguridad y rechaza contraseñas sin leerlas,
   escribirlas, copiarlas ni enviarlas a la IA.
8. **Edición por voz de la selección**: con texto seleccionado en un campo editable, el dictado se
   interpreta como una instrucción («traducir al inglés», «mejorar redacción», «acortar»…) y
   sustituye solo esa selección, usando el perfil `selection-edit` de Windows.

La app declara `INTERNET` **solo** para la corrección IA opcional; el audio nunca sale, no usa
`SYSTEM_ALERT_WINDOW`, no incluye IME y no envía telemetría.

Artefactos:

| Artefacto | Ruta | Tamaño |
|---|---|---|
| Debug APK | `app/build/outputs/apk/debug/app-debug.apk` | ~168,0 MB |
| Release APK firmado | `app/build/outputs/apk/release/app-release.apk` | ~158,0 MB |
| Keystore local | `keystore/release.jks` | local, no compartir |

Modelo ASR: **Whisper base int8 multilingual**, 160.609.290 bytes (153,2 MB) + Silero VAD 0,6 MB.

---

## 2. Decisiones fijas y cómo se implementaron

| Decisión | Implementación |
|---|---|
| Solo APK, sin Play Store | `assembleDebug` + `assembleRelease` con keystore local |
| Nada de teclado/IME | No hay `InputMethodService`; todo se inserta desde accesibilidad |
| Indicador con `TYPE_ACCESSIBILITY_OVERLAY` | `BubbleOverlay` creado por el servicio; sin `SYSTEM_ALERT_WINDOW` |
| Indicador minimalista de borde | Línea al 50 %, expansión a pastilla, arrastre y anclaje izquierda/derecha |
| Insertar con `ACTION_SET_TEXT`, fallback `ACTION_PASTE` | `TextInserter` con verificación y fallback |
| ASR local sherpa-onnx Whisper int8 + VAD | AAR oficial 2.0.3 + Whisper base int8 + Silero VAD |
| Audio nunca sale del dispositivo | El audio solo vive en memoria; `INTERNET` se usa únicamente para IA de texto |
| Corrección IA como Windows | OpenCode Go + `glm-5.3-flash`, perfil Clarity, vocabulario de 200 términos |
| Edición de selección por voz | Perfil `selection-edit` de Windows; instrucción dictada + selección como datos separados |
| Banca y contraseñas seguras | `SecurityPolicy`: oculta el indicador y bloquea lectura/escritura/IA/portapapeles |
| Clave de IA protegida | Android Keystore AES-256-GCM; nunca en claro ni en logcat |

El AAR oficial **sí estaba disponible**, por lo que no se usó el fallback de whisper.cpp.

---

## 3. Entorno de desarrollo (sin admin)

Instalado sin administrador en una carpeta local:

| Componente | Versión | Nota |
|---|---|---|
| Temurin JDK | 21.0.13.1+2 | zip, sin instalador |
| Android cmdline-tools | 23.0 / 16111833 | `sdkmanager` + nueva CLI `android` |
| platform-tools | 37.0.3 | `adb` |
| platforms;android-35 | r02 | compile/target 35 |
| build-tools;35.0.0 | 35.0.0 | AGP instaló también 34.0.0 |
| Gradle | 8.10.2 | wrapper dentro del proyecto |
| AGP | 8.7.3 | |
| Kotlin | 2.0.21 | Compose compiler plugin |
| Compose BOM | 2024.12.01 | Material 3 |
| minSdk / target | 26 / 35 | |

`ANDROID_HOME` y `local.properties` apuntan a esa ruta. No se necesitaron permisos de
administrador. Las licencias del SDK se aceptaron con `sdkmanager --licenses`.

Comandos:

```powershell
powershell -ExecutionPolicy Bypass -File tools\build.ps1
powershell -ExecutionPolicy Bypass -File tools\install-device.ps1 -Launch
powershell -ExecutionPolicy Bypass -File tools\test-on-device.ps1
```

---

## 4. Arquitectura

```
MainActivity (Compose)
  ├─ onboarding, estado de accesibilidad/micrófono/notificaciones
  ├─ benchmark ASR 5/10/20 s
  ├─ campos de prueba (texto, selección, contraseña)
  └─ log en pantalla
        │
VoiceFlowAccessibilityService
  ├─ BubbleOverlay + BubbleView (TYPE_ACCESSIBILITY_OVERLAY)
  ├─ VoiceRecorder (AudioRecord 16 kHz + Silero VAD + energía)
  ├─ SherpaAsr (OfflineRecognizer Whisper int8)
  ├─ TextInserter (SET_TEXT / PASTE / portapapeles)
  └─ foreground service type=microphone durante la grabación
```

Flujo de un dictado:

1. Toque en la burbuja → comprueba `RECORD_AUDIO` → `startForeground(mic)`.
2. `AudioRecord` lee bloques de 512 muestras (32 ms) en un hilo dedicado.
3. Silero VAD solo marca si hubo voz; no corta por silencio. Parada solo manual; límite de seguridad: 600 s.
4. Se libera el micrófono y se para el foreground service.
5. El worker de ASR carga el modelo si hace falta y decodifica.
6. `TextInserter` busca `FOCUS_INPUT`, lee texto/selección y aplica `ACTION_SET_TEXT`.
7. Si falla, portapapeles + `ACTION_PASTE`; si falla, deja el texto copiado.
8. Se registra `METRIC` con duración, ASR, inserción, total, RSS/PSS y método, y se
   muestra el resultado en la burbuja y en el panel de log.

El servicio y la Activity comparten proceso, por lo que la Activity puede lanzar pruebas
(`insertTestText`, `runBenchmark`) sobre la instancia activa.

---

## 5. ASR local

### 5.1 Componentes

- **sherpa-onnx 2.0.3**, AAR oficial (`sherpa-onnx-2.0.3.aar`, 52,4 MB, todas las ABIs).
- **Whisper base multilingual int8**:
  - `base-encoder.int8.onnx`: 29.120.534 bytes (27,8 MB)
  - `base-decoder.int8.onnx`: 130.672.026 bytes (124,6 MB)
  - `base-tokens.txt`: 816.730 bytes (0,8 MB)
  - Total: **160.609.290 bytes (153,2 MB)**
- **Silero VAD** (`silero_vad.onnx`, 643.854 bytes).
- `OfflineRecognizer` con `FeatureConfig(16000, 80)`, `greedy_search`, `numThreads=2`, `provider=cpu`.
- Los modelos están en `assets` y se leen con `AssetManager`: no se copian a almacenamiento.
- Whisper trabaja en ventanas de 30 s. `AsrChunker` corta el audio en bloques de 25 s con 1 s de solape, busca un silencio cerca del corte y une las transcripciones eliminando palabras repetidas. Así una grabación de varios minutos no pierde el final.
  - Verificado en el dispositivo: grabación de **35,968 s** → chunks de 24,984 s y 11,983 s; texto unido de 58 chars, IA 60 chars, inserción correcta.
- **Transcripción incremental mientras se graba:** `VoiceRecorder` entrega a `StreamingTranscriber` cada trozo cerrado en una **pausa natural** (0,6 s de silencio medido por energía, sin el hangover del VAD) a partir de 5 s y como máximo a los 10 s, con 1 s de solape; se omiten trozos sin voz. El modelo se precarga en el propio hilo de ASR al empezar a grabar. Un hilo de ASR de prioridad de fondo los decodifica en orden mientras el micrófono sigue capturando; el hilo de audio usa `THREAD_PRIORITY_URGENT_AUDIO` para no perder muestras. Al parar, `finish()` vacía la cola con el último trozo (normalmente la última frase) y une todo con `AsrChunker.mergeParts`; solo ese resto se transcribe después de pulsar stop. Si no hay texto útil, se cae al camino completo anterior como red de seguridad.
  - Medido en el dispositivo: **84,6 s** dictados seguidos (sin pausas) → 6 trozos de ~15 s y **3,16 s** de ASR tras stop. Con pausas de frase: **56,2 s** → 11 trozos de 2,9-9,4 s, **48 ms** de ASR tras stop y **2,5 s** totales (IA 2,14 s + inserción 0,095 s). La corrección IA se sigue haciendo sobre el texto completo, no por trozos, para no perder coherencia.
- Idioma por defecto `es`; se puede cambiar a `en` desde la app. Cambiar de idioma recarga
  el reconocedor. **Importante:** sherpa-onnx no acepta `auto`; el decoder aborta con
  “Invalid language: auto”. Se detectó en emulador y se eliminó esa opción.

### 5.2 Por qué base int8 y no small

- `base` int8 ocupa 153 MB y su encoder es 27,8 MB: cabe en un APK lateral y deja RAM para
  el resto del sistema.
- `small` int8 es del orden de 2,5× más grande y más lento; en un móvil de gama media el
  dictado dejaría de ser interactivo.
- La decisión final depende de las latencias reales. Criterio propuesto:
  - si `base` decodifica 10 s en ≤ 1,5 s en el dispositivo objetivo → mantener base;
  - si sobra margen y la precisión es insuficiente → evaluar small solo en gama alta;
  - si `base` ya supera 3 s para 10 s → considerar un modelo streaming (zipformer/sensevoice)
    en el MVP, no small.

### 5.3 Benchmark sin micrófono

La app incluye `test_wavs/0.wav` (16 kHz) y el botón **Benchmark 5/10/20 s**. Repite el WAV
hasta la duración pedida y ejecuta el mismo `transcribe()` que el dictado. Registra:

```
BENCH dur=10s asr=<ms> load=<ms> rss=<MB> lang=en(wav) text="..."
```

Ventaja: permite medir latencia y RSS de forma reproducible aunque no se pueda hablar en
el dispositivo. Limitación: el WAV es en inglés; con `lang=es` el texto no será fiable,
pero la latencia sí es válida.

### 5.4 Resultados ASR

#### Emulador Android 15 (no representativo de un móvil)

Equipo: `sdk_gphone64_x86_64`, Android 15 / API 35, x86_64, 2,4 GB RAM, SoC AOSP `ranchu`.
El emulador corre sobre la CPU del PC, así que las latencias son **optimistas**.

| Equipo | SoC | Android | Carga (ms) | 5 s (ms) | 10 s (ms) | 20 s (ms) | RSS 5/10/20 s (MB) | PSS (MB) |
|---|---|---|---:|---:|---:|---:|---|---:|
| Emulador API 35 | AOSP ranchu | 15 | 1.719 (en) / 1.865 (es) | 809 | 1.371 | 1.659 | 530 / 561 / 704 | 288-312 |

- Carga en frío justo tras reiniciar el emulador: **25.789 ms** (I/O + dexopt). En caliente:
  1,6–3,5 s.
- Benchmark con `lang=en` (el WAV es inglés), `numThreads=2`, `greedy_search`.
- El RSS crece con la duración; al recargar el modelo vuelve a ~387 MB.
- La transcripción del WAV coincide con el texto de referencia de sherpa-onnx.
- La primera prueba con `lang=auto` **mató el proceso**: sherpa-onnx registró
  `Invalid language: auto` y abortó. Se corrigió eliminando `auto` y normalizando a `es/en`.

#### Dispositivo real

| Dispositivo | SoC | Android | Carga modelo (ms) | 5 s ASR (ms) | 10 s ASR (ms) | 20 s ASR (ms) | RSS (MB) | PSS (MB) |
|---|---|---|---:|---:|---:|---:|---:|---:|
| Dispositivo real | SoC de gama media | 14 / API 34 | 1.792 (1.744–2.065) | 1.406 | 2.674 | 2.884 | 552 / 580 / 732 | 289–411 |

- Tres ejecuciones del benchmark:
  - 1.383 / 2.431 / 2.570 ms (RSS 562/592/738, carga 2.065)
  - 1.445 / 2.766 / 2.886 ms (RSS 552/583/730, carga 1.792)
  - 1.406 / 2.674 / 2.884 ms (RSS 552/580/732, carga 1.744)
- Mediana: **1.406 / 2.674 / 2.884 ms**. El 10 s queda por debajo del límite aceptable de 3 s,
  pero por encima del objetivo de 2 s.
- Prueba con `numThreads=4`: 1.825 / 3.349 / 3.313 ms. **Peor** que 2 hilos; se mantiene 2.
- Dictado real (mensajes de 2–5 s): ASR 594 / 913 / 1.280 ms; inserción 38–61 ms.
- En reposo: RSS ~385 MB, PSS ~278 MB. Durante 20 s: RSS ~732 MB.
- Carga en caliente 1,7–2,1 s; no se reprodujo el arranque en frío extremo del emulador.

### 5.5 Corrección IA (solo texto)

Se replicó la inferencia de Windows:

- **Proveedor**: OpenCode Go, base `https://opencode.ai/inference/go`.
- **Modelo**: `glm-5.3-flash`.
- **Perfil**: Clarity (prompt copiado literalmente de Windows).
- **Idioma**: es-ES o en-US según el ASR; sin traducción.
- **Vocabulario**: lista de ejemplo en `assets/vocabulary.txt`; se puede sustituir por un
  vocabulario privado en `assets/vocabulary.local.txt` (ignorado por Git). A la IA solo se le
  envían los términos relevantes para ese texto (máx. 30 términos / 400 chars); mandar los 200
  degradaba la autocorrección de `glm-5.3-flash`.
- **Petición**: `POST /openai/v1/chat/completions`, `stream=false`, `max_tokens=1024`,
  `reasoning_effort=none`, timeout 20 s, `x-opencode-session` estable y
  `User-Agent: voiceflow-android/0.1`.
- **Clave**: se guarda cifrada con Android Keystore AES-256-GCM; nunca se registra.
- **Fallback**: si la IA falla, tarda o devuelve vacío, se inserta el texto crudo.
- **Privacidad**: se envía solo el texto reconocido, nunca audio. `INTERNET` solo existe para
  esta función opcional. La IA no se llama en apps de banca/pagos ni con campos de contraseña.
- **Proveedores**: OpenCode Go, xAI Grok, OpenAI y Anthropic Claude. Claude usa la Messages API
  nativa (`x-api-key`, `anthropic-version`, `content[]`); el resto usa Chat Completions compatible
  con OpenAI. Guía: `docs/PROVEEDORES_IA.md`.
- **Consistencia**: mismo prompt Clarity que Windows y mismo mensaje de usuario (sin recordatorios
  extra), solo términos relevantes de vocabulario, `temperature=0` y regla explícita para preguntas
  de autocorrección (`¿No, mejor...?`) y para el patrón plano `no, mejor <alternativa>` sin
  puntuación. La versión del prompt se registra en logcat sin enviar el texto.

Prueba de regresión (2026-12-06) con `glm-5.3-flash` y el vocabulario privado de 200 términos:

| Entrada ASR | Salida IA |
|---|---|
| `hoy nos juntamos el jueves no mejor el viernes` | `Hoy nos juntamos el viernes.` (fallo detectado en uso real) |
| `¿Oye, ¿qué tal si nos juntamos los jueves? ¿No, mejor el viernes?` | `¿Oye, qué tal si nos juntamos el viernes?` |
| `¿Oye que tal si nos juntamos el jueves? Ah no, no, mejor el viernes.` | `¿Oye, qué tal si nos juntamos el viernes?` |
| `¿Oye que tal si nos juntamos el martes? No mejor el viernes` | `¿Oye, qué tal si nos juntamos el viernes?` |
| `Ayer hable con BioCatch sobre el QBR y el commit` | `Ayer hablé con BioCatch sobre el QBR y el commit.` (3/200 términos relevantes) |

La causa era triple: el recordatorio final duplicado en el mensaje de usuario (no presente en
Windows), el vocabulario completo de 200 términos, que hacía que el modelo se centrara en la
lista y dejara de aplicar la autocorrección, y la falta de un ejemplo para `no, mejor` sin
puntuación. Evidencia: ejecución en el dispositivo Android 14 (logcat local; `reports/` no se publica).

Resultados en el dispositivo Android 14:

| Prueba | Resultado |
|---|---|
| `Probar IA` (86 chars) | HTTP 200, **870 ms** y **945 ms** en dos ejecuciones; catálogo de modelos |
| WAV 6 s → ASR → IA → inserción | IA **1.250 ms**, `aiOk=true`, texto insertado |
| Fallo/ timeout | se inserta el texto crudo; la app sigue funcionando |

En Windows, los logs ya mostraban **42 peticiones** a `opencode-go`, **41 completadas** y **32
correcciones** en `transcripts.log`, con `glm-5.3-flash` y latencias de 1,2–2,4 s. En Android se
verificó por primera vez el 2026-11-28 con el mismo endpoint y modelo:

```
IA: HTTP 200 86 -> 86 chars en 945ms (glm-5.3-flash)
AI TEST conexión=OK (N modelos disponibles) http=200 | inferencia=OK 945ms http=200 | salida="..."
SIM IA OK: 107 -> 105 chars en 1250ms (glm-5.3-flash)
METRIC ... ai=1250ms aiOk=true insert=195ms ... ok=true
```

Evidencia: `reports/device/logcat-ai-test2.txt` y `reports/device/logcat-ai-endtoend.txt`.

### 5.6 Edición por voz de una selección

Se replicó la función de Windows `SelectionEditController` + `PromptComposer.CreateSelectionEdit`:

- **Disparo**: con un campo editable enfocado y una selección no vacía, el micro se tiñe de
  violeta y el siguiente dictado se trata como instrucción. Sin selección, el flujo sigue siendo
  dictado normal.
- **Captura**: `SelectionEditor` lee `text` y `textSelectionStart/End` del nodo enfocado. Nunca lee
  selecciones de contraseñas ni de apps sensibles.
- **Prompt**: perfil `selection-edit` copiado literalmente de Windows. La instrucción y la
  selección viajan en bloques `<instruction>` y `<selection>` separados; el prompt prohíbe tratar
  la selección como instrucciones. `max_tokens=3072`, `reasoning_effort=none`.
- **Idioma**: el aviso permite traducir cuando la instrucción lo pide explícitamente, a diferencia
  del prompt de dictado, que prohíbe traducir.
- **Reemplazo**: `TextInserter.replaceSelection` exige que la selección siga siendo exactamente la
  misma (texto y app) y solo entonces aplica `ACTION_SET_TEXT`. Si cambió, no escribe nada y deja
  el resultado en el portapapeles.
- **Fallo de IA**: no se inserta la instrucción cruda; la selección original queda intacta.
- **Límite**: 7.000 caracteres por instrucción, igual que Windows.

Resultados en el dispositivo Android 14 (prueba sin micrófono por `cmd edit`):

| Prueba | Resultado |
|---|---|
| «murciélago» + «traducir al inglés» | IA **1.463 ms** → `bat`; `SET_TEXT` **169 ms**; selección 9..19 reemplazada |
| Repetición con el build final | IA **835 ms** → `bat`; `SET_TEXT` **102 ms**; total **998 ms** |
| Selección cambiada durante la espera de IA | inserción **abortada**, campo intacto, resultado en portapapeles |
| Texto en inglés + «mejorar redacción» | conserva el inglés y mejora 106 → 120 chars, **sin traducir** |
| Texto en inglés + «traducir al español» | traduce correctamente al español |
| Dos dictados idénticos del WAV | misma salida de 108 chars en ambas ejecuciones |
| Sin IA activa | se rechaza antes de grabar; la selección no se toca |

La edición de selección conserva el idioma y la variedad regional del texto seleccionado, no el
idioma configurado para el ASR. Solo traduce si la instrucción lo pide explícitamente.

La prueba con voz real usa el mismo camino tras el ASR: la instrucción transcrita se pasa a
`AiEnhancer.editSelection` y nunca se inserta como texto.

Evidencia: `reports/device/32-selection-cue.png`, `33-selection-result.png`,
`logcat-selection-edit.txt` y las líneas `EDIT`/`IA edición` de logcat.

---

## 6. Inserción directa

### 6.1 Algoritmo

1. `rootInActiveWindow.findFocus(FOCUS_INPUT)`.
2. Comprobar que es editable (`isEditable`, `EditText`, o soporta `ACTION_SET_TEXT`).
3. Si no hay foco, buscar en el árbol un único nodo editable enfocado; si hay ambigüedad,
   no escribir.
4. **Contraseña**: si `isPassword`, `inputType` de password, o hint/ID contiene
   “password/contraseña”, abortar sin leer `text` ni selección y sin copiar.
5. Leer `text`, `textSelectionStart`, `textSelectionEnd`; si `text == hintText`, tratarlo como
   campo vacío (Chrome omnibox expone el placeholder como texto).
6. Componer `antes + transcripción + después` y aplicar `ACTION_SET_TEXT`.
7. `ACTION_SET_SELECTION` en `inicio + longitud` para dejar el cursor al final.
8. Verificar con polling (~600 ms). Si el nodo no refleja el texto pero el campo estaba vacío
   (típico WebView), confiar en el `true` de `ACTION_SET_TEXT` para no pegar dos veces; si el
   campo tenía texto y sigue igual, considerar fallo.
9. Fallback: guardar portapapeles, copiar transcripción, `ACTION_FOCUS`, `ACTION_PASTE`,
   restaurar el portapapeles a los 1,5 s si el pegado fue aceptado.
10. Si el pegado falla, dejar la transcripción en el portapapeles y avisar en la burbuja.

Modos de prueba (persistidos):

- `auto`: SET_TEXT y luego PASTE.
- `paste`: fuerza el fallback para validar `ACTION_PASTE`.
- `clipboard`: solo copia, para validar el último recurso.

### 6.2 Selección

La app de prueba permite seleccionar la palabra “murciélago” en el campo de texto. Al dictar
o pulsar **Insertar prueba**, el log muestra:

```
Campo enfocado: pkg=... class=... texto=N chars selección=12..22 (10 chars)
INSERCIÓN: ok=true method=SET_TEXT ... replacedSelection=true msg=ACTION_SET_TEXT OK (selección 12..22 reemplazada...)
```

Así se valida leer una selección y reemplazarla, no solo insertar al final.

La **edición por voz** usa esa misma selección como destino: al tocar el micro con texto
seleccionado, el dictado no se inserta; se envía como instrucción a la IA y el resultado sustituye
la selección. Antes de escribir se vuelve a comprobar que la selección y la app siguen siendo las
mismas. Si no, se aborta y no se toca el campo (ver §5.6).

### 6.3 Contraseñas

Se rechaza en `TextInserter` antes de leer contenido. El resultado incluye
`passwordBlocked=true` y el mensaje “Campo de contraseña: bloqueado por seguridad”.
No se copia la transcripción al portapapeles en ese caso, para no filtrar texto dictado
mientras el foco está en un secreto.

Probar en:

- campo de contraseña de la app (semántica `password()` de Compose);
- un login real (Chrome, app bancaria, etc.).

### 6.4 Resultados de inserción

#### Emulador Android 15 (smoke test)

| App | Campo | Método | ¿Inserta? | ¿Reemplaza selección? | Latencia (ms) | Notas |
|---|---|---|---|---|---:|---|
| App propia | texto normal | SET_TEXT | sí | no | 412 | cursor 21, texto insertado |
| App propia | texto con selección | SET_TEXT | sí | sí | 225 | 9..19 reemplazado |
| App propia | contraseña | — | no (seguro) | — | 99 | `passwordBlocked=true`, `copied=false` |
| App propia | forzar PASTE | PASTE | sí | no | 1.091 | portapapeles restaurado |
| App propia | solo portapapeles | — | no | — | 238 | `copied=true`, campo intacto |
| Chrome | omnibox | SET_TEXT | sí | no | 292–325 | hint “Search or type URL” tratado como vacío |
| Chrome | búsqueda Wikipedia | SET_TEXT | sí | no | 214 | WebView, verificación asíncrona |
| Mensajes | campo “To” | SET_TEXT | sí | no | 288 | |
| Mensajes | compose | SET_TEXT | sí | no | 145–186 | texto de 12 chars con espacio |

- **Incidencia 1 (corregida):** en WebView, `ACTION_SET_TEXT` devolvió `true` pero el texto se
  reflejó de forma asíncrona; el fallback `ACTION_PASTE` duplicó “VOICEFLOWVOICEFLOW”. Se añadió
  polling de hasta 600 ms y la regla de confiar en SET_TEXT cuando el campo estaba vacío.
- **Incidencia 2 (corregida):** la omnibox de Chrome exponía el hint como `text`; se insertaba
  detrás de “Search or type URL”. Se compara `text == hintText`.
- WhatsApp y una app de Notas no están instaladas en el emulador; se probaron en el
  dispositivo real (ver abajo).

#### Dispositivo real

| App | Campo | Método observado | ¿Inserta? | ¿Reemplaza selección? | Latencia inserción (ms) | Notas |
|---|---|---|---|---|---:|---|
| WhatsApp | mensaje de chat | SET_TEXT | sí | no | 66–274 | `text="Message"` era placeholder; corregido |
| Chrome | omnibox | SET_TEXT | sí | no | 53 | hint tratado como vacío |
| Chrome | búsqueda Wikipedia | SET_TEXT | sí | no | 132 | WebView |
| Notas MIUI | cuerpo de nota | SET_TEXT | sí | no | 171 | editor WebView |
| App propia | selección | SET_TEXT | sí | sí | 340 | 9..19 reemplazado |
| App propia | forzar PASTE | PASTE | sí | no | 339 | texto insertado, portapapeles restaurado |
| App propia | solo portapapeles | — | no | — | 235 | `copied=true`, campo intacto |
| App propia | contraseña | — | no (seguro) | — | 124 | `passwordBlocked=true`, `copied=false` |

- **WhatsApp, incidencia real:** el campo vacío exponía `text="Message"` con `hint=null`, así que
  el primer dictado quedó como “Message…”. Se añadió una lista de placeholders conocidos
  (“Message”, “Mensaje”, “Type a message”, “Title”, etc.) y se trata como campo vacío.
  Verificado después: “PRUEBA FINAL VOICEFLOW” exacto, 66 ms.
- **Notas MIUI:** el editor es un `WebView`; el nodo enfocado resultó ser un `EditText` y
  `ACTION_SET_TEXT` funcionó (171 ms).
- **Chrome:** omnibox y formulario web de Wikipedia; ambos SET_TEXT.
- **Fallbacks reales:** `Forzar pegado` → PASTE 339 ms; `Solo portapapeles` → 235 ms,
  `copied=true` y campo intacto.
- **Contraseña:** bloqueada antes de leer contenido, sin copiar al portapapeles.
- La matriz de 20 inserciones por app y la repetición en Android 13/15 quedan pendientes.

### 6.5 Modo seguro: banca, pagos y contraseñas

- **Detección por package/label**: fragmentos como `bank`, `banco`, `wallet`, `paypal`,
  `caixabank`, `lacaixa`, `santander`, `sabadell`, `bankinter`, `unicaja`, `openbank`,
  `bbva`, `revolut`, `n26`, `bitwarden`, `1password`, `authenticator`, `vault`, etc.
  Lista exacta en `SecurityPolicy.kt`.
- **Banca real probada**: al abrir una app bancaria el indicador desaparece (`ty=2032` count `0`) y el
  log registra `Modo seguro: burbuja oculta...`; al volver a Notas reaparece (`count 1`) y
  `Modo seguro: burbuja restaurada`.
- **Contraseña real**: con el campo de contraseña enfocado, al tocar el micro se registra
  `SEGURIDAD: grabación bloqueada (campo de contraseña)`; no hay ASR, no hay llamada a la IA,
  no se copia al portapapeles.
- **IA**: se comprueba el destino antes de enviar texto. Si el campo es contraseña o la app es
  sensible, no se llama a OpenCode Go. El dictado se descarta también si el usuario cambia de
  app durante la grabación.
- **Fix importante**: `rootInActiveWindow` podía devolver el overlay de VoiceFlow; se usa
  `SecurityPolicy.appRoot()` (ventana `TYPE_APPLICATION`) para localizar el campo real.
- **Limitación**: una web de banca dentro de Chrome no se detecta por dominio; sus campos de
  contraseña sí se bloquean. Se puede añadir detección de dominio/URL en el MVP.
- Evidencia: `reports/device/logcat-security-bank.txt` y `...-return.txt`.

---

## 7. Indicador de borde, accesibilidad y micrófono en segundo plano

### 7.1 Indicador de borde

- `WindowManager` del servicio con `TYPE_ACCESSIBILITY_OVERLAY`.
- Flags: `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN`.
- **Colapsado**: 28×76 dp; línea visible de 5 dp en el borde, alpha 128 (50 % transparente).
- **Expandido**: 64×40 dp; pastilla oscura con **fondo al 50 %** (alpha 128) ajustada a **micro + chevron**; el chevron apunta
  hacia el borde de la pantalla (izquierda/derecha). Verificado visualmente: el contenido de la app se ve a través
  de la pastilla (captura local `reports/device/35-pill-50-transparent.png`).
- Tap en la línea → expandir; tap en el micro → grabar/parar; chevron → colapsar.
- **Sin mensajes de estado** en el flujo normal. Iconos máximos: **dos**.
  - Reposo: micro + chevron para ocultar.
  - Grabando: solo la onda (el micro desaparece).
  - Transcribiendo: solo el pulso.
  - IA: solo el badge **“AI”** con punto pulsante.
  - Terminado: vuelve al micro y **queda abierto esperando otra frase**; sin check ni autocierre.
  - Error: cruz roja, y a los 2,5 s vuelve al micro sin cerrar.
- **Como un teclado**: se muestra solo si hay un campo de texto editable enfocado. Si se pierde
  el foco, se oculta; al volver a un campo, reaparece en el último estado del usuario (abierto o
  en línea), persistido en `Prefs`. Los campos de contraseña no cuentan como campo válido.
- Arrastre vertical; si se lleva al otro lado, se ancla al borde izquierdo o derecho. Posición
  y borde persisten. **No hay autocierre**: solo lo cierra el usuario o la pérdida de foco.
- `systemGestureExclusionRects` evita que el gesto “atrás” del sistema se coma el toque de la línea.
- Long-press = abrir/cerrar panel de log. El panel y el aviso son overlays `FLAG_NOT_TOUCHABLE`.
- **Modo seguro**: el indicador se oculta por completo en apps de banca/pagos/seguridad.
- `systemGestureExclusionRects` evita que el gesto “atrás” del sistema se coma el toque de la línea.
- Long-press = abrir/cerrar panel de log. El panel y el aviso son overlays `FLAG_NOT_TOUCHABLE`.
- **Modo seguro**: el indicador se oculta por completo en apps de banca/pagos/seguridad.

### 7.2 Permiso de accesibilidad

Onboarding en la Activity:

- explica qué hace el servicio y qué datos toca (solo localiza el campo y escribe);
- botón a `Settings.ACTION_ACCESSIBILITY_SETTINGS`;
- detecta el servicio activo con el interruptor global `ACCESSIBILITY_ENABLED`, `AccessibilityManager`
  y `Settings.Secure`; el interruptor global manda, porque MIUI puede dejar el servicio en la lista
  con la accesibilidad apagada;
- muestra el estado “ACTIVO/INACTIVO” y si la burbuja está conectada;
- al arrancar el teléfono o actualizar el APK, `BootReceiver` comprueba el estado y publica una
  notificación que abre Accesibilidad con un toque. No puede reactivarlo por código (seguridad de
  Android), pero evita que el usuario se quede sin saber por qué no aparece la burbuja.

### 7.3 Android 13+ “Allow restricted settings”

Android 13 bloquea accesibilidad para APKs instalados fuera de una tienda. Si el interruptor
sale en gris:

1. Ajustes → Apps → **VoiceFlow Spike**.
2. Menú ⋮ → **Allow restricted settings**.
3. Volver a Ajustes → Accesibilidad y activar.

La app lo explica en pantalla en API ≥ 33. No se puede saltar por código; es una decisión
del usuario. `adb shell settings put secure ...` puede activarlo en equipos de laboratorio,
pero no sustituye a la prueba real del flujo de restricted settings.

### 7.4 Micrófono en segundo plano

El micrófono lo cubre un **foreground service separado**, `MicForegroundService`, para cumplir
las reglas “while-in-use” de Android 11+ sin convertir el `AccessibilityService` en FGS:

- declara `foregroundServiceType="microphone"`;
- pide `FOREGROUND_SERVICE` y `FOREGROUND_SERVICE_MICROPHONE`;
- el servicio de accesibilidad llama `startForegroundService` justo antes de grabar y
  `stopService` al terminar;
- muestra una notificación persistente solo mientras graba;
- si el arranque falla, lo registra y continúa: en algunos equipos el servicio de accesibilidad
  ya tiene acceso, pero hay que verificarlo. Si el audio falla, el log lo mostrará.

**Por qué separado:** en MIUI, tener el FGS en el propio `AccessibilityService` y pararlo
destruía/recreaba el servicio de accesibilidad en mitad del dictado. Con
`MicForegroundService` el servicio se mantiene estable.

Resultados:

- Emulador Android 15: `startForeground(mic)` funcionó; Silero VAD cargó; auto-stop a ~7,8 s.
- dispositivo Android 14: FGS de micrófono activo, grabación de 5,8 s, ASR 2.449 ms, IA 1.747 ms,
  inserción 285 ms, **sin “Servicio de accesibilidad destruido”**. El FGS se detiene al parar.
- `reports/device/logcat-minimal-ui.txt` contiene esta traza.

Pendiente: verificar visualmente la notificación, pantalla apagada, Android 13/15 y más ROMs.

---

## 8. Metodología de medición

Para cada prueba:

1. Dispositivo al 100 % o cargando, sin modo ahorro, misma red/estado.
2. Modelo precargado (esperar “ASR listo” en el log).
3. 3 repeticiones por duración (5/10/20 s); anotar mediana y rango.
4. Medir:
   - `load`: carga del modelo (solo primera vez / cambio de idioma);
   - `asr`: desde fin de audio hasta texto;
   - `insert`: desde texto hasta acción de accesibilidad;
   - `total`: fin de audio → fin de inserción;
   - RSS (`/proc/self/statm`) y PSS (`Debug.MemoryInfo`);
   - método (`SET_TEXT`/`PASTE`/portapapeles) y app/campo.
5. Para 5/10/20 s usar tanto el benchmark WAV como dictado real; comparar.
6. Capturar `logcat -s VoiceFlowSpike` y `dumpsys meminfo` con
   `tools/test-on-device.ps1`.

Línea de referencia:

```
METRIC dur=10000ms asr=...ms insert=...ms total=...ms rss=...MB pss=...MB model=153.2MB lang=es method=SET_TEXT field=com.whatsapp replacedSelection=false ok=true
```

---

## 9. Pruebas en dispositivo real

### 9.1 Matriz mínima

| # | Prueba | Criterio de aceptación | Emulador API 35 | Real |
|---|---|---|---|---|
| T1 | Instalar debug y release | arranca, onboarding visible | OK (debug) | debug OK; release firmado |
| T2 | Activar accesibilidad | burbuja visible sobre otra app | OK | OK |
| T3 | Android 13+ restricted settings | se explica y se puede activar | no probado (activado por ADB) | `allow`; UI no probada |
| T4 | Arrastrar indicador | no se pierde el foco del campo | parcial (sin verificar persistencia) | OK; se ancla al borde |
| T5 | Grabar 5/10/20 s | transcribe y mide latencia | OK (benchmark WAV) | OK (benchmark 3×) |
| T6 | WhatsApp | inserta en el mensaje | no instalado | OK (placeholder corregido) |
| T7 | Chrome | inserta en barra/formulario | OK (omnibox y búsqueda web) | OK (omnibox y Wikipedia) |
| T8 | Notas | inserta en nota | no instalado; se usó campo propio | OK (MIUI Notes) |
| T9 | Selección | reemplaza la selección | OK | OK |
| T10 | Contraseña | bloquea sin leer/copiar | OK | OK (y sin IA) |
| T11 | Fallback PASTE | funciona con modo forzado | OK | OK (339 ms) |
| T12 | Fallback portapapeles | deja texto y avisa | OK | OK (235 ms, `copied=true`) |
| T13 | Segundo plano | micrófono y FGS se comportan según Android | OK en API 35 | OK en API 34 |
| T14 | Android 13/14/15 | misma matriz en cada versión disponible | solo 15 | solo 14 |
| T15 | IA OpenCode Go | petición HTTP 200 y corrección | no aplica | OK: 870/945 ms, catálogo de modelos, `aiOk=true` |
| T16 | Banca nativa | indicador oculto y sin inserción | no aplica | OK: overlay 0, restaurado al salir |
| T17 | Contraseña + IA | no se envía texto a la IA | no probado | OK: grabación bloqueada, sin IA |
| T18 | Indicador de borde | línea, expandir, chevron, arrastre | no probado | OK |
| T19 | Clave IA | cifrada, no visible en logs | no aplica | OK: Keystore, importada sin mostrarla |
| T20 | UI minimalista | sin textos de Grabando/Transcribiendo/Insertado | no aplica | OK; sin check; micro + chevron / onda / badge AI |
| T21 | FGS separado | el servicio no se destruye al parar | no aplica | OK: grabación + IA + inserción sin reconexión |
| T22 | Edición de selección | instrucción sobre selección; original intacto si falla | no aplica | OK: `bat` en 1.463 ms; selección obsoleta abortada |

### 9.2 Dispositivos

| Dispositivo | SoC | RAM | Android | ABI | Estado |
|---|---|---|---:|---|---|
| Emulador | AOSP | 2,4 GB | 15 / API 35 | x86_64 | smoke test OK |
| Dispositivo real | SoC de gama media | 8 GB | 14 / API 34 | arm64-v8a | OK |

Si hay varios: al menos un gama media y un gama alta; Android 13, 14 y 15 si es posible.

---

## 10. Apps que bloquean accesibilidad y otras limitaciones

Observado/documentado hasta ahora:

- **WhatsApp (real)**: el campo vacío expone `text="Message"` y `hintText=null`. Sin tratarlo,
  el dictado se inserta detrás del placeholder. Corregido con una lista de placeholders
  conocidos (“Message”, “Mensaje”, “Type a message”, “Title”…). Verificado en dispositivo real.
- **WebViews (Chrome/Wikipedia, Notas MIUI)**: `ACTION_SET_TEXT` funcionó, pero el texto puede
  reflejarse de forma asíncrona y algunos sitios transforman la entrada. El fallback de pegado
  puede duplicar si no se espera; ya se añadió polling y una regla para no pegar dos veces.
- **Chrome omnibox**: expone el placeholder “Search or type URL” como `text`; sin tratarlo como
  vacío se inserta detrás del hint. Corregido con `hintText == text` y la lista de placeholders.
- **Google Messages (emulador)**: el campo de composición no aparecía en `uiautomator dump` con
  el teclado abierto, pero el `AccessibilityService` sí lo encontró y `ACTION_SET_TEXT` funcionó.
- **MIUI Notes**: editor basado en `WebView`; el nodo enfocado resultó ser un `EditText` y la
  inserción funcionó (171 ms). La app tiene sus propias notas y editor enriquecido.
- **MIUI / servicio de accesibilidad**: tras instalar un APK nuevo, MIUI puede dejar el servicio
  con la ventana anterior o sin eventos. Un ciclo de accesibilidad (desactivar/activar) lo
  reinicia correctamente. En uso normal se destruyó/reconectó una vez al cambiar de app.
- **Banca nativa**: probada con una app bancaria; el indicador se oculta y no se puede dictar. Las webs
  de banca dentro de Chrome no se detectan por dominio; sus campos de contraseña sí se bloquean.
- **Banca y apps con `FLAG_SECURE`**: pueden ocultar el contenido de la ventana al servicio
  o impedir overlays. La inserción fallará de forma segura (portapapeles) o no encontrará nodo.
- **Anti-cheat / juegos**: pueden detectar servicios de accesibilidad.
- **Password managers**: campos de contraseña y autofill pueden no exponer `text` ni
  aceptar `ACTION_SET_TEXT`; por diseño se bloquean.
- **Campos `importantForAccessibility=no`**: no aparecen en el árbol; no se puede insertar.
  Es la causa más probable de fallos en apps cerradas.
- **Edición de selección**: solo cubre selecciones dentro de campos editables accesibles. El texto
  seleccionado en una página web no editable (por ejemplo, un artículo en Chrome) no se expone con
  `textSelectionStart/End` en `AccessibilityNodeInfo`; la app no lo lee ni lo envía. Tampoco hay
  deshacer propio: se delega en el deshacer del campo. Para dictar normal sobre un campo con
  selección hay que deseleccionar primero.
- **Edición de selección y apps que refrescan el nodo**: si la app recrea el campo o mueve la
  selección mientras la IA responde (≈1–2 s), el reemplazo se aborta para no escribir en el
  sitio equivocado. El resultado queda en el portapapeles.
- **Apps que matan el servicio**: algunas ROMs agresivas (Xiaomi, Huawei, Samsung) requieren
  desactivar optimización de batería para el servicio.
- **Android 13+ restricted settings**: bloquea el permiso hasta que el usuario lo permite.
- **IA**: el texto reconocido sale por HTTPS a OpenCode Go; el audio no. Si no hay red o el
  proveedor falla, se inserta el texto crudo. La clave vive cifrada en Keystore.

Banca nativa probada en Android 14. Banca dentro de Chrome, `FLAG_SECURE` y otras ROMs siguen
pendientes. WhatsApp, Chrome y Notas MIUI ya se probaron en Android 14.

---

## 11. Decisión de modelo (propuesta)

**Mantener Whisper base int8 multilingual para el spike y el MVP inicial**, con las
optimizaciones ya medidas (`numThreads=2`). En el dispositivo real:

- 5 s → **1,41 s**; 10 s → **2,67 s**; 20 s → **2,88 s** (mediana de 3 ejecuciones).
- Carga 1,7–2,1 s en caliente.
- 4 hilos fue peor (3,35 s para 10 s): el SoC tiene 2 núcleos grandes y 6 pequeños; 2 hilos
  aprovechan mejor los grandes.

El 10 s queda por debajo del límite aceptable de 3 s, pero por encima del objetivo de 2 s.
Para push-to-talk es usable; si el MVP exige < 2 s o texto parcial en vivo, evaluar un modelo
streaming (zipformer/sensevoice) en lugar de small multilingual.

Si un móvil real supera 3 s para 10 s, cambiar a streaming o a un whisper más pequeño por
idioma, no a small multilingual.

Razones:

- 153 MB es distribuible como APK lateral y deja el modelo en assets sin descargas.
- Multilingual cubre español/inglés sin dos APKs.
- El VAD recorta silencios y reduce el audio efectivo.
- small solo si la precisión de base es claramente insuficiente en nombres/acrónimos y el
  dispositivo tiene margen; no se incluye en este APK para no duplicar tamaño.
- En el móvil real de 8 GB el RSS llegó a ~732 MB con 20 s de audio y ~385 MB en reposo.
  En un móvil de 4 GB puede haber presión de memoria. Medir y, si hace falta, liberar el
  recognizer tras inactividad.

Alternativa a evaluar en MVP si la latencia no convence: modelo streaming (zipformer o
sensevoice) para texto parcial, dejando Whisper para el resultado final.

---

## 12. Plan del MVP (post-spike)

### Fase 0 · Cerrar el spike (1–2 días)

- Medir T1–T14 en los dispositivos disponibles.
- Rellenar tablas de latencia, RSS y fiabilidad.
- Corregir lo que falle (FGS, foco, apps concretas).
- Decidir base vs small con datos.

### Fase 1 · Burbuja completa

- Estados y animaciones pulidas, posición con imán a bordes, ocultar/mostrar.
- Manejo de errores visible (sin permiso, sin foco, campo bloqueado, sin voz).
- Ajustes mínimos: idioma, tamaño, vibración, auto-stop.
- Notificación y canal bien integrados; comportamiento en pantalla apagada.

### Fase 2 · IA solo texto

- Limpieza/puntuación y comandos (“borra la última frase”, “hazlo formal”).
- Solo texto: nunca audio a la nube; proveedor de texto configurable.
- Confirmación antes de reemplazar texto largo.

### Fase 3 · Historial

- Historial local de transcripciones con marca de app/campo y método de inserción.
- Búsqueda, copiar, reintentar inserción.
- Borrado y exportación; sin telemetría.

### Fase 4 · Gestor de modelos

- Descarga/verificación de modelos (base/small, idiomas), borrado y selección.
- Medición de tamaño/RAM y aviso si el dispositivo no aguanta.
- Firma/hash de modelos y almacenamiento privado.

### Fase 5 · Edición de selección

- **Implementado en el spike** (2026-11-28): captura de selección, instrucción por voz, perfil
  `selection-edit`, reemplazo verificado y fallback a portapapeles si la selección cambia (§5.6).
- Pendiente para el MVP: deshacer, comandos con selección vacía, selección de texto no editable en
  navegadores y pruebas de regresión por app (WhatsApp, Chrome, Notas, Gmail, Slack).

Criterios de salida del MVP:

- inserción ≥ 95 % en las 3 apps objetivo;
- 10 s de audio transcritos en ≤ 3 s en gama media (objetivo ≤2 s; medido 2,67 s);
- bloqueo de contraseñas y `FLAG_SECURE` sin fugas;
- sin permisos de red en el núcleo local;
- tamaño de instalación y RAM documentados.

---

## 13. Riesgos y preguntas abiertas

1. **FGS de micrófono desde accesibilidad** en Android 14/15: funcionó en emulador API 35 y
   en el dispositivo Android 14, pero sigue siendo el mayor riesgo en ROMs reales. Si falla, evaluar
   un servicio foreground independiente arrancado desde el overlay/toque.
2. **Tamaño del APK** (~158 MB release): aceptable para lateral, pero malo para adopción.
   El gestor de modelos del MVP debería mover el modelo fuera del APK.
3. **Carga del modelo desde assets comprimidos**: en caliente 1,7–3,5 s, pero en frío tras
   reiniciar el emulador tardó 25,8 s. Si en móvil real es alto, probar `noCompress` para
   `.onnx` o copia única a `filesDir` (coste: +153 MB de almacenamiento), y mostrar estado
   “cargando modelo” en la burbuja.
4. **WebViews y campos custom**: la cobertura de `ACTION_SET_TEXT` es irregular. Se encontró
   un caso de aplicación asíncrona que duplicaba texto al hacer fallback; corregido con polling
   y confianza en campos vacíos. Además, WhatsApp expone su placeholder como `text`; hay una
   lista de placeholders que habrá que mantener por app/idioma.
5. **Idioma `auto`**: sherpa-onnx aborta el decoder con “Invalid language: auto”. Eliminado;
   el usuario elige `es` o `en`. Si se quiere autodetección, hacerla antes con otro modelo.
6. **Memoria**: en el dispositivo de 8 GB el RSS llegó a ~732 MB con 20 s y ~385 MB en reposo;
   el emulador de 2,4 GB llegó a 704 MB. En móviles de 4 GB puede haber presión; medir y
   liberar el recognizer tras inactividad.
7. **Privacidad del portapapeles**: el fallback deja texto dictado en el portapapeles si
   el pegado falla. En el MVP conviene un aviso y borrado automático configurable.
8. **Restricted settings**: fricción de onboarding en Android 13+; hay que medir cuántos
   usuarios abandonan.
9. **ROMs agresivas**: el servicio puede morir. En MIUI, la destrucción al parar el FGS se
   corrigió separando `MicForegroundService`; queda la guía por fabricante.
10. **Latencia en gama media**: 10 s → 2,67 s, cerca del límite de 3 s y por encima del objetivo
    de 2 s. 4 hilos empeora (3,35 s). Si el MVP exige texto parcial o <2 s, pasar a streaming.
11. **IA en la nube**: el texto reconocido sale a OpenCode Go; el audio no. Depende de red,
    cuota, política de Go y del modelo. Si falla, se inserta el texto crudo. Hay que rotar la
    clave, vigilar el uso y permitir desactivar la IA sin perder el dictado.
12. **Seguridad de banca/pagos**: la lista de packages/labels es conservadora pero no exhaustiva.
    Una web de banca en Chrome no se detecta por dominio y una app renombrada podría escapar.
    El bloqueo de contraseñas y el fail-closed de IA siguen protegiendo el caso más sensible.
    Mantener la lista y valorar detección de URL/dominio en el MVP.
13. **Cambio de app durante la grabación**: se descarta el dictado si el destino pasa a ser
    sensible; probar más combinaciones y tiempos.
14. **Actualizaciones de APK en MIUI**: tras instalar, el servicio puede quedar con la ventana
    anterior o sin eventos; un ciclo de accesibilidad lo reinicia. Documentarlo en la app.

---

## 14. Anexos

### 14.1 Comandos útiles

```powershell
# Build
powershell -ExecutionPolicy Bypass -File tools\build.ps1

# Instalar y abrir
powershell -ExecutionPolicy Bypass -File tools\install-device.ps1 -Launch

# Instalar release
powershell -ExecutionPolicy Bypass -File tools\install-device.ps1 -Variant release -Launch

# Activar por ADB (laboratorio)
powershell -ExecutionPolicy Bypass -File tools\install-device.ps1 -EnableAccessibility -Launch

# Log en vivo
adb logcat -s VoiceFlowSpike:I

# Benchmark y métricas desde la app: botón "Benchmark 5/10/20 s"
```

### 14.2 Verificación del APK release

- `apksigner verify --print-certs` → OK con el keystore local (no versionado).
- Los hashes de los APK generados no se publican porque dependen de la firma y del build local.
- Permisos: `RECORD_AUDIO`, `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`,
  `FOREGROUND_SERVICE_MICROPHONE`, `INTERNET`. **`INTERNET` se usa solo para la IA opcional;
  no hay `SYSTEM_ALERT_WINDOW`.**
- `minSdk 26`, `targetSdk 35`, `compileSdk 35`.
- ABIs release: `arm64-v8a`, `armeabi-v7a`. El build de emulador (`-PwithX86_64`) añade
  `x86_64` solo al APK debug.

### 14.3 AAR y modelos

- AAR: `sherpa-onnx-2.0.3.aar` desde el release oficial de k2-fsa/sherpa-onnx.
- Modelo: `sherpa-onnx-whisper-base.tar.bz2` (solo se empaquetaron los `.int8.onnx` y tokens).
- VAD: `silero_vad.onnx` del repositorio de modelos de sherpa-onnx.
- No se usó whisper.cpp porque el AAR oficial estaba disponible.

### 14.4 Privacidad

- `INTERNET` existe **solo** para la corrección IA opcional. Solo se envía el texto reconocido,
  nunca audio, nombres de app ni ubicación.
- El audio vive en memoria (hasta 10 min de seguridad) y se descarta tras transcribir.
- La API key se guarda cifrada con Android Keystore AES-256-GCM; no se registra.
- En apps de banca/pagos/seguridad y en campos de contraseña no se envía texto a la IA.
- El log incluye la transcripción y la corrección (local, en pantalla y logcat) para depurar
  el spike. En producción habría que redactarlas o hacerlas opt-in.
- No hay telemetría ni crash reporting.

### 14.5 Pruebas en emulador y dispositivo real (evidencia)

`reports/` contiene capturas, logs y datos del dispositivo; **no se versiona** en el repositorio
público. Se conserva en local para auditoría.

Se instaló `emulator` + `system-images;android-35;google_apis;x86_64` y se creó el AVD `vf35`.

```powershell
# Build solo para emulador (anade x86_64 al debug)
.\gradlew.bat assembleDebug -PwithX86_64

# AVD y arranque sin ventana
avdmanager create avd -n vf35 -k "system-images;android-35;google_apis;x86_64" -d pixel_6 --force
emulator -avd vf35 -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot -accel auto -port 5554

# Servicio de accesibilidad por ADB (laboratorio)
adb shell settings put secure enabled_accessibility_services com.voiceflow.spike/com.voiceflow.spike.VoiceFlowAccessibilityService
adb shell settings put secure accessibility_enabled 1

# Benchmark (debug)
adb shell am start -n com.voiceflow.spike/.MainActivity --es vf_cmd benchmark -f 0x20000000

# Inserción sobre la app que tenga el foco (receiver solo debug)
adb shell am broadcast -n com.voiceflow.spike/.DebugCommandReceiver `
  -a com.voiceflow.spike.DEBUG_CMD --es cmd insert --es text "HOLA MENSAJE"
```

Evidencia guardada:

- `reports/emulator/`: `logcat-voiceflow.txt`, `meminfo.txt`, `service.txt`,
  `accessibility.txt`, `getprop.txt`, capturas `01-main.png`, `02-bubble-home.png`,
  `03-log-panel.png`, `05-recording.png`, `06-stopped.png`.
- `reports/device/`: `logcat-real.txt`, `logcat-benchmark.txt`, `logcat-benchmark2.txt`,
  `logcat-whatsapp.txt`, `meminfo-real.txt`, `getprop-real.txt`, `accessibility-real.txt`,
  `logcat-ai-test2.txt`, `logcat-ai-endtoend.txt`, `logcat-security-bank.txt`,
  `logcat-security-bank-return.txt`, `logcat-minimal-ui.txt`, capturas `01-onboarding.png`,
  `02-chrome-wikipedia.png`, `03-whatsapp-insert.png`, `04-notes-list.png`,
  `05-notes-insert.png`, `06-edge-collapsed.png`, `09-pill-expanded.png`,
  `10-pill-recording.png`, `11-pill-left-collapsed.png`, `12-pill-left-expanded.png`,
  `13-recording-no-text.png`, `14-transcribing-no-text.png`, `15-ai-badge.png`,
  `16-result-no-text.png`, `17-ai-badge-live.png`, `18-pill-idle-icons.png`,
  `19-recording-wave-only.png`, `20-transcribing-or-ai.png`, `21-ai-or-result.png`,
  `22-result-no-check.png`, `23-min-idle-mic.png`, `24-min-wave.png`, `25-min-ai.png`,
  `26-min-idle-after.png`, `27-final-chevron.png`, `28-final-expanded.png`,
  `29-final-expanded.png`, `30-final-collapsed.png`, `31-mic-centered.png`,
  `32-selection-cue.png`, `33-selection-result.png`, `35-pill-50-transparent.png`,
  `logcat-focus-persist.txt`, `logcat-selection-edit.txt`,
  `logcat-long-audio-chunking.txt`, `logcat-ai-consistency.txt`.

Dispositivo real: Android 14 / API 34, SoC de gama media, 8 GB, arm64-v8a. Se instaló por
**depuración inalámbrica** (`adb pair` + `adb connect`) tras activar “Instalar vía USB” en MIUI;
el servicio de accesibilidad se activó por ADB (`settings put secure`,
`ACCESS_RESTRICTED_SETTINGS=allow`). La clave de IA se configuró en la app y se guardó cifrada con
Android Keystore. El indicador se probó sobre WhatsApp/Chrome/Notas y el modo seguro con una app
bancaria y su campo de contraseña. Los archivos de `reports/` son evidencia local y no se versionan.

Nota: los comandos `am start`/`am broadcast` de prueba están desactivados en release
(comprueban `FLAG_DEBUGGABLE`).
