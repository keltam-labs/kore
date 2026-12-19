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
    private val presence = MicrophonePresence(microphone::isAvailable)

    val availability: SpeechAvailability get() = availabilityFor(presence.lastKnown)

    val availabilityChanges: Flow<SpeechAvailability>
        get() = if (engine.isSupported) presence.changes.map(::availabilityFor) else flowOf(availability)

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
        !engine.isSupported -> SpeechAvailability.Unavailable(SpeechUnavailableReason.PlatformNotSupported)
        present == false -> SpeechAvailability.Unavailable(SpeechUnavailableReason.NoMicrophone)
        else -> SpeechAvailability.Available
    }
}
