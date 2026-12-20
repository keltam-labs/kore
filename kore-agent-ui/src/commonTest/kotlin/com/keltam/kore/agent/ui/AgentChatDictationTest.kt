package com.keltam.kore.agent.ui

import com.keltam.kore.agent.ui.AgentChatUiIntent.UpdateInput
import com.keltam.kore.speech.FakeSpeechRecognizer
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.SpeechPartialCadence
import com.keltam.kore.test.awaitCondition
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class AgentChatDictationTest {
    @Test
    fun givenRecognizedPartial_whenTyping_thenPreservesDraftAndShowsSpeechFailures(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(
            llm = ScriptedClient(),
            speech = speech,
        ) {
            execUiIntent(intent = UpdateInput(text = "Text"))
            execUiIntent(intent = AgentChatUiIntent.StartDictation)
            awaitCondition { speech.listenCount == 1 }
            speech.emit(event = SpeechEvent.Partial(text = "dictated"))
            awaitCondition { uiState.voice.partial == "dictated" }
            assertEquals(
                expected = "Text dictated",
                actual = uiState.input,
            )
            execUiIntent(intent = UpdateInput(text = "Text dictated typed"))
            awaitCondition { speech.stopCount == 1 }
            speech.emit(event = SpeechEvent.Final(text = "final dictation"))
            awaitCondition { !uiState.voice.dictating }
            assertEquals(
                expected = "Text final dictation typed",
                actual = uiState.input,
            )

            execUiIntent(intent = AgentChatUiIntent.EnableVoiceMode)
            awaitCondition { speech.listenCount == 2 }
            speech.emit(event = SpeechEvent.Partial(text = "Incomplete query"))
            awaitCondition { uiState.voice.partial == "Incomplete query" }
            speech.emit(event = SpeechEvent.Failure(error = SpeechError.PermissionDenied))
            awaitCondition { uiState.voice.error == SpeechError.PermissionDenied }
            assertFalse(actual = uiState.voice.modeActive)
            assertEquals(
                expected = "",
                actual = uiState.voice.partial,
            )
            assertTrue(actual = uiState.items.isEmpty())

            execUiIntent(intent = AgentChatUiIntent.StartDictation)
            awaitCondition { speech.listenCount == 3 }
            speech.emit(event = SpeechEvent.Failure(error = SpeechError.NoSpeech))
            awaitCondition { uiState.voice.error == SpeechError.NoSpeech }
            assertEquals(
                expected = "Text final dictation typed",
                actual = uiState.input,
            )
        }
    }

    @Test
    fun givenQueuedDictationFinal_whenChatIsHiddenBeforeStopRuns_thenPreservesDraft(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(
            llm = ScriptedClient(),
            queueActions = true,
            speech = speech,
        ) { clock ->
            execUiIntent(intent = UpdateInput(text = "Draft"))
            execUiIntent(intent = AgentChatUiIntent.StartDictation)
            clock.runCurrent()
            speech.emit(event = SpeechEvent.Partial(text = "dictated"))
            clock.runCurrent()
            assertEquals(
                expected = "Draft dictated",
                actual = uiState.input,
            )

            onChatHidden()
            assertTrue(actual = uiState.voice.dictating)
            // The intent reader schedules StopListening in another coroutine behind the collector.
            speech.emit(event = SpeechEvent.Partial(text = "later dictation"))
            speech.emit(event = SpeechEvent.Final(text = "final dictation"))
            clock.runCurrent()

            assertFalse(actual = uiState.voice.dictating)
            assertEquals(
                expected = "Draft dictated",
                actual = uiState.input,
            )
        }
    }

    @Test
    fun givenChunkedDictation_whenFinalArrivesTwentySecondsAfterStop_thenUpdatesDraftWithoutError(): TestResult {
        val speech = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        return withChat(
            llm = ScriptedClient(),
            speech = speech,
        ) { clock ->
            execUiIntent(intent = UpdateInput(text = "Draft"))
            execUiIntent(intent = AgentChatUiIntent.StartDictation)
            clock.runCurrent()
            speech.emit(event = SpeechEvent.Partial(text = "dictated"))
            clock.runCurrent()

            execUiIntent(intent = AgentChatUiIntent.StopDictation)
            clock.runCurrent()
            assertEquals(
                expected = 1,
                actual = speech.stopCount,
            )
            speech.emit(event = SpeechEvent.Transcribing)
            clock.runCurrent()
            clock.advanceTimeBy(delayTimeMillis = 20_000)
            clock.runCurrent()
            assertTrue(actual = uiState.voice.transcribing)

            speech.emit(event = SpeechEvent.Final(text = "complete dictation"))
            clock.runCurrent()

            assertEquals(
                expected = "Draft complete dictation",
                actual = uiState.input,
            )
            assertFalse(actual = uiState.voice.dictating)
            assertNull(actual = uiState.voice.error)
        }
    }

    @Test
    fun givenConfiguredFinalTimeout_whenTranscribingRepeats_thenOnlyFirstSignalExtendsDictation(): TestResult {
        val speech = FakeSpeechRecognizer()
        val config = AgentChatConfig(voiceFinalTimeout = 2.seconds)
        return withChat(
            llm = ScriptedClient(),
            config = config,
            speech = speech,
        ) { clock ->
            execUiIntent(intent = AgentChatUiIntent.StartDictation)
            clock.runCurrent()
            execUiIntent(intent = AgentChatUiIntent.StopDictation)
            clock.runCurrent()

            clock.advanceTimeBy(delayTimeMillis = 1_500)
            speech.emit(event = SpeechEvent.Transcribing)
            clock.runCurrent()
            clock.advanceTimeBy(delayTimeMillis = 1_500)
            speech.emit(event = SpeechEvent.Transcribing)
            clock.runCurrent()
            assertTrue(actual = uiState.voice.transcribing)
            assertNull(actual = uiState.voice.error)

            clock.advanceTimeBy(delayTimeMillis = 500)
            clock.runCurrent()
            assertFalse(actual = uiState.voice.dictating)
            assertEquals(
                expected = SpeechError.FinalTimeout,
                actual = uiState.voice.error,
            )
        }
    }

    @Test
    fun givenRecognizerThatNeverFinishes_whenStoppingDictation_thenTimesOutAndKeepsEditableDraft(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(
            llm = ScriptedClient(),
            speech = speech,
        ) { clock ->
            execUiIntent(intent = UpdateInput(text = "Draft"))
            execUiIntent(intent = AgentChatUiIntent.StartDictation)
            clock.runCurrent()
            speech.emit(event = SpeechEvent.Partial(text = "dictated"))
            clock.runCurrent()

            execUiIntent(intent = AgentChatUiIntent.StopDictation)
            clock.runCurrent()
            assertEquals(
                expected = 1,
                actual = speech.stopCount,
            )
            clock.advanceTimeBy(delayTimeMillis = 4_999)
            clock.runCurrent()
            assertTrue(actual = uiState.voice.dictating)
            assertNull(actual = uiState.voice.error)

            clock.advanceTimeBy(delayTimeMillis = 1)
            clock.runCurrent()
            assertFalse(actual = uiState.voice.dictating)
            assertEquals(
                expected = SpeechError.FinalTimeout,
                actual = uiState.voice.error,
            )
            assertEquals(
                expected = "Draft dictated",
                actual = uiState.input,
            )
            speech.stop()
            assertEquals(
                expected = 1,
                actual = speech.stopCount,
            )

            execUiIntent(intent = UpdateInput(text = "Edited draft"))
            clock.runCurrent()
            assertEquals(
                expected = "Edited draft",
                actual = uiState.input,
            )
        }
    }
}
