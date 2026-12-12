package com.voiceflow.spike

import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * ASR incremental: decodifica los trozos ya grabados mientras el usuario sigue hablando.
 *
 * Los trozos se encolan en orden y un único hilo los transcribe secuencialmente (Whisper no
 * gana nada en paralelo y el orden importa para unir el texto). [finish] espera a que la cola
 * termine, añade el último trozo parcial, une todo con [AsrChunker.mergeParts] y libera el hilo.
 * Así, al parar de grabar, la mayor parte del audio ya está transcrita.
 */
class StreamingTranscriber(
    private val decode: (ShortArray) -> String?,
    warmUp: (() -> Unit)? = null,
    threadName: String = "voiceflow-asr-live",
) {

    data class Result(
        val text: String,
        val chunks: Int,
        val textChunks: Int,
        val failed: Int,
        val overflowed: Boolean = false,
    )

    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, threadName)
    }

    init {
        // Primera tarea de la cola: cargar el modelo antes del primer trozo. Se hace aquí para
        // que la carga ocurra al empezar a grabar y no a mitad de dictado, y en este mismo hilo
        // para que los trozos esperen a que el reconocedor esté listo.
        if (warmUp != null) {
            executor.execute {
                try {
                    warmUp()
                } catch (t: Throwable) {
                    SpikeLog.log("ERROR precargando ASR en vivo: ${t.javaClass.simpleName}: ${t.message}")
                }
            }
        }
    }

    private val lock = Any()
    private val parts = ArrayList<String>()
    private var submitted = 0
    private var failed = 0
    private var queuedSamples = 0
    private var overflowed = false
    private var closed = false

    /** Encola un trozo. No bloquea: la decodificación ocurre en el hilo de ASR en vivo. */
    fun submit(samples: ShortArray) {
        if (samples.isEmpty()) return
        synchronized(lock) {
            if (closed || overflowed) return
            if (queuedSamples + samples.size > MAX_QUEUED_SECONDS * VoiceRecorder.SAMPLE_RATE) {
                // El decodificador no da abasto (dispositivo muy lento): se deja de encolar y
                // [finish] devolverá overflowed para que el llamador transcriba todo de una vez.
                overflowed = true
                SpikeLog.log("ASR en vivo no da abasto; se transcribirá el audio completo al parar")
                return
            }
            queuedSamples += samples.size
            submitted++
        }
        executor.execute {
            try {
                decodeIntoParts(samples)
            } finally {
                synchronized(lock) { queuedSamples -= samples.size }
            }
        }
    }

    /**
     * Vacía la cola decodificando [tail] (el último trozo parcial, que ya incluye el solape)
     * y devuelve el texto completo unido. Es bloqueante; llamar desde un hilo de trabajo.
     * La cola está acotada (ver [MAX_QUEUED_SECONDS]), así que la espera también.
     */
    fun finish(tail: ShortArray? = null): Result {
        synchronized(lock) {
            if (closed) return snapshot()
            closed = true
            if (tail != null && tail.isNotEmpty() && !overflowed) submitted++
        }
        val done = CountDownLatch(1)
        executor.execute {
            try {
                if (tail != null && tail.isNotEmpty() && !overflowed) decodeIntoParts(tail)
            } finally {
                done.countDown()
            }
        }
        done.await()
        executor.shutdown()
        synchronized(lock) {
            return snapshot()
        }
    }

    /** Abandona el trabajo pendiente (grabación descartada, error, modo seguro). */
    fun cancel() {
        synchronized(lock) {
            if (closed) return
            closed = true
        }
        executor.shutdownNow()
    }

    private fun decodeIntoParts(samples: ShortArray) {
        val text = try {
            decode(samples)
        } catch (t: Throwable) {
            SpikeLog.log("ERROR ASR en vivo: ${t.javaClass.simpleName}: ${t.message}")
            null
        }
        synchronized(lock) {
            if (!text.isNullOrBlank()) {
                parts.add(text.trim())
            } else {
                failed++
            }
        }
    }

    private fun snapshot(): Result {
        return Result(
            text = AsrChunker.mergeParts(parts.toList()),
            chunks = submitted,
            textChunks = parts.size,
            failed = failed,
            overflowed = overflowed,
        )
    }

    companion object {
        /** Tope de audio encolado sin transcribir (90 s) para acotar memoria en equipos lentos. */
        private const val MAX_QUEUED_SECONDS = 90
    }
}
