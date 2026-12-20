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
            llm = ScriptedClient(reply(text = "Response")),
            config = AgentChatConfig(voiceEnabled = false),
            speech = speech,
        ) {
            execUiIntent(intent = AgentChatUiIntent.StartDictation)
            execUiIntent(intent = AgentChatUiIntent.EnableVoiceMode)
            sendText(text = "Hello")
            awaitCondition { uiState.items.lastOrNull() == AgentChatItem.Assistant(text = "Response") }
            assertNull(actual = uiState.voice.availability)
            assertEquals(
                expected = 0,
                actual = speech.listenCount,
            )
        }
    }

    @Test
    fun givenNoMicrophone_whenStartingDictation_thenShowsUnavailable(): TestResult {
        val unavailable = SpeechAvailability.Unavailable(reason = SpeechUnavailableReason.NoMicrophone)
        val speech = FakeSpeechRecognizer(availability = unavailable)
        return withChat(
            llm = ScriptedClient(),
            speech = speech,
        ) {
            awaitIdle(owner = this)
            assertNull(actual = uiState.voice.error)
            execUiIntent(intent = AgentChatUiIntent.StartDictation)
            awaitIdle(owner = this)
            assertEquals(
                expected = unavailable,
                actual = uiState.voice.availability,
            )
            assertEquals(
                expected = SpeechError.Unavailable(reason = unavailable.reason),
                actual = uiState.voice.error,
            )
            assertEquals(
                expected = 0,
                actual = speech.listenCount,
            )
        }
    }

    @Test
    fun givenVoiceError_whenTypingSendingOrStartingCapture_thenClearsTheError(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(
            llm = ScriptedClient(reply(text = "Response")),
            speech = speech,
        ) { clock ->
            fun failVoice() {
                enableVoiceMode()
                clock.runCurrent()
                speech.emit(event = SpeechEvent.Failure(error = SpeechError.PermissionDenied))
                clock.runCurrent()
                assertEquals(
                    expected = SpeechError.PermissionDenied,
                    actual = uiState.voice.error,
                )
            }

            failVoice()
            updateInput(intent = UpdateInput(text = "Draft"))
            assertNull(actual = uiState.voice.error)

            failVoice()
            send()
            clock.runCurrent()
            assertNull(actual = uiState.voice.error)
            assertEquals(
                expected = AgentChatItem.User(text = "Draft"),
                actual = uiState.items.first(),
            )

            failVoice()
            startDictation()
            clock.runCurrent()
            assertNull(actual = uiState.voice.error)
            cancelDictation()

            failVoice()
            enableVoiceMode()
            clock.runCurrent()
            assertNull(actual = uiState.voice.error)
            assertTrue(actual = uiState.voice.modeActive)
        }
    }

    @Test
    fun givenVoiceRetryError_whenDisablingVoiceMode_thenClearsTheError(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(
            llm = ScriptedClient(),
            speech = speech,
            config = AgentChatConfig(voiceFinalTimeout = 1.seconds),
        ) { clock ->
            enableVoiceMode()
            clock.runCurrent()
            speech.emit(event = SpeechEvent.Transcribing)
            clock.runCurrent()
            clock.advanceTimeBy(delayTimeMillis = 1_001)
            assertEquals(
                expected = SpeechError.FinalTimeout,
                actual = uiState.voice.error,
            )

            disableVoiceMode()
            assertEquals(
                expected = VoiceModePhase.Off,
                actual = uiState.voice.mode,
            )
            assertNull(actual = uiState.voice.error)
        }
    }

    @Test
    fun givenVoicePartial_whenNoSpeechArrives_thenListensAgainWithoutSendingOrStartingATurn(): TestResult {
        val speech = FakeSpeechRecognizer()
        val llm = ScriptedClient(reply(text = "Response"))
        return withChat(
            llm = llm,
            speech = speech,
        ) { clock ->
            execUiIntent(intent = AgentChatUiIntent.EnableVoiceMode)
            clock.runCurrent()
            assertEquals(
                expected = 1,
                actual = speech.listenCount,
            )
            speech.emit(event = SpeechEvent.Partial(text = "Incomplete query"))
            clock.runCurrent()
            assertEquals(
                expected = "Incomplete query",
                actual = uiState.voice.partial,
            )
            speech.emit(event = SpeechEvent.Failure(error = SpeechError.NoSpeech))
            clock.runCurrent()

            assertNull(actual = uiState.voice.error)
            assertTrue(actual = uiState.voice.listening)
            assertEquals(
                expected = 1,
                actual = speech.listenCount,
            )
            clock.advanceTimeBy(delayTimeMillis = VoiceModeController.RelistenDelay.inWholeMilliseconds)
            clock.runCurrent()
            assertEquals(
                expected = 2,
                actual = speech.listenCount,
            )

            assertTrue(actual = uiState.voice.modeActive)
            assertEquals(
                expected = "",
                actual = uiState.voice.partial,
            )
            assertTrue(actual = uiState.items.isEmpty())
            assertFalse(actual = uiState.running)
            assertTrue(actual = llm.requests.isEmpty())
        }
    }

    @Test
    fun givenConfirmedPrefixAndPartial_whenFinalTimesOut_thenStartsNoTurn(): TestResult =
        assertIncompleteVoiceContinuationIsDiscarded(expectedError = SpeechError.FinalTimeout) { speech, clock ->
            speech.emit(event = SpeechEvent.Transcribing)
            clock.runCurrent()
            clock.advanceTimeBy(delayTimeMillis = 5_000)
        }

    @Test
    fun givenConfirmedPrefixAndPartial_whenNoSpeechArrives_thenStartsNoTurn(): TestResult =
        assertIncompleteVoiceContinuationIsDiscarded { speech, _ ->
            speech.emit(event = SpeechEvent.Failure(error = SpeechError.NoSpeech))
        }

    @Test
    fun givenConfirmedPrefixAndPartial_whenSessionClosesWithoutFinal_thenStartsNoTurn(): TestResult =
        assertIncompleteVoiceContinuationIsDiscarded { speech, _ ->
            speech.end()
        }

    @Test
    fun givenConfirmedPrefix_whenReopenedSessionHearsSilence_thenSendsOnce(): TestResult {
        val speech = FakeSpeechRecognizer()
        val llm = ScriptedClient(reply(text = "Response"))
        return withChat(
            llm = llm,
            speech = speech,
        ) { clock ->
            reopenVoiceWithConfirmedPrefix(
                speech = speech,
                clock = clock,
            )

            clock.advanceTimeBy(delayTimeMillis = 5_001)
            clock.runCurrent()

            assertEquals(
                expected = 1,
                actual = llm.requests.size,
            )
            assertEquals(
                expected = listOf(
                    AgentChatItem.User(text = "Create a contact"),
                    AgentChatItem.Assistant(text = "Response"),
                ),
                actual = uiState.items,
            )
            assertNull(actual = uiState.voice.error)
        }
    }

    private fun assertIncompleteVoiceContinuationIsDiscarded(
        expectedError: SpeechError? = null,
        finish: (FakeSpeechRecognizer, TestScope) -> Unit,
    ): TestResult {
        val speech = FakeSpeechRecognizer()
        val llm = ScriptedClient(reply(text = "Response"))
        return withChat(
            llm = llm,
            speech = speech,
        ) { clock ->
            reopenVoiceWithConfirmedPrefix(
                speech = speech,
                clock = clock,
            )
            speech.emit(event = SpeechEvent.Partial(text = "for my company"))
            clock.runCurrent()
            assertEquals(
                expected = "Create a contact for my company",
                actual = uiState.voice.partial,
            )

            finish(speech, clock)
            clock.runCurrent()

            assertEquals(
                expected = expectedError,
                actual = uiState.voice.error,
            )
            clock.advanceTimeBy(delayTimeMillis = VoiceModeController.RelistenDelay.inWholeMilliseconds)
            clock.runCurrent()
            assertEquals(
                expected = 3,
                actual = speech.listenCount,
            )
            assertEquals(
                expected = "",
                actual = uiState.voice.partial,
            )
            assertTrue(actual = uiState.items.isEmpty())
            assertFalse(actual = uiState.running)
            assertTrue(actual = llm.requests.isEmpty())
        }
    }

    private suspend fun AgentChatViewModel.reopenVoiceWithConfirmedPrefix(
        speech: FakeSpeechRecognizer,
        clock: TestScope,
    ) {
        execUiIntent(intent = AgentChatUiIntent.EnableVoiceMode)
        clock.runCurrent()
        speech.emit(event = SpeechEvent.Listening)
        speech.emit(event = SpeechEvent.Partial(text = "Create a contact"))
        speech.emit(event = SpeechEvent.Final(text = "Create a contact"))
        clock.runCurrent()
        clock.advanceTimeBy(delayTimeMillis = VoiceModeController.ReopenDelay.inWholeMilliseconds)
        clock.runCurrent()
        assertEquals(
            expected = 2,
            actual = speech.listenCount,
        )
        speech.emit(event = SpeechEvent.Listening)
        clock.runCurrent()
        assertEquals(
            expected = "Create a contact",
            actual = uiState.voice.partial,
        )
    }

    @Test
    fun givenActiveVoiceMode_whenCancellingInactiveDictation_thenKeepsListeningAndShowingPartials(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(
            llm = ScriptedClient(),
            speech = speech,
        ) { clock ->
            execUiIntent(intent = AgentChatUiIntent.EnableVoiceMode)
            clock.runCurrent()
            speech.emit(event = SpeechEvent.Listening)
            speech.emit(event = SpeechEvent.Partial(text = "Create"))
            clock.runCurrent()

            execUiIntent(intent = AgentChatUiIntent.CancelDictation)
            clock.runCurrent()
            assertEquals(
                expected = VoiceModePhase.Listening,
                actual = uiState.voice.mode,
            )
            assertTrue(actual = uiState.voice.listening)
            assertEquals(
                expected = "Create",
                actual = uiState.voice.partial,
            )

            speech.emit(event = SpeechEvent.Partial(text = "Create a contact"))
            clock.runCurrent()
            assertEquals(
                expected = "Create a contact",
                actual = uiState.voice.partial,
            )
            assertEquals(
                expected = 1,
                actual = speech.listenCount,
            )
            assertEquals(
                expected = 0,
                actual = speech.stopCount,
            )
        }
    }

    @Test
    fun givenEitherVoiceMode_whenSwitchingOrStopping_thenOnlyTheCurrentModeListens(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(
            llm = ScriptedClient(),
            speech = speech,
        ) {
            execUiIntent(intent = AgentChatUiIntent.StartDictation)
            awaitCondition { speech.listenCount == 1 }
            val oldDictation = speech.captureCallback()
            execUiIntent(intent = AgentChatUiIntent.EnableVoiceMode)
            awaitCondition { speech.listenCount == 2 }
            assertEquals(
                expected = listOf("en", "en"),
                actual = speech.languageTags,
            )
            val oldVoice = speech.captureCallback()
            oldDictation(SpeechEvent.Final(text = "Previous dictation"))
            assertFalse(actual = uiState.voice.dictating)
            assertTrue(actual = uiState.voice.modeActive)
            execUiIntent(intent = AgentChatUiIntent.StartDictation)
            awaitCondition { speech.listenCount == 3 }
            val cancelledDictation = speech.captureCallback()
            oldVoice(SpeechEvent.Final(text = "Previous mode"))
            assertTrue(actual = uiState.voice.dictating)
            assertFalse(actual = uiState.voice.modeActive)

            execUiIntent(intent = Cancel)
            awaitIdle(owner = this)
            assertFalse(actual = uiState.voice.dictating)
            speech.stop()
            assertEquals(
                expected = 0,
                actual = speech.stopCount,
            )
            execUiIntent(intent = AgentChatUiIntent.EnableVoiceMode)
            awaitCondition { speech.listenCount == 4 }
            cancelledDictation(SpeechEvent.Final(text = "Cancelled dictation"))
            awaitIdle(owner = this)
            assertEquals(
                expected = "",
                actual = uiState.input,
            )
            assertEquals(
                expected = "",
                actual = uiState.voice.partial,
            )
            assertTrue(actual = uiState.items.isEmpty())
            execUiIntent(intent = Clear)
            awaitIdle(owner = this)
            assertFalse(actual = uiState.voice.modeActive)
            speech.stop()
            assertEquals(
                expected = 0,
                actual = speech.stopCount,
            )
        }
    }

    @Test
    fun givenCompletedPhrase_whenTurnFinishes_thenSendsOnceAndResumesWithoutConsumingDraft(): TestResult {
        val speech = FakeSpeechRecognizer()
        val response = CompletableDeferred<LlmResponse>()
        var requests = 0
        return withChat(
            llm = LlmClient {
                requests++
                response.await()
            },
            speech = speech,
        ) {
            execUiIntent(intent = UpdateInput(text = "Draft"))
            execUiIntent(intent = AgentChatUiIntent.EnableVoiceMode)
            awaitCondition { speech.listenCount == 1 }
            speech.emit(event = SpeechEvent.Listening)
            speech.emit(event = SpeechEvent.Partial(text = "Query"))
            speech.emit(event = SpeechEvent.SpeechEnded)
            awaitCondition { speech.stopCount == 1 }
            speech.emit(event = SpeechEvent.Final(text = "Query"))
            speech.emit(event = SpeechEvent.Final(text = "Duplicate"))
            awaitCondition { requests == 1 }
            assertEquals(
                expected = VoiceModePhase.Paused,
                actual = uiState.voice.mode,
            )
            assertFalse(actual = uiState.voice.listening)
            speech.stop()
            assertEquals(
                expected = 1,
                actual = speech.stopCount,
            )
            response.complete(value = reply(text = "Response"))
            awaitCondition { speech.listenCount == 2 }
            assertFalse(actual = uiState.running)
            assertEquals(
                expected = 1,
                actual = requests,
            )
            assertEquals(
                expected = "Draft",
                actual = uiState.input,
            )
            assertEquals(
                expected = listOf(AgentChatItem.User(text = "Query"), AgentChatItem.Assistant(text = "Response")),
                actual = uiState.items,
            )
        }
    }

    @Test
    fun givenQueuedVoiceFinal_whenChatIsHiddenBeforeStopRuns_thenStartsNoTurn(): TestResult {
        val speech = FakeSpeechRecognizer(endsWithUtterance = true)
        val llm = ScriptedClient(reply(text = "Response"))
        return withChat(
            llm = llm,
            queueActions = true,
            speech = speech,
        ) { clock ->
            execUiIntent(intent = AgentChatUiIntent.EnableVoiceMode)
            clock.runCurrent()

            onChatHidden()
            assertTrue(actual = uiState.voice.modeActive)
            // The intent reader schedules StopListening in another coroutine behind the collector.
            speech.emit(event = SpeechEvent.Final(text = "Query"))
            clock.runCurrent()

            assertFalse(actual = uiState.voice.modeActive)
            assertFalse(actual = uiState.running)
            assertTrue(actual = uiState.items.isEmpty())
            assertTrue(actual = llm.requests.isEmpty())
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
            llm = LlmClient {
                requests++
                response.await()
            },
            speech = speech,
        ) {
            execUiIntent(intent = UpdateInput(text = "Draft"))
            execUiIntent(intent = AgentChatUiIntent.EnableVoiceMode)
            awaitCondition { speech.listenCount == 1 }
            val callback = speech.captureCallback()
            if (manualFirst) {
                execUiIntent(intent = Send)
                awaitCondition { requests == 1 }
                callback(SpeechEvent.Final(text = "Query"))
            } else {
                callback(SpeechEvent.Final(text = "Query"))
                awaitCondition { requests == 1 }
                execUiIntent(intent = Send)
            }
            awaitIdle(owner = this)
            response.complete(value = reply(text = "Response"))
            awaitCondition { speech.listenCount == 2 }
            assertEquals(
                expected = 1,
                actual = requests,
            )
            assertEquals(
                expected = if (manualFirst) "" else "Draft",
                actual = uiState.input,
            )
            assertEquals(
                expected = listOf(
                    AgentChatItem.User(text = if (manualFirst) "Draft" else "Query"),
                    AgentChatItem.Assistant(text = "Response"),
                ),
                actual = uiState.items,
            )
        }
    }

    @Test
    fun givenVoiceApproval_whenCancelling_thenDoesNotResumeOrApprove(): TestResult = stopVoiceApproval(stop = Cancel)

    @Test
    fun givenVoiceApproval_whenClearing_thenDoesNotResumeOrApprove(): TestResult = stopVoiceApproval(stop = Clear)

    private fun stopVoiceApproval(stop: AgentChatUiIntent): TestResult {
        val speech = FakeSpeechRecognizer(endsWithUtterance = true)
        val llm = ScriptedClient(calls("kore_dispatch"))
        return withChat(
            llm = llm,
            speech = speech,
        ) {
            execUiIntent(intent = AgentChatUiIntent.EnableVoiceMode)
            awaitCondition { speech.listenCount == 1 }
            speech.emit(event = SpeechEvent.Final(text = "Change the screen"))
            awaitCondition { uiState.pendingApproval != null }
            assertEquals(
                expected = VoiceModePhase.Paused,
                actual = uiState.voice.mode,
            )
            speech.emit(event = SpeechEvent.Final(text = "Approve it"))
            assertNotNull(actual = uiState.pendingApproval)
            execUiIntent(intent = stop)
            awaitCondition { !uiState.running }
            assertNull(actual = uiState.pendingApproval)
            assertFalse(actual = uiState.voice.modeActive)
            assertEquals(
                expected = 1,
                actual = speech.listenCount,
            )
            assertEquals(
                expected = 1,
                actual = llm.requests.size,
            )
        }
    }
}
