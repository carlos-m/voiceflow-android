package com.voiceflow.spike

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Trocea audio largo en ventanas compatibles con Whisper (30 s) y une las transcripciones
 * eliminando las palabras repetidas por el solape. Es puro para poder probarlo sin Android.
 */
object AsrChunker {

    data class Chunk(val start: Int, val end: Int)

    private const val QUIET_SEARCH_SECONDS = 2
    private const val QUIET_THRESHOLD = 0.008
    private const val MAX_OVERLAP_WORDS = 20

    fun buildChunks(
        samples: ShortArray,
        sampleRate: Int,
        chunkSeconds: Int = 25,
        overlapSeconds: Int = 1,
        minChunkSeconds: Int = 10,
    ): List<Chunk> {
        if (samples.isEmpty() || sampleRate <= 0) return emptyList()
        val chunkSamples = sampleRate * chunkSeconds
        val overlapSamples = sampleRate * overlapSeconds
        val minChunkSamples = sampleRate * minChunkSeconds
        if (samples.size <= chunkSamples) return listOf(Chunk(0, samples.size))

        val chunks = ArrayList<Chunk>()
        var start = 0
        while (start < samples.size) {
            var end = min(start + chunkSamples, samples.size)
            if (end < samples.size) {
                val minEnd = min(samples.size, start + minChunkSamples)
                end = quietBoundary(samples, end, minEnd, sampleRate)
            }
            if (end <= start) end = min(start + chunkSamples, samples.size)
            chunks.add(Chunk(start, end))
            if (end >= samples.size) break
            start = max(start + 1, end - overlapSamples)
        }
        return chunks
    }

    /**
     * Corte para transcripcion incremental: busca un silencio cerca de [preferredEnd] sin bajar
     * de [minEnd]. Se usa mientras se graba para cerrar un trozo sin cortar una palabra.
     * Devuelve [preferredEnd] (acotado al audio) si no encuentra silencio.
     */
    fun quietCut(
        samples: ShortArray,
        preferredEnd: Int,
        minEnd: Int,
        sampleRate: Int,
    ): Int {
        if (samples.isEmpty() || sampleRate <= 0) return 0
        val end = min(max(preferredEnd, 0), samples.size)
        val floor = min(max(minEnd, 0), end)
        if (end <= floor) return end
        return quietBoundary(samples, end, floor, sampleRate)
    }

    /**
     * Busca el ultimo hueco de silencio en los 2 s anteriores al corte preferido. Si no hay,
     * corta en el punto fijo; el solape evita perder palabras.
     */
    private fun quietBoundary(
        samples: ShortArray,
        preferredEnd: Int,
        minEnd: Int,
        sampleRate: Int,
    ): Int {
        val frame = max(1, sampleRate / 33) // ~30 ms
        val searchStart = max(minEnd, preferredEnd - sampleRate * QUIET_SEARCH_SECONDS)
        var best = -1
        var i = preferredEnd - frame
        while (i >= searchStart && i >= 0) {
            val stop = min(i + frame, samples.size)
            var sum = 0.0
            for (j in i until stop) {
                val v = samples[j] / 32768.0
                sum += v * v
            }
            val rms = sqrt(sum / (stop - i))
            if (rms < QUIET_THRESHOLD) {
                best = i + (stop - i) / 2
                break
            }
            i -= frame
        }
        return if (best > minEnd) best else preferredEnd
    }

    fun mergeParts(parts: List<String>): String {
        var out = ""
        for (part in parts) {
            val clean = part.trim()
            if (clean.isEmpty()) continue
            out = if (out.isEmpty()) clean else mergeOverlap(out, clean)
        }
        return out.trim()
    }

    /** Une dos transcripciones eliminando las palabras repetidas por el solape. */
    fun mergeOverlap(left: String, right: String): String {
        val a = left.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val b = right.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (a.isEmpty()) return b.joinToString(" ")
        if (b.isEmpty()) return a.joinToString(" ")
        val max = minOf(a.size, b.size, MAX_OVERLAP_WORDS)
        for (k in max downTo 1) {
            val sa = normalizeForCompare(a.takeLast(k).joinToString(" "))
            val sb = normalizeForCompare(b.take(k).joinToString(" "))
            if (sa.isNotEmpty() && sa == sb) {
                return (a + b.drop(k)).joinToString(" ")
            }
        }
        return (a + b).joinToString(" ")
    }

    private fun normalizeForCompare(value: String): String {
        return value.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")
    }
}
