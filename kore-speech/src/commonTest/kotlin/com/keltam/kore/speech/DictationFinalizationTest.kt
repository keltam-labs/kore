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
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
internal class DictationFinalizationTest : DictationFixture() {
    @Test
    fun givenTranscribing_whenDictationStopsLater_thenKeepsOriginalDeadline() = runTest {
        val controller = controller(finalTimeout = 2.seconds)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Transcribing)
        runCurrent()

        advanceTimeBy(1_999)
        controller.stop()
        assertEquals(1, recognizer.stopCount)
        advanceTimeBy(1)
        runCurrent()

        assertEquals(SpeechError.FinalTimeout, updates.last().error)
        assertEquals(DictationState(), controller.state)
    }

    @Test
    fun givenUnDictadoQueEsperaElFinal_whenOtraSesionLoReemplaza_thenSeApagaConElMotivo() = runTest {
        val first = controller(maxDuration = 1.seconds)
        val second = DictationController(
            recognizer,
            backgroundScope,
            currentText = { "" },
            onUpdate = {},
        )
        first.start("es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial("Hola"))
        runCurrent()
        advanceTimeBy(1_001)
        assertEquals(1, recognizer.stopCount)

        second.start("en")
        runCurrent()

        assertEquals(DictationState(), first.state)
        assertEquals(SpeechError.Replaced, updates.last().error)
        assertFalse(updates.last().isFinal)
        assertEquals("Hola", field)
        assertTrue(second.state.isListening)
        assertEquals(listOf("es", "en"), recognizer.languageTags)
    }

    @Test
    fun givenLoOido_whenSeTranscribeLoQueFalta_thenSigueALaVistaYSeLimpiaConElFinal() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "amaso"))
        runCurrent()

        // Act
        controller.stop()
        recognizer.emit(SpeechEvent.Transcribing)
        runCurrent()
        val transcribing = controller.state
        recognizer.emit(SpeechEvent.Final(text = "amaso y horneo"))
        runCurrent()

        // Assert
        assertEquals("amaso", transcribing.heard)
        assertTrue(transcribing.isTranscribing)
        assertEquals(DictationState(), controller.state)
        assertEquals("amaso y horneo", field)
    }

    @Test
    fun givenLoOido_whenLaSesionCierraSinFinal_thenSeLimpia() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "amaso"))
        runCurrent()

        // Act
        recognizer.end()
        runCurrent()

        // Assert
        assertEquals(DictationState(), controller.state)
    }

    @Test
    fun givenCapturaActiva_whenElMotorTranscribeSinPedirParar_thenIniciaLaEsperaDelFinal() = runTest {
        val controller = controller(finalTimeout = 2.seconds)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Transcribing)
        runCurrent()

        advanceTimeBy(1_999)
        runCurrent()
        assertTrue(controller.state.isTranscribing)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(DictationState(), controller.state)
        assertEquals(SpeechError.FinalTimeout, updates.last().error)
        assertEquals(0, recognizer.stopCount)
    }

    @Test
    fun givenUnFinalDentroDelPlazo_whenLaLimpiezaTarda_thenAceptaElTextoYEsperaParaReabrir() = runTest {
        val engine = ControlledCleanupRecognizer(recognizer) {
            emit(SpeechEvent.Listening)
            emit(SpeechEvent.Transcribing)
            delay(1999)
            emit(SpeechEvent.Final("Hola"))
        }
        val controller = controller(
            finalTimeout = 2.seconds,
            engine = engine,
        )
        controller.start(languageTag = "es")

        try {
            runCurrent()
            advanceTimeBy(2000)
            runCurrent()
            assertEquals("Hola", field)
            assertEquals("Hola", updates.single { it.isFinal }.text)
            assertEquals(DictationState(), controller.state)

            controller.start(languageTag = "es")
            runCurrent()
            advanceTimeBy(2001)
            runCurrent()
            assertEquals(1, engine.listenCount)
            assertTrue(updates.none { it.error == SpeechError.FinalTimeout })
        } finally {
            engine.finishCleanup.complete(Unit)
        }

        runCurrent()
        assertEquals(2, engine.listenCount)
    }

    @Test
    fun givenUnMotorTranscribiendo_whenVenceYLaLimpiezaTarda_thenAvisaYEsperaParaReabrir() = runTest {
        val engine = ControlledCleanupRecognizer(recognizer) {
            emit(SpeechEvent.Partial("Hola"))
            emit(SpeechEvent.Transcribing)
            awaitCancellation()
        }
        val controller = controller(
            finalTimeout = 2.seconds,
            engine = engine,
        )
        controller.start(languageTag = "es")
        runCurrent()

        try {
            advanceTimeBy(1_999)
            runCurrent()
            assertTrue(controller.state.isTranscribing)

            advanceTimeBy(1)
            runCurrent()
            assertTrue(engine.cleaningUp.isCompleted)
            assertEquals(SpeechError.FinalTimeout, updates.last().error)
            assertEquals(DictationState(), controller.state)
            assertEquals("Hola", field)

            controller.start(languageTag = "es")
            runCurrent()
            advanceTimeBy(3_000)
            runCurrent()
            assertEquals(1, engine.listenCount)
        } finally {
            engine.finishCleanup.complete(Unit)
        }

        runCurrent()
        assertEquals(2, engine.listenCount)
        assertTrue(controller.state.isListening)
        assertEquals("Hola", field)
        assertEquals(1, updates.count { it.error == SpeechError.FinalTimeout })
    }

    @Test
    fun givenUnDictadoEnElTope_whenElFinalLlegaDuranteLaEspera_thenPublicaEseFinalUnaSolaVez() = runTest {
        val controller = controller(
            maxDuration = 1.seconds,
            finalTimeout = 1.seconds,
        )
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "Hola"))
        runCurrent()

        advanceTimeBy(1_001)
        assertEquals(1, recognizer.stopCount)
        assertTrue(controller.state.isListening)
        recognizer.emit(SpeechEvent.Final(text = "Hola Mundo"))
        runCurrent()
        advanceTimeBy(1_000)

        assertEquals("Hola mundo", updates.filter { it.isFinal }.single().text)
        assertEquals(DictationState(), controller.state)
    }

    @Test
    fun givenUnDictadoConUnParcial_whenElMotorNoEnviaElFinalAlVencerElTope_thenFinalizaConElUltimoParcial() = runTest {
        val controller = controller(
            maxDuration = 1.seconds,
            finalTimeout = 1.seconds,
        )
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "Hola Mundo"))
        runCurrent()

        advanceTimeBy(1_001)
        assertEquals(1, recognizer.stopCount)
        assertTrue(updates.none { it.isFinal })
        advanceTimeBy(1_000)
        recognizer.emit(SpeechEvent.Final(text = "Resultado tardío"))
        runCurrent()

        val final = updates.filter { it.isFinal }.single()
        assertEquals("Hola mundo", final.text)
        assertEquals(SpeechError.FinalTimeout, final.error)
        assertTrue(final.needsReview)
        assertEquals(DictationState(), controller.state)
    }

    @Test
    fun givenUnDictadoEnElTope_whenElMotorCierraSinTerminal_thenConsolidaElParcial() = runTest {
        val controller = controller(maxDuration = 1.seconds)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial("Hola Mundo"))
        runCurrent()

        advanceTimeBy(1_001)
        assertEquals(1, recognizer.stopCount)
        recognizer.end()
        runCurrent()

        val final = updates.filter { it.isFinal }.single()
        assertEquals("Hola mundo", final.text)
        assertEquals(null, final.error)
        assertTrue(final.needsReview)
        assertEquals(DictationState(), controller.state)
    }

    @Test
    fun givenUnDictadoSinParciales_whenVenceElTopeYNoLlegaElFinal_thenPublicaUnFinalSinRevision() = runTest {
        field = "Texto existente"
        val controller = controller(
            maxDuration = 1.seconds,
            finalTimeout = 1.seconds,
        )
        controller.start(languageTag = "es")
        runCurrent()

        advanceTimeBy(2_001)

        assertEquals(1, recognizer.stopCount)
        val final = updates.filter { it.isFinal }.single()
        assertEquals("Texto existente", final.text)
        assertEquals(SpeechError.FinalTimeout, final.error)
        assertFalse(final.needsReview)
        assertEquals(DictationState(), controller.state)
    }
}
