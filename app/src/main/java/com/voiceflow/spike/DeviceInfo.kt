package com.voiceflow.spike

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug

object DeviceInfo {

    fun summary(context: Context): String {
        val ram = totalRamGb(context)
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "?"
        return "${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} " +
            "(API ${Build.VERSION.SDK_INT}) | SoC ${soc()} | RAM ${ram} GB | $abi"
    }

    fun soc(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL)
                .filter { it.isNotBlank() && it != Build.UNKNOWN }
                .joinToString(" ")
                .ifBlank { Build.HARDWARE }
        } else {
            Build.HARDWARE
        }
    }

    fun totalRamGb(context: Context): String {
        val am = context.getSystemService(ActivityManager::class.java) ?: return "?"
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return String.format(java.util.Locale.US, "%.1f", mi.totalMem / (1024.0 * 1024.0 * 1024.0))
    }

    /** PSS del proceso actual en MiB (incluye memoria nativa). */
    fun pssMb(): Int {
        return try {
            val info = Debug.MemoryInfo()
            Debug.getMemoryInfo(info)
            info.totalPss / 1024
        } catch (t: Throwable) {
            0
        }
    }

    /** RSS real del proceso en MiB leyendo /proc/self/statm. */
    fun rssMb(): Int {
        return try {
            val parts = java.io.File("/proc/self/statm").readText().trim().split(" ")
            val pages = parts[1].toLong()
            val pageSize = android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE).toLong()
            ((pages * pageSize) / (1024L * 1024L)).toInt()
        } catch (t: Throwable) {
            0
        }
    }

    fun appVersion(context: Context): String {
        return try {
            @Suppress("DEPRECATION")
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            "${pi.versionName} (${pi.longVersionCode})"
        } catch (t: Throwable) {
            "?"
        }
    }

    fun isPackageInstalled(context: Context, pkg: String): Boolean {
        return try {
            context.packageManager.getPackageInfo(pkg, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun statusBarHeightDp(context: Context): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) {
            (context.resources.getDimensionPixelSize(id) / context.resources.displayMetrics.density).toInt()
        } else {
            24
        }
    }
}
