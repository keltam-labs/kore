package com.keltam.kore.speech

/** Event from a collection of [SpeechRecognizer.listen]. */
public sealed interface SpeechEvent {
    /** The engine is preparing. [progress] ranges from 0 to 1 or is null when unknown. */
    public data class Preparing(
        val progress: Float? = null,
    ) : SpeechEvent

    /** The recognizer is ready to listen. This event is optional. */
    public data object Listening : SpeechEvent

    /** Input level normalized to the range 0 to 1, when available. */
    public data class Level(
        val value: Float,
    ) : SpeechEvent

    /** Capture has ended and the engine is finishing the result. */
    public data object Transcribing : SpeechEvent

    /** The engine detected the end of speech during the session. */
    public data object SpeechEnded : SpeechEvent

    /** Full provisional transcript for this session. [audio] carries the segment when available. */
    public data class Partial(
        val text: String,
        val audio: SpeechAudio?,
    ) : SpeechEvent {
        public constructor(text: String) : this(
            text = text,
            audio = null,
        )
    }

    /** Final transcript. Ends the session. [audio] carries the segment when available. */
    public data class Final(
        val text: String,
        val audio: SpeechAudio?,
    ) : SpeechEvent {
        public constructor(text: String) : this(
            text = text,
            audio = null,
        )
    }

    /** Terminal session failure. */
    public data class Failure(
        val error: SpeechError,
    ) : SpeechEvent
}
