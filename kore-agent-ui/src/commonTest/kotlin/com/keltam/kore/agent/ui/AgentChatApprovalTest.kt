package com.keltam.kore.agent.ui

import androidx.lifecycle.viewModelScope
import com.keltam.kore.agent.KoreAgentToolCall
import com.keltam.kore.agent.KoreAgentToolStatus
import com.keltam.kore.agent.LlmBlock
import com.keltam.kore.agent.LlmResponse
import com.keltam.kore.agent.LlmStopReason
import com.keltam.kore.agent.ui.AgentChatUiIntent.Approve
import com.keltam.kore.agent.ui.AgentChatUiIntent.Cancel
import com.keltam.kore.agent.ui.AgentChatUiIntent.Clear
import com.keltam.kore.agent.ui.AgentChatUiIntent.Reject
import com.keltam.kore.test.awaitCondition
import com.keltam.kore.test.awaitIdle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestResult
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AgentChatApprovalTest {
    @Test
    fun givenDefaultPolicy_whenClassifyingDriverCalls_thenOnlyReadsAreFree() {
        val policy = AgentChatApprovalPolicy.Default
        for (name in listOf("kore_screen", "kore_history", "kore_spec")) {
            assertFalse(
                actual = policy.requiresApproval(
                    call = KoreAgentToolCall(
                        id = "1",
                        name = name,
                        input = emptyArgs,
                    ),
                ),
            )
        }
        for (name in listOf("kore_dispatch", "kore_navigate", "kore_back", "kore_find", "new_tool")) {
            assertTrue(
                actual = policy.requiresApproval(
                    call = KoreAgentToolCall(
                        id = "1",
                        name = name,
                        input = emptyArgs,
                    ),
                ),
            )
        }
    }

    @Test
    fun givenNavigationCall_whenConfirming_thenShowsRouteAndArguments(): TestResult {
        val input = buildJsonObject {
            put(
                key = "type",
                value = "notas.detalle",
            )
            put(
                key = "json",
                element = buildJsonObject {
                    put(
                        key = "id",
                        value = 3,
                    )
                },
            )
        }
        val llm = ScriptedClient(
            LlmResponse(
                content = listOf(
                    element = LlmBlock.ToolUse(
                        id = "1",
                        name = "kore_navigate",
                        input = input,
                    ),
                ),
                stopReason = LlmStopReason.ToolUse,
            ),
            reply(text = "Cancelado"),
        )
        return withChat(llm = llm) {
            sendText(text = "Abre el detalle")
            awaitCondition { uiState.pendingApproval != null }
            val approval = assertNotNull(actual = uiState.pendingApproval)
            assertTrue(actual = approval.description.endsWith(suffix = " · notas.detalle · id: 3"))
            execUiIntent(intent = Reject(id = approval.id))
            awaitCondition { !uiState.running }
        }
    }

    @Test
    fun givenToolBatch_whenApprovingOneAndRejectingAnother_thenTheModelGetsBothResults(): TestResult {
        val llm = ScriptedClient(
            calls("kore_spec", "kore_back", "new_tool"),
            reply(text = "Terminé"),
        )
        return withChat(llm = llm) {
            sendText(text = "Opera")
            awaitCondition { uiState.pendingApproval != null }
            val first = assertNotNull(actual = uiState.pendingApproval)
            assertEquals(
                expected = "kore_back",
                actual = first.call.name,
            )
            assertFalse(actual = uiState.thinking)
            assertEquals(
                expected = KoreAgentToolStatus.Succeeded,
                actual = assertIs<AgentChatItem.Step>(value = uiState.items[1]).status,
            )
            execUiIntent(intent = Approve(id = first.id))
            awaitIdle(owner = this)
            awaitCondition { uiState.pendingApproval?.id != first.id && uiState.pendingApproval != null }
            val second = assertNotNull(actual = uiState.pendingApproval)
            assertNotEquals(
                illegal = first.id,
                actual = second.id,
            )
            execUiIntent(intent = Approve(id = first.id))
            awaitIdle(owner = this)
            assertEquals(
                expected = second,
                actual = uiState.pendingApproval,
            )
            execUiIntent(intent = Reject(id = second.id))
            awaitCondition { !uiState.running }
            assertNull(actual = uiState.pendingApproval)
            assertEquals(
                expected = 5,
                actual = uiState.items.size,
            )
            val denied = uiState.items.filterIsInstance<AgentChatItem.Step>().last()
            assertEquals(
                expected = KoreAgentToolStatus.Denied,
                actual = denied.status,
            )
            assertEquals(
                expected = "new_tool",
                actual = denied.description,
            )
            val results = llm.requests
                .last()
                .messages
                .last()
                .content
                .filterIsInstance<LlmBlock.ToolResult>()
            assertEquals(
                expected = 3,
                actual = results.size,
            )
            assertTrue(actual = results.last().isError)
            assertEquals(
                expected = "El usuario no permitió la herramienta",
                actual = results.last().content,
            )
        }
    }

    @Test
    fun givenCustomConfig_whenReadIsRejected_thenUsesThePolicyPromptAndStepLimit(): TestResult {
        val llm = ScriptedClient(calls("kore_spec"))
        val config =
            AgentChatConfig(
                systemPrompt = "Instrucciones de la app",
                maxSteps = 1,
                approvalPolicy = AgentChatApprovalPolicy { true },
            )
        return withChat(
            llm = llm,
            config = config,
        ) {
            sendText(text = "Consulta")
            awaitCondition { uiState.pendingApproval != null }
            val pending = assertNotNull(actual = uiState.pendingApproval)
            execUiIntent(intent = Reject(id = pending.id))
            awaitCondition { !uiState.running }
            assertEquals(
                expected = config.systemPrompt,
                actual = llm.requests.single().system,
            )
            assertEquals(
                expected = KoreAgentToolStatus.Denied,
                actual = uiState.items
                    .filterIsInstance<AgentChatItem.Step>()
                    .single()
                    .status,
            )
            assertEquals(
                expected = "El agente alcanzó el límite de pasos (1)",
                actual = uiState.error,
            )
        }
    }

    @Test
    fun givenPendingApproval_whenCancelledAndSentAgain_thenIgnoresThePreviousTurn(): TestResult {
        val llm = ScriptedClient(calls("kore_back"), calls("kore_back"), reply(text = "Listo"))
        return withChat(llm = llm) {
            sendText(text = "Primero")
            awaitCondition { uiState.pendingApproval != null }
            val first = assertNotNull(actual = uiState.pendingApproval)
            execUiIntent(intent = Cancel)
            awaitIdle(owner = this)
            assertFalse(actual = uiState.running)
            assertNull(actual = uiState.pendingApproval)
            assertEquals(
                expected = KoreAgentToolStatus.Cancelled,
                actual = uiState.items
                    .filterIsInstance<AgentChatItem.Step>()
                    .single()
                    .status,
            )
            sendText(text = "Segundo")
            awaitCondition { uiState.pendingApproval?.id != first.id && uiState.pendingApproval != null }
            val second = assertNotNull(actual = uiState.pendingApproval)
            assertEquals(
                expected = first.call.id,
                actual = second.call.id,
            )
            assertNotEquals(
                illegal = first.id.turn,
                actual = second.id.turn,
            )
            execUiIntent(intent = Reject(id = first.id))
            awaitIdle(owner = this)
            assertEquals(
                expected = second,
                actual = uiState.pendingApproval,
            )
            execUiIntent(intent = Reject(id = second.id))
            awaitCondition { !uiState.running }
            assertFalse(actual = uiState.running)
        }
    }

    @Test
    fun givenApprovalWait_whenClearing_thenRejectsTheOldApprovalEvenIfTheModelReusesItsId(): TestResult {
        val llm = ScriptedClient(calls("kore_back"), calls("kore_back"), reply(text = "Listo"))
        return withChat(llm = llm) {
            sendText(text = "Primero")
            awaitCondition { uiState.pendingApproval != null }
            val previous = assertNotNull(actual = uiState.pendingApproval)
            execUiIntent(intent = Clear)
            awaitIdle(owner = this)
            assertEquals(
                expected = AgentChatUiState(),
                actual = uiState.copy(voice = AgentChatVoiceState()),
            )
            sendText(text = "Segundo")
            awaitCondition { uiState.pendingApproval != null }
            val current = assertNotNull(actual = uiState.pendingApproval)
            assertEquals(
                expected = previous.call.id,
                actual = current.call.id,
            )
            execUiIntent(intent = Approve(id = previous.id))
            awaitIdle(owner = this)
            assertEquals(
                expected = current,
                actual = uiState.pendingApproval,
            )
            assertEquals(
                expected = listOf(element = LlmBlock.Text(text = "Segundo")),
                actual = llm.requests
                    .last()
                    .messages
                    .single()
                    .content,
            )
            execUiIntent(intent = Reject(id = current.id))
            awaitCondition { !uiState.running }
            assertFalse(actual = uiState.running)
        }
    }

    @Test
    fun givenApprovalWait_whenViewModelScopeEnds_thenCancelsTheCall(): TestResult =
        withChat(llm = ScriptedClient(calls("kore_back"))) {
            sendText(text = "Atrás")
            awaitCondition { uiState.pendingApproval != null }
            viewModelScope.cancel()
            viewModelScope.coroutineContext[Job]?.join()
            assertNull(actual = uiState.pendingApproval)
            assertFalse(actual = uiState.running)
        }
}
