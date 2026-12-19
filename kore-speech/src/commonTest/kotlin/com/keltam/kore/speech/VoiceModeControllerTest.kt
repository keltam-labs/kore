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
            recognizer,
            backgroundScope,
            onUpdate = {},
        )
        first.start("es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial("Texto desplazado"))
        runCurrent()

        val oldCallback = recognizer.captureCallback()
        second.start("en")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds + 1)
        oldCallback(SpeechEvent.Final("Final desplazado"))
        recognizer.emit(SpeechEvent.Partial("Still listening"))
        runCurrent()

        assertEquals(VoiceModeState(), first.state)
        assertEquals(VoiceModeEnd.Failed(SpeechError.Replaced), updates.last().ended)
        assertTrue(updates.none { it.utterance != null })
        assertTrue(second.state.isOn)
        assertEquals(VoiceModePhase.Listening, second.state.phase)
        assertEquals("Still listening", second.state.heard)
        assertEquals(listOf("es", "en"), recognizer.languageTags)
        assertEquals(0, recognizer.stopCount)
    }

    @Test
    fun givenUnaFraseEnviada_whenTerminaLaRespuestaYSeReanuda_thenVuelveAEscuchar() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Hola"))
        runCurrent()
        advanceTimeBy(2_001)
        recognizer.emit(SpeechEvent.Final(text = "Hola"))
        runCurrent()

        // Act
        controller.resume()
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        runCurrent()

        // Assert
        assertEquals(2, recognizer.listenCount)
        assertEquals(VoiceModePhase.Listening, controller.state.phase)
        assertEquals("", controller.state.heard)
    }

    @Test
    fun givenEscuchando_whenPasan2MinutosSinVoz_thenSeApagaSoloPorInactividad() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        runCurrent()

        // Act
        advanceTimeBy(VoiceModeController.DefaultIdleTimeout.inWholeMilliseconds + 1)

        // Assert
        assertEquals(VoiceModeEnd.Idle, updates.last().ended)
        assertFalse(controller.state.isOn)
        assertEquals(VoiceModePhase.Off, controller.state.phase)
    }

    @Test
    fun givenEnPausaEsperandoLaRespuesta_whenPasan2Minutos_thenNoSeApaga() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Final(text = "Hola"))
        runCurrent()

        // Act
        advanceTimeBy(VoiceModeController.DefaultIdleTimeout.inWholeMilliseconds * 2)

        // Assert
        assertTrue(controller.state.isOn)
        assertEquals(VoiceModePhase.Paused, controller.state.phase)
        assertNull(updates.last().ended)
    }

    @Test
    fun givenUnaSesionQueTerminaSinOirNada_whenElReconocedorCorta_thenVuelveAEscucharSola() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()
        advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds + 1)

        // Assert
        assertEquals(2, recognizer.listenCount)
        assertTrue(controller.state.isOn)
        assertTrue(updates.none { it.utterance != null || it.ended != null })
        assertTrue(updates.any { it.retryError == SpeechError.NoSpeech })
    }

    @Test
    fun givenElModoVoz_whenElReconocedorFallaSinPermiso_thenSeApagaConElMotivo() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(SpeechEvent.Failure(error = SpeechError.PermissionDenied))
        runCurrent()
        advanceTimeBy(1_000)

        // Assert
        assertEquals(VoiceModeEnd.Failed(error = SpeechError.PermissionDenied), updates.last().ended)
        assertFalse(controller.state.isOn)
        assertEquals(1, recognizer.listenCount)
    }

    @Test
    fun givenEscuchando_whenElUsuarioSaleDelModoVoz_thenSeApagaSinMotivoYLoQueLlegueNoCuenta() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "Hola"))
        runCurrent()

        // Act
        controller.stop()
        advanceTimeBy(5_000)

        // Assert
        assertFalse(controller.state.isOn)
        assertNull(updates.last().ended)
        assertEquals(0, recognizer.stopCount, "salir corta sin pedir el final")
        assertTrue(updates.none { it.utterance != null })
    }

    @Test
    fun givenEscuchando_whenSePausaAlEnviarLoEscrito_thenDejaDeEscucharSinApagarse() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "Hola"))
        runCurrent()

        // Act
        controller.pause()
        advanceTimeBy(5_000)

        // Assert
        assertEquals(VoiceModePhase.Paused, controller.state.phase)
        assertTrue(controller.state.isOn)
        assertEquals(0, recognizer.stopCount)
        assertTrue(updates.none { it.utterance != null })
    }

    @Test
    fun givenEscuchando_whenLleganParcialesYElNivel_thenLoOidoLlegaAlEstadoYElNivelNoLoBorra() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)

        // Act
        recognizer.emit(SpeechEvent.Partial(text = "Crea"))
        recognizer.emit(SpeechEvent.Partial(text = "  Crea un proceso "))
        recognizer.emit(SpeechEvent.Level(value = 0.5f))
        runCurrent()

        // Assert
        assertEquals("Crea un proceso", controller.state.heard)
        assertEquals(0.5f, controller.state.level)
        assertEquals(VoiceModePhase.Listening, controller.state.phase)
    }

    @Test
    fun givenLoOido_whenSePausaOSeApaga_thenSeLimpia() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "Otra"))
        runCurrent()

        // Act
        controller.pause()
        val afterPause = controller.state.heard
        controller.resume()
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "Y otra"))
        runCurrent()
        controller.stop()

        // Assert
        assertEquals("", afterPause)
        assertEquals(VoiceModeState(), controller.state)
    }

    @Test
    fun givenUnIdleCorto_whenLaPreparacionTardaMas_thenLaEsperaEmpiezaAlEscuchar() = runTest {
        val controller = controller().apply { idleTimeout = 500.milliseconds }
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Preparing(progress = 0.2f))
        runCurrent()

        advanceTimeBy(600)
        recognizer.emit(SpeechEvent.Preparing(progress = 0.8f))
        runCurrent()
        assertEquals(VoiceModePhase.Preparing, controller.state.phase)
        assertEquals(0.8f, controller.state.progress)
        assertTrue(updates.none { it.ended != null })
        recognizer.emit(SpeechEvent.Listening)
        runCurrent()
        advanceTimeBy(499)
        assertEquals(VoiceModePhase.Listening, controller.state.phase)
        advanceTimeBy(2)
        assertEquals(VoiceModeEnd.Idle, updates.last().ended)
    }

    @Test
    fun givenUnIdleVencidoAlPedirElFinal_whenSeRepiteNoSpeech_thenTerminaPorInactividad() = runTest {
        val controller = controller().apply {
            idleTimeout = 500.milliseconds
            silence = VoiceSilence(base = 100.milliseconds)
        }
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Level(value = 0.03f))
        recognizer.emit(SpeechEvent.Level(value = 0.5f))
        recognizer.emit(SpeechEvent.Level(value = 0.5f))
        runCurrent()
        assertEquals(VoiceModePhase.Listening, controller.state.phase)
        advanceTimeBy(550)
        assertEquals(1, recognizer.stopCount)
        assertEquals(VoiceModePhase.Transcribing, controller.state.phase)

        recognizer.emit(SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()
        advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds + 1)
        assertEquals(2, recognizer.listenCount)
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()
        advanceTimeBy(150)
        assertEquals(VoiceModeEnd.Idle, updates.last().ended)
    }

    @Test
    fun givenUnMotorQueOmiteListening_whenRepiteNoSpeech_thenLosReintentosNoPosponenElIdle() = runTest {
        val controller = controller().apply { idleTimeout = 500.milliseconds }
        controller.start(languageTag = "es")
        runCurrent()

        recognizer.emit(SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()
        advanceTimeBy(301)
        assertEquals(2, recognizer.listenCount)
        recognizer.emit(SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()
        advanceTimeBy(200)

        assertEquals(VoiceModeEnd.Idle, updates.last().ended)
        assertFalse(controller.state.isOn)
    }
}
