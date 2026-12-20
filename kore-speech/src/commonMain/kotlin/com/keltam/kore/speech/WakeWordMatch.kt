package com.keltam.kore.speech

/** Wake phrase and optional command. [audio] carries PCM from the detector when available. */
public data class WakeWordMatch(
    val command: String? = null,
    val audio: SpeechAudio? = null,
)
