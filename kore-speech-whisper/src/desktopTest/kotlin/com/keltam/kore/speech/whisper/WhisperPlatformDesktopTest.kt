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
            isWhisperSupported(
                osName = "Mac OS X",
                osArch = "aarch64",
            ),
        )
        assertTrue(
            isWhisperSupported(
                osName = "Windows 11",
                osArch = "amd64",
            ),
        )
        assertTrue(
            isWhisperSupported(
                osName = "Linux",
                osArch = "amd64",
            ),
        )
        assertFalse(
            isWhisperSupported(
                osName = "Mac OS X",
                osArch = "x86_64",
            ),
        )
        assertFalse(
            isWhisperSupported(
                osName = "Windows 11",
                osArch = "aarch64",
            ),
        )
        assertFalse(
            isWhisperSupported(
                osName = "Linux",
                osArch = "aarch64",
            ),
        )
        assertFalse(
            isWhisperSupported(
                osName = "FreeBSD",
                osArch = "amd64",
            ),
        )
    }

    @Test
    fun givenQueLaLibreriaNativaNoCarga_whenSePregunta_thenEsUnFalloDeCarga() {
        // Act / Assert
        assertTrue(isNativeLoadFailure(UnsatisfiedLinkError("libllama_jni")))
        assertTrue(isNativeLoadFailure(ExceptionInInitializerError()))
        assertFalse(isNativeLoadFailure(IllegalStateException()))
    }

    @Test
    fun givenLosMezcladoresQueGraban_whenSoloEstaElDePorDefecto_thenNoHayMicrofono() {
        // Act / Assert
        assertFalse(DesktopMicrophone.hasCaptureDevice(captureMixers = emptyList()))
        assertFalse(DesktopMicrophone.hasCaptureDevice(captureMixers = listOf("Primary Sound Capture Driver")))
        assertFalse(DesktopMicrophone.hasCaptureDevice(captureMixers = listOf("Default Audio Device")))
        assertTrue(
            DesktopMicrophone.hasCaptureDevice(
                captureMixers = listOf("Default Audio Device", "Micrófono de MacBook Pro"),
            ),
        )
        assertTrue(
            DesktopMicrophone.hasCaptureDevice(
                captureMixers = listOf("Primary Sound Capture Driver", "Micrófono (Realtek Audio)"),
            ),
        )
    }

    @Test
    fun givenLoQueFallaAlAbrirLaEntrada_whenSeTraduce_thenDiceQuePasoConElMicrofono() {
        // Act / Assert
        assertIs<MicrophoneBusyException>(DesktopMicrophone.failure(LineUnavailableException()))
        assertIs<MicrophoneDeniedException>(DesktopMicrophone.failure(SecurityException()))
        assertIs<NoMicrophoneException>(DesktopMicrophone.failure(IllegalArgumentException("Line not supported")))
    }

    @Test
    fun givenAccesoDenegado_whenSeCompruebaLaEntrada_thenLoConservaParaLaSesion() {
        val denied = SecurityException()
        val error = assertFailsWith<MicrophoneDeniedException> {
            DesktopMicrophone.checkCapture { throw denied }
        }
        assertSame(denied, error.cause)
        assertFalse(DesktopMicrophone.checkCapture { throw IllegalArgumentException() })
    }

    @Test
    fun givenOtroFalloAlAbrirLaEntrada_whenSeTraduce_thenQuedaComoEsta() {
        // Arrange
        val error = IllegalStateException("inesperado")

        // Act / Assert
        assertSame(error, DesktopMicrophone.failure(error))
    }
}
