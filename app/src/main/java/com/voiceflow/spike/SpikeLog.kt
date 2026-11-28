package com.voiceflow.spike

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Log local del spike: se muestra en la Activity, en el panel de la burbuja y en logcat.
 * No hay telemetria ni envio a red.
 */
object SpikeLog {
    const val TAG = "VoiceFlowSpike"
    private const val MAX_LINES = 300

    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val buffer = ArrayDeque<String>()
    private val _lines = MutableStateFlow<List<String>>(emptyList())

    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    @Synchronized
    fun log(message: String) {
        val line = "${timeFormat.format(Date())}  $message"
        buffer.addLast(line)
        while (buffer.size > MAX_LINES) {
            buffer.removeFirst()
        }
        _lines.value = buffer.toList()
        Log.i(TAG, message)
    }

    @Synchronized
    fun snapshot(): String = buffer.joinToString("\n")

    @Synchronized
    fun clear() {
        buffer.clear()
        _lines.value = emptyList()
    }
}
