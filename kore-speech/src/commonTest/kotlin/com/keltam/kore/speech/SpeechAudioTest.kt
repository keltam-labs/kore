package com.keltam.kore.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class SpeechAudioTest {
    @Test
    fun givenIndependentSamples_whenComparingAudio_thenUsesSamplesAndSampleRate() {
        val audio = SpeechAudio(shortArrayOf(1, -2), 16_000)
        val equalAudio = SpeechAudio(shortArrayOf(1, -2), 16_000)

        assertEquals(audio, equalAudio)
        assertEquals(audio.hashCode(), equalAudio.hashCode())
        assertNotEquals(audio, SpeechAudio(shortArrayOf(-2, 1), 16_000))
        assertNotEquals(audio, SpeechAudio(shortArrayOf(1, -2), 8_000))
    }

    @Test
    fun givenAudio_whenMutatingInputAndReturnedSamples_thenPreservesContent() {
        val samples = shortArrayOf(1, -2)
        val audio = SpeechAudio(samples, 16_000)

        samples[0] = 0
        audio.toShortArray()[1] = 0
        assertEquals(2, audio.size)

        assertEquals(SpeechAudio(shortArrayOf(1, -2), 16_000), audio)
    }
}
