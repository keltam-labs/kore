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

        assertEquals(SpeechAvailability.Unavailable(reason), recognizer.availability)
        assertEquals(SpeechAvailability.Unavailable(reason), recognizer.checkAvailability())
        assertEquals(SpeechEvent.Failure(SpeechError.Unavailable(reason)), recognizer.listen("en-GB").single())
    }

    @Test
    fun givenBaseWakeWordRecognizer_whenListening_thenReportsMissingBackend() = runTest {
        val recognizer = KoreSpeech.wakeWordRecognizer()
        val reason = SpeechUnavailableReason.BackendNotConfigured

        assertEquals(SpeechAvailability.Unavailable(reason), recognizer.availability)
        assertEquals(SpeechAvailability.Unavailable(reason), recognizer.checkAvailability())
        assertEquals(
            SpeechEvent.Failure(SpeechError.Unavailable(reason)),
            recognizer.listen(WakeWord("Oye", "Luma"), "es").single(),
        )
    }
}
