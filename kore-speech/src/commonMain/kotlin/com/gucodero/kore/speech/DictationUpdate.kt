package com.gucodero.kore.speech

/**
 * Cambio del dictado. Si [text] es nulo, la app conserva el texto del campo.
 */
public data class DictationUpdate(
    val state: DictationState,
    val text: String? = null,
    val isFinal: Boolean = false,
    val needsReview: Boolean = false,
    val error: SpeechError? = null,
)
