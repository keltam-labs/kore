package com.keltam.kore.speech

/** Wake word listening state. */
public sealed interface WakeWordState {
    /** The detector is off. [error] indicates whether the session failed. */
    public data class Off(
        val error: SpeechError? = null,
    ) : WakeWordState

    /** Preparing to listen. [progress] ranges from 0 to 1 when known. */
    public data class Preparing(
        val progress: Float? = null,
    ) : WakeWordState

    /** Listening with the microphone open. */
    public data object Listening : WakeWordState

    /**
     * The detector heard the phrase alone and keeps the microphone open for a command. [text] and [audio] come from
     * the wake segment.
     */
    public data class AwaitingCommand(
        val text: String,
        val audio: SpeechAudio? = null,
    ) : WakeWordState
}
