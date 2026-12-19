package com.keltam.kore.agent.ui

import com.keltam.kore.agent.LlmClient
import com.keltam.kore.agent.LlmResponse
import com.keltam.kore.agent.ui.AgentChatUiIntent.Cancel
import com.keltam.kore.agent.ui.AgentChatUiIntent.Clear
import com.keltam.kore.agent.ui.AgentChatUiIntent.Send
import com.keltam.kore.agent.ui.AgentChatUiIntent.UpdateInput
import com.keltam.kore.speech.FakeSpeechRecognizer
import com.keltam.kore.speech.SpeechAvailability
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.SpeechUnavailableReason
import com.keltam.kore.speech.VoiceModeController
import com.keltam.kore.speech.VoiceModePhase
import com.keltam.kore.test.awaitCondition
import com.keltam.kore.test.awaitIdle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class AgentChatVoiceTest {
    @Test
    fun givenVoiceDisabled_whenStartingEitherMode_thenTextChatStillWorks(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(
            ScriptedClient(reply("Respuesta")),
            AgentChatConfig(voiceEnabled = false),
            speech = speech,
        ) {
            execUiIntent(AgentChatUiIntent.StartDictation)
            execUiIntent(AgentChatUiIntent.EnableVoiceMode)
            sendText("Hola")
            awaitCondition { uiState.items.lastOrNull() == AgentChatItem.Assistant("Respuesta") }
            assertNull(uiState.voice.availability)
            assertEquals(0, speech.listenCount)
        }
    }

    @Test
    fun givenNoMicrophone_whenStartingDictation_thenShowsUnavailable(): TestResult {
        val unavailable = SpeechAvailability.Unavailable(SpeechUnavailableReason.NoMicrophone)
        val speech = FakeSpeechRecognizer(unavailable)
        return withChat(
            ScriptedClient(),
            speech = speech,
        ) {
            awaitIdle(this)
            assertNull(uiState.voice.error)
            execUiIntent(AgentChatUiIntent.StartDictation)
            awaitIdle(this)
            assertEquals(unavailable, uiState.voice.availability)
            assertEquals(SpeechError.Unavailable(unavailable.reason), uiState.voice.error)
            assertEquals(0, speech.listenCount)
        }
    }

    @Test
    fun givenVoiceError_whenTypingSendingOrStartingCapture_thenClearsTheError(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(
            ScriptedClient(reply("Respuesta")),
            speech = speech,
        ) { clock ->
            fun failVoice() {
                enableVoiceMode()
                clock.runCurrent()
                speech.emit(SpeechEvent.Failure(SpeechError.PermissionDenied))
                clock.runCurrent()
                assertEquals(SpeechError.PermissionDenied, uiState.voice.error)
            }

            failVoice()
            updateInput(UpdateInput("Borrador"))
            assertNull(uiState.voice.error)

            failVoice()
            send()
            clock.runCurrent()
            assertNull(uiState.voice.error)
            assertEquals(AgentChatItem.User("Borrador"), uiState.items.first())

            failVoice()
            startDictation()
            clock.runCurrent()
            assertNull(uiState.voice.error)
            cancelDictation()

            failVoice()
            enableVoiceMode()
            clock.runCurrent()
            assertNull(uiState.voice.error)
            assertTrue(uiState.voice.modeActive)
        }
    }

    @Test
    fun givenVoiceRetryError_whenDisablingVoiceMode_thenClearsTheError(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(
            ScriptedClient(),
            speech = speech,
            config = AgentChatConfig(voiceFinalTimeout = 1.seconds),
        ) { clock ->
            enableVoiceMode()
            clock.runCurrent()
            speech.emit(SpeechEvent.Transcribing)
            clock.runCurrent()
            clock.advanceTimeBy(1_001)
            assertEquals(SpeechError.FinalTimeout, uiState.voice.error)

            disableVoiceMode()
            assertEquals(VoiceModePhase.Off, uiState.voice.mode)
            assertNull(uiState.voice.error)
        }
    }

    @Test
    fun givenVoicePartial_whenNoSpeechArrives_thenListensAgainWithoutSendingOrStartingATurn(): TestResult {
        val speech = FakeSpeechRecognizer()
        val llm = ScriptedClient(reply("Respuesta"))
        return withChat(
            llm,
            speech = speech,
        ) { clock ->
            execUiIntent(AgentChatUiIntent.EnableVoiceMode)
            clock.runCurrent()
            assertEquals(1, speech.listenCount)
            speech.emit(SpeechEvent.Partial("Consulta incompleta"))
            clock.runCurrent()
            assertEquals("Consulta incompleta", uiState.voice.partial)
            speech.emit(SpeechEvent.Failure(SpeechError.NoSpeech))
            clock.runCurrent()

            assertNull(uiState.voice.error)
            assertTrue(uiState.voice.listening)
            assertEquals(1, speech.listenCount)
            clock.advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds)
            clock.runCurrent()
            assertEquals(2, speech.listenCount)

            assertTrue(uiState.voice.modeActive)
            assertEquals("", uiState.voice.partial)
            assertTrue(uiState.items.isEmpty())
            assertFalse(uiState.running)
            assertTrue(llm.requests.isEmpty())
        }
    }

    @Test
    fun givenConfirmedPrefixAndPartial_whenFinalTimesOut_thenStartsNoTurn(): TestResult =
        assertIncompleteVoiceContinuationIsDiscarded(expectedError = SpeechError.FinalTimeout) { speech, clock ->
            speech.emit(SpeechEvent.Transcribing)
            clock.runCurrent()
            clock.advanceTimeBy(5_000)
        }

    @Test
    fun givenConfirmedPrefixAndPartial_whenNoSpeechArrives_thenStartsNoTurn(): TestResult =
        assertIncompleteVoiceContinuationIsDiscarded { speech, _ ->
            speech.emit(SpeechEvent.Failure(SpeechError.NoSpeech))
        }

    @Test
    fun givenConfirmedPrefixAndPartial_whenSessionClosesWithoutFinal_thenStartsNoTurn(): TestResult =
        assertIncompleteVoiceContinuationIsDiscarded { speech, _ ->
            speech.end()
        }

    @Test
    fun givenConfirmedPrefix_whenReopenedSessionHearsSilence_thenSendsOnce(): TestResult {
        val speech = FakeSpeechRecognizer()
        val llm = ScriptedClient(reply("Respuesta"))
        return withChat(
            llm,
            speech = speech,
        ) { clock ->
            reopenVoiceWithConfirmedPrefix(speech, clock)

            clock.advanceTimeBy(5_001)
            clock.runCurrent()

            assertEquals(1, llm.requests.size)
            assertEquals(
                listOf(AgentChatItem.User("Crea un contacto"), AgentChatItem.Assistant("Respuesta")),
                uiState.items,
            )
            assertNull(uiState.voice.error)
        }
    }

    private fun assertIncompleteVoiceContinuationIsDiscarded(
        expectedError: SpeechError? = null,
        finish: (FakeSpeechRecognizer, TestScope) -> Unit,
    ): TestResult {
        val speech = FakeSpeechRecognizer()
        val llm = ScriptedClient(reply("Respuesta"))
        return withChat(
            llm,
            speech = speech,
        ) { clock ->
            reopenVoiceWithConfirmedPrefix(speech, clock)
            speech.emit(SpeechEvent.Partial("para mi empresa"))
            clock.runCurrent()
            assertEquals("Crea un contacto para mi empresa", uiState.voice.partial)

            finish(speech, clock)
            clock.runCurrent()

            assertEquals(expectedError, uiState.voice.error)
            clock.advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds)
            clock.runCurrent()
            assertEquals(3, speech.listenCount)
            assertEquals("", uiState.voice.partial)
            assertTrue(uiState.items.isEmpty())
            assertFalse(uiState.running)
            assertTrue(llm.requests.isEmpty())
        }
    }

    private suspend fun AgentChatViewModel.reopenVoiceWithConfirmedPrefix(
        speech: FakeSpeechRecognizer,
        clock: TestScope,
    ) {
        execUiIntent(AgentChatUiIntent.EnableVoiceMode)
        clock.runCurrent()
        speech.emit(SpeechEvent.Listening)
        speech.emit(SpeechEvent.Partial("Crea un contacto"))
        speech.emit(SpeechEvent.Final("Crea un contacto"))
        clock.runCurrent()
        clock.advanceTimeBy(VoiceModeController.ReopenDelay.inWholeMilliseconds)
        clock.runCurrent()
        assertEquals(2, speech.listenCount)
        speech.emit(SpeechEvent.Listening)
        clock.runCurrent()
        assertEquals("Crea un contacto", uiState.voice.partial)
    }

    @Test
    fun givenActiveVoiceMode_whenCancellingInactiveDictation_thenKeepsListeningAndShowingPartials(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(
            ScriptedClient(),
            speech = speech,
        ) { clock ->
            execUiIntent(AgentChatUiIntent.EnableVoiceMode)
            clock.runCurrent()
            speech.emit(SpeechEvent.Listening)
            speech.emit(SpeechEvent.Partial("Crea"))
            clock.runCurrent()

            execUiIntent(AgentChatUiIntent.CancelDictation)
            clock.runCurrent()
            assertEquals(VoiceModePhase.Listening, uiState.voice.mode)
            assertTrue(uiState.voice.listening)
            assertEquals("Crea", uiState.voice.partial)

            speech.emit(SpeechEvent.Partial("Crea un contacto"))
            clock.runCurrent()
            assertEquals("Crea un contacto", uiState.voice.partial)
            assertEquals(1, speech.listenCount)
            assertEquals(0, speech.stopCount)
        }
    }

    @Test
    fun givenEitherVoiceMode_whenSwitchingOrStopping_thenOnlyTheCurrentModeListens(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(
            ScriptedClient(),
            speech = speech,
        ) {
            execUiIntent(AgentChatUiIntent.StartDictation)
            awaitCondition { speech.listenCount == 1 }
            val oldDictation = speech.captureCallback()
            execUiIntent(AgentChatUiIntent.EnableVoiceMode)
            awaitCondition { speech.listenCount == 2 }
            val oldVoice = speech.captureCallback()
            oldDictation(SpeechEvent.Final("Dictado anterior"))
            assertFalse(uiState.voice.dictating)
            assertTrue(uiState.voice.modeActive)
            execUiIntent(AgentChatUiIntent.StartDictation)
            awaitCondition { speech.listenCount == 3 }
            val cancelledDictation = speech.captureCallback()
            oldVoice(SpeechEvent.Final("Modo anterior"))
            assertTrue(uiState.voice.dictating)
            assertFalse(uiState.voice.modeActive)

            execUiIntent(Cancel)
            awaitIdle(this)
            assertFalse(uiState.voice.dictating)
            speech.stop()
            assertEquals(0, speech.stopCount)
            execUiIntent(AgentChatUiIntent.EnableVoiceMode)
            awaitCondition { speech.listenCount == 4 }
            cancelledDictation(SpeechEvent.Final("Dictado cancelado"))
            awaitIdle(this)
            assertEquals("", uiState.input)
            assertEquals("", uiState.voice.partial)
            assertTrue(uiState.items.isEmpty())
            execUiIntent(Clear)
            awaitIdle(this)
            assertFalse(uiState.voice.modeActive)
            speech.stop()
            assertEquals(0, speech.stopCount)
        }
    }

    @Test
    fun givenCompletedPhrase_whenTurnFinishes_thenSendsOnceAndResumesWithoutConsumingDraft(): TestResult {
        val speech = FakeSpeechRecognizer()
        val response = CompletableDeferred<LlmResponse>()
        var requests = 0
        return withChat(
            LlmClient {
                requests++
                response.await()
            },
            speech = speech,
        ) {
            execUiIntent(UpdateInput("Borrador"))
            execUiIntent(AgentChatUiIntent.EnableVoiceMode)
            awaitCondition { speech.listenCount == 1 }
            speech.emit(SpeechEvent.Listening)
            speech.emit(SpeechEvent.Partial("Consulta"))
            speech.emit(SpeechEvent.SpeechEnded)
            awaitCondition { speech.stopCount == 1 }
            speech.emit(SpeechEvent.Final("Consulta"))
            speech.emit(SpeechEvent.Final("Duplicada"))
            awaitCondition { requests == 1 }
            assertEquals(VoiceModePhase.Paused, uiState.voice.mode)
            assertFalse(uiState.voice.listening)
            speech.stop()
            assertEquals(1, speech.stopCount)
            response.complete(reply("Respuesta"))
            awaitCondition { speech.listenCount == 2 }
            assertFalse(uiState.running)
            assertEquals(1, requests)
            assertEquals("Borrador", uiState.input)
            assertEquals(listOf(AgentChatItem.User("Consulta"), AgentChatItem.Assistant("Respuesta")), uiState.items)
        }
    }

    @Test
    fun givenQueuedVoiceFinal_whenChatIsHiddenBeforeStopRuns_thenStartsNoTurn(): TestResult {
        val speech = FakeSpeechRecognizer(endsWithUtterance = true)
        val llm = ScriptedClient(reply("Respuesta"))
        return withChat(
            llm,
            queueActions = true,
            speech = speech,
        ) { clock ->
            execUiIntent(AgentChatUiIntent.EnableVoiceMode)
            clock.runCurrent()

            onChatHidden()
            assertTrue(uiState.voice.modeActive)
            // El lector de intents agenda StopListening en otra corrutina, detrás del colector.
            speech.emit(SpeechEvent.Final("Consulta"))
            clock.runCurrent()

            assertFalse(uiState.voice.modeActive)
            assertFalse(uiState.running)
            assertTrue(uiState.items.isEmpty())
            assertTrue(llm.requests.isEmpty())
        }
    }

    @Test
    fun givenActiveVoice_whenManualSendArrivesFirst_thenSendsOnlyTheDraft(): TestResult =
        raceManualAndVoice(manualFirst = true)

    @Test
    fun givenActiveVoice_whenVoiceFinalArrivesFirst_thenSendsOnlyThePhrase(): TestResult =
        raceManualAndVoice(manualFirst = false)

    private fun raceManualAndVoice(manualFirst: Boolean): TestResult {
        val speech = FakeSpeechRecognizer(endsWithUtterance = true)
        val response = CompletableDeferred<LlmResponse>()
        var requests = 0
        return withChat(
            LlmClient {
                requests++
                response.await()
            },
            speech = speech,
        ) {
            execUiIntent(UpdateInput("Borrador"))
            execUiIntent(AgentChatUiIntent.EnableVoiceMode)
            awaitCondition { speech.listenCount == 1 }
            val callback = speech.captureCallback()
            if (manualFirst) {
                execUiIntent(Send)
                awaitCondition { requests == 1 }
                callback(SpeechEvent.Final("Consulta"))
            } else {
                callback(SpeechEvent.Final("Consulta"))
                awaitCondition { requests == 1 }
                execUiIntent(Send)
            }
            awaitIdle(this)
            response.complete(reply("Respuesta"))
            awaitCondition { speech.listenCount == 2 }
            assertEquals(1, requests)
            assertEquals(if (manualFirst) "" else "Borrador", uiState.input)
            assertEquals(
                listOf(
                    AgentChatItem.User(if (manualFirst) "Borrador" else "Consulta"),
                    AgentChatItem.Assistant("Respuesta"),
                ),
                uiState.items,
            )
        }
    }

    @Test
    fun givenVoiceApproval_whenCancelling_thenDoesNotResumeOrApprove(): TestResult = stopVoiceApproval(Cancel)

    @Test
    fun givenVoiceApproval_whenClearing_thenDoesNotResumeOrApprove(): TestResult = stopVoiceApproval(Clear)

    private fun stopVoiceApproval(stop: AgentChatUiIntent): TestResult {
        val speech = FakeSpeechRecognizer(endsWithUtterance = true)
        val llm = ScriptedClient(calls("kore_dispatch"))
        return withChat(
            llm,
            speech = speech,
        ) {
            execUiIntent(AgentChatUiIntent.EnableVoiceMode)
            awaitCondition { speech.listenCount == 1 }
            speech.emit(SpeechEvent.Final("Cambia la pantalla"))
            awaitCondition { uiState.pendingApproval != null }
            assertEquals(VoiceModePhase.Paused, uiState.voice.mode)
            speech.emit(SpeechEvent.Final("Aprueba"))
            assertNotNull(uiState.pendingApproval)
            execUiIntent(stop)
            awaitCondition { !uiState.running }
            assertNull(uiState.pendingApproval)
            assertFalse(uiState.voice.modeActive)
            assertEquals(1, speech.listenCount)
            assertEquals(1, llm.requests.size)
        }
    }
}
