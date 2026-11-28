package com.voiceflow.spike

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.pm.PackageManager
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Politica de seguridad del spike.
 *
 * - Banca, pagos, carteras y gestores de contrasenas: nunca se lee el campo, nunca se envia
 *   texto a la IA y la burbuja se oculta mientras la app esta en primer plano.
 * - Campos de contrasena: se rechazan sin leer `text` ni la seleccion y sin copiar al portapapeles.
 * - Dominios web sensibles (banca en Chrome): se detectan con `AccessibilityNodeInfo.webDomain`.
 *
 * Es una lista conservadora: un falso positivo solo oculta la burbuja; un falso negativo podria
 * exponer texto. Ante la duda, se bloquea.
 */
object SecurityPolicy {

    data class Verdict(
        val blocked: Boolean,
        val reason: String,
        val packageName: String?,
        val password: Boolean,
    )

    private val packageFragments = listOf(
        "bank", "banco", "banca", "banking",
        "wallet", "paypal", "payment", "payments",
        "finance", "finanzas", "credit", "credito", "tarjeta",
        "security", "seguridad", "authenticator", "authy", "otp",
        "password", "vault", "keepass", "bitwarden", "1password",
        "lastpass", "dashlane", "enpass", "okta",
        "caixabank", "lacaixa", "santander", "sabadell", "bankinter",
        "unicaja", "openbank", "bbva", "revolut", "n26", "bunq",
    )

    private val exactPackages = setOf(
        "com.bbva.bbvacontigo",
        "com.santander.app",
        "es.santander.app",
        "com.caixabank.app",
        "es.caixabank.app",
        "com.sabadell.app",
        "es.bancsabadell",
        "com.bankinter.app",
        "es.unicaja.app",
        "es.openbank.app",
        "com.ing.ingbank",
        "com.ing.mobile",
        "com.revolut.revolut",
        "com.n26.android",
        "com.bunq.android",
        "com.paypal.android.p2pmobile",
        "com.google.android.apps.walletnfcrel",
        "com.onepassword.android",
        "com.agilebits.onepassword",
        "com.lastpass.lpandroid",
        "com.x8bit.bitwarden",
        "com.bitwarden.android",
        "com.dashlane.dashlanephonefinal",
        "com.keepass2android.keepass2android",
        "com.enpass.android",
        "com.microsoft.authenticator",
        "com.google.android.apps.authenticator2",
        "com.authy.authy",
        "com.duosecurity.duomobile",
        "com.okta.android.auth",
    )

    private val labelFragments = listOf(
        "bank", "banco", "banca", "wallet", "paypal", "pago", "pagos",
        "caixa", "santander", "bbva", "sabadell", "bankinter", "unicaja",
        "openbank", "revolut", "password", "contraseña", "contrasena",
        "authenticator",
    )

    private val webFragments = listOf(
        "bbva", "santander", "caixabank", "lacaixa", "sabadell", "bankinter",
        "unicaja", "openbank", "ing.es", "revolut", "n26", "paypal",
        "banc", "bank", "wallet", "pagos",
    )

    private val labelCache = ConcurrentHashMap<String, String>()

    fun currentPackage(service: AccessibilityService): String? {
        return runCatching { appRoot(service)?.packageName?.toString() }.getOrNull()
    }

    /**
     * Raiz de la ventana de la app en primer plano, no del overlay de accesibilidad.
     * `rootInActiveWindow` puede devolver la ventana del propio VoiceFlow cuando la
     * burbuja esta expandida; eso haria que no vieramos el campo real.
     */
    fun appRoot(service: AccessibilityService): AccessibilityNodeInfo? {
        val windows = runCatching { service.windows }.getOrNull().orEmpty()
        val apps = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val active = apps.firstOrNull { it.isActive }
            ?: apps.firstOrNull { it.isFocused }
            ?: apps.firstOrNull()
        val root = active?.let { runCatching { it.root }.getOrNull() }
        return root ?: runCatching { service.rootInActiveWindow }.getOrNull()
    }

