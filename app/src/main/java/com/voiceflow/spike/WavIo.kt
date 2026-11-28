package com.voiceflow.spike

import java.io.InputStream
import java.nio.charset.StandardCharsets
import kotlin.math.min

/** Lector minimo de WAV PCM16 para el benchmark offline (sin MediaCodec). */
object WavIo {

    data class WavData(val sampleRate: Int, val samples: ShortArray)

    fun read(input: InputStream): WavData {
        val bytes = input.use { it.readBytes() }
        require(bytes.size >= 44) { "WAV demasiado pequeño" }
        require(text(bytes, 0, 4) == "RIFF" && text(bytes, 8, 4) == "WAVE") { "No es RIFF/WAVE" }

        var offset = 12
        var sampleRate = 16_000
        var channels = 1
        var bits = 16
        var dataOffset = -1
        var dataSize = 0

        while (offset + 8 <= bytes.size) {
            val id = text(bytes, offset, 4)
            val size = le32(bytes, offset + 4).coerceAtLeast(0)
            val body = offset + 8
            when (id) {
                "fmt " -> {
                    if (body + 16 <= bytes.size) {
                        channels = le16(bytes, body + 2)
                        sampleRate = le32(bytes, body + 4)
                        bits = le16(bytes, body + 14)
                    }
                }
                "data" -> {
                    dataOffset = body
                    dataSize = min(size, bytes.size - body)
                }
            }
            offset = body + size + (size and 1)
        }

        require(dataOffset >= 0 && dataSize > 0) { "WAV sin chunk data" }
        require(bits == 16) { "Solo PCM16 (bits=$bits)" }
        require(channels in 1..2) { "Canales no soportados: $channels" }

        val frameBytes = 2 * channels
        val frames = dataSize / frameBytes
        val out = ShortArray(frames)
        for (i in 0 until frames) {
            var acc = 0
            for (c in 0 until channels) {
                acc += le16(bytes, dataOffset + i * frameBytes + c * 2)
            }
            out[i] = (acc / channels).toShort()
        }
        return WavData(sampleRate, out)
    }

    private fun text(bytes: ByteArray, offset: Int, length: Int): String {
        return String(bytes, offset, length, StandardCharsets.US_ASCII)
    }

    private fun le16(bytes: ByteArray, offset: Int): Int {
        return (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)
    }

    private fun le32(bytes: ByteArray, offset: Int): Int {
        return (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)
    }
}
