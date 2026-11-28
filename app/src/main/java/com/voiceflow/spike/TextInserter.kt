package com.voiceflow.spike

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.text.InputType
import java.util.ArrayDeque
import java.util.Locale

/**
 * Insercion directa sobre el nodo editable enfocado.
 *
 * Orden:
 *  1) ACTION_SET_TEXT + ACTION_SET_SELECTION (sustituye la seleccion si la hay).
 *  2) Portapapeles + ACTION_PASTE.
 *  3) Dejar el texto en el portapapeles y avisar.
 *
 * Los campos de contrasena se rechazan sin leer su contenido.
 */
class TextInserter(private val service: AccessibilityService) {

    enum class Method { SET_TEXT, PASTE }

    data class Result(
        val ok: Boolean,
        val method: Method?,
        val ms: Long,
        val message: String,
        val packageName: String?,
        val fieldClass: String?,
        val replacedSelection: Boolean,
        val copiedToClipboard: Boolean,
        val passwordBlocked: Boolean,
    ) {
        fun describe(): String {
            return "ok=$ok method=${method ?: "-"} ms=$ms pkg=${packageName ?: "-"} " +
                "field=${fieldClass ?: "-"} replacedSelection=$replacedSelection " +
                "copied=$copiedToClipboard passwordBlocked=$passwordBlocked msg=$message"
        }
    }

    private data class Target(
        val node: AccessibilityNodeInfo,
        val packageName: String,
        val className: String,
        val password: Boolean,
        val text: String,
        val selectionStart: Int,
        val selectionEnd: Int,
    )

    private val handler = Handler(Looper.getMainLooper())

    fun insert(
        text: String,
        expectedSelection: String? = null,
        expectedPackage: String? = null,
    ): Result {
        val started = SystemClock.elapsedRealtime()
        val verdict = SecurityPolicy.currentVerdict(service)
        if (verdict.blocked) {
            return Result(
                ok = false,
                method = null,
                ms = SystemClock.elapsedRealtime() - started,
                message = "Modo seguro: ${verdict.reason}",
                packageName = verdict.packageName,
                fieldClass = null,
                replacedSelection = false,
                copiedToClipboard = false,
                passwordBlocked = verdict.password,
            )
        }
        val clean = text.trim()
        if (clean.isEmpty()) {
            return Result(false, null, 0, "Texto vacío", null, null, false, false, false)
        }

        val target = findTarget()
        if (target == null) {
            val copied = copyToClipboard(clean)
            return Result(
                ok = false,
                method = null,
                ms = SystemClock.elapsedRealtime() - started,
                message = if (copied) {
                    "No hay campo editable enfocado; texto copiado al portapapeles"
                } else {
                    "No hay campo editable enfocado y no se pudo copiar"
                },
                packageName = null,
                fieldClass = null,
                replacedSelection = false,
                copiedToClipboard = copied,
                passwordBlocked = false,
            )
        }

        if (target.password) {
            return Result(
                ok = false,
                method = null,
                ms = SystemClock.elapsedRealtime() - started,
                message = "Campo de contraseña: bloqueado por seguridad (no se lee ni se escribe)",
                packageName = target.packageName,
                fieldClass = target.className,
                replacedSelection = false,
                copiedToClipboard = false,
                passwordBlocked = true,
            )
        }

        val start = target.selectionStart.coerceIn(0, target.text.length)
        val end = target.selectionEnd.coerceIn(start, target.text.length)
        val hadSelection = end > start
        SpikeLog.log(
            "Campo enfocado: pkg=${target.packageName} class=${target.className} " +
                "texto=${target.text.length} chars selección=$start..$end (${end - start} chars)",
        )

        if (expectedSelection != null) {
            val currentSelection = if (hadSelection) target.text.substring(start, end) else ""
            val packageMismatch = expectedPackage != null && target.packageName != expectedPackage
            if (packageMismatch || !hadSelection || currentSelection != expectedSelection) {
                val copied = copyToClipboard(clean)
                SpikeLog.log(
                    "EDICIÓN abortada: destino o selección cambiados " +
                        "(esperada ${expectedSelection.length} chars, actual ${currentSelection.length} chars, " +
                        "pkg=${target.packageName})",
                )
                return Result(
                    ok = false,
                    method = null,
                    ms = SystemClock.elapsedRealtime() - started,
                    message = if (copied) {
                        "La selección o la app cambiaron; no se modificó el campo. " +
                            "El texto editado está en el portapapeles"
                    } else {
                        "La selección o la app cambiaron; no se modificó el campo"
                    },
                    packageName = target.packageName,
                    fieldClass = target.className,
                    replacedSelection = false,
                    copiedToClipboard = copied,
                    passwordBlocked = false,
                )
            }
        }

        val mode = Prefs.insertMode(service)
        if (mode == "clipboard") {
            val copied = copyToClipboard(clean)
            return Result(
                ok = false,
                method = null,
                ms = SystemClock.elapsedRealtime() - started,
                message = if (copied) {
                    "Modo de prueba: solo portapapeles (sin insertar en el campo)"
                } else {
                    "Modo portapapeles: no se pudo copiar"
                },
                packageName = target.packageName,
                fieldClass = target.className,
                replacedSelection = hadSelection,
                copiedToClipboard = copied,
                passwordBlocked = false,
            )
        }

        val newText = target.text.substring(0, start) + clean + target.text.substring(end)
        val cursor = start + clean.length

        if (mode != "paste") {
            val setTextOk = runCatching {
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
                }
                target.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }.getOrDefault(false)

            if (setTextOk) {
                runCatching { target.node.refresh() }
                setSelection(target.node, cursor)

                var after = readText(target.node)
                var verified = after != null && (after == newText || after.contains(clean))
                var attempts = 0
                while (!verified && attempts < 6) {
                    Thread.sleep(100)
                    runCatching { target.node.refresh() }
                    after = readText(target.node)
                    verified = after != null && (after == newText || after.contains(clean))
                    attempts++
                }

                val unchanged = after != null && after == target.text
                // En WebViews el texto puede no reflejarse nunca en el nodo. Si el campo estaba
                // vacío, confiamos en el true de ACTION_SET_TEXT para no pegar dos veces.
                val trustEmptyField = target.text.isEmpty() && after == target.text
                if (verified || !unchanged || trustEmptyField) {
                    val verification = when {
                        verified -> "verificado"
                        trustEmptyField -> "aceptado (verificación no disponible)"
                        else -> "cambiado"
                    }
                    return Result(
                        ok = true,
                        method = Method.SET_TEXT,
                        ms = SystemClock.elapsedRealtime() - started,
                        message = "ACTION_SET_TEXT OK ($verification)" + if (hadSelection) {
                            " (selección $start..$end reemplazada, ${end - start} chars)"
                        } else {
                            " (insertado en cursor $start)"
                        },
                        packageName = target.packageName,
                        fieldClass = target.className,
                        replacedSelection = hadSelection,
                        copiedToClipboard = false,
                        passwordBlocked = false,
                    )
                }
                SpikeLog.log("ACTION_SET_TEXT devolvió true pero el campo no cambió; pruebo pegar")
            }
        }

