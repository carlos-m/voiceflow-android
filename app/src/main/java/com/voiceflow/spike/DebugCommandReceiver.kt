package com.voiceflow.spike

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import java.io.File

/**
 * Solo para builds debug: permite disparar inserción/dictado simulado desde adb mientras
 * otra app (Chrome, Mensajes, etc.) tiene el foco. En release es un no-op.
 *
 * adb shell am broadcast -a com.voiceflow.spike.DEBUG_CMD \
 *   --es cmd insert --es text "hola"
 */
class DebugCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        when (intent.getStringExtra("cmd")) {
            "a11y_notify" -> {
                AccessibilityReminder.notifyIfDisabled(context)
                return
            }
            "a11y_cancel" -> {
                AccessibilityReminder.cancel(context)
                return
            }
        }
        val service = VoiceFlowAccessibilityService.instance ?: return
        when (intent.getStringExtra("cmd")) {
            "insert" -> service.insertTestText(intent.getStringExtra("text") ?: "Texto de prueba VoiceFlow")
            "select" -> service.selectTestText(intent.getStringExtra("find") ?: "murciélago")
            "edit" -> service.runSelectionEditTest(
                intent.getStringExtra("instruction") ?: "traducir al inglés",
                intent.getIntExtra("delay", 0).toLong(),
            )
            "clear" -> service.clearFocusedField()
            "dictate" -> service.runSimulatedDictation()
            "benchmark" -> service.runBenchmark()
            "ai_test" -> service.runAiTest()
            "ai_text" -> service.runAiTextTest(intent.getStringExtra("text") ?: "")
            "ai_on" -> {
                Prefs.setAiEnabled(context, true)
                SpikeLog.log("DEBUG IA activada")
            }
            "ai_off" -> {
                Prefs.setAiEnabled(context, false)
                SpikeLog.log("DEBUG IA desactivada")
            }
            "import_key" -> {
                val fileName = intent.getStringExtra("file") ?: "vf_key.txt"
                val file = File(context.filesDir, fileName)
                if (!file.exists()) {
                    SpikeLog.log("DEBUG import_key: archivo no encontrado")
                    return
                }
                val key = runCatching { file.readText().trim() }.getOrNull().orEmpty()
                val ok = key.isNotBlank() && SecureStore.save(context, key)
                runCatching { file.delete() }
                SpikeLog.log("DEBUG import_key ok=$ok (archivo borrado)")
            }
            else -> SpikeLog.log("DEBUG_CMD desconocido: ${intent.action}")
        }
    }
}
