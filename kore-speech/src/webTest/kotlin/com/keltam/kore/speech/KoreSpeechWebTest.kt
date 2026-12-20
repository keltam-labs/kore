package com.keltam.kore.speech

import kotlinx.coroutines.flow.single
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class KoreSpeechWebTest {
    @Test
    fun givenBaseWakeWordRecognizer_whenListening_thenReportsUnsupportedPlatform() = runTest {
        val recognizer = KoreSpeech.wakeWordRecognizer()
        val reason = SpeechUnavailableReason.PlatformNotSupported

        assertEquals(
            expected = SpeechAvailability.Unavailable(reason = reason),
            actual = recognizer.availability,
        )
        assertEquals(
            expected = SpeechAvailability.Unavailable(reason = reason),
            actual = recognizer.checkAvailability(),
        )
        assertEquals(
            expected = SpeechEvent.Failure(error = SpeechError.Unavailable(reason = reason)),
            actual = recognizer
                .listen(
                    wakeWord = WakeWord(
                        greeting = "Hey",
                        name = "Luma",
                    ),
                    languageTag = "es",
                ).single(),
        )
    }
}
