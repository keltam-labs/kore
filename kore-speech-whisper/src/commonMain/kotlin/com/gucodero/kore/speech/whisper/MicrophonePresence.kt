package com.gucodero.kore.speech.whisper

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull

/** Guarda la última comprobación del dispositivo para las consultas de disponibilidad. */
internal class MicrophonePresence(private val probe: () -> Boolean) {
    private val present = MutableStateFlow<Boolean?>(null)

    val lastKnown: Boolean? get() = present.value
    val changes = present.filterNotNull()

    fun check() {
        present.value = probe()
    }
}
