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
            sendText(text = "Hello")
            awaitCondition { uiState.items.isNotEmpty() }
            assertTrue(actual = uiState.running)
            assertTrue(actual = uiState.thinking)
            assertEquals(
                expected = listOf(element = AgentChatItem.User(text = "Hello")),
                actual = uiState.items,
            )
            sendText(text = "Next")
            response.complete(value = reply(text = "Response"))
            awaitCondition { !uiState.running }
            assertEquals(
                expected = 1,
                actual = requests,
            )
            assertEquals(
                expected = "Next",
                actual = uiState.input,
            )
            assertEquals(
                expected = AgentChatItem.Assistant(text = "Response"),
                actual = uiState.items.last(),
            )
            assertFalse(actual = uiState.running)
            assertFalse(actual = uiState.thinking)
        }
    }

    @Test
    fun givenQueuedSend_whenCancelledBeforeStarting_thenStaysIdleAndKeepsTheInput(): TestResult {
        val llm = ScriptedClient(reply(text = "Should never arrive"))
        return withChat(
            llm = llm,
            queueActions = true,
        ) {
            execUiIntent(intent = UpdateInput(text = "Hello"))
            execUiIntent(intent = Send)
            execUiIntent(intent = Cancel)
            awaitIdle(owner = this)
            assertFalse(actual = uiState.running)
            assertFalse(actual = uiState.thinking)
            assertTrue(actual = uiState.items.isEmpty())
            assertTrue(actual = llm.requests.isEmpty())
            assertEquals(
                expected = "Hello",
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
        val llm = ScriptedClient(reply(text = "Ready"))
        return withChat(
            llm = llm,
            driver = driver,
        ) {
            sendText(text = "Query")
            awaitCondition { uiState.items.lastOrNull() == AgentChatItem.Assistant(text = "Ready") }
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
            reply(text = "New session")
        }
        return withChat(llm = llm) {
            val scope = assertNotNull(actual = viewModelScope.coroutineContext[Job])
            val existingJobs = scope.children.toSet()
            sendText(text = "Before")
            awaitCondition { uiState.items.isNotEmpty() }
            val activeTurn = scope.children.single { it !in existingJobs }
            var inputAtCompletion: String? = null
            // Runs when the turn completes, before Clear resumes from join.
            activeTurn.invokeOnCompletion {
                updateInput(intent = UpdateInput(text = "On completion"))
                send()
                inputAtCompletion = uiState.input
            }
            execUiIntent(intent = Clear)
            try {
                cleaning.await()
                assertTrue(actual = uiState.running)
                assertEquals(
                    expected = listOf(element = AgentChatItem.User(text = "Before")),
                    actual = uiState.items,
                )
                execUiIntent(intent = UpdateInput(text = "During"))
                execUiIntent(intent = Send)
                awaitCondition { uiState.input == "During" }
                assertEquals(
                    expected = 1,
                    actual = requests.size,
                )
            } finally {
                release.complete(value = Unit)
            }
            awaitIdle(owner = this)
            assertEquals(
                expected = "On completion",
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
            sendText(text = "After")
            awaitCondition { !uiState.running }
            assertEquals(
                expected = listOf(element = LlmBlock.Text(text = "After")),
                actual = requests
                    .last()
                    .messages
                    .single()
                    .content,
            )
            assertEquals(
                expected = listOf(AgentChatItem.User(text = "After"), AgentChatItem.Assistant(text = "New session")),
                actual = uiState.items,
            )
        }
    }
}
