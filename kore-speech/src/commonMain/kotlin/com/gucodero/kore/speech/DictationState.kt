package com.gucodero.kore.speech

/**
 * Estado del reconocimiento y texto reconocido durante el dictado.
 */
public data class DictationState(
    val isListening: Boolean = false,
    val isPreparing: Boolean = false,
    val progress: Float? = null,
    val isTranscribing: Boolean = false,
    val level: Float? = null,
    val heard: String = "",
)
