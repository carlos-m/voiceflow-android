package com.voiceflow.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VocabularyFilterTest {

    private val vocabulary = listOf("BioCatch", "Scams360", "QBR", "Trust", "Network", "commit")

    @Test
    fun selfCorrectionPhraseDoesNotPullIrrelevantVocabulary() {
        val terms = VocabularyFilter.relevant(
            "¿Oye que tal si nos juntamos el martes? No mejor el viernes",
            vocabulary,
        )
        assertTrue(terms.isEmpty())
    }

    @Test
    fun keepsTermsThatAppearInTheText() {
        val terms = VocabularyFilter.relevant(
            "Ayer hablé con BioCatch sobre el QBR y el commit",
            vocabulary,
        )
        assertEquals(listOf("BioCatch", "QBR", "commit"), terms)
    }

    @Test
    fun matchesAPrefixOfAMisheardTerm() {
        val terms = VocabularyFilter.relevant("Ayer vi BioCatc en la demo", vocabulary)
        assertEquals(listOf("BioCatch"), terms)
    }

    @Test
    fun respectsMaxTerms() {
        val terms = VocabularyFilter.relevant(
            "BioCatch Scams360 QBR Trust Network commit",
            vocabulary,
            maxTerms = 2,
        )
        assertEquals(listOf("BioCatch", "Scams360"), terms)
    }

    @Test
    fun respectsMaxCharacters() {
        val terms = VocabularyFilter.relevant("BioCatch", vocabulary, maxChars = 4)
        assertTrue(terms.isEmpty())
    }

    @Test
    fun emptyTextOrVocabularyProducesNoTerms() {
        assertTrue(VocabularyFilter.relevant("", vocabulary).isEmpty())
        assertTrue(VocabularyFilter.relevant("BioCatch", emptyList()).isEmpty())
    }
}
