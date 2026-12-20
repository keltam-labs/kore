package com.keltam.kore.speech

/**
 * Voice mode update. [utterance] holds the completed turn's text. [retryError] reports a session failure before
 * retrying. [audio] carries PCM from the recognition event. For a turn spanning multiple sessions, it comes from the
 * last final result that contributed text.
 */
public data class VoiceModeUpdate(
    val state: VoiceModeState,
    val utterance: String? = null,
    val ended: VoiceModeEnd? = null,
    val retryError: SpeechError? = null,
    val audio: SpeechAudio? = null,
) {
    @Deprecated(
        message = "Binary compatibility signature",
        level = DeprecationLevel.HIDDEN,
    )
    public constructor(
        state: VoiceModeState,
        utterance: String? = null,
        ended: VoiceModeEnd? = null,
        retryError: SpeechError? = null,
    ) : this(
        state = state,
        utterance = utterance,
        ended = ended,
        retryError = retryError,
        audio = null,
    )

    @Deprecated(
        message = "Binary compatibility signature",
        level = DeprecationLevel.HIDDEN,
    )
    public fun copy(
        state: VoiceModeState = this.state,
        utterance: String? = this.utterance,
        ended: VoiceModeEnd? = this.ended,
        retryError: SpeechError? = this.retryError,
    ): VoiceModeUpdate = VoiceModeUpdate(
        state = state,
        utterance = utterance,
        ended = ended,
        retryError = retryError,
        audio = audio,
    )
}

/** Reason voice mode turned off automatically. */
public sealed interface VoiceModeEnd {
    /** Listening timed out without speech. */
    public data object Idle : VoiceModeEnd

    /**
     * Recognition failed for a reason other than missing speech, such as denied permission, network loss or a muted
     * microphone.
     */
    public data class Failed(
        val error: SpeechError,
    ) : VoiceModeEnd
}
