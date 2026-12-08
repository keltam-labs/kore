package com.gucodero.kore.speech.whisper

import com.gucodero.kore.speech.SpeechError
import com.gucodero.kore.speech.SpeechUnavailableReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WhisperPlatformAndroidTest {
    @Test
    fun givenUnaAbiSinBiblioteca_whenFallaElEnlace_thenWhisperInformaBackendIndisponible() {
        val failure = UnsatisfiedLinkError()
        assertTrue(isNativeLoadFailure(failure))
        assertEquals(
            SpeechError.Unavailable(SpeechUnavailableReason.PlatformNotSupported),
            WhisperSpeechErrors.fromModel(WhisperUnsupportedException(failure)),
        )
    }
}
