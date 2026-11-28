package com.voiceflow.spike

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Lectura y sustitucion del texto seleccionado en el campo editable enfocado.
 *
 * Es la version Android de la "edicion por voz" de VoiceFlow Windows: el usuario selecciona
 * texto, dicta una instruccion ("traducir al ingles", "mejorar redaccion"...) y la seleccion se
 * sustituye por el resultado.
 *
 * Seguridad: nunca se lee la seleccion de un campo de contrasena ni en apps de banca/pagos.
 */
class SelectionEditor(private val service: AccessibilityService) {

    data class Selection(
        val text: String,
        val packageName: String,
        val fieldClass: String,
        val start: Int,
        val end: Int,
    )

    /** Seleccion no vacia del campo enfocado, o null si no hay o no es segura. */
    fun current(): Selection? {
        if (SecurityPolicy.currentVerdict(service).blocked) return null
        val node = focusedEditable() ?: return null
        if (SecurityPolicy.isPassword(node)) return null
        var start = runCatching { node.textSelectionStart }.getOrDefault(-1)
        var end = runCatching { node.textSelectionEnd }.getOrDefault(-1)
        if (start < 0 || end < 0) return null
        if (start > end) {
            val tmp = start
            start = end
            end = tmp
        }
        if (end <= start) return null
        val full = runCatching { node.text?.toString() }.getOrNull() ?: return null
        start = start.coerceIn(0, full.length)
        end = end.coerceIn(start, full.length)
        if (end <= start) return null
        val selected = runCatching { full.substring(start, end) }.getOrNull() ?: return null
        if (selected.isBlank()) return null
        return Selection(
            text = selected,
            packageName = node.packageName?.toString() ?: "?",
            fieldClass = node.className?.toString() ?: "?",
            start = start,
            end = end,
        )
    }

    /** Solo para comprobar si el micro debe indicar "modo edicion". */
    fun hasSelection(): Boolean = current() != null

    /** Utilidad de depuracion: selecciona la primera aparicion de [find] en el campo enfocado. */
    fun select(find: String): Boolean {
        if (find.isEmpty()) return false
        if (SecurityPolicy.currentVerdict(service).blocked) return false
        val node = focusedEditable() ?: return false
        if (SecurityPolicy.isPassword(node)) return false
        val full = runCatching { node.text?.toString() }.getOrNull() ?: return false
        val start = full.indexOf(find, ignoreCase = true)
        if (start < 0) return false
        val args = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, start + find.length)
        }
        val ok = runCatching {
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
        }.getOrDefault(false)
        SpikeLog.log(
            "DEBUG selección: '$find' en $start..${start + find.length} ok=$ok " +
                "pkg=${node.packageName}",
        )
        return ok
    }

    private fun focusedEditable(): AccessibilityNodeInfo? {
        val root = SecurityPolicy.appRoot(service) ?: return null
        val focus = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (focus != null && SecurityPolicy.isEditable(focus)) return focus
        return findFocusedEditable(root)
    }

    private fun findFocusedEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 500) {
            val node = queue.removeFirst()
            visited++
            if (SecurityPolicy.isEditable(node) && node.isFocused) return node
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                runCatching { node.getChild(i) }.getOrNull()?.let { queue.add(it) }
            }
        }
        return null
    }

    companion object {
        /** Mismo limite que Windows: una instruccion por seleccion, sin trocear. */
        const val MAX_SELECTION_CHARS = 7_000
    }
}
