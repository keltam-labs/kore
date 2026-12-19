package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.SpeechUnavailableReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Traduce los fallos de Whisper (modelo, microfono y transcripcion) a [SpeechError]. */
internal object WhisperSpeechErrors {
    /** Propaga la cancelación de la escucha y traduce los fallos según la fase del reconocimiento. */
    suspend fun recognitionFailure(
        error: Exception,
        preparing: Boolean,
    ): SpeechEvent.Failure {
        if (error is CancellationException) {
            currentCoroutineContext().ensureActive()
        }
        val failure = if (preparing) {
            fromModel(error = if (error is CancellationException) cancelledModelPreparation(cause = error) else error)
        } else {
            fromAudio(error = error)
        }
        return SpeechEvent.Failure(error = failure)
    }

    /** Al preparar el modelo: cargar la libreria nativa, descargar el modelo o cargarlo en whisper.cpp. */
    fun fromModel(error: Throwable): SpeechError = when (error) {
        // Sin conexion (o el servidor no contesta): la primera vez el dictado necesita red.
        is ModelNetworkException -> SpeechError.NoNetwork
        // La descarga se corto, respondio con error, el archivo no es el modelo o whisper.cpp no pudo cargarlo.
        is ModelDownloadException -> SpeechError.ModelDownloadFailed
        // Llamatik no trae su libreria nativa para este sistema o procesador, o no carga.
        is WhisperUnsupportedException -> SpeechError.Unavailable(reason = SpeechUnavailableReason.PlatformNotSupported)
        else -> SpeechError.Failed(cause = error)
    }

    /** Al abrir o leer el microfono, o al transcribir (un fallo de whisper.cpp, [WhisperException], es `Failed`). */
    fun fromAudio(error: Throwable): SpeechError = when (error) {
        is MicrophoneDeniedException -> SpeechError.PermissionDenied
        is MicrophoneSilentException -> SpeechError.NoAudio
        is MicrophoneBusyException -> SpeechError.Busy
        is NoMicrophoneException -> SpeechError.Unavailable(reason = SpeechUnavailableReason.NoMicrophone)
        is WhisperUnsupportedException -> SpeechError.Unavailable(reason = SpeechUnavailableReason.PlatformNotSupported)
        else -> SpeechError.Failed(cause = error)
    }
}

/** El sistema le nego el microfono a la app. */
internal class MicrophoneDeniedException(
    cause: Throwable? = null,
) : Exception("El sistema nego el microfono", cause)

/** Otra app tiene la entrada de audio: es pasajero. */
internal class MicrophoneBusyException(
    cause: Throwable? = null,
) : Exception("El microfono esta ocupado", cause)

/** No hay una entrada de audio con el formato que se graba (16 kHz, mono, 16 bits). */
internal class NoMicrophoneException(
    cause: Throwable? = null,
) : Exception("No hay una entrada de audio", cause)

/**
 * El microfono solo entrego ceros durante [PcmMicrophone.SILENCE_LIMIT_MS]: es lo que da macOS (y Windows con el
 * microfono bloqueado en Privacidad) cuando la app no tiene permiso, pero tambien un microfono silenciado o con
 * el volumen de entrada en cero. Un microfono real siempre trae algo de ruido. Se informa como
 * [SpeechError.NoAudio].
 */
internal class MicrophoneSilentException :
    Exception("El microfono solo entrega silencio: sin permiso del sistema, silenciado o sin volumen")

/** El modelo de voz no se pudo descargar, instalar o cargar. Se traduce a [SpeechError.ModelDownloadFailed]. */
internal open class ModelDownloadException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

internal fun cancelledModelPreparation(cause: CancellationException): ModelDownloadException = ModelDownloadException(
    message = "Se canceló la preparación del modelo de Whisper",
    cause = cause,
)

/** No se pudo llegar al servidor del modelo. Se traduce a [SpeechError.NoNetwork]. */
internal class ModelNetworkException(
    cause: Throwable? = null,
) : ModelDownloadException(
    message = "Sin conexion para descargar el modelo de voz",
    cause = cause,
)

/** Este sistema no puede correr Whisper, o su libreria nativa no carga. Se traduce a `PlatformNotSupported`. */
internal class WhisperUnsupportedException(
    cause: Throwable? = null,
) : Exception("whisper.cpp no carga en este sistema", cause)

/** whisper.cpp no pudo transcribir. Se traduce a [SpeechError.Failed]. */
internal open class WhisperException(
    message: String,
) : RuntimeException(message)

/** La inferencia falló para este tramo y se puede intentar con el siguiente. */
internal class WhisperClipInferenceException(
    message: String,
) : WhisperException(message = message)

/** La captura agotó el espacio para los tramos de la orden pendientes de transcripción. */
internal class CommandAudioOverflowException : Exception("Demasiado audio de la orden pendiente de transcripción")

/** Falló la escritura del WAV temporal de un tramo. */
internal class WhisperWavWriteException(
    val ioError: okio.IOException,
) : Exception("No se pudo escribir el WAV temporal", ioError)
