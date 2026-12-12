# Guía de pruebas en dispositivo real

Objetivo: completar la matriz T1-T22 del informe y rellenar las tablas de latencia, RSS y
fiabilidad de inserción. Tiempo estimado: 45–60 min por dispositivo.

## 0. Requisitos

- Móvil con Android 8+ (minSdk 26); idealmente Android 13, 14 y 15.
- Cable de datos (no solo carga).
- Opciones de desarrollador → **Depuración USB** activada.
- Al conectar: aceptar **Permitir depuración USB** (huella RSA).
- Móvil desbloqueado y con batería suficiente.
- En Android 13+: **Allow restricted settings** para el APK sideloaded (ver abajo).

Comprobar:

```powershell
adb devices -l
```

Debe aparecer el modelo como `device`, no `unauthorized`.

## 1. Instalar

```powershell
powershell -ExecutionPolicy Bypass -File tools\install-device.ps1 -Launch
```

El script instala debug, concede micrófono/notificaciones y abre la app.

- [ ] La app arranca y muestra “VoiceFlow Spike”.
- [ ] Estado “Micrófono: CONCEDIDO” y “Notificaciones: CONCEDIDO”.
- [ ] Estado “Servicio de accesibilidad: ACTIVO” tras activarlo.

### Activar accesibilidad

Ajustes → Accesibilidad → **VoiceFlow: burbuja de dictado** → Activar.

Android 13+ si el interruptor está en gris:

Ajustes → Apps → **VoiceFlow Spike** → menú ⋮ → **Allow restricted settings** → volver a
Accesibilidad → Activar.

- [ ] Aparece la burbuja azul sobre la pantalla.
- [ ] Al abrir otra app, la burbuja sigue visible.
- [ ] Arrastrar la burbuja funciona y no se pierde el foco del campo.
- [ ] Long-press abre/cierra el panel de log.

## 2. Benchmark ASR (sin hablar)

En la app, pulsar **Benchmark 5/10/20 s** y esperar. También se puede lanzar por ADB en debug:

```powershell
adb shell am start -n com.voiceflow.spike/.MainActivity --es vf_cmd benchmark -f 0x20000000
adb logcat -s VoiceFlowSpike:I
```

Anotar las líneas:

```
BENCH dur=5s  asr=...ms load=...ms rss=...MB lang=en(wav) text="..."
BENCH dur=10s ...
BENCH dur=20s ...
```

- [ ] Las tres duraciones terminan sin cerrar la app.
- [ ] Anotar latencia, RSS y PSS.
- [ ] Repetir 3 veces y usar la mediana.

## 3. Dictado real 5/10/20/45 s

Para cada duración:

1. Abre Notas (o el campo de prueba de la app) y enfoca el campo.
2. Toca la burbuja, habla 5/10/20/45 s y toca otra vez para parar. **La grabación no se detiene sola.**
3. Espera la transcripción y comprueba el texto insertado.
4. Anota la línea `METRIC`:

```
METRIC dur=...ms asr=...ms insert=...ms total=...ms rss=...MB pss=...MB model=153.2MB lang=es method=SET_TEXT field=... replacedSelection=false ok=true
```

- [ ] 5 s: texto correcto y latencia.
- [ ] 10 s: texto correcto y latencia.
- [ ] 20 s: texto correcto y latencia; comprobar que no se corta.
- [ ] 45 s: debe aparecer `ASR chunk 1/2` y `ASR chunk 2/2`; el texto final debe incluir el final de la frase, sin duplicar el corte.
- [ ] 120 s: mientras hablas deben aparecer líneas `ASR en vivo: …` con trozos de 5-10 s (se cierran al hacer una pausa); al parar, `ASR incremental: N trozos …` y el tiempo `asr=` debe ser mucho menor que antes (solo queda la última frase). El texto final debe ser correcto y sin frases duplicadas en los cortes.
- [ ] Silencio: no debe transcribir ni insertar basura; debe avisar “No se detectó voz”.

## 4. Apps objetivo

Para cada app: enfocar el campo, dictar una frase conocida (por ejemplo “esto es una prueba
de voice flow en whatsapp”) y comprobar el texto.

### WhatsApp

