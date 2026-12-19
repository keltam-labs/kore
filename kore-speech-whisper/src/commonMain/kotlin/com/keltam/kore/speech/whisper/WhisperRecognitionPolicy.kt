package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAvailability
import com.keltam.kore.speech.SpeechUnavailableReason
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** Comprueba la disponibilidad y el permiso de captura para las escuchas de Whisper. */
internal class WhisperRecognitionPolicy(
    private val engine: WhisperEngine,
    microphone: PcmMicrophone,
    private val permissionGranted: suspend () -> Boolean,
) {
    private val presence = MicrophonePresence(probe = microphone::isAvailable)

    val availability: SpeechAvailability get() = availabilityFor(present = presence.lastKnown)

    val availabilityChanges: Flow<SpeechAvailability>
        get() = if (engine.isSupported) {
            presence.changes.map(
                transform = ::availabilityFor,
            )
        } else {
            flowOf(value = availability)
        }

    fun checkAvailability(): SpeechAvailability {
        if (engine.isSupported) {
            presence.check()
        }
        return availability
    }

    suspend fun checkListeningAvailability(): SpeechAvailability {
        if (engine.isSupported) {
            if (!permissionGranted()) {
                throw MicrophoneDeniedException()
            }
            presence.check()?.let { throw it }
        }
        return availability
    }

    private fun availabilityFor(present: Boolean?): SpeechAvailability = when {
        !engine.isSupported -> SpeechAvailability.Unavailable(reason = SpeechUnavailableReason.PlatformNotSupported)
        present == false -> SpeechAvailability.Unavailable(reason = SpeechUnavailableReason.NoMicrophone)
        else -> SpeechAvailability.Available
    }
}
