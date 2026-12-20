package com.keltam.kore.speech.whisper

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull

/** Caches the latest device check for availability queries. */
internal class MicrophonePresence(
    private val probe: () -> Boolean,
) {
    private val present = MutableStateFlow<Boolean?>(value = null)

    val lastKnown: Boolean? get() = present.value
    val changes = present.filterNotNull()

    /** Denial confirms an input exists but prevents listening. */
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
