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
        controller.start(languageTag = "en")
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
    fun givenPendingFinal_whenReplaced_thenTurnsOffWithReason() = runTest {
        val first = controller(maxDuration = 1.seconds)
        val second = DictationController(
            speechRecognizer = recognizer,
            scope = backgroundScope,
            currentText = { "" },
            onUpdate = {},
        )
        first.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Hello"))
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
            expected = "Hello",
            actual = field,
        )
        assertTrue(actual = second.state.isListening)
        assertEquals(
            expected = listOf("es", "en"),
            actual = recognizer.languageTags,
        )
    }

    @Test
    fun givenTranscript_whenTranscribingRemainder_thenStaysVisibleUntilFinal() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "knead"))
        runCurrent()

        // Act
        controller.stop()
        recognizer.emit(event = SpeechEvent.Transcribing)
        runCurrent()
        val transcribing = controller.state
        recognizer.emit(event = SpeechEvent.Final(text = "knead and bake"))
        runCurrent()

        // Assert
        assertEquals(
            expected = "knead",
            actual = transcribing.heard,
        )
        assertTrue(actual = transcribing.isTranscribing)
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
        assertEquals(
            expected = "knead and bake",
            actual = field,
        )
    }

    @Test
    fun givenTranscript_whenSessionEndsWithoutFinal_thenClearsTranscript() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "knead"))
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
    fun givenActiveCapture_whenEngineStartsTranscribing_thenStartsFinalTimeout() = runTest {
        val controller = controller(finalTimeout = 2.seconds)
        controller.start(languageTag = "en")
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
    fun givenTimelyFinal_whenCleanupDelaysReopening_thenAcceptsTextAndWaits() = runTest {
        val engine = ControlledCleanupRecognizer(recognizer = recognizer) {
            emit(value = SpeechEvent.Listening)
            emit(value = SpeechEvent.Transcribing)
            delay(timeMillis = 1999)
            emit(value = SpeechEvent.Final(text = "Hello"))
        }
        val controller = controller(
            finalTimeout = 2.seconds,
            engine = engine,
        )
        controller.start(languageTag = "en")

        try {
            runCurrent()
            advanceTimeBy(delayTimeMillis = 2000)
            runCurrent()
            assertEquals(
                expected = "Hello",
                actual = field,
            )
            assertEquals(
                expected = "Hello",
                actual = updates.single { it.isFinal }.text,
            )
            assertEquals(
                expected = DictationState(),
                actual = controller.state,
            )

            controller.start(languageTag = "en")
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
    fun givenTranscribingEngine_whenTimeoutAndSlowCleanup_thenReportsTimeoutAndWaits() = runTest {
        val engine = ControlledCleanupRecognizer(recognizer = recognizer) {
            emit(value = SpeechEvent.Partial(text = "Hello"))
            emit(value = SpeechEvent.Transcribing)
            awaitCancellation()
        }
        val controller = controller(
            finalTimeout = 2.seconds,
            engine = engine,
        )
        controller.start(languageTag = "en")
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
                expected = "Hello",
                actual = field,
            )

            controller.start(languageTag = "en")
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
            expected = "Hello",
            actual = field,
        )
        assertEquals(
            expected = 1,
            actual = updates.count { it.error == SpeechError.FinalTimeout },
        )
    }

    @Test
    fun givenDictationLimit_whenFinalArrivesInTime_thenPublishesFinalOnce() = runTest {
        val controller = controller(
            maxDuration = 1.seconds,
            finalTimeout = 1.seconds,
        )
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Hello"))
        runCurrent()

        advanceTimeBy(delayTimeMillis = 1_001)
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        assertTrue(actual = controller.state.isListening)
        recognizer.emit(event = SpeechEvent.Final(text = "Hello World"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 1_000)

        assertEquals(
            expected = "Hello world",
            actual = updates.filter { it.isFinal }.single().text,
        )
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
    }

    @Test
    fun givenPartialResult_whenLimitReachedWithoutFinal_thenUsesLastPartial() = runTest {
        val controller = controller(
            maxDuration = 1.seconds,
            finalTimeout = 1.seconds,
        )
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Hello World"))
        runCurrent()

        advanceTimeBy(delayTimeMillis = 1_001)
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        assertTrue(actual = updates.none { it.isFinal })
        advanceTimeBy(delayTimeMillis = 1_000)
        recognizer.emit(event = SpeechEvent.Final(text = "Late result"))
        runCurrent()

        val final = updates.filter { it.isFinal }.single()
        assertEquals(
            expected = "Hello world",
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
    fun givenDictationLimit_whenSessionEndsWithoutTerminal_thenCommitsPartial() = runTest {
        val controller = controller(maxDuration = 1.seconds)
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Hello World"))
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
            expected = "Hello world",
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
    fun givenNoPartials_whenLimitReachedWithoutFinal_thenFinishesWithoutReview() = runTest {
        field = "Existing text"
        val controller = controller(
            maxDuration = 1.seconds,
            finalTimeout = 1.seconds,
        )
        controller.start(languageTag = "en")
        runCurrent()

        advanceTimeBy(delayTimeMillis = 2_001)

        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        val final = updates.filter { it.isFinal }.single()
        assertEquals(
            expected = "Existing text",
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
