package com.voiceflow.spike

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.Process
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlin.math.max
import kotlin.math.sqrt

/**
 * AudioRecord 16 kHz mono PCM16. Graba hasta que el usuario pulsa stop.
 * Silero VAD se usa solo para saber si hubo voz, no para cortar la grabacion.
 * Limite de seguridad: 10 min para evitar agotar memoria; no es un auto-stop normal.
 * No escribe audio en disco.
 *
 * Ademas del audio completo, entrega trozos ya cerrados mientras se graba
 * ([Listener.onChunk]) para que el ASR pueda avanzar trabajo antes de parar.
 */
class VoiceRecorder(private val context: Context) {

    interface Listener {
        fun onAmplitude(level: Float)
        fun onFinished(samples: ShortArray, reason: String, durationMs: Long, hadSpeech: Boolean)
        fun onError(message: String)

        /**
         * Trozo de audio ya grabado y cerrado en un silencio. Se invoca en el hilo de audio
         * antes de [onFinished]; debe ser rapido y no bloquear (solo encolar).
         * [hadSpeech] indica si ese trozo concreto contiene voz.
         */
        fun onChunk(samples: ShortArray, hadSpeech: Boolean) {}
    }

    @Volatile
    private var running = false

    @Volatile
    private var stopRequested = false

    private var audioRecord: AudioRecord? = null
    private var thread: Thread? = null
    private var vad: Vad? = null

    private val main = Handler(Looper.getMainLooper())

    fun isRecording(): Boolean = running

