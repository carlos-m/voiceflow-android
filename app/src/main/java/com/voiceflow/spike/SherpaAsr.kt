package com.voiceflow.spike

import android.content.Context
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig

/**
 * ASR local con sherpa-onnx (AAR oficial) + Whisper base int8.
 * Los modelos viven en assets y se leen con AssetManager: no se copian a disco.
 */
class SherpaAsr(private val context: Context) {

    data class Outcome(
        val ok: Boolean,
        val text: String,
        val asrMs: Long,
        val loadMs: Long,
        val rssMb: Int,
        val error: String? = null,
    )

    @Volatile
    private var recognizer: OfflineRecognizer? = null

    @Volatile
    private var loadedLanguage: String? = null

    @Volatile
    var loadMs: Long = -1
        private set

    private val lock = Any()

    fun ensureLoaded(language: String): Boolean {
        val normalized = normalizeLanguage(language)
        synchronized(lock) {
            val existing = recognizer
            if (existing != null && loadedLanguage == normalized) return true

            destroyRecognizer()
            val started = SystemClock.elapsedRealtime()
            return try {
                val config = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(
                        sampleRate = VoiceRecorder.SAMPLE_RATE,
                        featureDim = 80,
                    ),
                    modelConfig = OfflineModelConfig(
                        whisper = OfflineWhisperModelConfig(
                            encoder = "$MODEL_DIR/base-encoder.int8.onnx",
                            decoder = "$MODEL_DIR/base-decoder.int8.onnx",
                            language = normalized,
                            task = "transcribe",
                            tailPaddings = 1000,
                        ),
                        tokens = "$MODEL_DIR/base-tokens.txt",
                        numThreads = NUM_THREADS,
                        debug = false,
                        provider = "cpu",
                    ),
                    decodingMethod = "greedy_search",
                )
                recognizer = OfflineRecognizer(context.assets, config)
                loadedLanguage = normalized
                loadMs = SystemClock.elapsedRealtime() - started
                SpikeLog.log(
                    "ASR listo: $MODEL_LABEL lang=$normalized load=${loadMs}ms " +
                        "rss=${DeviceInfo.rssMb()}MB pss=${DeviceInfo.pssMb()}MB",
                )
                true
            } catch (t: Throwable) {
                recognizer = null
                loadedLanguage = null
                loadMs = -1
                SpikeLog.log("ERROR cargando ASR: ${t.javaClass.simpleName}: ${t.message}")
                false
            }
        }
    }

    fun transcribe(samples: ShortArray, language: String): Outcome {
        synchronized(lock) {
            if (!ensureLoaded(language)) {
                return Outcome(false, "", 0, loadMs, DeviceInfo.rssMb(), "No se pudo cargar el modelo ASR")
            }
            val rec = recognizer ?: return Outcome(false, "", 0, loadMs, DeviceInfo.rssMb(), "Reconocedor nulo")
            if (samples.isEmpty()) {
                return Outcome(false, "", 0, loadMs, DeviceInfo.rssMb(), "Audio vacío")
            }
            val started = SystemClock.elapsedRealtime()
            return try {
                // Whisper trabaja en ventanas de 30 s. Las grabaciones manuales pueden ser
                // mucho mas largas, asi que se trocean en bloques de 25 s con solape.
                val chunks = AsrChunker.buildChunks(samples, VoiceRecorder.SAMPLE_RATE)
                val parts = ArrayList<String>(chunks.size)
                for ((index, chunk) in chunks.withIndex()) {
                    val slice = samples.copyOfRange(chunk.start, chunk.end)
                    val floats = FloatArray(slice.size) { slice[it] / 32768f }
                    var stream: com.k2fsa.sherpa.onnx.OfflineStream? = null
                    try {
                        stream = rec.createStream()
                        stream.acceptWaveform(floats, VoiceRecorder.SAMPLE_RATE)
                        rec.decode(stream)
                        val text = rec.getResult(stream).text.trim()
                        if (text.isNotEmpty()) parts.add(text)
                        SpikeLog.log(
                            "ASR chunk ${index + 1}/${chunks.size}: " +
                                "${slice.size * 1000L / VoiceRecorder.SAMPLE_RATE} ms -> ${text.length} chars",
                        )
                    } finally {
                        runCatching { stream?.release() }
                    }
                }
                val text = AsrChunker.mergeParts(parts)
                Outcome(
                    ok = true,
                    text = text,
                    asrMs = SystemClock.elapsedRealtime() - started,
                    loadMs = loadMs,
                    rssMb = DeviceInfo.rssMb(),
                )
            } catch (t: Throwable) {
                SpikeLog.log("ERROR ASR: ${t.javaClass.simpleName}: ${t.message}")
                Outcome(
                    ok = false,
                    text = "",
                    asrMs = SystemClock.elapsedRealtime() - started,
                    loadMs = loadMs,
                    rssMb = DeviceInfo.rssMb(),
                    error = "${t.javaClass.simpleName}: ${t.message}",
                )
            }
        }
    }

    /**
     * Transcribe una ventana ya troceada (≤30 s; en la práctica 20 s + 1 s de solape) sin
     * volver a trocearla. Lo usa [StreamingTranscriber] mientras se sigue grabando.
     */
    fun transcribeSegment(samples: ShortArray, language: String): Outcome {
        synchronized(lock) {
            if (!ensureLoaded(language)) {
                return Outcome(false, "", 0, loadMs, DeviceInfo.rssMb(), "No se pudo cargar el modelo ASR")
            }
            val rec = recognizer ?: return Outcome(false, "", 0, loadMs, DeviceInfo.rssMb(), "Reconocedor nulo")
            if (samples.isEmpty()) {
                return Outcome(false, "", 0, loadMs, DeviceInfo.rssMb(), "Audio vacío")
            }
            val started = SystemClock.elapsedRealtime()
            return try {
                val floats = FloatArray(samples.size) { samples[it] / 32768f }
                var stream: com.k2fsa.sherpa.onnx.OfflineStream? = null
                try {
                    stream = rec.createStream()
                    stream.acceptWaveform(floats, VoiceRecorder.SAMPLE_RATE)
                    rec.decode(stream)
                    val text = rec.getResult(stream).text.trim()
                    SpikeLog.log(
                        "ASR en vivo: ${samples.size * 1000L / VoiceRecorder.SAMPLE_RATE} ms -> " +
                            "${text.length} chars en ${SystemClock.elapsedRealtime() - started} ms",
                    )
                    Outcome(
                        ok = true,
                        text = text,
                        asrMs = SystemClock.elapsedRealtime() - started,
                        loadMs = loadMs,
                        rssMb = DeviceInfo.rssMb(),
                    )
                } finally {
                    runCatching { stream?.release() }
                }
            } catch (t: Throwable) {
                SpikeLog.log("ERROR ASR en vivo: ${t.javaClass.simpleName}: ${t.message}")
                Outcome(
                    ok = false,
                    text = "",
                    asrMs = SystemClock.elapsedRealtime() - started,
                    loadMs = loadMs,
                    rssMb = DeviceInfo.rssMb(),
                    error = "${t.javaClass.simpleName}: ${t.message}",
                )
            }
        }
    }

    fun release() {
        synchronized(lock) {
            destroyRecognizer()
        }
    }

    private fun destroyRecognizer() {
        runCatching { recognizer?.release() }
        recognizer = null
        loadedLanguage = null
    }

    private fun normalizeLanguage(language: String): String {
        return when (language.trim().lowercase()) {
            "en" -> "en"
            else -> "es"
        }
    }

    companion object {
        const val MODEL_DIR = "whisper-base"
        const val MODEL_LABEL = "Whisper base int8 multilingual"
        const val MODEL_BYTES = 160_609_290L
        const val MODEL_MB = 153.2
        const val VAD_BYTES = 643_854L
        private const val NUM_THREADS = 2
    }
}
