package com.voiceflow.spike

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import java.util.concurrent.Executors

class VoiceFlowAccessibilityService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "voiceflow-asr")
    }

    private lateinit var overlay: BubbleOverlay
    private lateinit var recorder: VoiceRecorder
    private val asr by lazy { SherpaAsr(this) }
    private val ai by lazy { AiEnhancer(this) }

    @Volatile
    private var busy = false

    @Volatile
    private var discardRecording = false

    @Volatile
    private var overlayHiddenForSecurity = false

    @Volatile
    private var overlayHiddenForNoField = false

    @Volatile
    private var pendingSelection: SelectionEditor.Selection? = null

    /** ASR que transcribe trozos mientras se graba; vive solo durante la grabación. */
    @Volatile
    private var liveAsr: StreamingTranscriber? = null

    private var selectionCueReady = false

    private val selectionCueRunnable = Runnable { refreshSelectionCue() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        AccessibilityReminder.cancel(this)

        if (::overlay.isInitialized) {
            overlay.show()
            main.postDelayed({ applySecurityPolicy(); updateOverlayVisibility() }, 400)
            return
        }

        recorder = VoiceRecorder(this)
        overlay = BubbleOverlay(this, ::onBubbleTap, ::onBubbleLongPress)
        overlay.show()

        SpikeLog.log("Servicio de accesibilidad conectado")
        SpikeLog.log("Dispositivo: ${DeviceInfo.summary(this)}")
        SpikeLog.log("App ${DeviceInfo.appVersion(this)} | modelo ${SherpaAsr.MODEL_LABEL} (${SherpaAsr.MODEL_MB} MB)")
        SpikeLog.log("Modo seguro: banca/pagos/contraseñas bloqueados; burbuja oculta en apps sensibles")
        overlay.refreshLog()

        // Precarga en segundo plano para medir el coste real en el primer uso.
        worker.execute {
            asr.ensureLoaded(Prefs.language(this))
            main.post { overlay.refreshLog() }
        }
        main.postDelayed({ applySecurityPolicy() }, 900)
        main.postDelayed({ updateOverlayVisibility() }, 1_200)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED) {
            main.postDelayed({ updateOverlayVisibility() }, 120)
            return
        }
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED) {
            main.removeCallbacks(selectionCueRunnable)
            main.postDelayed(selectionCueRunnable, 160)
            return
        }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            return
        }
        val eventPkg = event.packageName?.toString()
        val current = SecurityPolicy.currentPackage(this)
        val candidate = when {
            !eventPkg.isNullOrBlank() &&
                eventPkg != "com.android.systemui" &&
                eventPkg != packageName -> eventPkg
            !current.isNullOrBlank() &&
                current != "com.android.systemui" &&
                current != packageName -> current
            else -> null
        }
        if (candidate != null) {
            main.post { applySecurityPolicy(candidate) }
        }
        main.postDelayed({ updateOverlayVisibility() }, 180)
    }

    /**
     * Modo seguro: si la app en primer plano es banca/pagos/seguridad, se retira la burbuja
     * (no solo se bloquea la insercion) y se descarta cualquier grabacion en curso.
     */
    private fun applySecurityPolicy(packageName: String? = SecurityPolicy.currentPackage(this)) {
        val sensitive = SecurityPolicy.isSensitivePackage(this, packageName)
        if (sensitive) {
            if (!overlayHiddenForSecurity) {
                if (::recorder.isInitialized && recorder.isRecording()) {
                    discardRecording = true
                    recorder.stop()
                }
                busy = false
                overlay.hide()
                overlayHiddenForSecurity = true
                SpikeLog.log("Modo seguro: burbuja oculta en app de banca/pagos/seguridad ($packageName)")
            }
        } else if (overlayHiddenForSecurity) {
            overlayHiddenForSecurity = false
            SpikeLog.log("Modo seguro: saliendo de app sensible")
            updateOverlayVisibility()
        }
    }

    /**
     * Como un teclado: el indicador solo se muestra si hay un campo de texto editable
     * enfocado. Al perderlo se oculta; al recuperarlo vuelve al ultimo estado del usuario
     * (abierto o en linea), guardado en Prefs.
     */
    private fun updateOverlayVisibility() {
        if (!::overlay.isInitialized) return
        if (overlayHiddenForSecurity) {
            if (overlay.isShowing()) overlay.hide()
            refreshSelectionCue()
            return
        }
        if (busy) {
            // Durante grabacion/transcripcion/IA no se oculta por un cambio transitorio de foco.
            if (!overlay.isShowing()) {
                overlay.show()
                overlayHiddenForNoField = false
            }
            refreshSelectionCue()
            return
        }
        val hasField = SecurityPolicy.hasEditableFocus(this)
        if (hasField) {
            if (!overlay.isShowing()) {
                overlay.show()
                overlayHiddenForNoField = false
                SpikeLog.log("Campo de texto enfocado: indicador mostrado")
            } else {
                overlayHiddenForNoField = false
            }
        } else {
            if (overlay.isShowing()) {
                overlay.hide()
                overlayHiddenForNoField = true
                SpikeLog.log("Sin campo de texto: indicador oculto")
            }
        }
        refreshSelectionCue()
    }

    /**
     * El micro se tine de violeta cuando hay texto seleccionado: el proximo dictado sera una
     * instruccion que sustituira esa seleccion. No se anade ningun icono.
     */
    private fun refreshSelectionCue() {
        if (!::overlay.isInitialized) return
        val ready = !busy &&
            !overlayHiddenForSecurity &&
            overlay.isShowing() &&
            SelectionEditor(this).hasSelection()
        if (ready == selectionCueReady) return
        selectionCueReady = ready
        overlay.setSelectionReady(ready)
        if (ready) {
            SpikeLog.log("Texto seleccionado: el micro editará la selección")
        }
    }

    override fun onInterrupt() {
        if (::recorder.isInitialized && recorder.isRecording()) {
            recorder.stop()
        }
        busy = false
        if (::overlay.isInitialized) {
            overlay.setState(BubbleView.State.IDLE)
            overlay.showStatus("Servicio interrumpido")
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::overlay.isInitialized) overlay.onConfigurationChanged()
    }

    override fun onDestroy() {
        liveAsr?.cancel()
        liveAsr = null
        val rec = if (::recorder.isInitialized) recorder else null
        rec?.stop()
        if (::overlay.isInitialized) overlay.hide()
        stopMicForeground()
        worker.shutdownNow()

        // Liberar modelos/audio fuera del hilo principal. SherpaAsr.release() espera a que
        // termine una posible decodificación en curso.
        Thread({
            runCatching { rec?.release() }
            runCatching { asr.release() }
        }, "voiceflow-release").start()

        instance = null
        SpikeLog.log("Servicio de accesibilidad destruido")
        super.onDestroy()
    }

    // ------------------------------------------------------------------ burbuja

    private fun onBubbleTap() {
        if (busy) {
            if (::recorder.isInitialized && recorder.isRecording()) {
                stopRecording("usuario")
            } else {
                overlay.showStatus("Espera: procesando el audio anterior")
            }
            return
        }

        // Si hay texto seleccionado en el campo enfocado, el dictado es una instruccion que
        // transforma la seleccion; sin seleccion, el flujo normal de dictado no cambia.
        val selection = SelectionEditor(this).current()
        if (selection != null) {
            if (selection.text.length > SelectionEditor.MAX_SELECTION_CHARS) {
                overlay.setState(BubbleView.State.ERROR)
                safeStatus(
                    "Selección demasiado larga (${selection.text.length}; máx. " +
                        "${SelectionEditor.MAX_SELECTION_CHARS})",
                )
                return
            }
            if (!Prefs.aiEnabled(this) || !SecureStore.hasKey(this)) {
                overlay.setState(BubbleView.State.ERROR)
                safeStatus("La edición con IA está desactivada")
                SpikeLog.log("Edición de selección bloqueada: IA desactivada o sin clave")
                return
            }
            pendingSelection = selection
            SpikeLog.log(
                "Modo edición: ${selection.text.length} chars seleccionados en ${selection.packageName}; " +
                    "el próximo dictado es una instrucción",
            )
        } else {
            pendingSelection = null
        }
        startRecording()
    }

    private fun onBubbleLongPress() {
        if (::overlay.isInitialized) overlay.toggleLog()
    }

    private fun startRecording() {
        if (overlayHiddenForSecurity) {
            pendingSelection = null
            SpikeLog.log("Grabación bloqueada: modo seguro activo")
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingSelection = null
            SpikeLog.log("Grabación bloqueada: falta RECORD_AUDIO")
            overlay.setState(BubbleView.State.ERROR)
            overlay.showStatus("Concede el micrófono en VoiceFlow y vuelve a intentarlo")
            return
        }
        val verdict = SecurityPolicy.currentVerdict(this)
        if (verdict.blocked) {
            pendingSelection = null
            SpikeLog.log("SEGURIDAD: grabación bloqueada (${verdict.reason})")
            overlay.setState(BubbleView.State.ERROR)
            overlay.showStatus("Modo seguro: ${verdict.reason}")
            return
        }

        startMicForeground()
        val language = Prefs.language(this)
        // El ASR en vivo transcribe cada trozo cerrado mientras se sigue grabando; al parar
        // solo queda decodificar el resto y unir. Prioridad de fondo para no robar CPU al audio.
        val live = StreamingTranscriber(
            decode = { chunk ->
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                val outcome = asr.transcribeSegment(chunk, language)
                if (outcome.ok) outcome.text else null
            },
            warmUp = {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                if (!asr.ensureLoaded(language)) {
                    SpikeLog.log("ASR en vivo: no se pudo precargar el modelo")
                }
            },
        )
        liveAsr = live
        val started = recorder.start(object : VoiceRecorder.Listener {
            override fun onAmplitude(level: Float) {
                overlay.setAmplitude(level)
            }

            override fun onChunk(samples: ShortArray, hadSpeech: Boolean) {
                if (hadSpeech) live.submit(samples)
            }

            override fun onFinished(samples: ShortArray, reason: String, durationMs: Long, hadSpeech: Boolean) {
                onRecordingFinished(samples, reason, durationMs, hadSpeech)
            }

            override fun onError(message: String) {
                onRecordingError(message)
            }
        })

        if (!started) {
            live.cancel()
            liveAsr = null
            pendingSelection = null
            stopMicForeground()
            overlay.setState(BubbleView.State.ERROR)
            return
        }

        busy = true
        overlay.setState(BubbleView.State.RECORDING)
        SpikeLog.log("Grabando…")
        overlay.refreshLog()
    }

    private fun stopRecording(reason: String) {
        if (::recorder.isInitialized && recorder.isRecording()) {
            SpikeLog.log("Parada solicitada ($reason)")
            recorder.stop()
        }
    }

    /**
     * Aprovecha el texto ya transcrito durante la grabación ([live]) y solo decodifica lo que
     * quedó pendiente. Si no hay texto útil, cae al camino completo de siempre.
     */
    private fun transcribeRecorded(
        samples: ShortArray,
        language: String,
        live: StreamingTranscriber?,
    ): SherpaAsr.Outcome {
        if (live == null) {
            SpikeLog.log("ASR incremental no disponible; transcribo el audio completo")
            return asr.transcribe(samples, language)
        }
        val started = SystemClock.elapsedRealtime()
        val result = live.finish()
        val elapsed = SystemClock.elapsedRealtime() - started
        SpikeLog.log(
            "ASR incremental: ${result.chunks} trozos (${result.textChunks} con texto, " +
                "${result.failed} sin texto) en $elapsed ms" +
                (if (result.overflowed) " [cola desbordada]" else "") +
                " -> ${result.text.length} chars",
        )
        if (result.overflowed) {
            SpikeLog.log("ASR incremental incompleto; transcribo el audio completo")
            return asr.transcribe(samples, language)
        }
        if (result.text.isNotBlank()) {
            return SherpaAsr.Outcome(
                ok = true,
                text = result.text,
                asrMs = elapsed,
                loadMs = asr.loadMs,
                rssMb = DeviceInfo.rssMb(),
            )
        }
        SpikeLog.log("ASR incremental sin texto útil; reintento con el audio completo")
        return asr.transcribe(samples, language)
    }

    private fun onRecordingFinished(
        samples: ShortArray,
        reason: String,
        durationMs: Long,
        hadSpeech: Boolean,
    ) {
        stopMicForeground()
        overlay.setAmplitude(0f)
        overlay.refreshLog()

        val selectionEdit = pendingSelection
        pendingSelection = null
        val live = liveAsr
        liveAsr = null

        if (discardRecording) {
            discardRecording = false
            live?.cancel()
            busy = false
            SpikeLog.log("Grabación descartada por seguridad (cambio a app sensible)")
            safeStatus(if (selectionEdit != null) "Modo seguro: edición descartada" else "Modo seguro: dictado descartado")
            updateOverlayVisibility()
            return
        }

        val verdict = SecurityPolicy.currentVerdict(this)
        if (verdict.blocked) {
            live?.cancel()
            busy = false
            SpikeLog.log("SEGURIDAD: ${if (selectionEdit != null) "edición" else "dictado"} descartado (${verdict.reason})")
            overlay.setState(BubbleView.State.ERROR)
            safeStatus("Modo seguro: ${verdict.reason}")
            updateOverlayVisibility()
            return
        }

        if (samples.size < 1_600 || !hadSpeech) {
            live?.cancel()
            busy = false
            overlay.setState(BubbleView.State.ERROR)
            val message = when {
                selectionEdit != null -> "No se detectó la instrucción; la selección no se modificó"
                !hadSpeech -> "No se detectó voz"
                else -> "Audio demasiado corto"
            }
            safeStatus(message)
            SpikeLog.log("Grabación descartada: $message (${samples.size} muestras, $reason)")
            updateOverlayVisibility()
            return
        }

        overlay.setState(BubbleView.State.TRANSCRIBING)
        overlay.refreshLog()

        val stopAt = SystemClock.elapsedRealtime()
        val language = Prefs.language(this)

        if (selectionEdit != null) {
            worker.execute {
                val outcome = transcribeRecorded(samples, language, live)
                if (!outcome.ok || outcome.text.isBlank()) {
                    val msg = outcome.error ?: "No se reconoció la instrucción"
                    SpikeLog.log("EDIT ASR sin texto: $msg; selección intacta")
                    main.post {
                        busy = false
                        overlay.setState(BubbleView.State.ERROR)
                        safeStatus("$msg; la selección no se modificó")
                        overlay.refreshLog()
                        updateOverlayVisibility()
                    }
                    return@execute
                }

                val afterAsrVerdict = SecurityPolicy.currentVerdict(this)
                if (afterAsrVerdict.blocked) {
                    SpikeLog.log("SEGURIDAD: instrucción descartada (${afterAsrVerdict.reason})")
                    main.post {
                        busy = false
                        overlay.setState(BubbleView.State.ERROR)
                        safeStatus("Modo seguro: ${afterAsrVerdict.reason}")
                        overlay.refreshLog()
                        updateOverlayVisibility()
                    }
                    return@execute
                }

                SpikeLog.log(
                    "EDIT ASR ${outcome.asrMs} ms | instrucción ${outcome.text.length} chars | " +
                        "selección ${selectionEdit.text.length} chars | lang=$language",
                )
                processSelectionEdit(selectionEdit, outcome.text, stopAt)
            }
            return
        }

        worker.execute {
            val outcome = transcribeRecorded(samples, language, live)
            if (!outcome.ok || outcome.text.isBlank()) {
                val msg = outcome.error ?: "No se reconoció voz"
                SpikeLog.log("ASR sin texto: $msg")
                main.post {
                    busy = false
                    overlay.setState(BubbleView.State.ERROR)
                    safeStatus(msg)
                    overlay.refreshLog()
                    updateOverlayVisibility()
                }
                return@execute
            }

            // Segunda comprobacion: el usuario pudo cambiar de app durante la grabacion.
            val afterAsrVerdict = SecurityPolicy.currentVerdict(this)
            if (afterAsrVerdict.blocked) {
                SpikeLog.log("SEGURIDAD: texto descartado (${afterAsrVerdict.reason}), ${outcome.text.length} chars")
                main.post {
                    busy = false
                    overlay.setState(BubbleView.State.ERROR)
                    safeStatus("Modo seguro: ${afterAsrVerdict.reason}")
                    overlay.refreshLog()
                    updateOverlayVisibility()
                }
                return@execute
            }

            SpikeLog.log(
                "ASR ${outcome.asrMs} ms | carga ${outcome.loadMs} ms | lang=$language | " +
                    "rss=${outcome.rssMb} MB | \"${outcome.text}\"",
            )

            val aiEnabled = Prefs.aiEnabled(this) && SecureStore.hasKey(this)
            var textToInsert = outcome.text
            var aiMs = 0L
            var aiOk = false
            var aiModel = "-"
            if (aiEnabled) {
                overlay.setState(BubbleView.State.AI)
                val aiResult = ai.enhance(outcome.text, language)
                aiMs = aiResult.ms
                aiModel = Prefs.aiModel(this)
                if (aiResult.ok && aiResult.text.isNotBlank()) {
                    textToInsert = aiResult.text
                    aiOk = true
                    SpikeLog.log(
                        "IA OK: ${outcome.text.length} -> ${aiResult.text.length} chars en ${aiMs}ms " +
                            "($aiModel)",
                    )
                } else {
                    SpikeLog.log("IA fallback (texto crudo): ${aiResult.error ?: "corrección vacía"}")
                }
            } else {
                SpikeLog.log("IA desactivada o sin clave; se inserta el texto crudo")
            }

            val beforeInsertVerdict = SecurityPolicy.currentVerdict(this)
            if (beforeInsertVerdict.blocked) {
                SpikeLog.log("SEGURIDAD: inserción descartada (${beforeInsertVerdict.reason})")
                main.post {
                    busy = false
                    overlay.setState(BubbleView.State.ERROR)
                    safeStatus("Modo seguro: ${beforeInsertVerdict.reason}")
                    overlay.refreshLog()
                    updateOverlayVisibility()
                }
                return@execute
            }

            val insertion = TextInserter(this).insert(textToInsert)
            val totalMs = SystemClock.elapsedRealtime() - stopAt
            val rssMb = DeviceInfo.rssMb()
            val pssMb = DeviceInfo.pssMb()

            SpikeLog.log(
                "METRIC dur=${durationMs}ms asr=${outcome.asrMs}ms ai=${aiMs}ms aiOk=$aiOk " +
                    "insert=${insertion.ms}ms total=${totalMs}ms rss=${rssMb}MB pss=${pssMb}MB " +
                    "model=${SherpaAsr.MODEL_MB}MB lang=$language method=${insertion.method ?: "-"} " +
                    "field=${insertion.packageName ?: "-"} replacedSelection=${insertion.replacedSelection} " +
                    "ok=${insertion.ok}",
            )
            SpikeLog.log("INSERCIÓN: ${insertion.describe()}")

            main.post {
                busy = false
                overlay.setState(if (insertion.ok) BubbleView.State.IDLE else BubbleView.State.ERROR)
                if (!insertion.ok) safeStatus(insertion.message, 6_000)
                overlay.refreshLog()
                updateOverlayVisibility()
            }
        }
    }

    /**
     * Aplica una instruccion dictada a la seleccion capturada. Se ejecuta en el worker de ASR.
     * Si la IA falla, la seleccion original no se toca: nunca se inserta la instruccion cruda.
     */
    private fun processSelectionEdit(
        selection: SelectionEditor.Selection,
        instruction: String,
        startedAt: Long,
    ) {
        overlay.setState(BubbleView.State.AI)
        val aiResult = ai.editSelection(selection.text, instruction)

        if (!aiResult.ok || aiResult.text.isBlank()) {
            val reason = aiResult.error ?: "respuesta vacía"
            SpikeLog.log("EDIT IA falló: $reason; selección intacta")
            main.post {
                busy = false
                overlay.setState(BubbleView.State.ERROR)
                safeStatus("Edición no aplicada: $reason", 6_000)
                overlay.refreshLog()
                updateOverlayVisibility()
            }
            return
        }

        val verdict = SecurityPolicy.currentVerdict(this)
        if (verdict.blocked) {
            SpikeLog.log("SEGURIDAD: edición descartada antes de insertar (${verdict.reason})")
            main.post {
                busy = false
                overlay.setState(BubbleView.State.ERROR)
                safeStatus("Modo seguro: ${verdict.reason}; la selección no se modificó")
                overlay.refreshLog()
                updateOverlayVisibility()
            }
            return
        }

        val insertion = TextInserter(this).replaceSelection(
            expectedSelection = selection.text,
            expectedPackage = selection.packageName,
            text = aiResult.text,
        )
        val totalMs = SystemClock.elapsedRealtime() - startedAt
        SpikeLog.log(
            "EDIT METRIC seleccion=${selection.text.length} instruccion=${instruction.length} " +
                "resultado=${aiResult.text.length} ai=${aiResult.ms}ms insert=${insertion.ms}ms " +
                "total=${totalMs}ms ok=${insertion.ok} method=${insertion.method ?: "-"} " +
                "field=${insertion.packageName ?: "-"} replacedSelection=${insertion.replacedSelection}",
        )
        SpikeLog.log("EDIT INSERCIÓN: ${insertion.describe()}")

        main.post {
            busy = false
            overlay.setState(if (insertion.ok) BubbleView.State.IDLE else BubbleView.State.ERROR)
            if (!insertion.ok) safeStatus(insertion.message, 6_000)
            overlay.refreshLog()
            updateOverlayVisibility()
        }
    }

    private fun safeStatus(message: String, durationMs: Long = 4_500) {
        if (!overlayHiddenForSecurity) overlay.showStatus(message, durationMs)
    }

    private fun onRecordingError(message: String) {
        liveAsr?.cancel()
        liveAsr = null
        stopMicForeground()
        busy = false
        overlay.setState(BubbleView.State.ERROR)
        overlay.showStatus(message)
        SpikeLog.log("ERROR de grabación: $message")
        overlay.refreshLog()
        updateOverlayVisibility()
    }

    // ------------------------------------------------------- ganchos desde la app

    /** Prueba de conexion e inferencia con un texto no personal. Consume una peticion. */
    fun runAiTest() {
        if (busy) {
            overlay.showStatus("Ocupado; espera")
            return
        }
        if (!SecureStore.hasKey(this)) {
            overlay.showStatus("Configura la clave de OpenCode Go en la app")
            return
        }
        busy = true
        overlay.setState(BubbleView.State.TRANSCRIBING)
        overlay.showStatus("Probando IA…", 20_000)
        worker.execute {
            val probe = ai.probeConnection()
            val result = ai.test()
            SpikeLog.log(
                "AI TEST conexión=${if (probe.ok) "OK (${probe.text})" else "FALLO (${probe.error})"} " +
                    "http=${probe.httpCode} | inferencia=${if (result.ok) "OK ${result.ms}ms" else "FALLO (${result.error})"} " +
                    "http=${result.httpCode} | salida=${result.text.take(160)}",
            )
            main.post {
                busy = false
                overlay.setState(if (result.ok) BubbleView.State.IDLE else BubbleView.State.ERROR)
                safeStatus(
                    if (result.ok) "IA OK en ${result.ms} ms" else "IA: ${result.error ?: "fallo"}",
                    8_000,
                )
                overlay.refreshLog()
                updateOverlayVisibility()
            }
        }
    }

    /** Prueba la corrección Clarity con un texto arbitrario (solo debug). */
    fun runAiTextTest(text: String) {
        if (busy) {
            overlay.showStatus("Ocupado; espera")
            return
        }
        if (!Prefs.aiEnabled(this) || !SecureStore.hasKey(this)) {
            overlay.showStatus("Activa la IA y guarda una clave")
            return
        }
        val clean = text.trim()
        if (clean.isEmpty()) {
            overlay.showStatus("Texto vacío")
            return
        }
        busy = true
        overlay.setState(BubbleView.State.TRANSCRIBING)
        overlay.showStatus("Probando corrección…", 20_000)
        worker.execute {
            val result = ai.enhance(clean, Prefs.language(this))
            SpikeLog.log(
                "AI TEXT TEST ok=${result.ok} ms=${result.ms} in=${clean.length} " +
                    "out=${result.text.length} error=${result.error ?: "-"}",
            )
            if (result.ok) SpikeLog.log("AI TEXT OUT: \"${result.text}\"")
            main.post {
                busy = false
                overlay.setState(if (result.ok) BubbleView.State.IDLE else BubbleView.State.ERROR)
                overlay.showStatus(
                    if (result.ok) "Corrección de prueba lista (mira el log)" else "IA: ${result.error ?: "fallo"}",
                    6_000,
                )
                overlay.refreshLog()
                updateOverlayVisibility()
            }
        }
    }

    /** Selecciona texto de prueba en el campo enfocado (solo debug). */
    fun selectTestText(find: String) {
        val ok = SelectionEditor(this).select(find)
        overlay.showStatus(if (ok) "Texto de prueba seleccionado" else "No se encontró \"$find\"")
        overlay.refreshLog()
        refreshSelectionCue()
    }

    /** Prueba la edicion de seleccion sin microfono (solo debug). */
    fun runSelectionEditTest(instruction: String, delayMs: Long = 0) {
        if (busy) {
            overlay.showStatus("Ocupado; espera a que termine")
            return
        }
        val selection = SelectionEditor(this).current()
        if (selection == null) {
            overlay.showStatus("Selecciona texto en un campo editable antes de editar")
            return
        }
        if (selection.text.length > SelectionEditor.MAX_SELECTION_CHARS) {
            overlay.showStatus("Selección demasiado larga para editar")
            return
        }
        if (!Prefs.aiEnabled(this) || !SecureStore.hasKey(this)) {
            overlay.showStatus("La edición con IA está desactivada o no hay clave")
            return
        }
        busy = true
        overlay.setState(BubbleView.State.AI)
        SpikeLog.log(
            "TEST edición: selección ${selection.text.length} chars, instrucción ${instruction.length} chars" +
                if (delayMs > 0) ", retraso ${delayMs}ms" else "",
        )
        val started = SystemClock.elapsedRealtime()
        val run = Runnable { worker.execute { processSelectionEdit(selection, instruction, started) } }
        if (delayMs > 0) main.postDelayed(run, delayMs) else run.run()
    }

    /** Demo desde la app: selecciona [find] y aplica una instruccion fija. */
    fun runSelectionEditDemo(find: String, instruction: String) {
        main.post {
            selectTestText(find)
            main.postDelayed({ runSelectionEditTest(instruction) }, 300)
        }
    }

    /** Limpia el campo enfocado; solo para pruebas debug. */
    fun clearFocusedField() {
        if (busy) {
            overlay.showStatus("Ocupado; espera")
            return
        }
        busy = true
        worker.execute {
            val ok = TextInserter(this).clearFocusedText()
            main.post {
                busy = false
                overlay.showStatus(if (ok) "Campo limpiado" else "No hay campo editable")
                overlay.refreshLog()
            }
        }
    }

    /** Inserta un texto fijo usando exactamente el mismo camino que el dictado. */
    fun insertTestText(text: String) {
        if (busy) {
            overlay.showStatus("Ocupado; espera a que termine")
            return
        }
        busy = true
        overlay.setState(BubbleView.State.TRANSCRIBING)
        overlay.showStatus("Insertando texto de prueba…")
        SpikeLog.log("TEST inserción solicitada (${text.length} caracteres)")
        worker.execute {
            val result = TextInserter(this).insert(text)
            SpikeLog.log("TEST inserción: ${result.describe()}")
            main.post {
                busy = false
                overlay.setState(if (result.ok) BubbleView.State.IDLE else BubbleView.State.ERROR)
                overlay.showStatus(if (result.ok) "Inserción de prueba OK (${result.method?.name})" else result.message, 6_000)
                overlay.refreshLog()
                updateOverlayVisibility()
            }
        }
    }

    /**
     * Prueba end-to-end sin micrófono: usa 6 s del WAV de assets como si fueran audio dictado,
     * transcribe y pasa por el mismo TextInserter. Solo para el spike.
     */
    fun runSimulatedDictation() {
        if (busy) {
            overlay.showStatus("Ocupado; espera a que termine")
            return
        }
        busy = true
        overlay.setState(BubbleView.State.TRANSCRIBING)
        overlay.showStatus("Dictado simulado (WAV)…", 10_000)
        val started = SystemClock.elapsedRealtime()
        SpikeLog.log("SIM inicio: WAV de assets como audio dictado")
        worker.execute {
            try {
                val wav = WavIo.read(assets.open("test_wavs/0.wav"))
                val wanted = minOf(wav.samples.size, 6 * VoiceRecorder.SAMPLE_RATE)
                val segment = wav.samples.copyOf(wanted)
                val outcome = asr.transcribe(segment, "en")
                if (!outcome.ok || outcome.text.isBlank()) {
                    throw IllegalStateException(outcome.error ?: "ASR sin texto")
                }
                var textToInsert = outcome.text
                var aiMs = 0L
                var aiOk = false
                if (Prefs.aiEnabled(this) && SecureStore.hasKey(this)) {
                    overlay.setState(BubbleView.State.AI)
                    val aiResult = ai.enhance(outcome.text, "en")
                    aiMs = aiResult.ms
                    if (aiResult.ok && aiResult.text.isNotBlank()) {
                        textToInsert = aiResult.text
                        aiOk = true
                        SpikeLog.log(
                            "SIM IA OK: ${outcome.text.length} -> ${aiResult.text.length} chars en ${aiMs}ms " +
                                "(${Prefs.aiModel(this)})",
                        )
                    } else {
                        SpikeLog.log("SIM IA fallback: ${aiResult.error ?: "vacío"}")
                    }
                }
                val insertion = TextInserter(this).insert(textToInsert)
                val total = SystemClock.elapsedRealtime() - started
                SpikeLog.log(
                    "SIM ASR ${outcome.asrMs} ms (lang=en, wav) ai=${aiMs}ms aiOk=$aiOk total=$total ms: " +
                        "\"${textToInsert}\"",
                )
                SpikeLog.log("SIM INSERCIÓN: ${insertion.describe()}")
                main.post {
                    busy = false
                    overlay.setState(if (insertion.ok) BubbleView.State.IDLE else BubbleView.State.ERROR)
                    overlay.showStatus(
                        if (insertion.ok) "Dictado simulado OK (${insertion.method?.name})" else insertion.message,
                        6_000,
                    )
                    overlay.refreshLog()
                    updateOverlayVisibility()
                }
            } catch (t: Throwable) {
                SpikeLog.log("ERROR dictado simulado: ${t.javaClass.simpleName}: ${t.message}")
                main.post {
                    busy = false
                    overlay.setState(BubbleView.State.ERROR)
                    overlay.showStatus("Dictado simulado falló: ${t.message}")
                    overlay.refreshLog()
                }
            }
        }
    }

    /** Benchmark offline con WAV en assets: 5, 10 y 20 s de audio. */
    fun runBenchmark() {
        if (busy) {
            overlay.showStatus("Ocupado; espera a que termine")
            return
        }
        busy = true
        overlay.setState(BubbleView.State.TRANSCRIBING)
        overlay.showStatus("Benchmark ASR 5/10/20 s…", 15_000)
        SpikeLog.log("BENCH inicio (${SherpaAsr.MODEL_LABEL}, ${DeviceInfo.summary(this)})")
        worker.execute {
            try {
                val wav = WavIo.read(assets.open("test_wavs/0.wav"))
                SpikeLog.log("BENCH wav ${wav.sampleRate} Hz, ${wav.samples.size} muestras")
                if (wav.sampleRate != VoiceRecorder.SAMPLE_RATE || wav.samples.isEmpty()) {
                    throw IllegalStateException("WAV de benchmark inválido")
                }
                val language = Prefs.language(this)
                for (seconds in intArrayOf(5, 10, 20)) {
                    val wanted = seconds * VoiceRecorder.SAMPLE_RATE
                    val segment = ShortArray(wanted) { wav.samples[it % wav.samples.size] }
                    // El WAV de assets es en ingles: forzamos "en" para poder comparar el texto.
                    val outcome = asr.transcribe(segment, "en")
                    SpikeLog.log(
                        "BENCH dur=${seconds}s asr=${outcome.asrMs}ms load=${outcome.loadMs}ms " +
                            "rss=${outcome.rssMb}MB lang=en(wav) text=\"${outcome.text.take(90)}\"",
                    )
                    main.post { overlay.refreshLog() }
                }
                asr.ensureLoaded(language)
                main.post {
                    busy = false
                    overlay.setState(BubbleView.State.OK)
                    overlay.showStatus("Benchmark terminado; mira el log", 6_000)
                    overlay.refreshLog()
                }
            } catch (t: Throwable) {
                SpikeLog.log("ERROR benchmark: ${t.javaClass.simpleName}: ${t.message}")
                main.post {
                    busy = false
                    overlay.setState(BubbleView.State.ERROR)
                    overlay.showStatus("Benchmark falló: ${t.message}")
                    overlay.refreshLog()
                }
            }
        }
    }

    // ------------------------------------------------------------ foreground mic

    private fun startMicForeground() {
        runCatching {
            val intent = Intent(this, MicForegroundService::class.java)
                .putExtra(MicForegroundService.EXTRA_RECORDING, true)
            startForegroundService(intent)
            SpikeLog.log("FGS de micrófono solicitado")
        }.onFailure {
            SpikeLog.log("ERROR startForegroundService: ${it.javaClass.simpleName}: ${it.message}")
        }
    }

    private fun stopMicForeground() {
        runCatching { stopService(Intent(this, MicForegroundService::class.java)) }
        SpikeLog.log("FGS de micrófono detenido")
    }

    companion object {
        @Volatile
        var instance: VoiceFlowAccessibilityService? = null
            private set
    }
}
