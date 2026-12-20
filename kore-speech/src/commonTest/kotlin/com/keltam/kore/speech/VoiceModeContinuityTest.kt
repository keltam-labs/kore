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
    // A session ending on its own does not end the utterance.

    @Test
    fun givenReplayedAudio_whenReopeningDuringSpeech_thenJoinsWithoutLossOrDuplication() = runTest {
        // Arrange
        val recognizer = FakeSpeechRecognizer(replaysOverlap = true)
        val controller = controller(recognizer = recognizer)
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Create a contact"))
        runCurrent()

        // Act by letting the recognizer close after a short pause without a stop request.
        recognizer.emit(event = SpeechEvent.Final(text = "Create a contact"))
        runCurrent()
        val afterCut = controller.state
        advanceTimeBy(delayTimeMillis = VoiceModeController.ReopenDelay.inWholeMilliseconds + 1)
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "a contact for my company"))
        runCurrent()
        val heard = controller.state.heard
        advanceTimeBy(delayTimeMillis = 2_001)
        recognizer.emit(event = SpeechEvent.Final(text = "a contact for my company"))
        runCurrent()

        // Assert
        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = afterCut.phase,
        )
        assertEquals(
            expected = "Create a contact",
            actual = afterCut.heard,
            message = "The transcript stays visible",
        )
        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )
        assertEquals(
            expected = "Create a contact for my company",
            actual = heard,
        )
        assertEquals(
            expected = "Create a contact for my company",
            actual = updates.mapNotNull { it.utterance }.single(),
        )
        assertEquals(
            expected = VoiceModePhase.Paused,
            actual = controller.state.phase,
        )
    }

    @Test
    fun givenAutomaticClosure_whenReopeningInSilence_thenDeliversOnceWithoutRequestingFinal() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Create a contact"))
        recognizer.emit(event = SpeechEvent.Final(text = "Create a contact"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = VoiceModeController.ReopenDelay.inWholeMilliseconds + 1)
        recognizer.emit(event = SpeechEvent.Listening)
        runCurrent()

        // Act
        advanceTimeBy(delayTimeMillis = 5_000)

        // Assert
        assertEquals(
            expected = "Create a contact",
            actual = updates.mapNotNull { it.utterance }.single(),
        )
        assertEquals(
            expected = 0,
            actual = recognizer.stopCount,
            message = "The reopened session has nothing to transcribe",
        )
        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )
    }

    @Test
    fun givenClosureWithoutFinal_whenSilenceContinues_thenDiscardsPartial() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Hello"))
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
    fun givenReopenedSession_whenDetectingSpeechWithoutText_thenRequestsAndAppendsFinal() = runTest {
        // Arrange with Desktop reporting only levels until text arrives.
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        repeat(times = 10) { recognizer.emit(event = SpeechEvent.Level(value = 0.02f)) }
        recognizer.emit(event = SpeechEvent.Partial(text = "Create a contact"))
        recognizer.emit(event = SpeechEvent.Final(text = "Create a contact"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = VoiceModeController.ReopenDelay.inWholeMilliseconds + 1)
        recognizer.emit(event = SpeechEvent.Listening)

        // Act by reopening during speech so it does not count as room noise.
        repeat(times = 3) {
            recognizer.emit(event = SpeechEvent.Level(value = 0.4f))
            runCurrent()
            advanceTimeBy(delayTimeMillis = 100)
        }
        advanceTimeBy(delayTimeMillis = 2_100)
        recognizer.emit(event = SpeechEvent.Final(text = "for my company"))
        runCurrent()

        // Assert
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        assertEquals(
            expected = "Create a contact for my company",
            actual = updates.mapNotNull { it.utterance }.single(),
        )
    }

    @Test
    fun givenTranscript_whenRecognitionFails_thenDiscardsPartialAndReportsReason() = runTest {
        val controller = controller()
        for (failure in listOf(
            SpeechError.PermissionDenied,
            SpeechError.ServiceNotAllowed,
            SpeechError.Unavailable(reason = SpeechUnavailableReason.NoMicrophone),
            SpeechError.NoNetwork,
        )) {
            controller.start(languageTag = "en")
            runCurrent()
            recognizer.emit(event = SpeechEvent.Partial(text = "Create a contact"))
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
    fun givenTranscript_whenNoSpeech_thenDiscardsPartialAndListensAgain() = runTest {
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Create a contact"))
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
    fun givenConfirmedPrefix_whenContinuationTranscriptionTimesOut_thenDiscardsUtterance() = runTest {
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Final(text = "Create a contact"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = VoiceModeController.ReopenDelay.inWholeMilliseconds)
        runCurrent()

        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )
        assertEquals(
            expected = "Create a contact",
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
    fun givenConfirmedPrefix_whenSilentContinuationFails_thenDeliversBeforeStopping() =
        assertFatalContinuation(deliversPrefix = true)

    @Test
    fun givenConfirmedPrefix_whenTranscribingContinuationFails_thenDiscardsUtterance() =
        assertFatalContinuation(deliversPrefix = false)

    private fun assertFatalContinuation(deliversPrefix: Boolean) = runTest {
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Final(text = "Hello World"))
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
            expected = if (deliversPrefix) listOf(element = "Hello world") else emptyList(),
            actual = updates.mapNotNull { it.utterance },
        )
        if (deliversPrefix) {
            assertEquals(
                expected = "Hello world",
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
    fun givenConfirmedPrefix_whenOnlySpeechEndedAndNoSpeechArrive_thenDeliversPrefix() = runTest {
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Final(text = "Hello World"))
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
            expected = listOf(element = "Hello world"),
            actual = updates.mapNotNull { it.utterance },
        )
        assertEquals(
            expected = VoiceModePhase.Paused,
            actual = controller.state.phase,
        )
    }
}
