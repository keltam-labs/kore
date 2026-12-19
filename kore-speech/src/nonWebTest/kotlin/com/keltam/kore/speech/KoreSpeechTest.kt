package com.keltam.kore.speech

import kotlinx.coroutines.flow.single
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class KoreSpeechTest {
    @Test
    fun givenLaFabricaBase_whenSeIntentaEscuchar_thenInformaElMotorAusente() = runTest {
        val recognizer = KoreSpeech.recognizer()
        val reason = SpeechUnavailableReason.BackendNotConfigured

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
            actual = recognizer.listen(languageTag = "en-GB").single(),
        )
    }

    @Test
    fun givenBaseWakeWordRecognizer_whenListening_thenReportsMissingBackend() = runTest {
        val recognizer = KoreSpeech.wakeWordRecognizer()
        val reason = SpeechUnavailableReason.BackendNotConfigured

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
                        greeting = "Oye",
                        name = "Luma",
                    ),
                    languageTag = "es",
                ).single(),
        )
    }
}