        return pasteFallback(target, clean, hadSelection, started)
    }

    /**
     * Sustituye exactamente la seleccion esperada. Si la seleccion ya no coincide (el usuario
     * movio el cursor, cambio de campo o la app la perdio), no se escribe nada y el resultado
     * se deja en el portapapeles.
     */
    fun replaceSelection(
        expectedSelection: String,
        expectedPackage: String?,
        text: String,
    ): Result {
        return insert(text, expectedSelection = expectedSelection, expectedPackage = expectedPackage)
    }

    private fun pasteFallback(
        target: Target,
        text: String,
        hadSelection: Boolean,
        started: Long,
    ): Result {
        val clipboard = service.getSystemService(ClipboardManager::class.java)
            ?: return Result(
                false, null, SystemClock.elapsedRealtime() - started,
                "Sin servicio de portapapeles", target.packageName, target.className,
                hadSelection, false, false,
            )

        val oldClip = runCatching { clipboard.primaryClip }.getOrNull()
        val placed = runCatching {
            clipboard.setPrimaryClip(ClipData.newPlainText("VoiceFlow", text))
            true
        }.getOrDefault(false)

        if (!placed) {
            return Result(
                false, null, SystemClock.elapsedRealtime() - started,
                "No se pudo escribir en el portapapeles", target.packageName, target.className,
                hadSelection, false, false,
            )
        }

        runCatching { target.node.refresh() }
        runCatching { target.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
        val pasted = runCatching {
            target.node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }.getOrDefault(false)

        if (pasted) {
            restoreClipboardLater(clipboard, oldClip)
            return Result(
                true, Method.PASTE, SystemClock.elapsedRealtime() - started,
                "ACTION_PASTE OK", target.packageName, target.className,
                hadSelection, true, false,
            )
        }

        // Se deja el texto en el portapapeles para que el usuario lo pegue a mano.
        return Result(
            false, null, SystemClock.elapsedRealtime() - started,
            "ACTION_PASTE falló; texto dejado en el portapapeles",
            target.packageName, target.className, hadSelection, true, false,
        )
    }

    private fun setSelection(node: AccessibilityNodeInfo, cursor: Int) {
        runCatching {
            val args = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
            }
            val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
            if (!ok) SpikeLog.log("ACTION_SET_SELECTION no soportado por el campo")
        }.onFailure {
            SpikeLog.log("ACTION_SET_SELECTION falló: ${it.message}")
        }
    }

    private fun restoreClipboardLater(clipboard: ClipboardManager, oldClip: ClipData?) {
        handler.postDelayed({
            runCatching {
                if (oldClip != null) {
                    clipboard.setPrimaryClip(oldClip)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    clipboard.clearPrimaryClip()
                }
            }
        }, 1_500)
    }

    private fun findTarget(): Target? {
        val root = SecurityPolicy.appRoot(service) ?: return null
        val focus = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        val node = when {
            focus != null && isEditable(focus) -> focus
            else -> findFocusedEditable(root)
        } ?: return null

        val pkg = node.packageName?.toString() ?: "?"
        val cls = node.className?.toString() ?: "?"
        if (isPassword(node)) {
            // Importante: no se lee text ni seleccion de un campo de contrasena.
            return Target(node, pkg, cls, true, "", 0, 0)
        }

        val content = readText(node) ?: ""
        val hint = runCatching { node.hintText?.toString() }.getOrNull()
        // Algunos campos (WhatsApp, Chrome) exponen el placeholder como text y no como hint.
        val normalized = content.trim().lowercase(Locale.ROOT)
        val isPlaceholder = (!hint.isNullOrEmpty() && content == hint) ||
            (content.length <= 60 && normalized in PLACEHOLDERS)
        val effectiveText = if (isPlaceholder) "" else content
        var start = runCatching { node.textSelectionStart }.getOrDefault(-1)
        var end = runCatching { node.textSelectionEnd }.getOrDefault(-1)
        if (start < 0) start = effectiveText.length
        if (end < 0) end = effectiveText.length
        start = start.coerceIn(0, effectiveText.length)
        end = end.coerceIn(0, effectiveText.length)
        if (start > end) {
            val tmp = start
            start = end
            end = tmp
        }
        SpikeLog.log(
            "Campo: hint=${hint?.length ?: -1} chars placeholder=$isPlaceholder " +
                "textoOriginal=${content.length} chars",
        )
        return Target(node, pkg, cls, false, effectiveText, start, end)
    }

    /** Limpia el campo enfocado. Solo para pruebas debug. */
    fun clearFocusedText(): Boolean {
        if (SecurityPolicy.currentVerdict(service).blocked) return false
        val target = findTarget() ?: return false
        if (target.password) return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
        }
        val ok = runCatching {
            target.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }.getOrDefault(false)
        runCatching { target.node.refresh() }
        SpikeLog.log("CLEAR campo: pkg=${target.packageName} ok=$ok")
        return ok
    }

    private fun findFocusedEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        val editables = ArrayList<AccessibilityNodeInfo>(2)
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 800) {
            val node = queue.removeFirst()
            visited++
            if (isEditable(node)) {
                if (node.isFocused) return node
                if (editables.size < 4) editables.add(node)
            }
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                runCatching { node.getChild(i) }.getOrNull()?.let { queue.add(it) }
            }
        }
        // Solo si hay un unico editable: evita escribir en el campo equivocado.
        return if (editables.size == 1) editables[0] else null
    }

    private fun isEditable(node: AccessibilityNodeInfo): Boolean {
        return runCatching {
            node.isEditable ||
                node.className?.contains("EditText", ignoreCase = true) == true ||
                node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
        }.getOrDefault(false)
    }

    private fun isPassword(node: AccessibilityNodeInfo): Boolean {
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

            // Red de seguridad para campos que no declaran inputType (WebView, apps raras).
            val hint = listOfNotNull(
                node.hintText?.toString(),
                node.contentDescription?.toString(),
                node.viewIdResourceName,
            ).joinToString(" ").lowercase()
            hint.contains("password") || hint.contains("contraseña") || hint.contains("contrasena")
        }.getOrDefault(false)
    }

    private fun readText(node: AccessibilityNodeInfo): String? {
        return runCatching { node.text?.toString() }.getOrNull()
    }

    private fun copyToClipboard(text: String): Boolean {
        return runCatching {
            val clipboard = service.getSystemService(ClipboardManager::class.java)
                ?: return@runCatching false
            clipboard.setPrimaryClip(ClipData.newPlainText("VoiceFlow", text))
            true
        }.getOrDefault(false)
    }

    companion object {
        /**
         * Placeholders que algunas apps exponen como `text` en vez de `hintText`.
         * WhatsApp: "Message" (en) / "Mensaje" (es). Se comparan en minúsculas.
         */
        private val PLACEHOLDERS = setOf(
            "message", "message…", "message...",
            "type a message", "type a message…", "type a message...",
            "text message", "send message", "reply", "reply…", "reply...",
            "mensaje", "mensaje…", "mensaje...",
            "escribe un mensaje", "escribe un mensaje…", "escribe un mensaje...",
            "enviar mensaje", "responder",
            "search or type url", "search or type web address",
            "search", "search…", "search...",
            "buscar", "buscar…", "buscar...", "buscar en wikipedia",
            "escribe aquí", "escribe aqui", "escribe algo",
            "type something", "start typing", "start writing",
            "note", "nota", "nueva nota",
        )
    }
}
