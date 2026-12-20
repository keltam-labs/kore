package com.keltam.kore.speech

/**
 * Dictation update. When [text] is null, the app keeps the current field contents. [audio] carries PCM from the
 * recognition event that triggered this update.
 */
public data class DictationUpdate(
    val state: DictationState,
    val text: String? = null,
    val isFinal: Boolean = false,
    val needsReview: Boolean = false,
    val error: SpeechError? = null,
    val audio: SpeechAudio? = null,
) {
    @Deprecated(
        message = "Binary compatibility signature",
        level = DeprecationLevel.HIDDEN,
    )
    public constructor(
        state: DictationState,
        text: String? = null,
        isFinal: Boolean = false,
        needsReview: Boolean = false,
        error: SpeechError? = null,
    ) : this(
        state = state,
        text = text,
        isFinal = isFinal,
        needsReview = needsReview,
        error = error,
        audio = null,
    )

    @Deprecated(
        message = "Binary compatibility signature",
        level = DeprecationLevel.HIDDEN,
    )
    public fun copy(
        state: DictationState = this.state,
        text: String? = this.text,
        isFinal: Boolean = this.isFinal,
        needsReview: Boolean = this.needsReview,
        error: SpeechError? = this.error,
    ): DictationUpdate = DictationUpdate(
        state = state,
        text = text,
        isFinal = isFinal,
        needsReview = needsReview,
        error = error,
        audio = audio,
    )
}
