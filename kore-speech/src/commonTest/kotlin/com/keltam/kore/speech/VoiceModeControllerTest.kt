package com.keltam.kore.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
internal class VoiceModeControllerTest : VoiceModeFixture() {
    @Test
    fun givenDosControladoresConElMismoReconocedor_whenElSegundoEmpieza_thenElPrimeroSeApaga() = runTest {
        val first = controller()
        val second = VoiceModeController(
            speechRecognizer = recognizer,
            scope = backgroundScope,
            onUpdate = {},
        )
        first.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Texto desplazado"))
        runCurrent()

        val oldCallback = recognizer.captureCallback()
        second.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        advanceTimeBy(delayTimeMillis = VoiceModeController.RelistenDelay.inWholeMilliseconds + 1)
        oldCallback(SpeechEvent.Final(text = "Final desplazado"))
        recognizer.emit(event = SpeechEvent.Partial(text = "Still listening"))
        runCurrent()

        assertEquals(
            expected = VoiceModeState(),
            actual = first.state,
        )
        assertEquals(
            expected = VoiceModeEnd.Failed(error = SpeechError.Replaced),
            actual = updates.last().ended,
        )
        assertTrue(actual = updates.none { it.utterance != null })
        assertTrue(actual = second.state.isOn)
        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = second.state.phase,
        )
        assertEquals(
            expected = "Still listening",
            actual = second.state.heard,
        )
        assertEquals(
            expected = listOf("es", "en"),
            actual = recognizer.languageTags,
        )
        assertEquals(
            expected = 0,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenUnaFraseEnviada_whenTerminaLaRespuestaYSeReanuda_thenVuelveAEscuchar() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Hola"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_001)
        recognizer.emit(event = SpeechEvent.Final(text = "Hola"))
        runCurrent()

        // Act
        controller.resume()
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        runCurrent()

        // Assert
        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )
        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = controller.state.phase,
        )
        assertEquals(
            expected = "",
            actual = controller.state.heard,
        )
    }

    @Test
    fun givenEscuchando_whenPasan2MinutosSinVoz_thenSeApagaSoloPorInactividad() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        runCurrent()

        // Act
        advanceTimeBy(delayTimeMillis = VoiceModeController.DefaultIdleTimeout.inWholeMilliseconds + 1)

        // Assert
        assertEquals(
            expected = VoiceModeEnd.Idle,
            actual = updates.last().ended,
        )
        assertFalse(actual = controller.state.isOn)
        assertEquals(
            expected = VoiceModePhase.Off,
            actual = controller.state.phase,
        )
    }

    @Test
    fun givenEnPausaEsperandoLaRespuesta_whenPasan2Minutos_thenNoSeApaga() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Final(text = "Hola"))
        runCurrent()

        // Act
        advanceTimeBy(delayTimeMillis = VoiceModeController.DefaultIdleTimeout.inWholeMilliseconds * 2)

        // Assert
        assertTrue(actual = controller.state.isOn)
        assertEquals(
            expected = VoiceModePhase.Paused,
            actual = controller.state.phase,
        )
        assertNull(actual = updates.last().ended)
    }

    @Test
    fun givenUnaSesionQueTerminaSinOirNada_whenElReconocedorCorta_thenVuelveAEscucharSola() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(event = SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()
        advanceTimeBy(delayTimeMillis = VoiceModeController.RelistenDelay.inWholeMilliseconds + 1)

        // Assert
        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )
        assertTrue(actual = controller.state.isOn)
        assertTrue(actual = updates.none { it.utterance != null || it.ended != null })
        assertTrue(actual = updates.any { it.retryError == SpeechError.NoSpeech })
    }

    @Test
    fun givenElModoVoz_whenElReconocedorFallaSinPermiso_thenSeApagaConElMotivo() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(event = SpeechEvent.Failure(error = SpeechError.PermissionDenied))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 1_000)

        // Assert
        assertEquals(
            expected = VoiceModeEnd.Failed(error = SpeechError.PermissionDenied),
            actual = updates.last().ended,
        )
        assertFalse(actual = controller.state.isOn)
        assertEquals(
            expected = 1,
            actual = recognizer.listenCount,
        )
    }

    @Test
    fun givenEscuchando_whenElUsuarioSaleDelModoVoz_thenSeApagaSinMotivoYLoQueLlegueNoCuenta() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Hola"))
        runCurrent()

        // Act
        controller.stop()
        advanceTimeBy(delayTimeMillis = 5_000)

        // Assert
        assertFalse(actual = controller.state.isOn)
        assertNull(actual = updates.last().ended)
        assertEquals(
            expected = 0,
            actual = recognizer.stopCount,
            message = "salir corta sin pedir el final",
        )
        assertTrue(actual = updates.none { it.utterance != null })
    }

    @Test
    fun givenEscuchando_whenSePausaAlEnviarLoEscrito_thenDejaDeEscucharSinApagarse() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Hola"))
        runCurrent()

        // Act
        controller.pause()
        advanceTimeBy(delayTimeMillis = 5_000)

        // Assert
        assertEquals(
            expected = VoiceModePhase.Paused,
            actual = controller.state.phase,
        )
        assertTrue(actual = controller.state.isOn)
        assertEquals(
            expected = 0,
            actual = recognizer.stopCount,
        )
        assertTrue(actual = updates.none { it.utterance != null })
    }

    @Test
    fun givenEscuchando_whenLleganParcialesYElNivel_thenLoOidoLlegaAlEstadoYElNivelNoLoBorra() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)

        // Act
        recognizer.emit(event = SpeechEvent.Partial(text = "Crea"))
        recognizer.emit(event = SpeechEvent.Partial(text = "  Crea un proceso "))
        recognizer.emit(event = SpeechEvent.Level(value = 0.5f))
        runCurrent()

        // Assert
        assertEquals(
            expected = "Crea un proceso",
            actual = controller.state.heard,
        )
        assertEquals(
            expected = 0.5f,
            actual = controller.state.level,
        )
        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = controller.state.phase,
        )
    }

    @Test
    fun givenLoOido_whenSePausaOSeApaga_thenSeLimpia() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Otra"))
        runCurrent()

        // Act
        controller.pause()
        val afterPause = controller.state.heard
        controller.resume()
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Y otra"))
        runCurrent()
        controller.stop()

        // Assert
        assertEquals(
            expected = "",
            actual = afterPause,
        )
        assertEquals(
            expected = VoiceModeState(),
            actual = controller.state,
        )
    }

    @Test
    fun givenUnIdleCorto_whenLaPreparacionTardaMas_thenLaEsperaEmpiezaAlEscuchar() = runTest {
        val controller = controller().apply { idleTimeout = 500.milliseconds }
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Preparing(progress = 0.2f))
        runCurrent()

        advanceTimeBy(delayTimeMillis = 600)
        recognizer.emit(event = SpeechEvent.Preparing(progress = 0.8f))
        runCurrent()
        assertEquals(
            expected = VoiceModePhase.Preparing,
            actual = controller.state.phase,
        )
        assertEquals(
            expected = 0.8f,
            actual = controller.state.progress,
        )
        assertTrue(actual = updates.none { it.ended != null })
        recognizer.emit(event = SpeechEvent.Listening)
        runCurrent()
        advanceTimeBy(delayTimeMillis = 499)
        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = controller.state.phase,
        )
        advanceTimeBy(delayTimeMillis = 2)
        assertEquals(
            expected = VoiceModeEnd.Idle,
            actual = updates.last().ended,
        )
    }

    @Test
    fun givenUnIdleVencidoAlPedirElFinal_whenSeRepiteNoSpeech_thenTerminaPorInactividad() = runTest {
        val controller = controller().apply {
            idleTimeout = 500.milliseconds
            silence = VoiceSilence(base = 100.milliseconds)
        }
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Level(value = 0.03f))
        recognizer.emit(event = SpeechEvent.Level(value = 0.5f))
        recognizer.emit(event = SpeechEvent.Level(value = 0.5f))
        runCurrent()
        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = controller.state.phase,
        )
        advanceTimeBy(delayTimeMillis = 550)
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        assertEquals(
            expected = VoiceModePhase.Transcribing,
            actual = controller.state.phase,
        )

        recognizer.emit(event = SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()
        advanceTimeBy(delayTimeMillis = VoiceModeController.RelistenDelay.inWholeMilliseconds + 1)
        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 150)
        assertEquals(
            expected = VoiceModeEnd.Idle,
            actual = updates.last().ended,
        )
    }

    @Test
    fun givenUnMotorQueOmiteListening_whenRepiteNoSpeech_thenLosReintentosNoPosponenElIdle() = runTest {
        val controller = controller().apply { idleTimeout = 500.milliseconds }
        controller.start(languageTag = "es")
        runCurrent()

        recognizer.emit(event = SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 301)
        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )
        recognizer.emit(event = SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 200)

        assertEquals(
            expected = VoiceModeEnd.Idle,
            actual = updates.last().ended,
        )
        assertFalse(actual = controller.state.isOn)
    }
}
