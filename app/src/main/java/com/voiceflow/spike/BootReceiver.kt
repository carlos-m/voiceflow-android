package com.voiceflow.spike

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Tras reiniciar el telefono o actualizar el APK, comprueba si el servicio de accesibilidad
 * sigue activo. Xiaomi/MIUI puede desactivarlo y la app no puede volver a activarlo sola.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                SpikeLog.log("Comprobando accesibilidad tras ${intent.action}")
                AccessibilityReminder.notifyIfDisabled(context)
            }
        }
    }
}