- [ ] Abrir un chat.
- [ ] Enfocar el campo de mensaje.
- [ ] Insertar con SET_TEXT (método en el log).
- [ ] Repetir con una selección de texto existente: debe reemplazarla.
- [ ] Anotar método, latencia y cualquier fallo.

### Chrome

- [ ] Barra de direcciones (omnibox): dictar una búsqueda.
- [ ] Formulario web: abrir una página con `<input>` o la búsqueda de Wikipedia.
- [ ] Comprobar que no se inserta el placeholder (“Search or type URL”).
- [ ] Anotar si usa SET_TEXT o PASTE.

### Notas

- [ ] Nota nueva.
- [ ] Insertar al final y en medio de una frase.
- [ ] Seleccionar una palabra y reemplazarla.
- [ ] Anotar método y latencia.

### Edición por voz de una selección

Con la IA activada y una clave guardada:

- [ ] Seleccionar una palabra o frase en un campo editable. El micro debe teñirse de violeta.
- [ ] Tocar el micro y decir «traducir al inglés». Comprobar que el campo contiene solo la
  traducción, no la instrucción.
- [ ] Repetir con «mejorar redacción» y «acortar».
- [ ] Seleccionar texto, tocar el micro, empezar a hablar y **mover el cursor** antes de que
  termine la IA: no debe escribirse nada; el resultado queda en el portapapeles.
- [ ] Desactivar la IA y tocar el micro con selección: debe avisar y **no** grabar.
- [ ] Comprobar el log: `IA edición`, `EDIT METRIC ... ok=true` y `replacedSelection=true`.

## 5. Contraseña

- [ ] En la app, enfocar el campo “Campo de contraseña” y pulsar **Insertar prueba**.
  Debe fallar con “Campo de contraseña: bloqueado por seguridad” y **no** copiar.
- [ ] En un login real (Chrome, banca, etc.), enfocar la contraseña y dictar.
  Debe fallar de forma segura.
- [ ] Revisar el log: `passwordBlocked=true`, `copied=false`.

## 6. Fallbacks

En la app, sección **Modo de inserción**:

- [ ] `Forzar pegado`: dictar o insertar prueba; debe usar `method=PASTE`.
- [ ] `Solo portapapeles`: debe dejar el texto en el portapapeles, no tocar el campo y avisar.
- [ ] Comprobar que el portapapeles se restaura tras un PASTE correcto (pegar en otro sitio).
- [ ] Volver a `Auto`.

## 7. Segundo plano y batería

- [ ] Grabar con la app de destino en primer plano y la pantalla encendida.
- [ ] Probar con la pantalla apagada (si la ROM lo permite).
- [ ] Comprobar la notificación persistente y el indicador de micrófono.
- [ ] Probar tras 10 min con la app en segundo plano.
- [ ] Si la ROM es agresiva (Xiaomi/Huawei/Samsung), desactivar optimización de batería para
      VoiceFlow y repetir.

## 8. Recoger evidencia

```powershell
powershell -ExecutionPolicy Bypass -File tools\test-on-device.ps1
```

Sigue las instrucciones en pantalla y pulsa Enter al terminar. Genera en `reports/`:

- `device-*.txt` (modelo, SoC, Android, ABI, pantalla)
- `logcat-*.txt` (líneas `METRIC`, `BENCH`, `INSERCIÓN`)
- `meminfo-*.txt`
- `accessibility-*.txt`
- `screen-*.png`

## 9. Rellenar el informe

Actualizar en `docs/INFORME.md`:

- §5.4 tabla de dispositivo real (carga, 5/10/20 s, RSS, PSS).
- §6.4 tabla por app (método, OK, selección, latencia, notas).
- §9 matriz T1–T14 y dispositivos.
- §10 apps que bloquean accesibilidad observadas.
- §11 decisión de modelo con los datos reales.

## 10. Criterios de aceptación

- Inserción ≥ 95 % en WhatsApp, Chrome y Notas.
- 10 s de audio transcritos en ≤ 2 s (objetivo) o ≤ 3 s (aceptable) en gama media.
- Contraseñas y `FLAG_SECURE` sin fugas.
- Sin `INTERNET` en la app.
- Sin cierres del servicio en 30 min de uso.
- APK release instalable y firmado.
