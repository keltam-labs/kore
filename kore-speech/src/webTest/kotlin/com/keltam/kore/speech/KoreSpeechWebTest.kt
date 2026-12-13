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

        assertEquals(SpeechAvailability.Unavailable(reason), recognizer.availability)
        assertEquals(SpeechAvailability.Unavailable(reason), recognizer.checkAvailability())
        assertEquals(
            SpeechEvent.Failure(SpeechError.Unavailable(reason)),
            recognizer.listen(WakeWord("Oye", "Luma"), "es").single(),
        )
    }
}
