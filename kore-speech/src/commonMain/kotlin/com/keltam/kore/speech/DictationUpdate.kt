package com.keltam.kore.speech

/**
 * Cambio del dictado. Si [text] es nulo, la app conserva el texto del campo.
 * [audio] es el PCM del evento de reconocimiento que originó el cambio.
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
        message = "Firma de compatibilidad binaria",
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
        message = "Firma de compatibilidad binaria",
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
