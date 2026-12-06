package com.voiceflow.spike

/**
 * Selecciona solo los terminos del vocabulario que probablemente aparecen en el texto.
 *
 * Enviar los 200 terminos en cada peticion degrada la correccion de modelos pequenos como
 * glm-5.3-flash: el modelo se centra en el vocabulario y deja de aplicar autocorrecciones.
 * Aqui se limita a los terminos que coinciden total o parcialmente con una palabra del texto.
 */
object VocabularyFilter {

    const val MAX_TERMS = 30
    const val MAX_CHARS = 400

    private val tokenRegex = Regex("[\\p{L}\\p{N}]+")

    fun relevant(
        text: String,
        vocabulary: List<String>,
        maxTerms: Int = MAX_TERMS,
        maxChars: Int = MAX_CHARS,
    ): List<String> {
        if (text.isBlank() || vocabulary.isEmpty()) return emptyList()
        val tokens = tokenRegex.findAll(text.lowercase())
            .map { it.value }
            .filter { it.length >= 2 }
            .toSet()
        if (tokens.isEmpty()) return emptyList()

        val result = ArrayList<String>()
        var chars = 0
        for (raw in vocabulary) {
            val term = raw.trim()
            if (term.isEmpty()) continue
            val termTokens = tokenRegex.findAll(term.lowercase())
                .map { it.value }
                .filter { it.isNotEmpty() }
                .toList()
            if (termTokens.isEmpty()) continue
            val matches = termTokens.any { tt ->
                tokens.any { word ->
                    word == tt ||
                        (tt.length >= 4 && word.length >= 4 &&
                            (word.startsWith(tt.take(4)) || tt.startsWith(word.take(4))))
                }
            }
            if (!matches) continue
            val added = term.length + if (result.isEmpty()) 0 else 2
            if (result.size >= maxTerms || chars + added > maxChars) break
            result.add(term)
            chars += added
        }
        return result
    }
}
