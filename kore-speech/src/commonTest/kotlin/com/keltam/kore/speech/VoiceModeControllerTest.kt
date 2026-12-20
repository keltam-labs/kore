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
    fun givenSharedRecognizer_whenSecondControllerStarts_thenFirstTurnsOff() = runTest {
        val first = controller()
        val second = VoiceModeController(
            speechRecognizer = recognizer,
            scope = backgroundScope,
            onUpdate = {},
        )
        first.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Replaced text"))
        runCurrent()

        val oldCallback = recognizer.captureCallback()
        second.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        advanceTimeBy(delayTimeMillis = VoiceModeController.RelistenDelay.inWholeMilliseconds + 1)
        oldCallback(SpeechEvent.Final(text = "Replaced final"))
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
    fun givenSentUtterance_whenResumingAfterReply_thenListensAgain() = runTest {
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
    fun givenListening_whenSilentForTwoMinutes_thenTurnsOffDueToInactivity() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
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
    fun givenPausedForReply_whenTwoMinutesPass_thenStaysActive() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Final(text = "Hello"))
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
    fun givenEmptySession_whenRecognizerStops_thenListensAgain() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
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
    fun givenVoiceMode_whenPermissionDenied_thenTurnsOffWithReason() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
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
    fun givenListening_whenExitingVoiceMode_thenStopsWithoutReasonAndIgnoresLateEvents() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Hello"))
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
            message = "Exiting stops without requesting a final result",
        )
        assertTrue(actual = updates.none { it.utterance != null })
    }

    @Test
    fun givenListening_whenPausingToSendText_thenStopsListeningAndStaysActive() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Hello"))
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
    fun givenListening_whenReceivingPartialsAndLevels_thenKeepsTranscriptVisible() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)

        // Act
        recognizer.emit(event = SpeechEvent.Partial(text = "Create"))
        recognizer.emit(event = SpeechEvent.Partial(text = "  Create a process "))
        recognizer.emit(event = SpeechEvent.Level(value = 0.5f))
        runCurrent()

        // Assert
        assertEquals(
            expected = "Create a process",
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
    fun givenTranscript_whenPausingOrStopping_thenClearsTranscript() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Other"))
        runCurrent()

        // Act
        controller.pause()
        val afterPause = controller.state.heard
        controller.resume()
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "And another"))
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
    fun givenShortIdleTimeout_whenPreparationTakesLonger_thenStartsTimerOnListening() = runTest {
        val controller = controller().apply { idleTimeout = 500.milliseconds }
        controller.start(languageTag = "en")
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
    fun givenExpiredIdleTimer_whenRepeatingNoSpeechAfterStop_thenEndsForInactivity() = runTest {
        val controller = controller().apply {
            idleTimeout = 500.milliseconds
            silence = VoiceSilence(base = 100.milliseconds)
        }
        controller.start(languageTag = "en")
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
    fun givenMissingListeningEvent_whenRepeatingNoSpeech_thenRetriesKeepIdleDeadline() = runTest {
        val controller = controller().apply { idleTimeout = 500.milliseconds }
        controller.start(languageTag = "en")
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
