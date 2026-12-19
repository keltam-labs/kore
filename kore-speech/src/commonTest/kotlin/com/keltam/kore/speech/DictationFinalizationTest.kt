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
        recognizer.emit(event = SpeechEvent.Transcribing)
        runCurrent()

        advanceTimeBy(delayTimeMillis = 1_999)
        controller.stop()
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        advanceTimeBy(delayTimeMillis = 1)
        runCurrent()

        assertEquals(
            expected = SpeechError.FinalTimeout,
            actual = updates.last().error,
        )
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
    }

    @Test
    fun givenUnDictadoQueEsperaElFinal_whenOtraSesionLoReemplaza_thenSeApagaConElMotivo() = runTest {
        val first = controller(maxDuration = 1.seconds)
        val second = DictationController(
            speechRecognizer = recognizer,
            scope = backgroundScope,
            currentText = { "" },
            onUpdate = {},
        )
        first.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Hola"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 1_001)
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )

        second.start(languageTag = "en")
        runCurrent()

        assertEquals(
            expected = DictationState(),
            actual = first.state,
        )
        assertEquals(
            expected = SpeechError.Replaced,
            actual = updates.last().error,
        )
        assertFalse(actual = updates.last().isFinal)
        assertEquals(
            expected = "Hola",
            actual = field,
        )
        assertTrue(actual = second.state.isListening)
        assertEquals(
            expected = listOf("es", "en"),
            actual = recognizer.languageTags,
        )
    }

    @Test
    fun givenLoOido_whenSeTranscribeLoQueFalta_thenSigueALaVistaYSeLimpiaConElFinal() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "amaso"))
        runCurrent()

        // Act
        controller.stop()
        recognizer.emit(event = SpeechEvent.Transcribing)
        runCurrent()
        val transcribing = controller.state
        recognizer.emit(event = SpeechEvent.Final(text = "amaso y horneo"))
        runCurrent()

        // Assert
        assertEquals(
            expected = "amaso",
            actual = transcribing.heard,
        )
        assertTrue(actual = transcribing.isTranscribing)
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
        assertEquals(
            expected = "amaso y horneo",
            actual = field,
        )
    }

    @Test
    fun givenLoOido_whenLaSesionCierraSinFinal_thenSeLimpia() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "amaso"))
        runCurrent()

        // Act
        recognizer.end()
        runCurrent()

        // Assert
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
    }

    @Test
    fun givenCapturaActiva_whenElMotorTranscribeSinPedirParar_thenIniciaLaEsperaDelFinal() = runTest {
        val controller = controller(finalTimeout = 2.seconds)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Transcribing)
        runCurrent()

        advanceTimeBy(delayTimeMillis = 1_999)
        runCurrent()
        assertTrue(actual = controller.state.isTranscribing)

        advanceTimeBy(delayTimeMillis = 1)
        runCurrent()
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
        assertEquals(
            expected = SpeechError.FinalTimeout,
            actual = updates.last().error,
        )
        assertEquals(
            expected = 0,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenUnFinalDentroDelPlazo_whenLaLimpiezaTarda_thenAceptaElTextoYEsperaParaReabrir() = runTest {
        val engine = ControlledCleanupRecognizer(recognizer = recognizer) {
            emit(value = SpeechEvent.Listening)
            emit(value = SpeechEvent.Transcribing)
            delay(timeMillis = 1999)
            emit(value = SpeechEvent.Final(text = "Hola"))
        }
        val controller = controller(
            finalTimeout = 2.seconds,
            engine = engine,
        )
        controller.start(languageTag = "es")

        try {
            runCurrent()
            advanceTimeBy(delayTimeMillis = 2000)
            runCurrent()
            assertEquals(
                expected = "Hola",
                actual = field,
            )
            assertEquals(
                expected = "Hola",
                actual = updates.single { it.isFinal }.text,
            )
            assertEquals(
                expected = DictationState(),
                actual = controller.state,
            )

            controller.start(languageTag = "es")
            runCurrent()
            advanceTimeBy(delayTimeMillis = 2001)
            runCurrent()
            assertEquals(
                expected = 1,
                actual = engine.listenCount,
            )
            assertTrue(actual = updates.none { it.error == SpeechError.FinalTimeout })
        } finally {
            engine.finishCleanup.complete(value = Unit)
        }

        runCurrent()
        assertEquals(
            expected = 2,
            actual = engine.listenCount,
        )
    }

    @Test
    fun givenUnMotorTranscribiendo_whenVenceYLaLimpiezaTarda_thenAvisaYEsperaParaReabrir() = runTest {
        val engine = ControlledCleanupRecognizer(recognizer = recognizer) {
            emit(value = SpeechEvent.Partial(text = "Hola"))
            emit(value = SpeechEvent.Transcribing)
            awaitCancellation()
        }
        val controller = controller(
            finalTimeout = 2.seconds,
            engine = engine,
        )
        controller.start(languageTag = "es")
        runCurrent()

        try {
            advanceTimeBy(delayTimeMillis = 1_999)
            runCurrent()
            assertTrue(actual = controller.state.isTranscribing)

            advanceTimeBy(delayTimeMillis = 1)
            runCurrent()
            assertTrue(actual = engine.cleaningUp.isCompleted)
            assertEquals(
                expected = SpeechError.FinalTimeout,
                actual = updates.last().error,
            )
            assertEquals(
                expected = DictationState(),
                actual = controller.state,
            )
            assertEquals(
                expected = "Hola",
                actual = field,
            )

            controller.start(languageTag = "es")
            runCurrent()
            advanceTimeBy(delayTimeMillis = 3_000)
            runCurrent()
            assertEquals(
                expected = 1,
                actual = engine.listenCount,
            )
        } finally {
            engine.finishCleanup.complete(value = Unit)
        }

        runCurrent()
        assertEquals(
            expected = 2,
            actual = engine.listenCount,
        )
        assertTrue(actual = controller.state.isListening)
        assertEquals(
            expected = "Hola",
            actual = field,
        )
        assertEquals(
            expected = 1,
            actual = updates.count { it.error == SpeechError.FinalTimeout },
        )
    }

    @Test
    fun givenUnDictadoEnElTope_whenElFinalLlegaDuranteLaEspera_thenPublicaEseFinalUnaSolaVez() = runTest {
        val controller = controller(
            maxDuration = 1.seconds,
            finalTimeout = 1.seconds,
        )
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Hola"))
        runCurrent()

        advanceTimeBy(delayTimeMillis = 1_001)
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        assertTrue(actual = controller.state.isListening)
        recognizer.emit(event = SpeechEvent.Final(text = "Hola Mundo"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 1_000)

        assertEquals(
            expected = "Hola mundo",
            actual = updates.filter { it.isFinal }.single().text,
        )
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
    }

    @Test
    fun givenUnDictadoConUnParcial_whenElMotorNoEnviaElFinalAlVencerElTope_thenFinalizaConElUltimoParcial() = runTest {
        val controller = controller(
            maxDuration = 1.seconds,
            finalTimeout = 1.seconds,
        )
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Hola Mundo"))
        runCurrent()

        advanceTimeBy(delayTimeMillis = 1_001)
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        assertTrue(actual = updates.none { it.isFinal })
        advanceTimeBy(delayTimeMillis = 1_000)
        recognizer.emit(event = SpeechEvent.Final(text = "Resultado tardío"))
        runCurrent()

        val final = updates.filter { it.isFinal }.single()
        assertEquals(
            expected = "Hola mundo",
            actual = final.text,
        )
        assertEquals(
            expected = SpeechError.FinalTimeout,
            actual = final.error,
        )
        assertTrue(actual = final.needsReview)
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
    }

    @Test
    fun givenUnDictadoEnElTope_whenElMotorCierraSinTerminal_thenConsolidaElParcial() = runTest {
        val controller = controller(maxDuration = 1.seconds)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Hola Mundo"))
        runCurrent()

        advanceTimeBy(delayTimeMillis = 1_001)
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        recognizer.end()
        runCurrent()

        val final = updates.filter { it.isFinal }.single()
        assertEquals(
            expected = "Hola mundo",
            actual = final.text,
        )
        assertEquals(
            expected = null,
            actual = final.error,
        )
        assertTrue(actual = final.needsReview)
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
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

        advanceTimeBy(delayTimeMillis = 2_001)

        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        val final = updates.filter { it.isFinal }.single()
        assertEquals(
            expected = "Texto existente",
            actual = final.text,
        )
        assertEquals(
            expected = SpeechError.FinalTimeout,
            actual = final.error,
        )
        assertFalse(actual = final.needsReview)
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
    }
}
