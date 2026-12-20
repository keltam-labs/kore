package com.keltam.kore.agent

import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.driver.KoreDriverPolicy
import com.keltam.kore.driver.KoreOperation
import com.keltam.kore.navigation.KoreNavigation
import com.keltam.kore.spec.fixtures.singleScreenSpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class KoreAgentTest {
    private val driver = KoreDriver(
        navigation = KoreNavigation(),
        specJson = "{}",
    )
    private val first = LlmBlock.ToolUse(
        id = "first",
        name = "kore_spec",
        input = JsonObject(content = emptyMap()),
    )
    private val second = LlmBlock.ToolUse(
        id = "second",
        name = "kore_history",
        input = JsonObject(content = emptyMap()),
    )
    private val final =
        LlmResponse(
            content = listOf(element = LlmBlock.Text(text = "Ready")),
            stopReason = LlmStopReason.EndTurn,
        )

    @Test
    fun givenTwoTools_whenAgentExecutesThem_thenReturnsOneOrderedMessageAndFinalText() = runTest {
        val opaque = LlmBlock.Opaque(
            json = Json.parseToJsonElement(string = """{"type":"thinking","signature":"s"}""").jsonObject,
        )
        val blocks = listOf(opaque, first, second)
        val llm = FakeLlm(
            LlmResponse(
                content = blocks,
                stopReason = LlmStopReason.ToolUse,
            ),
            final,
        )
        val permissions = mutableListOf<String>()
        val agent = KoreAgent(
            driver = driver,
            llm = llm,
            system = "Instructions",
            beforeCall = {
                permissions += it.id
                true
            },
        )

        agent.send(text = "Hello")

        assertEquals(
            expected = listOf(first.id, second.id),
            actual = permissions,
        )
        assertEquals(
            expected = "Instructions",
            actual = llm.requests.first().system,
        )
        assertEquals(
            expected = driver.tools(),
            actual = llm.requests.first().tools,
        )
        assertEquals(
            expected = listOf(
                user(text = "Hello"),
                LlmMessage(
                    role = LlmRole.Assistant,
                    content = blocks,
                ),
                LlmMessage(
                    role = LlmRole.User,
                    content = listOf(
                        LlmBlock.ToolResult(
                            toolUseId = first.id,
                            content = "{}",
                            isError = false,
                        ),
                        LlmBlock.ToolResult(
                            toolUseId = second.id,
                            content = "[]",
                            isError = false,
                        ),
                    ),
                ),
            ),
            actual = llm.requests.last().messages,
        )
        assertSame(
            expected = opaque,
            actual = llm.requests
                .last()
                .messages[1]
                .content
                .first(),
        )
        assertEquals(
            expected = listOf(KoreAgentToolStatus.Succeeded, KoreAgentToolStatus.Succeeded),
            actual = agent.messages.value
                .filterIsInstance<KoreAgentMessage.ToolCall>()
                .map { it.status },
        )
        assertEquals(
            expected = KoreAgentMessage.Assistant(text = "Ready"),
            actual = agent.messages.value.last(),
        )
    }

    @Test
    fun givenDeniedPermission_whenModelCallsTool_thenReturnsDenial() = runTest {
        val llm = FakeLlm(
            LlmResponse(
                content = listOf(element = first),
                stopReason = LlmStopReason.ToolUse,
            ),
            final,
        )
        val agent = KoreAgent(
            driver = driver,
            llm = llm,
            system = "",
            beforeCall = { false },
        )
        agent.send(text = "Hello")
        assertEquals(
            expected = LlmBlock.ToolResult(
                toolUseId = first.id,
                content = "The user denied permission to use the tool",
                isError = true,
            ),
            actual = llm.requests
                .last()
                .messages
                .last()
                .content
                .single(),
        )
        assertEquals(
            expected = KoreAgentToolStatus.Denied,
            actual = agent.messages.value
                .filterIsInstance<KoreAgentMessage.ToolCall>()
                .single()
                .status,
        )
    }

    @Test
    fun givenDriverError_whenModelCallsTool_thenMarksResultAsError() = runTest {
        val llm =
            FakeLlm(
                LlmResponse(
                    content = listOf(element = first.copy(name = "unknown")),
                    stopReason = LlmStopReason.ToolUse,
                ),
                final,
            )
        val agent = KoreAgent(
            driver = driver,
            llm = llm,
            system = "",
        )
        agent.send(text = "Hello")
        val result = assertIs<LlmBlock.ToolResult>(
            value = llm.requests
                .last()
                .messages
                .last()
                .content
                .single(),
        )
        assertTrue(actual = result.isError)
        assertTrue(actual = "error" in Json.parseToJsonElement(string = result.content).jsonObject)
    }

    @Test
    fun givenStepLimit_whenModelWantsAnotherStep_thenReportsError() = runTest {
        val llm = FakeLlm(
            LlmResponse(
                content = listOf(element = first),
                stopReason = LlmStopReason.ToolUse,
            ),
            final,
        )
        val agent = KoreAgent(
            driver = driver,
            llm = llm,
            system = "",
            maxSteps = 1,
        )
        agent.send(text = "Hello")
        assertEquals(
            expected = 1,
            actual = llm.requests.size,
        )
        assertTrue(
            actual =
                "step limit" in assertIs<KoreAgentMessage.Error>(value = agent.messages.value.last()).message,
        )
        agent.send(text = "Continue")
        assertEquals(
            expected = listOf(
                user(text = "Hello"),
                LlmMessage(
                    role = LlmRole.Assistant,
                    content = listOf(element = first),
                ),
                LlmMessage(
                    role = LlmRole.User,
                    content = listOf(
                        LlmBlock.ToolResult(
                            toolUseId = first.id,
                            content = "{}",
                            isError = false,
                        ),
                        LlmBlock.Text(text = "Continue"),
                    ),
                ),
            ),
            actual = llm.requests.last().messages,
        )
    }

    @Test
    fun givenRefusal_whenResponseIncludesATool_thenReportsRejectionWithoutExecuting() = runTest {
        assertStopsBeforeCalling(
            reason = LlmStopReason.Refusal,
            errorText = "refused",
        )
    }

    @Test
    fun givenMaxTokens_whenResponseIncludesATool_thenReportsLimitWithoutExecuting() = runTest {
        assertStopsBeforeCalling(
            reason = LlmStopReason.MaxTokens,
            errorText = "token limit",
        )
    }

    @Test
    fun givenUnknownStop_whenResponseIncludesTools_thenRetainsThemWithErrorResults() = runTest {
        assertStopsBeforeCalling(
            reason = LlmStopReason.Other,
            errorText = "unknown reason",
        )
    }

    @Test
    fun givenStopWithoutCalls_whenUserSendsAgain_thenRetainsAssistantContent() = runTest {
        val blocks = listOf(element = LlmBlock.Text(text = "Partial response"))
        val reasons = listOf(
            LlmStopReason.Refusal,
            LlmStopReason.MaxTokens,
            LlmStopReason.Other,
            LlmStopReason.ToolUse,
            LlmStopReason.PauseTurn,
        )
        for (reason in reasons) {
            val llm = FakeLlm(
                LlmResponse(
                    content = blocks,
                    stopReason = reason,
                ),
                final,
            )
            val agent = KoreAgent(
                driver = driver,
                llm = llm,
                system = "",
                maxSteps = 1,
            )
            agent.send(text = "Hello")
            assertIs<KoreAgentMessage.Error>(value = agent.messages.value.last())
            agent.send(text = "Continue")
            assertEquals(
                expected = listOf(
                    user(text = "Hello"),
                    LlmMessage(
                        role = LlmRole.Assistant,
                        content = blocks,
                    ),
                    user(text = "Continue"),
                ),
                actual = llm.requests.last().messages,
            )
        }
    }

    @Test
    fun givenFirstCompletionFails_whenUserSendsAgain_thenAppendsToThePreviousUserMessage() = runTest {
        val requests = mutableListOf<LlmRequest>()
        val agent = KoreAgent(
            driver = driver,
            llm = LlmClient { request ->
                requests += request
                if (requests.size == 1) {
                    error(message = "Provider unavailable")
                }
                final
            },
            system = "",
        )

        agent.send(text = "Hello")
        assertEquals(
            expected = KoreAgentMessage.Error(message = "Provider unavailable"),
            actual = agent.messages.value.last(),
        )
        agent.send(text = "Continue")

        assertEquals(
            expected = listOf(
                element = LlmMessage(
                    role = LlmRole.User,
                    content = listOf(LlmBlock.Text(text = "Hello"), LlmBlock.Text(text = "Continue")),
                ),
            ),
            actual = requests.last().messages,
        )
    }

    @Test
    fun givenInternalTimeout_whenCallerIsActive_thenReportsTurnError() = runTest {
        val requests = mutableListOf<LlmRequest>()
        val agent = KoreAgent(
            driver = driver,
            llm = LlmClient { request ->
                requests += request
                if (requests.size == 1) {
                    withTimeout(timeMillis = 1) { awaitCancellation() }
                }
                final
            },
            system = "",
        )

        agent.send(text = "Hello")
        assertTrue(
            actual =
                "timed out" in assertIs<KoreAgentMessage.Error>(
                    value = agent.messages.value.last(),
                ).message.lowercase(),
        )
        agent.send(text = "Continue")
        assertEquals(
            expected = listOf(
                element = LlmMessage(
                    role = LlmRole.User,
                    content = listOf(LlmBlock.Text(text = "Hello"), LlmBlock.Text(text = "Continue")),
                ),
            ),
            actual = requests.last().messages,
        )
    }

    @Test
    fun givenInternalTimeoutDuringPermission_whenUserSendsAgain_thenRetainsFailedToolResults() = runTest {
        val blocks = listOf(first, second)
        val llm = FakeLlm(
            LlmResponse(
                content = blocks,
                stopReason = LlmStopReason.ToolUse,
            ),
            final,
        )
        val agent = KoreAgent(
            driver = driver,
            llm = llm,
            system = "",
            beforeCall = { withTimeout(timeMillis = 1) { awaitCancellation() } },
        )

        agent.send(text = "Hello")
        val call = agent.messages.value
            .filterIsInstance<KoreAgentMessage.ToolCall>()
            .single()
        assertEquals(
            expected = KoreAgentToolStatus.Failed,
            actual = call.status,
        )
        assertIs<KoreAgentMessage.Error>(value = agent.messages.value.last())
        agent.send(text = "Continue")

        assertEquals(
            expected = listOf(
                user(text = "Hello"),
                LlmMessage(
                    role = LlmRole.Assistant,
                    content = blocks,
                ),
                LlmMessage(
                    role = LlmRole.User,
                    content = listOf(
                        LlmBlock.ToolResult(
                            toolUseId = first.id,
                            content = "Batch interrupted by an error",
                            isError = true,
                        ),
                        LlmBlock.ToolResult(
                            toolUseId = second.id,
                            content = "Batch interrupted by an error",
                            isError = true,
                        ),
                        LlmBlock.Text(text = "Continue"),
                    ),
                ),
            ),
            actual = llm.requests.last().messages,
        )
    }

    @Test
    fun givenCallerCancelsAsCompletionReturns_whenUserSendsAgain_thenRetainsEndTurn() = runTest {
        val requests = mutableListOf<LlmRequest>()
        lateinit var cancelCaller: () -> Unit
        val agent = KoreAgent(
            driver = driver,
            llm = LlmClient { request ->
                requests += request
                if (requests.size == 1) {
                    cancelCaller()
                }
                final
            },
            system = "",
        )

        val turn = launch {
            cancelCaller = { cancel() }
            agent.send(text = "Hello")
        }
        turn.join()
        assertTrue(actual = turn.isCancelled)
        assertEquals(
            expected = KoreAgentMessage.Error(message = "Turn cancelled"),
            actual = agent.messages.value.last(),
        )
        agent.send(text = "Continue")

        assertEquals(
            expected = listOf(
                user(text = "Hello"),
                LlmMessage(
                    role = LlmRole.Assistant,
                    content = final.content,
                ),
                user(text = "Continue"),
            ),
            actual = requests.last().messages,
        )
    }

    @Test
    fun givenPause_whenAgentContinues_thenSendsTheAssistantResponseWithoutExtraMessage() = runTest {
        val blocks =
            listOf(
                element = LlmBlock.Opaque(
                    json = Json.parseToJsonElement(string = """{"type":"fallback","reason":"x"}""").jsonObject,
                ),
            )
        val llm = FakeLlm(
            LlmResponse(
                content = blocks,
                stopReason = LlmStopReason.PauseTurn,
            ),
            final,
        )
        val agent = KoreAgent(
            driver = driver,
            llm = llm,
            system = "",
        )
        agent.send(text = "Hello")
        assertEquals(
            expected = listOf(
                user(text = "Hello"),
                LlmMessage(
                    role = LlmRole.Assistant,
                    content = blocks,
                ),
            ),
            actual = llm.requests.last().messages,
        )
    }

    @Test
    fun givenProviderFailsAfterToolBatch_whenUserSendsAgain_thenRetainsToolResult() = runTest {
        val requests = mutableListOf<LlmRequest>()
        val llm = LlmClient { request ->
            requests += request
            when (requests.size) {
                1 -> LlmResponse(
                    content = listOf(element = first),
                    stopReason = LlmStopReason.ToolUse,
                )
                2 -> error(message = "Provider unavailable")
                else -> final
            }
        }
        val permissions = mutableListOf<String>()
        val agent = KoreAgent(
            driver = driver,
            llm = llm,
            system = "",
            beforeCall = {
                permissions += it.id
                true
            },
        )

        agent.send(text = "Hello")
        assertEquals(
            expected = KoreAgentMessage.Error(message = "Provider unavailable"),
            actual = agent.messages.value.last(),
        )
        agent.send(text = "Continue")

        val result = LlmBlock.ToolResult(
            toolUseId = first.id,
            content = "{}",
            isError = false,
        )
        val expected =
            listOf(
                user(text = "Hello"),
                LlmMessage(
                    role = LlmRole.Assistant,
                    content = listOf(element = first),
                ),
            )
        assertEquals(
            expected = expected + LlmMessage(
                role = LlmRole.User,
                content = listOf(element = result),
            ),
            actual = requests[1].messages,
        )
        assertEquals(
            expected =
                expected + LlmMessage(
                    role = LlmRole.User,
                    content = listOf(result, LlmBlock.Text(text = "Continue")),
                ),
            actual = requests[2].messages,
        )
        assertEquals(
            expected = listOf(element = first.id),
            actual = permissions,
        )
    }

    @Test
    fun givenPendingSecondCall_whenCancelled_thenNextTurnKeepsAllToolResults() = runTest {
        val third = first.copy(id = "third")
        val calls = listOf(first, second, third)
        val llm = FakeLlm(
            final,
            LlmResponse(
                content = calls,
                stopReason = LlmStopReason.ToolUse,
            ),
            final,
        )
        val entered = CompletableDeferred<Unit>()
        val permissions = mutableListOf<String>()
        val agent = KoreAgent(
            driver = driver,
            llm = llm,
            system = "",
            beforeCall = {
                permissions += it.id
                if (it.id == second.id) {
                    entered.complete(value = Unit)
                    awaitCancellation()
                }
                true
            },
        )

        agent.send(text = "Before")
        val turn = launch { agent.send(text = "Cancel") }
        entered.await()
        assertFailsWith<IllegalStateException> { agent.send(text = "Concurrent") }
        agent.cancel()
        turn.join()
        assertTrue(actual = turn.isCancelled)
        assertEquals(
            expected = KoreAgentToolStatus.Cancelled,
            actual = agent.messages.value
                .filterIsInstance<KoreAgentMessage.ToolCall>()
                .last()
                .status,
        )
        agent.send(text = "After")

        val results = listOf(
            LlmBlock.ToolResult(
                toolUseId = first.id,
                content = "{}",
                isError = false,
            ),
            LlmBlock.ToolResult(
                toolUseId = second.id,
                content = "Not executed: turn cancelled",
                isError = true,
            ),
            LlmBlock.ToolResult(
                toolUseId = third.id,
                content = "Not executed: turn cancelled",
                isError = true,
            ),
        )
        assertEquals(
            expected = listOf(
                user(text = "Before"),
                LlmMessage(
                    role = LlmRole.Assistant,
                    content = final.content,
                ),
                user(text = "Cancel"),
                LlmMessage(
                    role = LlmRole.Assistant,
                    content = calls,
                ),
                LlmMessage(
                    role = LlmRole.User,
                    content = results + LlmBlock.Text(text = "After"),
                ),
            ),
            actual = llm.requests.last().messages,
        )
        assertEquals(
            expected = 3,
            actual = llm.requests.size,
        )
        assertEquals(
            expected = listOf(first.id, second.id),
            actual = permissions,
        )
    }

    @Test
    fun givenDispatchWaitingForMain_whenCancelled_thenReportsThatItDidNotRun() = runTest {
        val main = StandardTestDispatcher(
            scheduler = testScheduler,
            name = "Main",
        )
        Dispatchers.setMain(dispatcher = main)
        try {
            val dispatch = first.copy(name = "kore_dispatch")
            val llm = FakeLlm(
                LlmResponse(
                    content = listOf(element = dispatch),
                    stopReason = LlmStopReason.ToolUse,
                ),
            )
            lateinit var agent: KoreAgent
            agent = KoreAgent(
                driver = driver,
                llm = llm,
                system = "",
                beforeCall = {
                    launch(context = main) { agent.cancel() }
                    true
                },
            )

            val turn = launch { agent.send(text = "Dispatch") }
            turn.join()

            assertTrue(actual = turn.isCancelled)
            val call = agent.messages.value
                .filterIsInstance<KoreAgentMessage.ToolCall>()
                .single()
            assertEquals(
                expected = KoreAgentToolStatus.Cancelled,
                actual = call.status,
            )
            val result = agent.messages.value
                .filterIsInstance<KoreAgentMessage.ToolResult>()
                .single()
                .result
            assertEquals(
                expected = LlmBlock.ToolResult(
                    toolUseId = dispatch.id,
                    content = "Not executed: turn cancelled",
                    isError = true,
                ),
                actual = result,
            )
            assertEquals(
                expected = 1,
                actual = llm.requests.size,
            )
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun givenNavigateOrBackInsideTheDriver_whenCancelled_thenPublishesTheDriverResult() = runTest {
        Dispatchers.setMain(dispatcher = StandardTestDispatcher(scheduler = testScheduler))
        try {
            val navigate = first.copy(
                name = "kore_navigate",
                input = Json.parseToJsonElement(string = """{"type":"home","json":{}}""").jsonObject,
            )
            val back = first.copy(name = "kore_back")
            for (tool in listOf(navigate, back)) {
                val llm = FakeLlm(
                    LlmResponse(
                        content = listOf(element = tool),
                        stopReason = LlmStopReason.ToolUse,
                    ),
                )
                lateinit var agent: KoreAgent
                val driver = KoreDriver(
                    navigation = KoreNavigation(),
                    specJson = singleScreenSpec(route = "home"),
                    policy = KoreDriverPolicy {
                        val status = (agent.messages.value.lastOrNull() as? KoreAgentMessage.ToolCall)?.status
                        if ((it is KoreOperation.Navigate || it == KoreOperation.Back) &&
                            status == KoreAgentToolStatus.Running
                        ) {
                            agent.cancel()
                        }
                        true
                    },
                )
                agent = KoreAgent(
                    driver = driver,
                    llm = llm,
                    system = "",
                )

                val turn = launch { agent.send(text = "Navigate") }
                turn.join()

                assertTrue(actual = turn.isCancelled)
                val call = agent.messages.value
                    .filterIsInstance<KoreAgentMessage.ToolCall>()
                    .single()
                assertEquals(
                    expected = KoreAgentToolStatus.Failed,
                    actual = call.status,
                )
                val result = agent.messages.value
                    .filterIsInstance<KoreAgentMessage.ToolResult>()
                    .single()
                    .result
                assertTrue(actual = result.isError)
                val error = Json
                    .parseToJsonElement(string = result.content)
                    .jsonObject
                    .getValue(key = "error")
                    .jsonObject
                assertEquals(
                    expected = JsonPrimitive(value = "execution"),
                    actual = error["code"],
                )
                assertEquals(
                    expected = JsonPrimitive(value = "The navigation scope is not mounted"),
                    actual = error["message"],
                )
                assertEquals(
                    expected = 1,
                    actual = llm.requests.size,
                )
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private suspend fun assertStopsBeforeCalling(
        reason: LlmStopReason,
        errorText: String,
    ) {
        val blocks = listOf(LlmBlock.Text(text = "Partial response"), first, second)
        val llm = FakeLlm(
            LlmResponse(
                content = blocks,
                stopReason = reason,
            ),
            final,
        )
        val agent = KoreAgent(
            driver = driver,
            llm = llm,
            system = "",
            beforeCall = { error(message = "The tool must not run") },
        )
        agent.send(text = "Hello")
        assertEquals(
            expected = 1,
            actual = llm.requests.size,
        )
        assertTrue(actual = agent.messages.value.none { it is KoreAgentMessage.ToolCall })
        val error = assertIs<KoreAgentMessage.Error>(value = agent.messages.value.last())
        assertTrue(actual = errorText in error.message)
        agent.send(text = "Continue")
        assertEquals(
            expected = listOf(
                user(text = "Hello"),
                LlmMessage(
                    role = LlmRole.Assistant,
                    content = blocks,
                ),
                LlmMessage(
                    role = LlmRole.User,
                    content = listOf(
                        LlmBlock.ToolResult(
                            toolUseId = first.id,
                            content = "Not executed: ${error.message}",
                            isError = true,
                        ),
                        LlmBlock.ToolResult(
                            toolUseId = second.id,
                            content = "Not executed: ${error.message}",
                            isError = true,
                        ),
                        LlmBlock.Text(text = "Continue"),
                    ),
                ),
            ),
            actual = llm.requests.last().messages,
        )
    }

    private fun user(text: String) = LlmMessage(
        role = LlmRole.User,
        content = listOf(element = LlmBlock.Text(text = text)),
    )

    private class FakeLlm(
        vararg responses: LlmResponse,
    ) : LlmClient {
        private val responses = responses.iterator()
        val requests = mutableListOf<LlmRequest>()

        override suspend fun complete(request: LlmRequest): LlmResponse {
            requests += request
            return responses.next()
        }
    }
}
