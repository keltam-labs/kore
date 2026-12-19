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
            val results = llm.requests
                .last()
                .messages
                .last()
                .content
                .filterIsInstance<LlmBlock.ToolResult>()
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
            assertEquals(
                KoreAgentToolStatus.Denied,
                uiState.items
                    .filterIsInstance<AgentChatItem.Step>()
                    .single()
                    .status,
            )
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
            assertEquals(
                KoreAgentToolStatus.Cancelled,
                uiState.items
                    .filterIsInstance<AgentChatItem.Step>()
                    .single()
                    .status,
            )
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
            assertEquals(
                listOf(LlmBlock.Text("Segundo")),
                llm.requests
                    .last()
                    .messages
                    .single()
                    .content,
            )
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
}
