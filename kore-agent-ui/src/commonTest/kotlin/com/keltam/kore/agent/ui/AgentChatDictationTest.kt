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
            execUiIntent(intent = UpdateInput(text = "Texto"))
            execUiIntent(intent = AgentChatUiIntent.StartDictation)
            awaitCondition { speech.listenCount == 1 }
            speech.emit(event = SpeechEvent.Partial(text = "dictado"))
            awaitCondition { uiState.voice.partial == "dictado" }
            assertEquals(
                expected = "Texto dictado",
                actual = uiState.input,
            )
            execUiIntent(intent = UpdateInput(text = "Texto dictado tecleado"))
            awaitCondition { speech.stopCount == 1 }
            speech.emit(event = SpeechEvent.Final(text = "dictado final"))
            awaitCondition { !uiState.voice.dictating }
            assertEquals(
                expected = "Texto dictado final tecleado",
                actual = uiState.input,
            )

            execUiIntent(intent = AgentChatUiIntent.EnableVoiceMode)
            awaitCondition { speech.listenCount == 2 }
            speech.emit(event = SpeechEvent.Partial(text = "Consulta incompleta"))
            awaitCondition { uiState.voice.partial == "Consulta incompleta" }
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
                expected = "Texto dictado final tecleado",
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
            execUiIntent(intent = UpdateInput(text = "Borrador"))
            execUiIntent(intent = AgentChatUiIntent.StartDictation)
            clock.runCurrent()
            speech.emit(event = SpeechEvent.Partial(text = "dictado"))
            clock.runCurrent()
            assertEquals(
                expected = "Borrador dictado",
                actual = uiState.input,
            )

            onChatHidden()
            assertTrue(actual = uiState.voice.dictating)
            // El lector de intents agenda StopListening en otra corrutina, detrás del colector.
            speech.emit(event = SpeechEvent.Partial(text = "dictado posterior"))
            speech.emit(event = SpeechEvent.Final(text = "dictado final"))
            clock.runCurrent()

            assertFalse(actual = uiState.voice.dictating)
            assertEquals(
                expected = "Borrador dictado",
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
            execUiIntent(intent = UpdateInput(text = "Borrador"))
            execUiIntent(intent = AgentChatUiIntent.StartDictation)
            clock.runCurrent()
            speech.emit(event = SpeechEvent.Partial(text = "dictado"))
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

            speech.emit(event = SpeechEvent.Final(text = "dictado completo"))
            clock.runCurrent()

            assertEquals(
                expected = "Borrador dictado completo",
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
            execUiIntent(intent = UpdateInput(text = "Borrador"))
            execUiIntent(intent = AgentChatUiIntent.StartDictation)
            clock.runCurrent()
            speech.emit(event = SpeechEvent.Partial(text = "dictado"))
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
                expected = "Borrador dictado",
                actual = uiState.input,
            )
            speech.stop()
            assertEquals(
                expected = 1,
                actual = speech.stopCount,
            )

            execUiIntent(intent = UpdateInput(text = "Borrador editado"))
            clock.runCurrent()
            assertEquals(
                expected = "Borrador editado",
                actual = uiState.input,
            )
        }
    }
}
