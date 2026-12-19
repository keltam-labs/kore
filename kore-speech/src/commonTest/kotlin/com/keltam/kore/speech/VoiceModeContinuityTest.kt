package com.keltam.kore.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
internal class VoiceModeContinuityTest : VoiceModeFixture() {
    // --- una sesión que termina sola no termina la frase ---

    @Test
    fun givenUnReconocedorQueRepiteAudioAlReabrir_whenSigueHablando_thenReabreYConcatenaSinPerderNiRepetir() = runTest {
        // Arrange
        val recognizer = FakeSpeechRecognizer(replaysOverlap = true)
        val controller = controller(recognizer)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Crea un contacto"))
        runCurrent()

        // Act: el reconocedor cierra tras una pausa corta, sin que nadie se lo pida
        recognizer.emit(SpeechEvent.Final(text = "Crea un contacto"))
        runCurrent()
        val afterCut = controller.state
        advanceTimeBy(VoiceModeController.ReopenDelay.inWholeMilliseconds + 1)
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "un contacto para mi empresa"))
        runCurrent()
        val heard = controller.state.heard
        advanceTimeBy(2_001)
        recognizer.emit(SpeechEvent.Final(text = "un contacto para mi empresa"))
        runCurrent()

        // Assert
        assertEquals(VoiceModePhase.Listening, afterCut.phase)
        assertEquals("Crea un contacto", afterCut.heard, "lo oído sigue a la vista")
        assertEquals(2, recognizer.listenCount)
        assertEquals("Crea un contacto para mi empresa", heard)
        assertEquals("Crea un contacto para mi empresa", updates.mapNotNull { it.utterance }.single())
        assertEquals(VoiceModePhase.Paused, controller.state.phase)
    }

    @Test
    fun givenUnaSesionQueCerroSola_whenLaReabiertaNoOyeNada_thenEntregaLoOidoUnaVezSinPedirElFinal() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Crea un contacto"))
        recognizer.emit(SpeechEvent.Final(text = "Crea un contacto"))
        runCurrent()
        advanceTimeBy(VoiceModeController.ReopenDelay.inWholeMilliseconds + 1)
        recognizer.emit(SpeechEvent.Listening)
        runCurrent()

        // Act
        advanceTimeBy(5_000)

        // Assert
        assertEquals("Crea un contacto", updates.mapNotNull { it.utterance }.single())
        assertEquals(0, recognizer.stopCount, "no hay nada que transcribir en la sesión reabierta")
        assertEquals(2, recognizer.listenCount)
    }

    @Test
    fun givenUnaSesionQueCerroSolaSinFinal_whenSigueElSilencio_thenDescartaElParcial() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Hola"))
        runCurrent()

        // Act
        recognizer.end()
        runCurrent()
        advanceTimeBy(2_500)

        // Assert
        assertTrue(updates.none { it.utterance != null })
        assertEquals("", controller.state.heard)
        assertEquals(2, recognizer.listenCount)
    }

    @Test
    fun givenLaSesionReabierta_whenDaVozPorNivelSinTexto_thenPideSuFinalYSumaLoQueLlegue() = runTest {
        // Arrange: Desktop solo avisa el nivel hasta tener texto
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        repeat(10) { recognizer.emit(SpeechEvent.Level(value = 0.02f)) }
        recognizer.emit(SpeechEvent.Partial(text = "Crea un contacto"))
        recognizer.emit(SpeechEvent.Final(text = "Crea un contacto"))
        runCurrent()
        advanceTimeBy(VoiceModeController.ReopenDelay.inWholeMilliseconds + 1)
        recognizer.emit(SpeechEvent.Listening)

        // Act: quien ya hablaba al reabrir no se toma como el ruido de la sala
        repeat(3) {
            recognizer.emit(SpeechEvent.Level(value = 0.4f))
            runCurrent()
            advanceTimeBy(100)
        }
        advanceTimeBy(2_100)
        recognizer.emit(SpeechEvent.Final(text = "para mi empresa"))
        runCurrent()

        // Assert
        assertEquals(1, recognizer.stopCount)
        assertEquals("Crea un contacto para mi empresa", updates.mapNotNull { it.utterance }.single())
    }

    @Test
    fun givenLoOido_whenElReconocedorFalla_thenDescartaElParcialYMuestraElMotivo() = runTest {
        val controller = controller()
        for (failure in listOf(
            SpeechError.PermissionDenied,
            SpeechError.ServiceNotAllowed,
            SpeechError.Unavailable(SpeechUnavailableReason.NoMicrophone),
            SpeechError.NoNetwork,
        )) {
            controller.start(languageTag = "es")
            runCurrent()
            recognizer.emit(SpeechEvent.Partial("Crea un contacto"))
            recognizer.emit(SpeechEvent.SpeechEnded)
            runCurrent()
            recognizer.emit(SpeechEvent.Failure(failure))
            runCurrent()

            assertEquals(VoiceModeEnd.Failed(failure), updates.last().ended)
            assertEquals(VoiceModeState(), controller.state)
            assertTrue(updates.none { it.utterance != null })
        }
    }

    @Test
    fun givenLoOido_whenLlegaNoSpeech_thenDescartaElParcialYVuelveAEscuchar() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial("Crea un contacto"))
        recognizer.emit(SpeechEvent.Failure(SpeechError.NoSpeech))
        runCurrent()

        assertTrue(updates.none { it.utterance != null })
        assertEquals("", controller.state.heard)
        assertEquals(SpeechError.NoSpeech, updates.last().retryError)
        assertEquals(VoiceModePhase.Listening, controller.state.phase)
        advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds)
        assertEquals(1, recognizer.listenCount)
        runCurrent()
        assertEquals(2, recognizer.listenCount)
    }

    @Test
    fun givenPrefijoConfirmado_whenLaContinuacionSoloTranscribeYVence_thenDescartaTodaLaFrase() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Final("Crea un contacto"))
        runCurrent()
        advanceTimeBy(VoiceModeController.ReopenDelay.inWholeMilliseconds)
        runCurrent()

        assertEquals(2, recognizer.listenCount)
        assertEquals("Crea un contacto", controller.state.heard)
        recognizer.emit(SpeechEvent.Transcribing)
        runCurrent()
        assertEquals(VoiceModePhase.Transcribing, controller.state.phase)

        advanceTimeBy(5_000)
        runCurrent()

        assertTrue(updates.none { it.utterance != null })
        assertEquals("", controller.state.heard)
        assertEquals(SpeechError.FinalTimeout, updates.last().retryError)
        advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds)
        runCurrent()
        assertEquals(3, recognizer.listenCount)
    }

    @Test
    fun givenPrefijoConfirmado_whenLaContinuacionFallaSinVoz_thenEntregaAntesDeApagarse() =
        assertFatalContinuation(deliversPrefix = true)

    @Test
    fun givenPrefijoConfirmado_whenLaContinuacionTranscribeYFalla_thenDescartaLaFrase() =
        assertFatalContinuation(deliversPrefix = false)

    private fun assertFatalContinuation(deliversPrefix: Boolean) = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Final("Hola Mundo"))
        advanceTimeBy(101)
        assertEquals(2, recognizer.listenCount)

        if (!deliversPrefix) {
            recognizer.emit(SpeechEvent.Listening)
            recognizer.emit(SpeechEvent.SpeechEnded)
            recognizer.emit(SpeechEvent.Transcribing)
        }
        recognizer.emit(SpeechEvent.Failure(SpeechError.PermissionDenied))
        runCurrent()

        assertEquals(if (deliversPrefix) listOf("Hola mundo") else emptyList(), updates.mapNotNull { it.utterance })
        if (deliversPrefix) {
            assertEquals("Hola mundo", updates[updates.lastIndex - 1].utterance)
        }
        assertEquals(VoiceModeEnd.Failed(SpeechError.PermissionDenied), updates.last().ended)
        assertEquals(VoiceModePhase.Off, controller.state.phase)
    }

    @Test
    fun givenPrefijoConfirmado_whenSoloLleganSpeechEndedYNoSpeech_thenEntregaElPrefijo() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Final("Hola Mundo"))
        advanceTimeBy(101)
        assertEquals(2, recognizer.listenCount)

        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.SpeechEnded)
        recognizer.emit(SpeechEvent.Failure(SpeechError.NoSpeech))
        runCurrent()

        assertEquals(listOf("Hola mundo"), updates.mapNotNull { it.utterance })
        assertEquals(VoiceModePhase.Paused, controller.state.phase)
    }
}
