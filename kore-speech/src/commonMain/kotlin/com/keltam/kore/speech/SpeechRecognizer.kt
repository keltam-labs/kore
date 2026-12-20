package com.keltam.kore.speech

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Opens speech recognition sessions on request. */
public interface SpeechRecognizer {
    /** Last known recognizer availability. */
    public val availability: SpeechAvailability

    /** Checks platform availability again. */
    public suspend fun checkAvailability(): SpeechAvailability = availability

    /** Availability changes reported spontaneously by the platform. */
    public val availabilityChanges: Flow<SpeechAvailability> get() = emptyFlow()

    /** Whether each session's [SpeechEvent.Final] completes the user's utterance. */
    public val endsWithUtterance: Boolean get() = false

    /** Approximate frequency of partial results. */
    public val partialCadence: SpeechPartialCadence get() = SpeechPartialCadence.Live

    /**
     * Whether each session reprocesses the end of the previous session's audio. Sessions start with fresh audio by
     * default.
     */
    public val replaysOverlap: Boolean get() = false

    /**
     * Opens one session per collection with the BCP 47 tag [languageTag]. Replacing a session ends its collection
     * with [SpeechEvent.Failure] and [SpeechError.Replaced]. Cancelling collection releases capture. Partial results
     * contain the entire session transcript. A final result or failure closes the flow. Audio depends on the engine.
     * Whisper includes PCM from the last transcribed window (up to 30 seconds) in the final result only. Emits
     * [SpeechError.PermissionDenied] if capture lacks permission.
     */
    public fun listen(languageTag: String): Flow<SpeechEvent>

    /** Requests the active session's final result. Does nothing without an active session. */
    public fun stop(): Unit
}

/** How often a recognizer updates the partial transcript. */
public enum class SpeechPartialCadence {
    /** Frequent updates during speech. */
    Live,

    /** Updates in chunks that may take several seconds. */
    Chunked,
}

/** Default timeout for a stop acknowledgement or final result. */
internal val SpeechPartialCadence.defaultFinalTimeout: Duration
    get() = when (this) {
        SpeechPartialCadence.Live -> 5.seconds
        SpeechPartialCadence.Chunked -> 60.seconds
    }