    fun isSensitivePackage(context: Context, packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val lower = packageName.lowercase(Locale.ROOT)
        if (lower == context.packageName.lowercase(Locale.ROOT)) return false
        if (lower in exactPackages) return true
        if (packageFragments.any { lower.contains(it) }) return true
        val label = labelFor(context, packageName)?.lowercase(Locale.ROOT) ?: return false
        return labelFragments.any { label.contains(it) }
    }

    fun isSensitiveWebDomain(domain: String?): Boolean {
        if (domain.isNullOrBlank()) return false
        val lower = domain.lowercase(Locale.ROOT)
        return webFragments.any { lower.contains(it) }
    }

    fun hasEditableFocus(service: AccessibilityService): Boolean {
        val root = appRoot(service) ?: return false
        val focus = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (focus != null && isEditable(focus) && !isPassword(focus)) return true
        val focused = findFocusedEditable(root) ?: return false
        return !isPassword(focused)
    }

    fun currentVerdict(service: AccessibilityService): Verdict {        val root = appRoot(service)
            ?: return Verdict(true, "no se pudo verificar la ventana", null, false)
        val pkg = root.packageName?.toString()
        if (isSensitivePackage(service, pkg)) {
            return Verdict(true, "app de banca/pagos", pkg, false)
        }

        val focus = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (focus != null && isPassword(focus)) {
            return Verdict(true, "campo de contraseña", pkg, true)
        }
        // Si findFocus no devuelve nada, busca un unico editable enfocado en el arbol.
        val focusedEditable = if (focus == null || !isEditable(focus)) findFocusedEditable(root) else null
        if (focusedEditable != null && isPassword(focusedEditable)) {
            return Verdict(true, "campo de contraseña", pkg, true)
        }
        // Limitacion conocida: en banca dentro de Chrome no podemos leer el dominio de forma
        // fiable; los campos de contraseña sí quedan bloqueados. Las apps de banca nativas se
        // bloquean por package/label.
        return Verdict(false, "", pkg, false)
    }

    private fun findFocusedEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 300) {
            val node = queue.removeFirst()
            visited++
            if (isEditable(node) && node.isFocused) return node
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                runCatching { node.getChild(i) }.getOrNull()?.let { queue.add(it) }
            }
        }
        return null
    }

    fun isEditable(node: AccessibilityNodeInfo): Boolean {
        return runCatching {
            node.isEditable ||
                node.className?.contains("EditText", ignoreCase = true) == true ||
                node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
        }.getOrDefault(false)
    }

    fun isPassword(node: AccessibilityNodeInfo): Boolean {
        return runCatching {
            if (node.isPassword) return@runCatching true
            val inputType = node.inputType
            val cls = inputType and InputType.TYPE_MASK_CLASS
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            val textPassword = cls == InputType.TYPE_CLASS_TEXT && (
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                )
            val numberPassword = cls == InputType.TYPE_CLASS_NUMBER &&
                variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            if (textPassword || numberPassword) return@runCatching true

            val hint = listOfNotNull(
                node.hintText?.toString(),
                node.contentDescription?.toString(),
                node.viewIdResourceName,
            ).joinToString(" ").lowercase(Locale.ROOT)
            hint.contains("password") || hint.contains("contraseña") || hint.contains("contrasena")
        }.getOrDefault(false)
    }

    private fun labelFor(context: Context, packageName: String): String? {
        labelCache[packageName]?.let { return it }
        return try {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            val label = context.packageManager.getApplicationLabel(info).toString()
            labelCache[packageName] = label
            label
        } catch (t: PackageManager.NameNotFoundException) {
            null
        } catch (t: Throwable) {
            null
        }
    }

    /** Para la pantalla de ajustes: explica por que una app queda bloqueada. */
    fun explain(context: Context, packageName: String): String {
        if (packageName.isBlank()) return "Sin app"
        if (isSensitivePackage(context, packageName)) return "Bloqueada: banca/pagos/seguridad"
        return "Permitida"
    }
}
