package com.keltam.kore.speech.whisper

import javax.sound.sampled.LineUnavailableException
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WhisperPlatformDesktopTest {
    @Test
    fun givenCadaSistemaYProcesador_whenSePreguntaSiHayWhisper_thenSoloDondeLlamatikTraeSuBinario() {
        // Act / Assert
        assertTrue(
            actual = isWhisperSupported(
                osName = "Mac OS X",
                osArch = "aarch64",
            ),
        )
        assertTrue(
            actual = isWhisperSupported(
                osName = "Windows 11",
                osArch = "amd64",
            ),
        )
        assertTrue(
            actual = isWhisperSupported(
                osName = "Linux",
                osArch = "amd64",
            ),
        )
        assertFalse(
            actual = isWhisperSupported(
                osName = "Mac OS X",
                osArch = "x86_64",
            ),
        )
        assertFalse(
            actual = isWhisperSupported(
                osName = "Windows 11",
                osArch = "aarch64",
            ),
        )
        assertFalse(
            actual = isWhisperSupported(
                osName = "Linux",
                osArch = "aarch64",
            ),
        )
        assertFalse(
            actual = isWhisperSupported(
                osName = "FreeBSD",
                osArch = "amd64",
            ),
        )
    }

    @Test
    fun givenQueLaLibreriaNativaNoCarga_whenSePregunta_thenEsUnFalloDeCarga() {
        // Act / Assert
        assertTrue(actual = isNativeLoadFailure(error = UnsatisfiedLinkError("libllama_jni")))
        assertTrue(actual = isNativeLoadFailure(error = ExceptionInInitializerError()))
        assertFalse(actual = isNativeLoadFailure(error = IllegalStateException()))
    }

    @Test
    fun givenLosMezcladoresQueGraban_whenSoloEstaElDePorDefecto_thenNoHayMicrofono() {
        // Act / Assert
        assertFalse(actual = DesktopMicrophone.hasCaptureDevice(captureMixers = emptyList()))
        assertFalse(
            actual = DesktopMicrophone.hasCaptureDevice(
                captureMixers = listOf(element = "Primary Sound Capture Driver"),
            ),
        )
        assertFalse(
            actual = DesktopMicrophone.hasCaptureDevice(captureMixers = listOf(element = "Default Audio Device")),
        )
        assertTrue(
            actual = DesktopMicrophone.hasCaptureDevice(
                captureMixers = listOf("Default Audio Device", "Micrófono de MacBook Pro"),
            ),
        )
        assertTrue(
            actual = DesktopMicrophone.hasCaptureDevice(
                captureMixers = listOf("Primary Sound Capture Driver", "Micrófono (Realtek Audio)"),
            ),
        )
    }

    @Test
    fun givenLoQueFallaAlAbrirLaEntrada_whenSeTraduce_thenDiceQuePasoConElMicrofono() {
        // Act / Assert
        assertIs<MicrophoneBusyException>(value = DesktopMicrophone.failure(error = LineUnavailableException()))
        assertIs<MicrophoneDeniedException>(value = DesktopMicrophone.failure(error = SecurityException()))
        assertIs<NoMicrophoneException>(
            value = DesktopMicrophone.failure(error = IllegalArgumentException("Line not supported")),
        )
    }

    @Test
    fun givenAccesoDenegado_whenSeCompruebaLaEntrada_thenLoConservaParaLaSesion() {
        val denied = SecurityException()
        val error = assertFailsWith<MicrophoneDeniedException> {
            DesktopMicrophone.checkCapture { throw denied }
        }
        assertSame(
            expected = denied,
            actual = error.cause,
        )
        assertFalse(actual = DesktopMicrophone.checkCapture { throw IllegalArgumentException() })
    }

    @Test
    fun givenOtroFalloAlAbrirLaEntrada_whenSeTraduce_thenQuedaComoEsta() {
        // Arrange
        val error = IllegalStateException("inesperado")

        // Act / Assert
        assertSame(
            expected = error,
            actual = DesktopMicrophone.failure(error = error),
        )
    }
}
