package com.voiceflow.spike

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Aviso que aparece si el servicio de accesibilidad esta apagado al arrancar el telefono o
 * tras actualizar la app. Android no permite reactivarlo desde codigo, pero un toque en la
 * notificacion abre los ajustes de accesibilidad.
 */
object AccessibilityReminder {
    private const val CHANNEL_ID = "voiceflow_accessibility"
    private const val NOTIFICATION_ID = 1002

    fun notifyIfDisabled(context: Context) {
        if (isAccessibilityEnabled(context)) {
            cancel(context)
            return
        }

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            SpikeLog.log("Aviso de accesibilidad omitido: sin permiso de notificaciones")
            return
        }

        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        createChannel(manager, context)
        val pending = PendingIntent.getActivity(
            context,
            0,
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle(context.getString(R.string.notif_accessibility_title))
            .setContentText(context.getString(R.string.notif_accessibility_text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
            .onFailure {
                SpikeLog.log("ERROR aviso accesibilidad: ${it.javaClass.simpleName}: ${it.message}")
            }
        SpikeLog.log("Aviso mostrado: servicio de accesibilidad desactivado")
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }

    private fun createChannel(manager: NotificationManager, context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notif_channel_accessibility),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.notif_channel_accessibility_desc)
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }
}
