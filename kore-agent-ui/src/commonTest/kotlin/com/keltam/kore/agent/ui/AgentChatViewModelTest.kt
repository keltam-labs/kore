package com.keltam.kore.agent.ui

import androidx.lifecycle.viewModelScope
import com.keltam.kore.agent.LlmBlock
import com.keltam.kore.agent.LlmClient
import com.keltam.kore.agent.LlmRequest
import com.keltam.kore.agent.LlmResponse
import com.keltam.kore.agent.ui.AgentChatUiIntent.Cancel
import com.keltam.kore.agent.ui.AgentChatUiIntent.Clear
import com.keltam.kore.agent.ui.AgentChatUiIntent.Send
import com.keltam.kore.agent.ui.AgentChatUiIntent.UpdateInput
import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.navigation.KoreNavigation
import com.keltam.kore.test.awaitCondition
import com.keltam.kore.test.awaitIdle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AgentChatViewModelTest {
    @Test
    fun givenSlowModel_whenSendingTwice_thenThinksUntilTheOnlyReply(): TestResult {
        val response = CompletableDeferred<LlmResponse>()
        var requests = 0
        return withChat(
            LlmClient {
                requests++
                response.await()
            },
        ) {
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
        return withChat(
            llm,
            queueActions = true,
        ) {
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
        return withChat(
            llm,
            driver = driver,
        ) {
            sendText("Consulta")
            awaitCondition { uiState.items.lastOrNull() == AgentChatItem.Assistant("Listo") }
            val names = llm.requests
                .single()
                .tools
                .map { it.name }
            assertTrue(names.isNotEmpty())
            assertEquals(driver.tools().map { it.name }, names)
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
            assertEquals(
                listOf(LlmBlock.Text("Después")),
                requests
                    .last()
                    .messages
                    .single()
                    .content,
            )
            assertEquals(listOf(AgentChatItem.User("Después"), AgentChatItem.Assistant("Nueva sesión")), uiState.items)
        }
    }
}
