package com.keltam.kore.speech

/** Speech recognition availability. */
public sealed interface SpeechAvailability {
    /** Whether a recognizer is available. */
    public val isAvailable: Boolean

    /** A recognizer is available. Listening checks permission. */
    public data object Available : SpeechAvailability {
        override val isAvailable: Boolean = true
    }

    /** Speech is disabled for the specified reason. */
    public data class Unavailable(
        val reason: SpeechUnavailableReason,
    ) : SpeechAvailability {
        override val isAvailable: Boolean = false
    }
}
