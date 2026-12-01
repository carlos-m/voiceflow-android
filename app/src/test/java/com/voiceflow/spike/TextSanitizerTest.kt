package com.voiceflow.spike

import org.junit.Assert.assertEquals
import org.junit.Test

class TextSanitizerTest {

    @Test
    fun removesTranscriptTagsAndOriginalEcho() {
        val clean = TextSanitizer.clean(
            "<transcript>hola mundo</transcript>hola, mundo.",
            "hola mundo",
        )
        assertEquals("hola, mundo.", clean)
    }

    @Test
    fun removesOriginalBlockSeparatedByDashes() {
        val clean = TextSanitizer.clean(
            "hola mundo\n---\nhola, mundo.",
            "hola mundo",
        )
        assertEquals("hola, mundo.", clean)
    }

    @Test
    fun removesOriginalAndCorrectedLabels() {
        val clean = TextSanitizer.clean(
            "Original: hola mundo\nCorregido: hola, mundo.",
            "hola mundo",
        )
        assertEquals("hola, mundo.", clean)
    }

    @Test
    fun keepsTextWhenTheModelReturnsTheOriginalOnly() {
        assertEquals("hola mundo", TextSanitizer.clean("hola mundo", "hola mundo"))
    }

    @Test
    fun doesNotRemoveOriginalWhenItIsOnlyAPrefixOfTheCorrection() {
        val clean = TextSanitizer.clean("Hola mundo, ¿qué tal?", "Hola mundo")
        assertEquals("Hola mundo, ¿qué tal?", clean)
    }

    @Test
    fun removesSelectionTagsAndOriginalEcho() {
        val clean = TextSanitizer.clean(
            "<selection>hola</selection>Hola.",
            "hola",
        )
        assertEquals("Hola.", clean)
    }

    @Test
    fun removesMarkdownFence() {
        val clean = TextSanitizer.clean(
            "```text\nhola, mundo.\n```",
            "hola mundo",
        )
        assertEquals("hola, mundo.", clean)
    }

    @Test
    fun removesEnglishPreamble() {
        val clean = TextSanitizer.clean(
            "Here is the corrected text:\nHello.",
            "hello",
        )
        assertEquals("Hello.", clean)
    }

    @Test
    fun removesSpanishPreamble() {
        val clean = TextSanitizer.clean(
            "Aquí está el texto corregido:\nHola.",
            "hola",
        )
        assertEquals("Hola.", clean)
    }

    @Test
    fun removesTaggedMultilineOriginal() {
        val original = "line one\nline two"
        val clean = TextSanitizer.clean(
            "<transcript>line one\nline two</transcript>\nLine one, line two.",
            original,
        )
        assertEquals("Line one, line two.", clean)
    }

    @Test
    fun removesRepeatedIdenticalBlock() {
        val clean = TextSanitizer.clean(
            "hola mundo\nhola mundo",
            "hola mundo",
        )
        assertEquals("hola mundo", clean)
    }

    @Test
    fun removesMessageWrapperTag() {
        val clean = TextSanitizer.clean(
            "<message>hola mundo</message>Hola, mundo.",
            "hola mundo",
        )
        assertEquals("Hola, mundo.", clean)
    }

    @Test
    fun keepsCorrectedTextFromWrapperTag() {
        val clean = TextSanitizer.clean(
            "<corrected_text>Hola, mundo.</corrected_text>",
            "hola mundo",
        )
        assertEquals("Hola, mundo.", clean)
    }
}
