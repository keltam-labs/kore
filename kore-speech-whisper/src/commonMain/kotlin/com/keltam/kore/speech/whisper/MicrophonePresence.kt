package com.keltam.kore.speech.whisper

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull

/** Guarda la última comprobación del dispositivo para las consultas de disponibilidad. */
internal class MicrophonePresence(
    private val probe: () -> Boolean,
) {
    private val present = MutableStateFlow<Boolean?>(value = null)

    val lastKnown: Boolean? get() = present.value
    val changes = present.filterNotNull()

    /** La denegación confirma que hay entrada, pero impide escuchar. */
    fun check(): MicrophoneDeniedException? {
        try {
            present.value = probe()
        } catch (denied: MicrophoneDeniedException) {
            present.value = true
            return denied
        } catch (_: Exception) {
            present.value = false
        }
        return null
    }
}
