package com.gucodero.kore.speech.whisper

import com.gucodero.kore.speech.SpeechError
import com.gucodero.kore.speech.SpeechUnavailableReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WhisperPlatformAndroidTest {
    @Test
    fun givenSupportedAbis_whenCheckingWhisper_thenRequiresAnAbiFromTheAar() {
        for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")) {
            assertTrue(isWhisperSupported(arrayOf("riscv64", abi)))
        }
        assertFalse(isWhisperSupported(arrayOf("riscv64", "armeabi")))
        assertFalse(isWhisperSupported(emptyArray()))
    }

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
