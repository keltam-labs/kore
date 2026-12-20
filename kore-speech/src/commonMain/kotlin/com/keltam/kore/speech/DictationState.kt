package com.keltam.kore.speech

/** Recognition state and transcript during dictation. */
public data class DictationState(
    val isListening: Boolean = false,
    val isPreparing: Boolean = false,
    val progress: Float? = null,
    val isTranscribing: Boolean = false,
    val level: Float? = null,
    val heard: String = "",
)
