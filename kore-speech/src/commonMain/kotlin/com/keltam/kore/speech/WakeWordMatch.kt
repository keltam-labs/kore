package com.keltam.kore.speech

/** Una activación y la orden que la sigue, si se dijo alguna. [audio] es el PCM que entrega el detector, si está disponible. */
public data class WakeWordMatch(
    val command: String? = null,
    val audio: SpeechAudio? = null,
)
