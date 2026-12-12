package com.voiceflow.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class StreamingTranscriberTest {

    private fun marker(value: Short) = ShortArray(1) { value }

    private fun transcriberFor(vararg texts: String): StreamingTranscriber {
        return StreamingTranscriber(decode = { samples ->
            texts.getOrNull(samples[0].toInt())
        })
    }

    @Test
    fun mergesLiveChunksAndTailInOrder() {
        // 0 -> "hola mundo", 1 -> "mundo estamos", 2 (tail) -> "estamos bien"
        val transcriber = transcriberFor("hola mundo", "mundo estamos", "estamos bien")

        transcriber.submit(marker(0))
        transcriber.submit(marker(1))
        val result = transcriber.finish(marker(2))

        assertEquals("hola mundo estamos bien", result.text)
        assertEquals(3, result.chunks)
        assertEquals(3, result.textChunks)
        assertEquals(0, result.failed)
    }

    @Test
    fun chunkOrderIsPreservedEvenIfDecodingIsSlow() {
        val seen = Collections.synchronizedList(ArrayList<Int>())
        val transcriber = StreamingTranscriber(decode = { samples ->
            val id = samples[0].toInt()
            if (id == 0) Thread.sleep(25)
            seen.add(id)
            "palabra$id"
        })

        transcriber.submit(marker(0))
        transcriber.submit(marker(1))
        val result = transcriber.finish(marker(2))

        assertEquals(listOf(0, 1, 2), seen)
        assertEquals("palabra0 palabra1 palabra2", result.text)
    }

    @Test
    fun blankChunksAreIgnoredButCounted() {
        val transcriber = StreamingTranscriber(decode = { samples ->
            if (samples[0].toInt() == 0) "" else "texto"
        })

        transcriber.submit(marker(0))
        val result = transcriber.finish(marker(1))

        assertEquals("texto", result.text)
        assertEquals(2, result.chunks)
        assertEquals(1, result.textChunks)
        assertEquals(1, result.failed)
    }

    @Test
    fun withoutChunksFinishReturnsEmptyText() {
        val transcriber = transcriberFor()

        val result = transcriber.finish()

        assertEquals("", result.text)
        assertEquals(0, result.chunks)
    }

    @Test
    fun warmUpRunsBeforeChunks() {
        val seen = Collections.synchronizedList(ArrayList<String>())
        val transcriber = StreamingTranscriber(
            decode = {
                seen.add("decode")
                "hola"
            },
            warmUp = {
                Thread.sleep(20)
                seen.add("warmUp")
            },
        )

        transcriber.submit(marker(0))
        val result = transcriber.finish()

        assertEquals(listOf("warmUp", "decode"), seen)
        assertEquals("hola", result.text)
    }

    @Test
    fun ignoringSubmitsAfterFinishOrCancel() {
        val transcriber = transcriberFor("hola")

        val result = transcriber.finish()
        transcriber.submit(marker(0))
        transcriber.cancel()

        assertEquals("", result.text)
        assertTrue(result.textChunks == 0)
    }
}
