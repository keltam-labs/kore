package com.keltam.kore.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class SpeechAudioTest {
    @Test
    fun givenIndependentSamples_whenComparingAudio_thenUsesSamplesAndSampleRate() {
        val audio = SpeechAudio(
            samples = shortArrayOf(1, -2),
            sampleRate = 16_000,
        )
        val equalAudio = SpeechAudio(
            samples = shortArrayOf(1, -2),
            sampleRate = 16_000,
        )

        assertEquals(
            expected = audio,
            actual = equalAudio,
        )
        assertEquals(
            expected = audio.hashCode(),
            actual = equalAudio.hashCode(),
        )
        assertNotEquals(
            illegal = audio,
            actual = SpeechAudio(
                samples = shortArrayOf(-2, 1),
                sampleRate = 16_000,
            ),
        )
        assertNotEquals(
            illegal = audio,
            actual = SpeechAudio(
                samples = shortArrayOf(1, -2),
                sampleRate = 8_000,
            ),
        )
    }

    @Test
    fun givenAudio_whenMutatingInputAndReturnedSamples_thenPreservesContent() {
        val samples = shortArrayOf(1, -2)
        val audio = SpeechAudio(
            samples = samples,
            sampleRate = 16_000,
        )

        samples[0] = 0
        audio.toShortArray()[1] = 0
        assertEquals(
            expected = 2,
            actual = audio.size,
        )

        assertEquals(
            expected = SpeechAudio(
                samples = shortArrayOf(1, -2),
                sampleRate = 16_000,
            ),
            actual = audio,
        )
    }
}
