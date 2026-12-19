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
            llm = LlmClient {
                requests++
                response.await()
            },
        ) {
            sendText(text = "Hola")
            awaitCondition { uiState.items.isNotEmpty() }
            assertTrue(actual = uiState.running)
            assertTrue(actual = uiState.thinking)
            assertEquals(
                expected = listOf(element = AgentChatItem.User(text = "Hola")),
                actual = uiState.items,
            )
            sendText(text = "Siguiente")
            response.complete(value = reply(text = "Respuesta"))
            awaitCondition { !uiState.running }
            assertEquals(
                expected = 1,
                actual = requests,
            )
            assertEquals(
                expected = "Siguiente",
                actual = uiState.input,
            )
            assertEquals(
                expected = AgentChatItem.Assistant(text = "Respuesta"),
                actual = uiState.items.last(),
            )
            assertFalse(actual = uiState.running)
            assertFalse(actual = uiState.thinking)
        }
    }

    @Test
    fun givenQueuedSend_whenCancelledBeforeStarting_thenStaysIdleAndKeepsTheInput(): TestResult {
        val llm = ScriptedClient(reply(text = "No debe llegar"))
        return withChat(
            llm = llm,
            queueActions = true,
        ) {
            execUiIntent(intent = UpdateInput(text = "Hola"))
            execUiIntent(intent = Send)
            execUiIntent(intent = Cancel)
            awaitIdle(owner = this)
            assertFalse(actual = uiState.running)
            assertFalse(actual = uiState.thinking)
            assertTrue(actual = uiState.items.isEmpty())
            assertTrue(actual = llm.requests.isEmpty())
            assertEquals(
                expected = "Hola",
                actual = uiState.input,
            )
        }
    }

    @Test
    fun givenDriverCatalog_whenSending_thenModelReceivesTheDriverToolNames(): TestResult {
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = """{"modules":[]}""",
        )
        val llm = ScriptedClient(reply(text = "Listo"))
        return withChat(
            llm = llm,
            driver = driver,
        ) {
            sendText(text = "Consulta")
            awaitCondition { uiState.items.lastOrNull() == AgentChatItem.Assistant(text = "Listo") }
            val names = llm.requests
                .single()
                .tools
                .map { it.name }
            assertTrue(actual = names.isNotEmpty())
            assertEquals(
                expected = driver.tools().map { it.name },
                actual = names,
            )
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
                    withContext(context = NonCancellable) {
                        cleaning.complete(value = Unit)
                        release.await()
                    }
                }
            }
            reply(text = "Nueva sesión")
        }
        return withChat(llm = llm) {
            val scope = assertNotNull(actual = viewModelScope.coroutineContext[Job])
            val existingJobs = scope.children.toSet()
            sendText(text = "Antes")
            awaitCondition { uiState.items.isNotEmpty() }
            val activeTurn = scope.children.single { it !in existingJobs }
            var inputAtCompletion: String? = null
            // Corre al completar el turno, antes de que se reanude el join de Clear.
            activeTurn.invokeOnCompletion {
                updateInput(intent = UpdateInput(text = "Al terminar"))
                send()
                inputAtCompletion = uiState.input
            }
            execUiIntent(intent = Clear)
            try {
                cleaning.await()
                assertTrue(actual = uiState.running)
                assertEquals(
                    expected = listOf(element = AgentChatItem.User(text = "Antes")),
                    actual = uiState.items,
                )
                execUiIntent(intent = UpdateInput(text = "Durante"))
                execUiIntent(intent = Send)
                awaitCondition { uiState.input == "Durante" }
                assertEquals(
                    expected = 1,
                    actual = requests.size,
                )
            } finally {
                release.complete(value = Unit)
            }
            awaitIdle(owner = this)
            assertEquals(
                expected = "Al terminar",
                actual = inputAtCompletion,
            )
            assertEquals(
                expected = AgentChatUiState(),
                actual = uiState.copy(voice = AgentChatVoiceState()),
            )
            assertEquals(
                expected = 1,
                actual = requests.size,
            )
            sendText(text = "Después")
            awaitCondition { !uiState.running }
            assertEquals(
                expected = listOf(element = LlmBlock.Text(text = "Después")),
                actual = requests
                    .last()
                    .messages
                    .single()
                    .content,
            )
            assertEquals(
                expected = listOf(AgentChatItem.User(text = "Después"), AgentChatItem.Assistant(text = "Nueva sesión")),
                actual = uiState.items,
            )
        }
    }
}
