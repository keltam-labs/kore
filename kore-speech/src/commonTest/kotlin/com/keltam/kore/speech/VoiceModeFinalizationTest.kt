package com.keltam.kore.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
internal class VoiceModeFinalizationTest : VoiceModeFixture() {
    @Test
    fun givenTranscribing_whenSilenceStopsResumedListening_thenAcceptsFinalWithinNewDeadline() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Transcribing)
        runCurrent()
        advanceTimeBy(2_900)
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial("Crea un proceso"))
        runCurrent()

        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(1, recognizer.stopCount)
        advanceTimeBy(4_999)
        recognizer.emit(SpeechEvent.Final("Crea un proceso nuevo"))
        runCurrent()

        assertEquals(listOf("Crea un proceso nuevo"), updates.mapNotNull { it.utterance })
        assertEquals(VoiceModePhase.Paused, controller.state.phase)
    }

    @Test
    fun givenElModoVoz_whenElUsuarioHablaYHaceUnaPausaDe2S_thenPideElFinalEntregaLaFraseYQuedaEnPausa() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Crea"))
        runCurrent()
        advanceTimeBy(1_000)
        recognizer.emit(SpeechEvent.Partial(text = "Crea un proceso"))
        runCurrent()

        // Act
        advanceTimeBy(1_900)
        val beforePause = recognizer.stopCount
        advanceTimeBy(200)
        val afterPause = recognizer.stopCount
        val audio = SpeechAudio(shortArrayOf(1, -2), 16_000)
        recognizer.emit(
            SpeechEvent.Final(
                text = "Crea un proceso para hacer pan",
                audio = audio,
            ),
        )
        runCurrent()

        // Assert
        assertEquals(0, beforePause, "1,9 s desde el último parcial: todavía no es una pausa")
        assertEquals(1, afterPause)
        val delivered = updates.single { it.utterance != null }
        assertEquals("Crea un proceso para hacer pan", delivered.utterance)
        assertEquals(audio, delivered.audio)
        assertEquals(VoiceModePhase.Paused, controller.state.phase)
        assertTrue(controller.state.isOn)
        assertEquals(1, recognizer.listenCount, "en pausa no vuelve a escuchar hasta que termine la respuesta")
    }

    @Test
    fun givenLoOido_whenLaPausaCierraLaFrase_thenSigueALaVistaHastaQueLlegaElFinalYAhiSeLimpia() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Crea un proceso"))
        runCurrent()

        // Act
        advanceTimeBy(2_100)
        val closing = controller.state
        recognizer.emit(SpeechEvent.Final(text = "Crea un proceso para hacer pan"))
        runCurrent()

        // Assert
        assertEquals(VoiceModePhase.Transcribing, closing.phase)
        assertEquals("Crea un proceso", closing.heard)
        assertEquals(VoiceModePhase.Paused, controller.state.phase)
        assertEquals("", controller.state.heard, "la frase ya salió por utterance: no se repite")
        assertEquals("Crea un proceso para hacer pan", updates.mapNotNull { it.utterance }.single())
    }

    @Test
    fun givenUnMotorChunked_whenElFinalLlegaTrasVeinteSegundosDeTranscripcion_thenEntregaUnSoloTurno() = runTest {
        val chunked = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        val controller = controller(chunked)
        controller.start(languageTag = "es")
        runCurrent()
        chunked.emit(SpeechEvent.Listening)
        chunked.emit(SpeechEvent.SpeechEnded)
        runCurrent()

        assertEquals(1, chunked.stopCount)
        chunked.emit(SpeechEvent.Transcribing)
        runCurrent()
        advanceTimeBy(20_000)
        chunked.emit(SpeechEvent.Final("Crea un contacto"))
        runCurrent()

        assertEquals(listOf("Crea un contacto"), updates.mapNotNull { it.utterance })
        assertEquals(VoiceModePhase.Paused, controller.state.phase)
        assertEquals(1, chunked.listenCount)
    }

    @Test
    fun givenUnFinalDentroDelPlazo_whenLaLimpiezaTarda_thenAceptaElTextoYEsperaParaReabrir() = runTest {
        val engine = ControlledCleanupRecognizer(recognizer) {
            emit(SpeechEvent.Listening)
            emit(SpeechEvent.SpeechEnded)
            emit(SpeechEvent.Transcribing)
            delay(4999)
            emit(SpeechEvent.Final("Hola"))
        }
        val controller = controller(engine)
        controller.start(languageTag = "es")

        try {
            runCurrent()
            advanceTimeBy(5000)
            runCurrent()
            assertEquals(listOf("Hola"), updates.mapNotNull { it.utterance })
            assertEquals(VoiceModePhase.Paused, controller.state.phase)

            controller.resume()
            runCurrent()
            advanceTimeBy(5001)
            runCurrent()
            assertEquals(1, engine.listenCount)
            assertTrue(updates.none { it.retryError == SpeechError.FinalTimeout })
        } finally {
            engine.finishCleanup.complete(Unit)
        }

        runCurrent()
        assertEquals(2, engine.listenCount)
    }

    @Test
    fun givenUnaSesionVencida_whenLaCancelacionTarda_thenReabreAlTerminarLaCancelacion() = runTest {
        val engine = ControlledCleanupRecognizer(recognizer) {
            emit(SpeechEvent.Listening)
            emit(SpeechEvent.Transcribing)
            awaitCancellation()
        }
        val controller = controller(engine)
        controller.start(languageTag = "es")
        runCurrent()

        try {
            advanceTimeBy(4_999)
            runCurrent()
            assertEquals(VoiceModePhase.Transcribing, controller.state.phase)
            assertFalse(engine.cleaningUp.isCompleted)

            advanceTimeBy(1)
            runCurrent()
            assertTrue(engine.cleaningUp.isCompleted)
            assertEquals(SpeechError.FinalTimeout, updates.last().retryError)
            assertEquals(VoiceModePhase.Listening, controller.state.phase)
            advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds)
            runCurrent()
            assertEquals(1, engine.listenCount)
        } finally {
            engine.finishCleanup.complete(Unit)
        }

        runCurrent()
        assertEquals(2, engine.listenCount)
        assertTrue(updates.none { it.utterance != null })
    }

    @Test
    fun givenUnMotorLive_whenRepiteTranscribing_thenVenceALosCincoSegundosDeLaPrimeraConfirmacion() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial("Crea un contacto"))
        recognizer.emit(SpeechEvent.SpeechEnded)
        runCurrent()
        advanceTimeBy(4_000)
        recognizer.emit(SpeechEvent.Transcribing)
        runCurrent()

        advanceTimeBy(4_999)
        recognizer.emit(SpeechEvent.Transcribing)
        runCurrent()
        assertEquals(VoiceModePhase.Transcribing, controller.state.phase)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(SpeechError.FinalTimeout, updates.last().retryError)
        advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds)
        runCurrent()

        assertTrue(updates.none { it.utterance != null })
        assertEquals("", controller.state.heard)
        assertEquals(VoiceModePhase.Listening, controller.state.phase)
        assertEquals(2, recognizer.listenCount)
    }

    @Test
    fun givenLaFraseEntregada_whenPasaElTiempo_thenNoSaleDeNuevo() = runTest {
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
        advanceTimeBy(30_000)

        // Assert
        assertEquals(1, updates.count { it.utterance != null })
        assertEquals(1, recognizer.stopCount)
    }

    @Test
    fun givenUnComandoMalOido_whenSeOyeYSeEntrega_thenVaCorregido() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Hola Mundo"))
        runCurrent()
        val heard = controller.state.heard

        // Act
        advanceTimeBy(2_001)
        recognizer.emit(SpeechEvent.Final(text = "Hola Mundo"))
        runCurrent()

        // Assert
        assertEquals("Hola mundo", heard)
        assertEquals("Hola mundo", updates.mapNotNull { it.utterance }.single())
    }

    @Test
    fun givenUnFalloDentroDelPlazo_whenLaLimpiezaTarda_thenSeApagaConElFalloOriginal() = runTest {
        val engine = ControlledCleanupRecognizer(recognizer) {
            emit(SpeechEvent.Listening)
            emit(SpeechEvent.Transcribing)
            delay(4999)
            emit(SpeechEvent.Failure(SpeechError.PermissionDenied))
        }
        val controller = controller(engine)
        controller.start(languageTag = "es")

        try {
            runCurrent()
            advanceTimeBy(10_001)
            assertEquals(listOf(VoiceModeEnd.Failed(SpeechError.PermissionDenied)), updates.mapNotNull { it.ended })
            assertEquals(VoiceModePhase.Off, controller.state.phase)
            assertTrue(updates.none { it.retryError == SpeechError.FinalTimeout })
        } finally {
            engine.finishCleanup.complete(Unit)
        }
        runCurrent()
    }
}