    fun start(listener: Listener): Boolean {
        if (running) return false
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            main.post { listener.onError("Sin permiso de micrófono. Concédelo en VoiceFlow.") }
            return false
        }

        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) {
            main.post { listener.onError("AudioRecord no soporta 16 kHz mono PCM16 (minBuf=$minBuf)") }
            return false
        }

        val record = try {
            buildRecord(max(minBuf, FRAME_SAMPLES * 2 * 8))
        } catch (t: Throwable) {
            main.post { listener.onError("No se pudo crear AudioRecord: ${t.javaClass.simpleName}: ${t.message}") }
            return false
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            main.post { listener.onError("AudioRecord no inicializado (micrófono ocupado o sin permiso)") }
            return false
        }

        audioRecord = record
        running = true
        stopRequested = false
        thread = Thread({ capture(record, listener) }, "voiceflow-audio").also { it.start() }
        return true
    }

    /** Pide parar. El hilo de audio sale en <= ~32 ms y entrega onFinished. */
    fun stop() {
        stopRequested = true
    }

    fun release() {
        stopRequested = true
        val workerThread = thread
        if (workerThread != null) {
            runCatching { workerThread.join(1_500) }
        }
        runCatching { vad?.release() }
        vad = null
    }

    private fun buildRecord(bufferBytes: Int): AudioRecord {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()

        fun create(source: Int): AudioRecord {
            return AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferBytes)
                .build()
        }

        return try {
            create(MediaRecorder.AudioSource.VOICE_RECOGNITION)
        } catch (t: Throwable) {
            SpikeLog.log("VOICE_RECOGNITION no disponible, uso MIC: ${t.message}")
            create(MediaRecorder.AudioSource.MIC)
        }
    }

    private fun capture(record: AudioRecord, listener: Listener) {
        // El ASR incremental compite por CPU: el hilo de audio va con prioridad de audio
        // para que AudioRecord no pierda muestras mientras Whisper decodifica.
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var total = ShortArray(SAMPLE_RATE * INITIAL_SECONDS)
        val frame = ShortArray(FRAME_SAMPLES)
        var count = 0
        var hadSpeech = false
        var chunkStart = 0
        var chunkHadSpeech = false
        var silentSamples = 0
        var reason = "usuario"
        var error: String? = null
        val localVad = ensureVad()

        try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw IllegalStateException("AudioRecord no entró en RECORDING")
            }
            while (!stopRequested && count < MAX_SAFETY_SAMPLES) {
                val n = record.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING)
                if (n < 0) {
                    error = "AudioRecord.read devolvió $n"
                    break
                }
                if (n == 0) continue

                var toCopy = n
                if (count + toCopy > MAX_SAFETY_SAMPLES) {
                    toCopy = MAX_SAFETY_SAMPLES - count
                }
                if (toCopy <= 0) break

                if (count + toCopy > total.size) {
                    var newSize = total.size * 2
                    while (newSize < count + toCopy) newSize *= 2
                    newSize = minOf(newSize, MAX_SAFETY_SAMPLES)
                    total = total.copyOf(newSize)
                }
                System.arraycopy(frame, 0, total, count, toCopy)
                count += toCopy

                var sum = 0.0
                for (i in 0 until toCopy) {
                    val v = frame[i] / 32768.0
                    sum += v * v
                }
                val rms = sqrt(sum / toCopy)
                val level = (rms * 9.0).toFloat().coerceIn(0f, 1f)
                main.post { listener.onAmplitude(level) }

                var voiced = rms > ENERGY_THRESHOLD
                if (localVad != null) {
                    try {
                        localVad.acceptWaveform(FloatArray(toCopy) { frame[it] / 32768f })
                        voiced = voiced || localVad.isSpeechDetected()
                    } catch (t: Throwable) {
                        SpikeLog.log("VAD falló en caliente: ${t.message}")
                    }
                }
                if (voiced) {
                    hadSpeech = true
                    chunkHadSpeech = true
                }
                // Los cortes por pausa usan solo energía: el VAD de Silero mantiene
                // "hay voz" durante su hangover y retrasaría el cierre del trozo.
                if (rms <= ENERGY_THRESHOLD) {
                    silentSamples += toCopy
                } else {
                    silentSamples = 0
                }

                val chunkSamples = count - chunkStart
                if (chunkHadSpeech &&
                    chunkSamples >= LIVE_MIN_CHUNK_SAMPLES &&
                    silentSamples >= LIVE_ENDPOINT_SILENCE_SAMPLES
                ) {
                    // Pausa natural: cerramos el trozo al final de la voz, no en mitad de una
                    // frase. Al parar, solo quedará pendiente la última frase.
                    val cut = count - silentSamples
                    if (cut > chunkStart) {
                        emitChunk(listener, total, chunkStart, cut, true)
                        chunkStart = max(chunkStart + 1, cut - LIVE_OVERLAP_SAMPLES)
                        chunkHadSpeech = false
                        silentSamples = 0
                    }
                } else if (chunkSamples >= LIVE_CHUNK_SAMPLES) {
                    // Sin pausa suficiente: se corta en el silencio más cercano al máximo.
                    val cut = AsrChunker.quietCut(
                        total,
                        count,
                        chunkStart + LIVE_MIN_CHUNK_SAMPLES,
                        SAMPLE_RATE,
                    )
                    if (cut > chunkStart) {
                        emitChunk(listener, total, chunkStart, cut, chunkHadSpeech)
                        chunkStart = max(chunkStart + 1, cut - LIVE_OVERLAP_SAMPLES)
                        chunkHadSpeech = false
                        silentSamples = 0
                    }
                }
            }

            if (count >= MAX_SAFETY_SAMPLES) {
                reason = "límite de seguridad"
                SpikeLog.log("Grabación detenida por límite de seguridad de ${MAX_SAFETY_SECONDS / 60} min")
            } else if (stopRequested) {
                reason = "usuario"
            }
        } catch (t: Throwable) {
            error = "${t.javaClass.simpleName}: ${t.message}"
        } finally {
            runCatching { record.stop() }
            runCatching { record.release() }
            audioRecord = null
            running = false
        }

        if (error != null) {
            main.post { listener.onError("Error de grabación: $error") }
            return
        }

        // Resto de audio (incluye el solape): el ASR solo tendrá que transcribir esto al parar.
        if (count > chunkStart) {
            emitChunk(listener, total, chunkStart, count, chunkHadSpeech)
        }

        val durationMs = count * 1000L / SAMPLE_RATE
        val samples = total.copyOf(count)
        SpikeLog.log("Audio: ${samples.size} muestras (${durationMs} ms), fin=$reason, voz=$hadSpeech")
        main.post { listener.onFinished(samples, reason, durationMs, hadSpeech) }
    }

    private fun emitChunk(
        listener: Listener,
        total: ShortArray,
        start: Int,
        end: Int,
        hadSpeech: Boolean,
    ) {
        if (end <= start) return
        val chunk = total.copyOfRange(start, end)
        try {
            listener.onChunk(chunk, hadSpeech)
        } catch (t: Throwable) {
            SpikeLog.log("Error entregando trozo de audio al ASR en vivo: ${t.message}")
        }
    }

    private fun ensureVad(): Vad? {
        vad?.let {
            runCatching { it.reset() }
            return it
        }
        return try {
            val config = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = "silero_vad.onnx",
                    threshold = 0.5f,
                    minSilenceDuration = 0.8f,
                    minSpeechDuration = 0.25f,
                    windowSize = FRAME_SAMPLES,
                    maxSpeechDuration = MAX_SAFETY_SECONDS.toFloat(),
                ),
                sampleRate = SAMPLE_RATE,
                numThreads = 1,
                provider = "cpu",
                debug = false,
            )
            Vad(context.assets, config).also {
                vad = it
                SpikeLog.log("VAD Silero cargado")
            }
        } catch (t: Throwable) {
            SpikeLog.log("VAD Silero no disponible, uso solo energía: ${t.javaClass.simpleName}: ${t.message}")
            null
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val FRAME_SAMPLES = 512
        private const val INITIAL_SECONDS = 30
        private const val MAX_SAFETY_SECONDS = 600
        private const val MAX_SAFETY_SAMPLES = SAMPLE_RATE * MAX_SAFETY_SECONDS
        private const val ENERGY_THRESHOLD = 0.012

        // Transcripción en vivo: los trozos se cierran en una pausa natural (0,6 s de silencio)
        // a partir de 5 s, con un máximo de 10 s y 1 s de solape. Así al parar solo queda la
        // última frase por transcribir.
        private const val LIVE_CHUNK_SECONDS = 10
        private const val LIVE_CHUNK_SAMPLES = SAMPLE_RATE * LIVE_CHUNK_SECONDS
        private const val LIVE_OVERLAP_SAMPLES = SAMPLE_RATE
        private const val LIVE_MIN_CHUNK_SAMPLES = SAMPLE_RATE * 5
        private const val LIVE_ENDPOINT_SILENCE_SAMPLES = SAMPLE_RATE * 6 / 10
    }
}
