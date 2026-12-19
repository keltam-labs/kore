package com.keltam.kore.agent.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.DispatcherProvider
import com.keltam.kore.KoreDispatchers
import com.keltam.kore.agent.KoreAgentToolCall
import com.keltam.kore.agent.KoreAgentToolStatus
import com.keltam.kore.agent.LlmBlock
import com.keltam.kore.agent.LlmClient
import com.keltam.kore.agent.LlmRequest
import com.keltam.kore.agent.LlmResponse
import com.keltam.kore.agent.LlmStopReason
import com.keltam.kore.agent.ui.AgentChatUiIntent.Approve
import com.keltam.kore.agent.ui.AgentChatUiIntent.Cancel
import com.keltam.kore.agent.ui.AgentChatUiIntent.Clear
import com.keltam.kore.agent.ui.AgentChatUiIntent.Reject
import com.keltam.kore.agent.ui.AgentChatUiIntent.Send
import com.keltam.kore.agent.ui.AgentChatUiIntent.UpdateInput
import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.navigation.KoreNavigation
import com.keltam.kore.test.awaitCondition
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.runKoreTest
import com.keltam.kore.speech.FakeSpeechRecognizer
import com.keltam.kore.speech.SpeechAvailability
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.SpeechPartialCadence
import com.keltam.kore.speech.SpeechRecognizer
import com.keltam.kore.speech.SpeechUnavailableReason
import com.keltam.kore.speech.VoiceModeController
import com.keltam.kore.speech.VoiceModePhase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class AgentChatViewModelTest {
    @Test
    fun givenSlowModel_whenSendingTwice_thenThinksUntilTheOnlyReply(): TestResult {
        val response = CompletableDeferred<LlmResponse>()
        var requests = 0
        return withChat(LlmClient {
            requests++
            response.await()
        }) {
            sendText("Hola")
            awaitCondition { uiState.items.isNotEmpty() }
            assertTrue(uiState.running)
            assertTrue(uiState.thinking)
            assertEquals(listOf(AgentChatItem.User("Hola")), uiState.items)
            sendText("Siguiente")
            response.complete(reply("Respuesta"))
            awaitCondition { !uiState.running }
            assertEquals(1, requests)
            assertEquals("Siguiente", uiState.input)
            assertEquals(AgentChatItem.Assistant("Respuesta"), uiState.items.last())
            assertFalse(uiState.running)
            assertFalse(uiState.thinking)
        }
    }

    @Test
    fun givenQueuedSend_whenCancelledBeforeStarting_thenStaysIdleAndKeepsTheInput(): TestResult {
        val llm = ScriptedClient(reply("No debe llegar"))
        return withChat(llm, queueActions = true) {
            execUiIntent(UpdateInput("Hola"))
            execUiIntent(Send)
            execUiIntent(Cancel)
            awaitIdle(this)
            assertFalse(uiState.running)
            assertFalse(uiState.thinking)
            assertTrue(uiState.items.isEmpty())
            assertTrue(llm.requests.isEmpty())
            assertEquals("Hola", uiState.input)
        }
    }

    @Test
    fun givenDriverCatalog_whenSending_thenModelReceivesTheDriverToolNames(): TestResult {
        val driver = KoreDriver(KoreNavigation(), """{"modules":[]}""")
        val llm = ScriptedClient(reply("Listo"))
        return withChat(llm, driver = driver) {
            sendText("Consulta")
            awaitCondition { uiState.items.lastOrNull() == AgentChatItem.Assistant("Listo") }
            val names = llm.requests.single().tools.map { it.name }
            assertTrue(names.isNotEmpty())
            assertEquals(driver.tools().map { it.name }, names)
        }
    }

    @Test
    fun givenDefaultPolicy_whenClassifyingDriverCalls_thenOnlyReadsAreFree() {
        val policy = AgentChatApprovalPolicy.Default
        for (name in listOf("kore_screen", "kore_history", "kore_spec")) {
            assertFalse(policy.requiresApproval(KoreAgentToolCall("1", name, emptyArgs)))
        }
        for (name in listOf("kore_dispatch", "kore_navigate", "kore_back", "kore_find", "new_tool")) {
            assertTrue(policy.requiresApproval(KoreAgentToolCall("1", name, emptyArgs)))
        }
    }

    @Test
    fun givenNavigationCall_whenConfirming_thenShowsRouteAndArguments(): TestResult {
        val input = buildJsonObject {
            put("type", "notas.detalle")
            put("json", buildJsonObject { put("id", 3) })
        }
        val llm = ScriptedClient(
            LlmResponse(listOf(LlmBlock.ToolUse("1", "kore_navigate", input)), LlmStopReason.ToolUse),
            reply("Cancelado"),
        )
        return withChat(llm) {
            sendText("Abre el detalle")
            awaitCondition { uiState.pendingApproval != null }
            val approval = assertNotNull(uiState.pendingApproval)
            assertTrue(approval.description.endsWith(" · notas.detalle · id: 3"))
            execUiIntent(Reject(approval.id))
            awaitCondition { !uiState.running }
        }
    }

    @Test
    fun givenToolBatch_whenApprovingOneAndRejectingAnother_thenTheModelGetsBothResults(): TestResult {
        val llm = ScriptedClient(
            calls("kore_spec", "kore_back", "new_tool"),
            reply("Terminé"),
        )
        return withChat(llm) {
            sendText("Opera")
            awaitCondition { uiState.pendingApproval != null }
            val first = assertNotNull(uiState.pendingApproval)
            assertEquals("kore_back", first.call.name)
            assertFalse(uiState.thinking)
            assertEquals(KoreAgentToolStatus.Succeeded, assertIs<AgentChatItem.Step>(uiState.items[1]).status)
            execUiIntent(Approve(first.id))
            awaitIdle(this)
            awaitCondition { uiState.pendingApproval?.id != first.id && uiState.pendingApproval != null }
            val second = assertNotNull(uiState.pendingApproval)
            assertNotEquals(first.id, second.id)
            execUiIntent(Approve(first.id))
            awaitIdle(this)
            assertEquals(second, uiState.pendingApproval)
            execUiIntent(Reject(second.id))
            awaitCondition { !uiState.running }
            assertNull(uiState.pendingApproval)
            assertEquals(5, uiState.items.size)
            val denied = uiState.items.filterIsInstance<AgentChatItem.Step>().last()
            assertEquals(KoreAgentToolStatus.Denied, denied.status)
            assertEquals("new_tool", denied.description)
            val results = llm.requests.last().messages.last().content.filterIsInstance<LlmBlock.ToolResult>()
            assertEquals(3, results.size)
            assertTrue(results.last().isError)
            assertEquals("El usuario no permitió la herramienta", results.last().content)
        }
    }

    @Test
    fun givenCustomConfig_whenReadIsRejected_thenUsesThePolicyPromptAndStepLimit(): TestResult {
        val llm = ScriptedClient(calls("kore_spec"))
        val config = AgentChatConfig("Instrucciones de la app", 1, AgentChatApprovalPolicy { true })
        return withChat(llm, config) {
            sendText("Consulta")
            awaitCondition { uiState.pendingApproval != null }
            val pending = assertNotNull(uiState.pendingApproval)
            execUiIntent(Reject(pending.id))
            awaitCondition { !uiState.running }
            assertEquals(config.systemPrompt, llm.requests.single().system)
            assertEquals(KoreAgentToolStatus.Denied, uiState.items.filterIsInstance<AgentChatItem.Step>().single().status)
            assertEquals("El agente alcanzó el límite de pasos (1)", uiState.error)
        }
    }

    @Test
    fun givenPendingApproval_whenCancelledAndSentAgain_thenIgnoresThePreviousTurn(): TestResult {
        val llm = ScriptedClient(calls("kore_back"), calls("kore_back"), reply("Listo"))
        return withChat(llm) {
            sendText("Primero")
            awaitCondition { uiState.pendingApproval != null }
            val first = assertNotNull(uiState.pendingApproval)
            execUiIntent(Cancel)
            awaitIdle(this)
            assertFalse(uiState.running)
            assertNull(uiState.pendingApproval)
            assertEquals(KoreAgentToolStatus.Cancelled, uiState.items.filterIsInstance<AgentChatItem.Step>().single().status)
            sendText("Segundo")
            awaitCondition { uiState.pendingApproval?.id != first.id && uiState.pendingApproval != null }
            val second = assertNotNull(uiState.pendingApproval)
            assertEquals(first.call.id, second.call.id)
            assertNotEquals(first.id.turn, second.id.turn)
            execUiIntent(Reject(first.id))
            awaitIdle(this)
            assertEquals(second, uiState.pendingApproval)
            execUiIntent(Reject(second.id))
            awaitCondition { !uiState.running }
            assertFalse(uiState.running)
        }
    }

    @Test
    fun givenCancellationCleanup_whenSendingDuringClear_thenRejectsSendAndStartsAnEmptySession(): TestResult {
        val cleaning = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val requests = mutableListOf<LlmRequest>()
        val llm = LlmClient { request ->
            requests += request
            if (requests.size == 1) {
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        cleaning.complete(Unit)
                        release.await()
                    }
                }
            }
            reply("Nueva sesión")
        }
        return withChat(llm) {
            val scope = assertNotNull(viewModelScope.coroutineContext[Job])
            val existingJobs = scope.children.toSet()
            sendText("Antes")
            awaitCondition { uiState.items.isNotEmpty() }
            val activeTurn = scope.children.single { it !in existingJobs }
            var inputAtCompletion: String? = null
            // Corre al completar el turno, antes de que se reanude el join de Clear.
            activeTurn.invokeOnCompletion {
                updateInput(UpdateInput("Al terminar"))
                send()
                inputAtCompletion = uiState.input
            }
            execUiIntent(Clear)
            try {
                cleaning.await()
                assertTrue(uiState.running)
                assertEquals(listOf(AgentChatItem.User("Antes")), uiState.items)
                execUiIntent(UpdateInput("Durante"))
                execUiIntent(Send)
                awaitCondition { uiState.input == "Durante" }
                assertEquals(1, requests.size)
            } finally {
                release.complete(Unit)
            }
            awaitIdle(this)
            assertEquals("Al terminar", inputAtCompletion)
            assertEquals(AgentChatUiState(), uiState.copy(voice = AgentChatVoiceState()))
            assertEquals(1, requests.size)
            sendText("Después")
            awaitCondition { !uiState.running }
            assertEquals(listOf(LlmBlock.Text("Después")), requests.last().messages.single().content)
            assertEquals(listOf(AgentChatItem.User("Después"), AgentChatItem.Assistant("Nueva sesión")), uiState.items)
        }
    }

    @Test
    fun givenApprovalWait_whenClearing_thenRejectsTheOldApprovalEvenIfTheModelReusesItsId(): TestResult {
        val llm = ScriptedClient(calls("kore_back"), calls("kore_back"), reply("Listo"))
        return withChat(llm) {
            sendText("Primero")
            awaitCondition { uiState.pendingApproval != null }
            val previous = assertNotNull(uiState.pendingApproval)
            execUiIntent(Clear)
            awaitIdle(this)
            assertEquals(AgentChatUiState(), uiState.copy(voice = AgentChatVoiceState()))
            sendText("Segundo")
            awaitCondition { uiState.pendingApproval != null }
            val current = assertNotNull(uiState.pendingApproval)
            assertEquals(previous.call.id, current.call.id)
            execUiIntent(Approve(previous.id))
            awaitIdle(this)
            assertEquals(current, uiState.pendingApproval)
            assertEquals(listOf(LlmBlock.Text("Segundo")), llm.requests.last().messages.single().content)
            execUiIntent(Reject(current.id))
            awaitCondition { !uiState.running }
            assertFalse(uiState.running)
        }
    }

    @Test
    fun givenApprovalWait_whenViewModelScopeEnds_thenCancelsTheCall(): TestResult =
        withChat(ScriptedClient(calls("kore_back"))) {
            sendText("Atrás")
            awaitCondition { uiState.pendingApproval != null }
            viewModelScope.cancel()
            viewModelScope.coroutineContext[Job]?.join()
            assertNull(uiState.pendingApproval)
            assertFalse(uiState.running)
        }

    @Test
    fun givenVoiceDisabled_whenStartingEitherMode_thenTextChatStillWorks(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(ScriptedClient(reply("Respuesta")), AgentChatConfig(voiceEnabled = false), speech = speech) {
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
        return withChat(ScriptedClient(), speech = speech) {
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
        return withChat(ScriptedClient(reply("Respuesta")), speech = speech) { clock ->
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
        return withChat(ScriptedClient(), speech = speech, config = AgentChatConfig(voiceFinalTimeout = 1.seconds)) { clock ->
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
    fun givenRecognizedPartial_whenTyping_thenPreservesDraftAndShowsSpeechFailures(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(ScriptedClient(), speech = speech) {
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
    fun givenVoicePartial_whenNoSpeechArrives_thenListensAgainWithoutSendingOrStartingATurn(): TestResult {
        val speech = FakeSpeechRecognizer()
        val llm = ScriptedClient(reply("Respuesta"))
        return withChat(llm, speech = speech) { clock ->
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
        return withChat(llm, speech = speech) { clock ->
            reopenVoiceWithConfirmedPrefix(speech, clock)

            clock.advanceTimeBy(5_001)
            clock.runCurrent()

            assertEquals(1, llm.requests.size)
            assertEquals(listOf(AgentChatItem.User("Crea un contacto"), AgentChatItem.Assistant("Respuesta")), uiState.items)
            assertNull(uiState.voice.error)
        }
    }

    private fun assertIncompleteVoiceContinuationIsDiscarded(
        expectedError: SpeechError? = null,
        finish: (FakeSpeechRecognizer, TestScope) -> Unit,
    ): TestResult {
        val speech = FakeSpeechRecognizer()
        val llm = ScriptedClient(reply("Respuesta"))
        return withChat(llm, speech = speech) { clock ->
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

    private suspend fun AgentChatViewModel.reopenVoiceWithConfirmedPrefix(speech: FakeSpeechRecognizer, clock: TestScope) {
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
        return withChat(ScriptedClient(), speech = speech) { clock ->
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
        return withChat(ScriptedClient(), speech = speech) {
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
        return withChat(LlmClient {
            requests++
            response.await()
        }, speech = speech) {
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
    fun givenQueuedDictationFinal_whenChatIsHiddenBeforeStopRuns_thenPreservesDraft(): TestResult {
        val speech = FakeSpeechRecognizer()
        return withChat(ScriptedClient(), queueActions = true, speech = speech) { clock ->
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
        return withChat(ScriptedClient(), speech = speech) { clock ->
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
        return withChat(ScriptedClient(), config = config, speech = speech) { clock ->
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
        return withChat(ScriptedClient(), speech = speech) { clock ->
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

    @Test
    fun givenQueuedVoiceFinal_whenChatIsHiddenBeforeStopRuns_thenStartsNoTurn(): TestResult {
        val speech = FakeSpeechRecognizer(endsWithUtterance = true)
        val llm = ScriptedClient(reply("Respuesta"))
        return withChat(llm, queueActions = true, speech = speech) { clock ->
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
        return withChat(LlmClient {
            requests++
            response.await()
        }, speech = speech) {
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
                listOf(AgentChatItem.User(if (manualFirst) "Borrador" else "Consulta"), AgentChatItem.Assistant("Respuesta")),
                uiState.items,
            )
        }
    }

    @Test
    fun givenVoiceApproval_whenCancelling_thenDoesNotResumeOrApprove(): TestResult =
        stopVoiceApproval(Cancel)

    @Test
    fun givenVoiceApproval_whenClearing_thenDoesNotResumeOrApprove(): TestResult =
        stopVoiceApproval(Clear)

    private fun stopVoiceApproval(stop: AgentChatUiIntent): TestResult {
        val speech = FakeSpeechRecognizer(endsWithUtterance = true)
        val llm = ScriptedClient(calls("kore_dispatch"))
        return withChat(llm, speech = speech) {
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

    private fun withChat(
        llm: LlmClient,
        config: AgentChatConfig? = null,
        queueActions: Boolean = false,
        driver: KoreDriver = KoreDriver(KoreNavigation(), """{"modules":[]}"""),
        speech: SpeechRecognizer? = null,
        test: suspend AgentChatViewModel.(TestScope) -> Unit,
    ): TestResult = runKoreTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val bindings = module {
            factory { SavedStateHandle() }
            single { driver }
            single<LlmClient> { llm }
            if (config != null) single { config }
            if (speech != null) single<SpeechRecognizer> { speech }
        }
        val app = koinApplication { modules(AgentChatKore().koinModule, bindings) }
        val previous = KoreDispatchers.provider
        if (queueActions) {
            KoreDispatchers.provider = object : DispatcherProvider {
                override val main = StandardTestDispatcher(testScheduler)
            }
        }
        val vm = app.koin.get<AgentChatViewModel>()
        try {
            vm.test(this)
        } finally {
            vm.viewModelScope.cancel()
            vm.viewModelScope.coroutineContext[Job]?.join()
            app.close()
            KoreDispatchers.provider = previous
            Dispatchers.resetMain()
        }
    }

    private suspend fun AgentChatViewModel.sendText(text: String) {
        execUiIntent(UpdateInput(text))
        execUiIntent(Send)
        awaitIdle(this)
    }

    private class ScriptedClient(vararg replies: LlmResponse) : LlmClient {
        private val script = replies.toList()
        val requests = mutableListOf<LlmRequest>()

        override suspend fun complete(request: LlmRequest): LlmResponse {
            requests += request
            return script[requests.lastIndex]
        }
    }

    private companion object {
        val emptyArgs = JsonObject(emptyMap())

        fun reply(text: String) = LlmResponse(listOf(LlmBlock.Text(text)), LlmStopReason.EndTurn)

        fun calls(vararg names: String) = LlmResponse(
            names.mapIndexed { index, name -> LlmBlock.ToolUse("call-$index", name, emptyArgs) },
            LlmStopReason.ToolUse,
        )
    }
}
