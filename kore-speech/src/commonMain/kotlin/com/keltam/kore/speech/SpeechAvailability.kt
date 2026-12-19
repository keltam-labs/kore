package com.keltam.kore.speech

/** Disponibilidad del reconocimiento de voz. */
public sealed interface SpeechAvailability {
    /** Indica si hay un reconocedor disponible. */
    public val isAvailable: Boolean

    /** Hay un reconocedor disponible. El permiso se comprueba al escuchar. */
    public data object Available : SpeechAvailability {
        override val isAvailable: Boolean = true
    }

    /** La voz está deshabilitada por el motivo indicado. */
    public data class Unavailable(
        val reason: SpeechUnavailableReason,
    ) : SpeechAvailability {
        override val isAvailable: Boolean = false
    }
}
