package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.SpeechUnavailableReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Maps Whisper model, microphone and transcription failures to [SpeechError]. */
internal object WhisperSpeechErrors {
    /** Propagates listening cancellation and maps failures by recognition phase. */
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

    /** Model preparation includes native library loading, download and loading into whisper.cpp. */
    fun fromModel(error: Throwable): SpeechError = when (error) {
        // First use needs network access and the server is unreachable.
        is ModelNetworkException -> SpeechError.NoNetwork
        // Download failed, the file is invalid or whisper.cpp could not load it.
        is ModelDownloadException -> SpeechError.ModelDownloadFailed
        // Llamatik lacks a native library for this system or processor, or loading failed.
        is WhisperUnsupportedException -> SpeechError.Unavailable(reason = SpeechUnavailableReason.PlatformNotSupported)
        else -> SpeechError.Failed(cause = error)
    }

    /** Microphone or transcription failure. A whisper.cpp [WhisperException] maps to `Failed`. */
    fun fromAudio(error: Throwable): SpeechError = when (error) {
        is MicrophoneDeniedException -> SpeechError.PermissionDenied
        is MicrophoneSilentException -> SpeechError.NoAudio
        is MicrophoneBusyException -> SpeechError.Busy
        is NoMicrophoneException -> SpeechError.Unavailable(reason = SpeechUnavailableReason.NoMicrophone)
        is WhisperUnsupportedException -> SpeechError.Unavailable(reason = SpeechUnavailableReason.PlatformNotSupported)
        else -> SpeechError.Failed(cause = error)
    }
}

/** The system denied microphone access. */
internal class MicrophoneDeniedException(
    cause: Throwable? = null,
) : Exception("The system denied microphone access", cause)

/** Another app temporarily holds the audio input. */
internal class MicrophoneBusyException(
    cause: Throwable? = null,
) : Exception("The microphone is busy", cause)

/** No audio input supports 16 kHz mono 16-bit recording. */
internal class NoMicrophoneException(
    cause: Throwable? = null,
) : Exception("No audio input available", cause)

/**
 * The microphone returned only zeros for [PcmMicrophone.SILENCE_LIMIT_MS]. Missing permission on macOS or Windows,
 * mute or zero input volume can cause this. Working microphones always pick up some noise. Report
 * [SpeechError.NoAudio].
 */
internal class MicrophoneSilentException :
    Exception("The microphone is silent. Check system permission, mute and input volume")

/** Model download, installation or loading failed. Maps to [SpeechError.ModelDownloadFailed]. */
internal open class ModelDownloadException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

internal fun cancelledModelPreparation(cause: CancellationException): ModelDownloadException = ModelDownloadException(
    message = "Whisper model preparation cancelled",
    cause = cause,
)

/** The model server was unreachable. Maps to [SpeechError.NoNetwork]. */
internal class ModelNetworkException(
    cause: Throwable? = null,
) : ModelDownloadException(
    message = "No connection to download the speech model",
    cause = cause,
)

/** Whisper cannot run on this system or its native library failed to load. Maps to `PlatformNotSupported`. */
internal class WhisperUnsupportedException(
    cause: Throwable? = null,
) : Exception("whisper.cpp cannot load on this system", cause)

/** Transcription failed in whisper.cpp. Maps to [SpeechError.Failed]. */
internal open class WhisperException(
    message: String,
) : RuntimeException(message)

/** Inference failed for this clip and can resume with the next one. */
internal class WhisperClipInferenceException(
    message: String,
) : WhisperException(message = message)

/** Capture ran out of space for command clips awaiting transcription. */
internal class CommandAudioOverflowException : Exception("Too much command audio awaiting transcription")

/** Writing a clip's temporary WAV file failed. */
internal class WhisperWavWriteException(
    val ioError: okio.IOException,
) : Exception("Could not write the temporary WAV file", ioError)
