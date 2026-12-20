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
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Transcribing)
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_900)
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Create a process"))
        runCurrent()

        advanceTimeBy(delayTimeMillis = 2_000)
        runCurrent()
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        advanceTimeBy(delayTimeMillis = 4_999)
        recognizer.emit(event = SpeechEvent.Final(text = "Create a new process"))
        runCurrent()

        assertEquals(
            expected = listOf(element = "Create a new process"),
            actual = updates.mapNotNull { it.utterance },
        )
        assertEquals(
            expected = VoiceModePhase.Paused,
            actual = controller.state.phase,
        )
    }

    @Test
    fun givenVoiceMode_whenPausingForTwoSeconds_thenRequestsFinalDeliversAndPauses() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Create"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 1_000)
        recognizer.emit(event = SpeechEvent.Partial(text = "Create a process"))
        runCurrent()

        // Act
        advanceTimeBy(delayTimeMillis = 1_900)
        val beforePause = recognizer.stopCount
        advanceTimeBy(delayTimeMillis = 200)
        val afterPause = recognizer.stopCount
        val audio = SpeechAudio(
            samples = shortArrayOf(1, -2),
            sampleRate = 16_000,
        )
        recognizer.emit(
            event = SpeechEvent.Final(
                text = "Create a process for baking bread",
                audio = audio,
            ),
        )
        runCurrent()

        // Assert
        assertEquals(
            expected = 0,
            actual = beforePause,
            message = "1.9 seconds since the last partial is too short a pause",
        )
        assertEquals(
            expected = 1,
            actual = afterPause,
        )
        val delivered = updates.single { it.utterance != null }
        assertEquals(
            expected = "Create a process for baking bread",
            actual = delivered.utterance,
        )
        assertEquals(
            expected = audio,
            actual = delivered.audio,
        )
        assertEquals(
            expected = VoiceModePhase.Paused,
            actual = controller.state.phase,
        )
        assertTrue(actual = controller.state.isOn)
        assertEquals(
            expected = 1,
            actual = recognizer.listenCount,
            message = "Listening stays paused until the reply ends",
        )
    }

    @Test
    fun givenTranscript_whenSilenceEndsUtterance_thenClearsOnlyAfterFinal() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Create a process"))
        runCurrent()

        // Act
        advanceTimeBy(delayTimeMillis = 2_100)
        val closing = controller.state
        recognizer.emit(event = SpeechEvent.Final(text = "Create a process for baking bread"))
        runCurrent()

        // Assert
        assertEquals(
            expected = VoiceModePhase.Transcribing,
            actual = closing.phase,
        )
        assertEquals(
            expected = "Create a process",
            actual = closing.heard,
        )
        assertEquals(
            expected = VoiceModePhase.Paused,
            actual = controller.state.phase,
        )
        assertEquals(
            expected = "",
            actual = controller.state.heard,
            message = "Do not repeat an utterance already delivered",
        )
        assertEquals(
            expected = "Create a process for baking bread",
            actual = updates.mapNotNull { it.utterance }.single(),
        )
    }

    @Test
    fun givenChunkedEngine_whenFinalArrivesAfterTwentySeconds_thenDeliversOneTurn() = runTest {
        val chunked = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        val controller = controller(recognizer = chunked)
        controller.start(languageTag = "en")
        runCurrent()
        chunked.emit(event = SpeechEvent.Listening)
        chunked.emit(event = SpeechEvent.SpeechEnded)
        runCurrent()

        assertEquals(
            expected = 1,
            actual = chunked.stopCount,
        )
        chunked.emit(event = SpeechEvent.Transcribing)
        runCurrent()
        advanceTimeBy(delayTimeMillis = 20_000)
        chunked.emit(event = SpeechEvent.Final(text = "Create a contact"))
        runCurrent()

        assertEquals(
            expected = listOf(element = "Create a contact"),
            actual = updates.mapNotNull { it.utterance },
        )
        assertEquals(
            expected = VoiceModePhase.Paused,
            actual = controller.state.phase,
        )
        assertEquals(
            expected = 1,
            actual = chunked.listenCount,
        )
    }

    @Test
    fun givenTimelyFinal_whenCleanupDelaysReopening_thenAcceptsTextAndWaits() = runTest {
        val engine = ControlledCleanupRecognizer(recognizer = recognizer) {
            emit(value = SpeechEvent.Listening)
            emit(value = SpeechEvent.SpeechEnded)
            emit(value = SpeechEvent.Transcribing)
            delay(timeMillis = 4999)
            emit(value = SpeechEvent.Final(text = "Hello"))
        }
        val controller = controller(recognizer = engine)
        controller.start(languageTag = "en")

        try {
            runCurrent()
            advanceTimeBy(delayTimeMillis = 5000)
            runCurrent()
            assertEquals(
                expected = listOf(element = "Hello"),
                actual = updates.mapNotNull { it.utterance },
            )
            assertEquals(
                expected = VoiceModePhase.Paused,
                actual = controller.state.phase,
            )

            controller.resume()
            runCurrent()
            advanceTimeBy(delayTimeMillis = 5001)
            runCurrent()
            assertEquals(
                expected = 1,
                actual = engine.listenCount,
            )
            assertTrue(actual = updates.none { it.retryError == SpeechError.FinalTimeout })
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
    fun givenExpiredSession_whenCancellationIsSlow_thenReopensAfterCancellation() = runTest {
        val engine = ControlledCleanupRecognizer(recognizer = recognizer) {
            emit(value = SpeechEvent.Listening)
            emit(value = SpeechEvent.Transcribing)
            awaitCancellation()
        }
        val controller = controller(recognizer = engine)
        controller.start(languageTag = "en")
        runCurrent()

        try {
            advanceTimeBy(delayTimeMillis = 4_999)
            runCurrent()
            assertEquals(
                expected = VoiceModePhase.Transcribing,
                actual = controller.state.phase,
            )
            assertFalse(actual = engine.cleaningUp.isCompleted)

            advanceTimeBy(delayTimeMillis = 1)
            runCurrent()
            assertTrue(actual = engine.cleaningUp.isCompleted)
            assertEquals(
                expected = SpeechError.FinalTimeout,
                actual = updates.last().retryError,
            )
            assertEquals(
                expected = VoiceModePhase.Listening,
                actual = controller.state.phase,
            )
            advanceTimeBy(delayTimeMillis = VoiceModeController.RelistenDelay.inWholeMilliseconds)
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
        assertTrue(actual = updates.none { it.utterance != null })
    }

    @Test
    fun givenLiveEngine_whenRepeatingTranscribing_thenTimesOutFiveSecondsAfterFirstEvent() = runTest {
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Create a contact"))
        recognizer.emit(event = SpeechEvent.SpeechEnded)
        runCurrent()
        advanceTimeBy(delayTimeMillis = 4_000)
        recognizer.emit(event = SpeechEvent.Transcribing)
        runCurrent()

        advanceTimeBy(delayTimeMillis = 4_999)
        recognizer.emit(event = SpeechEvent.Transcribing)
        runCurrent()
        assertEquals(
            expected = VoiceModePhase.Transcribing,
            actual = controller.state.phase,
        )

        advanceTimeBy(delayTimeMillis = 1)
        runCurrent()
        assertEquals(
            expected = SpeechError.FinalTimeout,
            actual = updates.last().retryError,
        )
        advanceTimeBy(delayTimeMillis = VoiceModeController.RelistenDelay.inWholeMilliseconds)
        runCurrent()

        assertTrue(actual = updates.none { it.utterance != null })
        assertEquals(
            expected = "",
            actual = controller.state.heard,
        )
        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = controller.state.phase,
        )
        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )
    }

    @Test
    fun givenDeliveredUtterance_whenTimePasses_thenNeverDeliversAgain() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Hello"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_001)
        recognizer.emit(event = SpeechEvent.Final(text = "Hello"))
        runCurrent()

        // Act
        advanceTimeBy(delayTimeMillis = 30_000)

        // Assert
        assertEquals(
            expected = 1,
            actual = updates.count { it.utterance != null },
        )
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenMisheardCommand_whenDelivering_thenCorrectsCommand() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Hello World"))
        runCurrent()
        val heard = controller.state.heard

        // Act
        advanceTimeBy(delayTimeMillis = 2_001)
        recognizer.emit(event = SpeechEvent.Final(text = "Hello World"))
        runCurrent()

        // Assert
        assertEquals(
            expected = "Hello world",
            actual = heard,
        )
        assertEquals(
            expected = "Hello world",
            actual = updates.mapNotNull { it.utterance }.single(),
        )
    }

    @Test
    fun givenTimelyFailure_whenCleanupIsSlow_thenStopsWithOriginalFailure() = runTest {
        val engine = ControlledCleanupRecognizer(recognizer = recognizer) {
            emit(value = SpeechEvent.Listening)
            emit(value = SpeechEvent.Transcribing)
            delay(timeMillis = 4999)
            emit(value = SpeechEvent.Failure(error = SpeechError.PermissionDenied))
        }
        val controller = controller(recognizer = engine)
        controller.start(languageTag = "en")

        try {
            runCurrent()
            advanceTimeBy(delayTimeMillis = 10_001)
            assertEquals(
                expected = listOf(element = VoiceModeEnd.Failed(error = SpeechError.PermissionDenied)),
                actual = updates.mapNotNull { it.ended },
            )
            assertEquals(
                expected = VoiceModePhase.Off,
                actual = controller.state.phase,
            )
            assertTrue(actual = updates.none { it.retryError == SpeechError.FinalTimeout })
        } finally {
            engine.finishCleanup.complete(value = Unit)
        }
        runCurrent()
    }
}
