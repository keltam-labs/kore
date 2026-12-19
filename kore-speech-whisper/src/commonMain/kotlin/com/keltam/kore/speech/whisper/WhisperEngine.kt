package com.keltam.kore.speech.whisper

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Los motores que usan la misma cola nativa comparten [nativeLock] para dar turno a las inferencias. */
internal abstract class WhisperEngine(private val nativeLock: Mutex) {
    abstract val isSupported: Boolean

    /** Espera la preparación compartida. Cancelar la espera deja la carga en curso. */
    abstract suspend fun prepare(onPreparing: (Float?) -> Unit)
    abstract suspend fun cancelPreparation()

    suspend fun transcribe(samples: FloatArray, language: String, prompt: String): String = try {
        withInferenceTurn(Duration.INFINITE) { runInference(samples, language, prompt) }
    } catch (error: WhisperWavWriteException) {
        throw error.ioError
    }

    /**
     * Transcribe un tramo de activación sin pista y conserva el tipo de fallo de escritura del WAV. Espera como mucho
     * [CLIP_WAIT_LIMIT] a que el motor quede libre, para que la escucha no retenga el micrófono tras una inferencia
     * nativa que no vuelve.
     */
    suspend fun transcribeClip(samples: FloatArray, language: String): String =
        withInferenceTurn(CLIP_WAIT_LIMIT) { runInference(samples, language, prompt = "") }

    /** El plazo limita solo la espera. La llamada nativa conserva el bloqueo hasta que vuelve. */
    private suspend fun <T> withInferenceTurn(wait: Duration, operation: suspend () -> T): T {
        prepare {}
        var acquired = false
        try {
            withTimeoutOrNull(wait) {
                nativeLock.lock()
                acquired = true
            } ?: throw WhisperException("Se agotó la espera del motor de Whisper")
            currentCoroutineContext().ensureActive()
            return operation()
        } finally {
            // El plazo puede vencer justo después de adquirir el bloqueo.
            if (acquired) nativeLock.unlock()
        }
    }

    private companion object {
        /** Espera máxima de un tramo de activación para obtener el turno de inferencia. */
        val CLIP_WAIT_LIMIT = 10.seconds
    }

    protected abstract suspend fun runInference(samples: FloatArray, language: String, prompt: String): String
}
