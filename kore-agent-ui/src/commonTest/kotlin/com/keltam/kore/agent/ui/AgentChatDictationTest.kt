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
            ScriptedClient(),
            speech = speech,
        ) {
            execUiIntent(UpdateInput("Texto"))
            execUiIntent(AgentChatUiIntent.StartDictation)
            awaitCondition { speech.listenCount == 1 }
            speech.emit(SpeechEvent.Partial("dictado"))
            awaitCondition { uiState.voice.partial == "dictado" }
            assertEquals("Texto dictado", uiState.input)
            execUiIntent(UpdateInput("Texto dictado tecleado"))
            awaitCondition { speech.stopCount == 1 }
            speech.emit(SpeechEvent.Final("dictado final"))
            awaitCondition { !uiState.voice.dictating }
            assertEquals("Texto dictado final tecleado", uiState.input)

            execUiIntent(AgentChatUiIntent.EnableVoiceMode)
            awaitCondition { speech.listenCount == 2 }
            speech.emit(SpeechEvent.Partial("Consulta incompleta"))
            awaitCondition { uiState.voice.partial == "Consulta incompleta" }
            speech.emit(SpeechEvent.Failure(SpeechError.PermissionDenied))
            awaitCondition { uiState.voice.error == SpeechError.PermissionDenied }
            assertFalse(uiState.voice.modeActive)
            assertEquals("", uiState.voice.partial)
            assertTrue(uiState.items.isEmpty())

            execUiIntent(AgentChatUiIntent.StartDictation)
            awaitCondition { speech.listenCount == 3 }
            speech.emit(SpeechEvent.Failure(SpeechError.NoSpeech))
            awaitCondition { uiState.voice.error == SpeechError.NoSpeech }
            assertEquals("Texto dictado final tecleado", uiState.input)
        }
    }

    @Test
    fun givenQueuedDictationFinal_whenChatIsHiddenBeforeStopRuns_thenPreservesDraft(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(
            ScriptedClient(),
            queueActions = true,
            speech = speech,
        ) { clock ->
            execUiIntent(UpdateInput("Borrador"))
            execUiIntent(AgentChatUiIntent.StartDictation)
            clock.runCurrent()
            speech.emit(SpeechEvent.Partial("dictado"))
            clock.runCurrent()
            assertEquals("Borrador dictado", uiState.input)

            onChatHidden()
            assertTrue(uiState.voice.dictating)
            // El lector de intents agenda StopListening en otra corrutina, detrás del colector.
            speech.emit(SpeechEvent.Partial("dictado posterior"))
            speech.emit(SpeechEvent.Final("dictado final"))
            clock.runCurrent()

            assertFalse(uiState.voice.dictating)
            assertEquals("Borrador dictado", uiState.input)
        }
    }

    @Test
    fun givenChunkedDictation_whenFinalArrivesTwentySecondsAfterStop_thenUpdatesDraftWithoutError(): TestResult {
        val speech = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        return withChat(
            ScriptedClient(),
            speech = speech,
        ) { clock ->
            execUiIntent(UpdateInput("Borrador"))
            execUiIntent(AgentChatUiIntent.StartDictation)
            clock.runCurrent()
            speech.emit(SpeechEvent.Partial("dictado"))
            clock.runCurrent()

            execUiIntent(AgentChatUiIntent.StopDictation)
            clock.runCurrent()
            assertEquals(1, speech.stopCount)
            speech.emit(SpeechEvent.Transcribing)
            clock.runCurrent()
            clock.advanceTimeBy(20_000)
            clock.runCurrent()
            assertTrue(uiState.voice.transcribing)

            speech.emit(SpeechEvent.Final("dictado completo"))
            clock.runCurrent()

            assertEquals("Borrador dictado completo", uiState.input)
            assertFalse(uiState.voice.dictating)
            assertNull(uiState.voice.error)
        }
    }

    @Test
    fun givenConfiguredFinalTimeout_whenTranscribingRepeats_thenOnlyFirstSignalExtendsDictation(): TestResult {
        val speech = FakeSpeechRecognizer()
        val config = AgentChatConfig(voiceFinalTimeout = 2.seconds)
        return withChat(
            ScriptedClient(),
            config = config,
            speech = speech,
        ) { clock ->
            execUiIntent(AgentChatUiIntent.StartDictation)
            clock.runCurrent()
            execUiIntent(AgentChatUiIntent.StopDictation)
            clock.runCurrent()

            clock.advanceTimeBy(1_500)
            speech.emit(SpeechEvent.Transcribing)
            clock.runCurrent()
            clock.advanceTimeBy(1_500)
            speech.emit(SpeechEvent.Transcribing)
            clock.runCurrent()
            assertTrue(uiState.voice.transcribing)
            assertNull(uiState.voice.error)

            clock.advanceTimeBy(500)
            clock.runCurrent()
            assertFalse(uiState.voice.dictating)
            assertEquals(SpeechError.FinalTimeout, uiState.voice.error)
        }
    }

    @Test
    fun givenRecognizerThatNeverFinishes_whenStoppingDictation_thenTimesOutAndKeepsEditableDraft(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(
            ScriptedClient(),
            speech = speech,
        ) { clock ->
            execUiIntent(UpdateInput("Borrador"))
            execUiIntent(AgentChatUiIntent.StartDictation)
            clock.runCurrent()
            speech.emit(SpeechEvent.Partial("dictado"))
            clock.runCurrent()

            execUiIntent(AgentChatUiIntent.StopDictation)
            clock.runCurrent()
            assertEquals(1, speech.stopCount)
            clock.advanceTimeBy(4_999)
            clock.runCurrent()
            assertTrue(uiState.voice.dictating)
            assertNull(uiState.voice.error)

            clock.advanceTimeBy(1)
            clock.runCurrent()
            assertFalse(uiState.voice.dictating)
            assertEquals(SpeechError.FinalTimeout, uiState.voice.error)
            assertEquals("Borrador dictado", uiState.input)
            speech.stop()
            assertEquals(1, speech.stopCount)

            execUiIntent(UpdateInput("Borrador editado"))
            clock.runCurrent()
            assertEquals("Borrador editado", uiState.input)
        }
    }
}
