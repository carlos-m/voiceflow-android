package com.voiceflow.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AsrChunkerTest {

    @Test
    fun shortAudioUsesOneChunk() {
        val chunks = AsrChunker.buildChunks(ShortArray(100), sampleRate = 100, chunkSeconds = 2)
        assertEquals(1, chunks.size)
        assertEquals(0, chunks[0].start)
        assertEquals(100, chunks[0].end)
    }

    @Test
    fun longAudioIsSplitWithOverlapAndCoversEverything() {
        val samples = ShortArray(500) { 16384 }
        val chunks = AsrChunker.buildChunks(
            samples,
            sampleRate = 100,
            chunkSeconds = 2,
            overlapSeconds = 1,
            minChunkSeconds = 1,
        )
        assertTrue(chunks.size >= 4)
        assertEquals(0, chunks.first().start)
        assertEquals(500, chunks.last().end)
        for (i in 1 until chunks.size) {
            assertTrue(chunks[i].start < chunks[i - 1].end)
        }
        for (chunk in chunks) {
            assertTrue(chunk.end - chunk.start <= 200)
        }
    }

    @Test
    fun mergesOverlappingWords() {
        assertEquals(
            "hola mundo estamos",
            AsrChunker.mergeOverlap("hola mundo", "mundo estamos"),
        )
    }

    @Test
    fun mergeIgnoresCaseAndPunctuation() {
        assertEquals(
            "Hola, mundo. estamos",
            AsrChunker.mergeOverlap("Hola, mundo.", "mundo estamos"),
        )
    }

    @Test
    fun mergeKeepsBothTextsWhenThereIsNoOverlap() {
        assertEquals("hola adios", AsrChunker.mergeOverlap("hola", "adios"))
    }

    @Test
    fun mergePartsChainsAllChunks() {
        assertEquals(
            "hola mundo estamos bien",
            AsrChunker.mergeParts(listOf("hola mundo", "mundo estamos", "estamos bien")),
        )
    }

    @Test
    fun emptyPartsProduceEmptyText() {
        assertEquals("", AsrChunker.mergeParts(emptyList()))
        assertEquals("", AsrChunker.mergeParts(listOf("", "   ")))
    }
}
