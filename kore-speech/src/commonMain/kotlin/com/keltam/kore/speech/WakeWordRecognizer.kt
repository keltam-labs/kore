package com.keltam.kore.speech

import kotlinx.coroutines.flow.Flow

/** Listens for a wake phrase on the device. */
public interface WakeWordRecognizer {
    /** Last known engine availability. */
    public val availability: SpeechAvailability

    /** Checks availability without opening the microphone. */
    public suspend fun checkAvailability(): SpeechAvailability = availability

    /**
     * Listens in the BCP 47 language [languageTag] until detecting [wakeWord] or failing. Emits text only in a
     * [SpeechEvent.Final] containing the phrase, except for a [SpeechEvent.Partial] when the phrase arrives without a
     * command. This partial result starts the wait for a command and includes any words preceding the phrase in the
     * segment. If a command arrives later, the final result may reconstruct the phrase with [WakeWord.greeting] and
     * [WakeWord.name] to identify the command. On timeout, it keeps the partial text. When available, the partial
     * result includes the original wake segment PCM. The final result appends PCM from command segments.
     * Reconstructing text leaves audio unchanged. Cancellation releases capture.
     */
    public fun listen(
        wakeWord: WakeWord,
        languageTag: String,
    ): Flow<SpeechEvent>
}
