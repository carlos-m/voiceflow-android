package com.voiceflow.spike

/**
 * Limpia la respuesta del modelo antes de insertarla.
 *
 * Algunos modelos devuelven el texto original y la correccion juntos, o repiten las etiquetas
 * del prompt (`<transcript>`, `<selection>`, etc.). Esta clase es pura para poder probarla sin
 * Android ni red.
 */
object TextSanitizer {

    private val tagRegex = Regex(
        "</?(?:transcript|transcription|selection|instruction|corrected|corrected_text|edited|edited_text|output|output_text|result|resultado|text|response|respuesta|answer|prompt|source|original|message|correction|translation|rewrite|final|final_text|transcribed_text)>",
        RegexOption.IGNORE_CASE,
    )

    private val labelRegex = Regex(
        "^(?:original|transcript|transcripción|transcripcion|texto original|selected text|corrected|corregido|edited|editado|output|resultado|respuesta|response)\\s*:\\s*",
        RegexOption.IGNORE_CASE,
    )

    private val preambleRegex = Regex(
        "^(?:here is|aquí está|aqui esta|this is)[^\\n:]{0,60}:\\s*",
        RegexOption.IGNORE_CASE,
    )

    private val separatorRegex = Regex("^[-_=*—–]{2,}$")

    fun clean(raw: String, original: String): String {
        var text = raw.trim()
        // Vallas Markdown con una etiqueta de idioma opcional.
        if (text.startsWith("```") && text.endsWith("```") && text.length > 6) {
            text = text.removePrefix("```").removeSuffix("```").trim()
            val newline = text.indexOf('\n')
            if (newline in 1..20) {
                val firstLine = text.substring(0, newline).trim()
                if (firstLine.matches(Regex("[A-Za-z0-9_+-]+"))) {
                    text = text.substring(newline + 1).trim()
                }
            }
        }

        val hadTags = tagRegex.containsMatchIn(text)
        text = text.replace(tagRegex, "\n")
        text = text.replace("\r\n", "\n").replace('\r', '\n')
        text = text.lines().joinToString("\n") { it.replace(labelRegex, "").trimEnd() }.trim()
        text = text.replace(preambleRegex, "").trim()

        val lines = text.lines().toMutableList()
        lines.removeAll { it.trim().matches(separatorRegex) }
        while (lines.isNotEmpty() && lines.first().isBlank()) lines.removeAt(0)
        while (lines.isNotEmpty() && lines.last().isBlank()) lines.removeAt(lines.lastIndex)
        text = lines.joinToString("\n").trim()

        val source = original.trim()
        if (source.isEmpty() || text == source) return text

        val sourceLines = source.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (sourceLines.isEmpty()) return text
        val textLines = text.lines()
        var matchStart = -1
        var matchEnd = -1
        for (i in textLines.indices) {
            if (textLines[i].trim() != sourceLines.first()) continue
            var k = 0
            var j = i
            while (j < textLines.size && k < sourceLines.size) {
                val line = textLines[j].trim()
                if (line.isEmpty()) {
                    j++
                    continue
                }
                if (line != sourceLines[k]) break
                k++
                j++
            }
            if (k == sourceLines.size) {
                matchStart = i
                matchEnd = j
                break
            }
        }
        if (matchStart >= 0) {
            val before = textLines.subList(0, matchStart).joinToString("\n").trim()
            val after = textLines.subList(matchEnd, textLines.size).joinToString("\n").trim()
            val rest = listOf(before, after).filter { it.isNotBlank() }.joinToString("\n").trim()
            if (rest.isNotBlank()) text = rest
        } else if (hadTags && text.startsWith(source)) {
            val rest = text.substring(source.length).trim().trimStart('-', '—', '–', ':', '\n', ' ')
            if (rest.isNotBlank()) text = rest
        }
        return text.trim()
    }
}
