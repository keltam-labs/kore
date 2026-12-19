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
        val controller = controller(recognizer = recognizer)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Crea un contacto"))
        runCurrent()

        // Act: el reconocedor cierra tras una pausa corta, sin que nadie se lo pida
        recognizer.emit(event = SpeechEvent.Final(text = "Crea un contacto"))
        runCurrent()
        val afterCut = controller.state
        advanceTimeBy(delayTimeMillis = VoiceModeController.ReopenDelay.inWholeMilliseconds + 1)
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "un contacto para mi empresa"))
        runCurrent()
        val heard = controller.state.heard
        advanceTimeBy(delayTimeMillis = 2_001)
        recognizer.emit(event = SpeechEvent.Final(text = "un contacto para mi empresa"))
        runCurrent()

        // Assert
        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = afterCut.phase,
        )
        assertEquals(
            expected = "Crea un contacto",
            actual = afterCut.heard,
            message = "lo oído sigue a la vista",
        )
        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )
        assertEquals(
            expected = "Crea un contacto para mi empresa",
            actual = heard,
        )
        assertEquals(
            expected = "Crea un contacto para mi empresa",
            actual = updates.mapNotNull { it.utterance }.single(),
        )
        assertEquals(
            expected = VoiceModePhase.Paused,
            actual = controller.state.phase,
        )
    }

    @Test
    fun givenUnaSesionQueCerroSola_whenLaReabiertaNoOyeNada_thenEntregaLoOidoUnaVezSinPedirElFinal() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Crea un contacto"))
        recognizer.emit(event = SpeechEvent.Final(text = "Crea un contacto"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = VoiceModeController.ReopenDelay.inWholeMilliseconds + 1)
        recognizer.emit(event = SpeechEvent.Listening)
        runCurrent()

        // Act
        advanceTimeBy(delayTimeMillis = 5_000)

        // Assert
        assertEquals(
            expected = "Crea un contacto",
            actual = updates.mapNotNull { it.utterance }.single(),
        )
        assertEquals(
            expected = 0,
            actual = recognizer.stopCount,
            message = "no hay nada que transcribir en la sesión reabierta",
        )
        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )
    }

    @Test
    fun givenUnaSesionQueCerroSolaSinFinal_whenSigueElSilencio_thenDescartaElParcial() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Hola"))
        runCurrent()

        // Act
        recognizer.end()
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_500)

        // Assert
        assertTrue(actual = updates.none { it.utterance != null })
        assertEquals(
            expected = "",
            actual = controller.state.heard,
        )
        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )
    }

    @Test
    fun givenLaSesionReabierta_whenDaVozPorNivelSinTexto_thenPideSuFinalYSumaLoQueLlegue() = runTest {
        // Arrange: Desktop solo avisa el nivel hasta tener texto
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        repeat(times = 10) { recognizer.emit(event = SpeechEvent.Level(value = 0.02f)) }
        recognizer.emit(event = SpeechEvent.Partial(text = "Crea un contacto"))
        recognizer.emit(event = SpeechEvent.Final(text = "Crea un contacto"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = VoiceModeController.ReopenDelay.inWholeMilliseconds + 1)
        recognizer.emit(event = SpeechEvent.Listening)

        // Act: quien ya hablaba al reabrir no se toma como el ruido de la sala
        repeat(times = 3) {
            recognizer.emit(event = SpeechEvent.Level(value = 0.4f))
            runCurrent()
            advanceTimeBy(delayTimeMillis = 100)
        }
        advanceTimeBy(delayTimeMillis = 2_100)
        recognizer.emit(event = SpeechEvent.Final(text = "para mi empresa"))
        runCurrent()

        // Assert
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        assertEquals(
            expected = "Crea un contacto para mi empresa",
            actual = updates.mapNotNull { it.utterance }.single(),
        )
    }

    @Test
    fun givenLoOido_whenElReconocedorFalla_thenDescartaElParcialYMuestraElMotivo() = runTest {
        val controller = controller()
        for (failure in listOf(
            SpeechError.PermissionDenied,
            SpeechError.ServiceNotAllowed,
            SpeechError.Unavailable(reason = SpeechUnavailableReason.NoMicrophone),
            SpeechError.NoNetwork,
        )) {
            controller.start(languageTag = "es")
            runCurrent()
            recognizer.emit(event = SpeechEvent.Partial(text = "Crea un contacto"))
            recognizer.emit(event = SpeechEvent.SpeechEnded)
            runCurrent()
            recognizer.emit(event = SpeechEvent.Failure(error = failure))
            runCurrent()

            assertEquals(
                expected = VoiceModeEnd.Failed(error = failure),
                actual = updates.last().ended,
            )
            assertEquals(
                expected = VoiceModeState(),
                actual = controller.state,
            )
            assertTrue(actual = updates.none { it.utterance != null })
        }
    }

    @Test
    fun givenLoOido_whenLlegaNoSpeech_thenDescartaElParcialYVuelveAEscuchar() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Crea un contacto"))
        recognizer.emit(event = SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()

        assertTrue(actual = updates.none { it.utterance != null })
        assertEquals(
            expected = "",
            actual = controller.state.heard,
        )
        assertEquals(
            expected = SpeechError.NoSpeech,
            actual = updates.last().retryError,
        )
        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = controller.state.phase,
        )
        advanceTimeBy(delayTimeMillis = VoiceModeController.RelistenDelay.inWholeMilliseconds)
        assertEquals(
            expected = 1,
            actual = recognizer.listenCount,
        )
        runCurrent()
        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )
    }

    @Test
    fun givenPrefijoConfirmado_whenLaContinuacionSoloTranscribeYVence_thenDescartaTodaLaFrase() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Final(text = "Crea un contacto"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = VoiceModeController.ReopenDelay.inWholeMilliseconds)
        runCurrent()

        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )
        assertEquals(
            expected = "Crea un contacto",
            actual = controller.state.heard,
        )
        recognizer.emit(event = SpeechEvent.Transcribing)
        runCurrent()
        assertEquals(
            expected = VoiceModePhase.Transcribing,
            actual = controller.state.phase,
        )

        advanceTimeBy(delayTimeMillis = 5_000)
        runCurrent()

        assertTrue(actual = updates.none { it.utterance != null })
        assertEquals(
            expected = "",
            actual = controller.state.heard,
        )
        assertEquals(
            expected = SpeechError.FinalTimeout,
            actual = updates.last().retryError,
        )
        advanceTimeBy(delayTimeMillis = VoiceModeController.RelistenDelay.inWholeMilliseconds)
        runCurrent()
        assertEquals(
            expected = 3,
            actual = recognizer.listenCount,
        )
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
        recognizer.emit(event = SpeechEvent.Final(text = "Hola Mundo"))
        advanceTimeBy(delayTimeMillis = 101)
        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )

        if (!deliversPrefix) {
            recognizer.emit(event = SpeechEvent.Listening)
            recognizer.emit(event = SpeechEvent.SpeechEnded)
            recognizer.emit(event = SpeechEvent.Transcribing)
        }
        recognizer.emit(event = SpeechEvent.Failure(error = SpeechError.PermissionDenied))
        runCurrent()

        assertEquals(
            expected = if (deliversPrefix) listOf(element = "Hola mundo") else emptyList(),
            actual = updates.mapNotNull { it.utterance },
        )
        if (deliversPrefix) {
            assertEquals(
                expected = "Hola mundo",
                actual = updates[updates.lastIndex - 1].utterance,
            )
        }
        assertEquals(
            expected = VoiceModeEnd.Failed(error = SpeechError.PermissionDenied),
            actual = updates.last().ended,
        )
        assertEquals(
            expected = VoiceModePhase.Off,
            actual = controller.state.phase,
        )
    }

    @Test
    fun givenPrefijoConfirmado_whenSoloLleganSpeechEndedYNoSpeech_thenEntregaElPrefijo() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Final(text = "Hola Mundo"))
        advanceTimeBy(delayTimeMillis = 101)
        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )

        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.SpeechEnded)
        recognizer.emit(event = SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()

        assertEquals(
            expected = listOf(element = "Hola mundo"),
            actual = updates.mapNotNull { it.utterance },
        )
        assertEquals(
            expected = VoiceModePhase.Paused,
            actual = controller.state.phase,
        )
    }
}
