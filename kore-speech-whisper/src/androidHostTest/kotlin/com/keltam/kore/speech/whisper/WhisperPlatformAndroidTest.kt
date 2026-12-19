package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechUnavailableReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WhisperPlatformAndroidTest {
    @Test
    fun givenSupportedAbis_whenCheckingWhisper_thenRequiresAnAbiFromTheAar() {
        for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")) {
            assertTrue(actual = isWhisperSupported(abis = arrayOf("riscv64", abi)))
        }
        assertFalse(actual = isWhisperSupported(abis = arrayOf("riscv64", "armeabi")))
        assertFalse(actual = isWhisperSupported(abis = emptyArray()))
    }

    @Test
    fun givenUnaAbiSinBiblioteca_whenFallaElEnlace_thenWhisperInformaBackendIndisponible() {
        val failure = UnsatisfiedLinkError()
        assertTrue(actual = isNativeLoadFailure(error = failure))
        assertEquals(
            expected = SpeechError.Unavailable(reason = SpeechUnavailableReason.PlatformNotSupported),
            actual = WhisperSpeechErrors.fromModel(error = WhisperUnsupportedException(cause = failure)),
        )
    }
}
