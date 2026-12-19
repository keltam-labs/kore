package com.keltam.kore.speech.whisper

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Comparte la admisión de inferencias entre dictado, activación y audio grabado del mismo motor. */
internal abstract class WhisperEngine {
    private val inferenceLock = Mutex()

    abstract val isSupported: Boolean
    abstract suspend fun prepare(onPreparing: (Float?) -> Unit)
    abstract suspend fun cancelPreparation()

    suspend fun transcribe(samples: FloatArray, language: String, prompt: String): String = try {
        infer(samples, language, prompt, wait = Duration.INFINITE)
    } catch (error: WhisperWavWriteException) {
        throw error.ioError
    }

    /**
     * Transcribe un tramo de activación sin pista y conserva el tipo de fallo de escritura del WAV. Espera como mucho
     * [CLIP_WAIT_LIMIT] a que el motor quede libre, para que la escucha no retenga el micrófono tras una inferencia
     * nativa que no vuelve.
     */
    suspend fun transcribeClip(samples: FloatArray, language: String): String =
        infer(samples, language, prompt = "", wait = CLIP_WAIT_LIMIT)

    /** El plazo limita solo la espera. La llamada nativa conserva el bloqueo hasta que vuelve. */
    private suspend fun infer(samples: FloatArray, language: String, prompt: String, wait: Duration): String {
        var acquired = false
        try {
            withTimeoutOrNull(wait) {
                inferenceLock.lock()
                acquired = true
            } ?: throw WhisperException("Se agotó la espera del motor de Whisper")
            currentCoroutineContext().ensureActive()
            return runInference(samples, language, prompt)
        } finally {
            // El plazo puede vencer justo después de adquirir el bloqueo.
            if (acquired) inferenceLock.unlock()
        }
    }

    private companion object {
        /** Espera máxima de un tramo de activación a que la inferencia anterior libere el motor. */
        val CLIP_WAIT_LIMIT = 10.seconds
    }

    protected abstract suspend fun runInference(samples: FloatArray, language: String, prompt: String): String
}
