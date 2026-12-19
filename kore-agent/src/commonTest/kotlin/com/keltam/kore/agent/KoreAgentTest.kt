package com.keltam.kore.agent

import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.driver.KoreDriverPolicy
import com.keltam.kore.driver.KoreOperation
import com.keltam.kore.navigation.KoreNavigation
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
    private val driver = KoreDriver(KoreNavigation(), "{}")
    private val first = LlmBlock.ToolUse("primera", "kore_spec", JsonObject(emptyMap()))
    private val second = LlmBlock.ToolUse("segunda", "kore_history", JsonObject(emptyMap()))
    private val final = LlmResponse(listOf(LlmBlock.Text("Listo")), LlmStopReason.EndTurn)

    @Test
    fun givenTwoTools_whenAgentExecutesThem_thenReturnsOneOrderedMessageAndFinalText() = runTest {
        val opaque = LlmBlock.Opaque(Json.parseToJsonElement("""{"type":"thinking","signature":"s"}""").jsonObject)
        val blocks = listOf(opaque, first, second)
        val llm = FakeLlm(LlmResponse(blocks, LlmStopReason.ToolUse), final)
        val permissions = mutableListOf<String>()
        val agent = KoreAgent(
            driver,
            llm,
            "Instrucciones",
            beforeCall = {
                permissions += it.id
                true
            },
        )

        agent.send("Hola")

        assertEquals(listOf(first.id, second.id), permissions)
        assertEquals("Instrucciones", llm.requests.first().system)
        assertEquals(driver.tools(), llm.requests.first().tools)
        assertEquals(
            listOf(
                user("Hola"),
                LlmMessage(LlmRole.Assistant, blocks),
                LlmMessage(
                    LlmRole.User,
                    listOf(
                        LlmBlock.ToolResult(first.id, "{}", false),
                        LlmBlock.ToolResult(second.id, "[]", false),
                    ),
                ),
            ),
            llm.requests.last().messages,
        )
        assertSame(
            opaque,
            llm.requests
                .last()
                .messages[1]
                .content
                .first(),
        )
        assertEquals(
            listOf(KoreAgentToolStatus.Succeeded, KoreAgentToolStatus.Succeeded),
            agent.messages.value
                .filterIsInstance<KoreAgentMessage.ToolCall>()
                .map { it.status },
        )
        assertEquals(KoreAgentMessage.Assistant("Listo"), agent.messages.value.last())
    }

    @Test
    fun givenDeniedPermission_whenModelCallsTool_thenReturnsDenial() = runTest {
        val llm = FakeLlm(LlmResponse(listOf(first), LlmStopReason.ToolUse), final)
        val agent = KoreAgent(
            driver,
            llm,
            "",
            beforeCall = { false },
        )
        agent.send("Hola")
        assertEquals(
            LlmBlock.ToolResult(first.id, "El usuario no permitió la herramienta", true),
            llm.requests
                .last()
                .messages
                .last()
                .content
                .single(),
        )
        assertEquals(
            KoreAgentToolStatus.Denied,
            agent.messages.value
                .filterIsInstance<KoreAgentMessage.ToolCall>()
                .single()
                .status,
        )
    }

    @Test
    fun givenDriverError_whenModelCallsTool_thenMarksResultAsError() = runTest {
        val llm = FakeLlm(LlmResponse(listOf(first.copy(name = "desconocida")), LlmStopReason.ToolUse), final)
        val agent = KoreAgent(driver, llm, "")
        agent.send("Hola")
        val result = assertIs<LlmBlock.ToolResult>(
            llm.requests
                .last()
                .messages
                .last()
                .content
                .single(),
        )
        assertTrue(result.isError)
        assertTrue("error" in Json.parseToJsonElement(result.content).jsonObject)
    }

    @Test
    fun givenStepLimit_whenModelWantsAnotherStep_thenReportsError() = runTest {
        val llm = FakeLlm(LlmResponse(listOf(first), LlmStopReason.ToolUse), final)
        val agent = KoreAgent(
            driver,
            llm,
            "",
            maxSteps = 1,
        )
        agent.send("Hola")
        assertEquals(1, llm.requests.size)
        assertTrue("límite de pasos" in assertIs<KoreAgentMessage.Error>(agent.messages.value.last()).message)
        agent.send("Sigue")
        assertEquals(
            listOf(
                user("Hola"),
                LlmMessage(LlmRole.Assistant, listOf(first)),
                LlmMessage(LlmRole.User, listOf(LlmBlock.ToolResult(first.id, "{}", false), LlmBlock.Text("Sigue"))),
            ),
            llm.requests.last().messages,
        )
    }

    @Test
    fun givenRefusal_whenResponseIncludesATool_thenReportsRejectionWithoutExecuting() = runTest {
        assertStopsBeforeCalling(LlmStopReason.Refusal, "rechazó")
    }

    @Test
    fun givenMaxTokens_whenResponseIncludesATool_thenReportsLimitWithoutExecuting() = runTest {
        assertStopsBeforeCalling(LlmStopReason.MaxTokens, "límite de tokens")
    }

    @Test
    fun givenUnknownStop_whenResponseIncludesTools_thenRetainsThemWithErrorResults() = runTest {
        assertStopsBeforeCalling(LlmStopReason.Other, "motivo desconocido")
    }

    @Test
    fun givenStopWithoutCalls_whenUserSendsAgain_thenRetainsAssistantContent() = runTest {
        val blocks = listOf(LlmBlock.Text("Respuesta parcial"))
        val reasons = listOf(
            LlmStopReason.Refusal,
            LlmStopReason.MaxTokens,
            LlmStopReason.Other,
            LlmStopReason.ToolUse,
            LlmStopReason.PauseTurn,
        )
        for (reason in reasons) {
            val llm = FakeLlm(LlmResponse(blocks, reason), final)
            val agent = KoreAgent(
                driver,
                llm,
                "",
                maxSteps = 1,
            )
            agent.send("Hola")
            assertIs<KoreAgentMessage.Error>(agent.messages.value.last())
            agent.send("Sigue")
            assertEquals(
                listOf(user("Hola"), LlmMessage(LlmRole.Assistant, blocks), user("Sigue")),
                llm.requests.last().messages,
            )
        }
    }

    @Test
    fun givenFirstCompletionFails_whenUserSendsAgain_thenAppendsToThePreviousUserMessage() = runTest {
        val requests = mutableListOf<LlmRequest>()
        val agent = KoreAgent(
            driver,
            LlmClient { request ->
                requests += request
                if (requests.size == 1) {
                    error("Proveedor no disponible")
                }
                final
            },
            "",
        )

        agent.send("Hola")
        assertEquals(KoreAgentMessage.Error("Proveedor no disponible"), agent.messages.value.last())
        agent.send("Sigue")

        assertEquals(
            listOf(LlmMessage(LlmRole.User, listOf(LlmBlock.Text("Hola"), LlmBlock.Text("Sigue")))),
            requests.last().messages,
        )
    }

    @Test
    fun givenInternalTimeout_whenCallerIsActive_thenReportsTurnError() = runTest {
        val requests = mutableListOf<LlmRequest>()
        val agent = KoreAgent(
            driver,
            LlmClient { request ->
                requests += request
                if (requests.size == 1) {
                    withTimeout(1) { awaitCancellation() }
                }
                final
            },
            "",
        )

        agent.send("Hola")
        assertTrue("timed out" in assertIs<KoreAgentMessage.Error>(agent.messages.value.last()).message.lowercase())
        agent.send("Sigue")
        assertEquals(
            listOf(LlmMessage(LlmRole.User, listOf(LlmBlock.Text("Hola"), LlmBlock.Text("Sigue")))),
            requests.last().messages,
        )
    }

    @Test
    fun givenInternalTimeoutDuringPermission_whenUserSendsAgain_thenRetainsFailedToolResults() = runTest {
        val blocks = listOf(first, second)
        val llm = FakeLlm(LlmResponse(blocks, LlmStopReason.ToolUse), final)
        val agent = KoreAgent(
            driver,
            llm,
            "",
            beforeCall = { withTimeout(1) { awaitCancellation() } },
        )

        agent.send("Hola")
        val call = agent.messages.value
            .filterIsInstance<KoreAgentMessage.ToolCall>()
            .single()
        assertEquals(KoreAgentToolStatus.Failed, call.status)
        assertIs<KoreAgentMessage.Error>(agent.messages.value.last())
        agent.send("Sigue")

        assertEquals(
            listOf(
                user("Hola"),
                LlmMessage(LlmRole.Assistant, blocks),
                LlmMessage(
                    LlmRole.User,
                    listOf(
                        LlmBlock.ToolResult(first.id, "Tanda interrumpida por un error", true),
                        LlmBlock.ToolResult(second.id, "Tanda interrumpida por un error", true),
                        LlmBlock.Text("Sigue"),
                    ),
                ),
            ),
            llm.requests.last().messages,
        )
    }

    @Test
    fun givenCallerCancelsAsCompletionReturns_whenUserSendsAgain_thenRetainsEndTurn() = runTest {
        val requests = mutableListOf<LlmRequest>()
        lateinit var cancelCaller: () -> Unit
        val agent = KoreAgent(
            driver,
            LlmClient { request ->
                requests += request
                if (requests.size == 1) {
                    cancelCaller()
                }
                final
            },
            "",
        )

        val turn = launch {
            cancelCaller = { cancel() }
            agent.send("Hola")
        }
        turn.join()
        assertTrue(turn.isCancelled)
        assertEquals(KoreAgentMessage.Error("Turno cancelado"), agent.messages.value.last())
        agent.send("Sigue")

        assertEquals(
            listOf(user("Hola"), LlmMessage(LlmRole.Assistant, final.content), user("Sigue")),
            requests.last().messages,
        )
    }

    @Test
    fun givenPause_whenAgentContinues_thenSendsTheAssistantResponseWithoutExtraMessage() = runTest {
        val blocks = listOf(LlmBlock.Opaque(Json.parseToJsonElement("""{"type":"fallback","reason":"x"}""").jsonObject))
        val llm = FakeLlm(LlmResponse(blocks, LlmStopReason.PauseTurn), final)
        val agent = KoreAgent(driver, llm, "")
        agent.send("Hola")
        assertEquals(listOf(user("Hola"), LlmMessage(LlmRole.Assistant, blocks)), llm.requests.last().messages)
    }

    @Test
    fun givenProviderFailsAfterToolBatch_whenUserSendsAgain_thenRetainsToolResult() = runTest {
        val requests = mutableListOf<LlmRequest>()
        val llm = LlmClient { request ->
            requests += request
            when (requests.size) {
                1 -> LlmResponse(listOf(first), LlmStopReason.ToolUse)
                2 -> error("Proveedor no disponible")
                else -> final
            }
        }
        val permissions = mutableListOf<String>()
        val agent = KoreAgent(
            driver,
            llm,
            "",
            beforeCall = {
                permissions += it.id
                true
            },
        )

        agent.send("Hola")
        assertEquals(KoreAgentMessage.Error("Proveedor no disponible"), agent.messages.value.last())
        agent.send("Sigue")

        val result = LlmBlock.ToolResult(first.id, "{}", false)
        val expected = listOf(user("Hola"), LlmMessage(LlmRole.Assistant, listOf(first)))
        assertEquals(expected + LlmMessage(LlmRole.User, listOf(result)), requests[1].messages)
        assertEquals(expected + LlmMessage(LlmRole.User, listOf(result, LlmBlock.Text("Sigue"))), requests[2].messages)
        assertEquals(listOf(first.id), permissions)
    }

    @Test
    fun givenPendingSecondCall_whenCancelled_thenNextTurnKeepsAllToolResults() = runTest {
        val third = first.copy(id = "tercera")
        val calls = listOf(first, second, third)
        val llm = FakeLlm(final, LlmResponse(calls, LlmStopReason.ToolUse), final)
        val entered = CompletableDeferred<Unit>()
        val permissions = mutableListOf<String>()
        val agent = KoreAgent(
            driver,
            llm,
            "",
            beforeCall = {
                permissions += it.id
                if (it.id == second.id) {
                    entered.complete(Unit)
                    awaitCancellation()
                }
                true
            },
        )

        agent.send("Antes")
        val turn = launch { agent.send("Cancelar") }
        entered.await()
        assertFailsWith<IllegalStateException> { agent.send("Simultáneo") }
        agent.cancel()
        turn.join()
        assertTrue(turn.isCancelled)
        assertEquals(
            KoreAgentToolStatus.Cancelled,
            agent.messages.value
                .filterIsInstance<KoreAgentMessage.ToolCall>()
                .last()
                .status,
        )
        agent.send("Después")

        val results = listOf(
            LlmBlock.ToolResult(first.id, "{}", false),
            LlmBlock.ToolResult(second.id, "No se ejecutó: turno cancelado", true),
            LlmBlock.ToolResult(third.id, "No se ejecutó: turno cancelado", true),
        )
        assertEquals(
            listOf(
                user("Antes"),
                LlmMessage(LlmRole.Assistant, final.content),
                user("Cancelar"),
                LlmMessage(LlmRole.Assistant, calls),
                LlmMessage(LlmRole.User, results + LlmBlock.Text("Después")),
            ),
            llm.requests.last().messages,
        )
        assertEquals(3, llm.requests.size)
        assertEquals(listOf(first.id, second.id), permissions)
    }

    @Test
    fun givenDispatchWaitingForMain_whenCancelled_thenReportsThatItDidNotRun() = runTest {
        val main = StandardTestDispatcher(testScheduler, "Main")
        Dispatchers.setMain(main)
        try {
            val dispatch = first.copy(name = "kore_dispatch")
            val llm = FakeLlm(LlmResponse(listOf(dispatch), LlmStopReason.ToolUse))
            lateinit var agent: KoreAgent
            agent = KoreAgent(
                driver,
                llm,
                "",
                beforeCall = {
                    launch(main) { agent.cancel() }
                    true
                },
            )

            val turn = launch { agent.send("Despacha") }
            turn.join()

            assertTrue(turn.isCancelled)
            val call = agent.messages.value
                .filterIsInstance<KoreAgentMessage.ToolCall>()
                .single()
            assertEquals(KoreAgentToolStatus.Cancelled, call.status)
            val result = agent.messages.value
                .filterIsInstance<KoreAgentMessage.ToolResult>()
                .single()
                .result
            assertEquals(LlmBlock.ToolResult(dispatch.id, "No se ejecutó: turno cancelado", true), result)
            assertEquals(1, llm.requests.size)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun givenNavigateOrBackInsideTheDriver_whenCancelled_thenPublishesTheDriverResult() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val navigate = first.copy(
                name = "kore_navigate",
                input = Json.parseToJsonElement("""{"type":"home","json":{}}""").jsonObject,
            )
            val back = first.copy(name = "kore_back")
            for (tool in listOf(navigate, back)) {
                val llm = FakeLlm(LlmResponse(listOf(tool), LlmStopReason.ToolUse))
                lateinit var agent: KoreAgent
                val driver = KoreDriver(
                    KoreNavigation(),
                    """{"modules":[{"screens":[{"route":{"type":"home"}}]}]}""",
                    KoreDriverPolicy {
                        val status = (agent.messages.value.lastOrNull() as? KoreAgentMessage.ToolCall)?.status
                        if ((it is KoreOperation.Navigate || it == KoreOperation.Back) &&
                            status == KoreAgentToolStatus.Running
                        ) {
                            agent.cancel()
                        }
                        true
                    },
                )
                agent = KoreAgent(driver, llm, "")

                val turn = launch { agent.send("Navega") }
                turn.join()

                assertTrue(turn.isCancelled)
                val call = agent.messages.value
                    .filterIsInstance<KoreAgentMessage.ToolCall>()
                    .single()
                assertEquals(KoreAgentToolStatus.Failed, call.status)
                val result = agent.messages.value
                    .filterIsInstance<KoreAgentMessage.ToolResult>()
                    .single()
                    .result
                assertTrue(result.isError)
                val error = Json
                    .parseToJsonElement(result.content)
                    .jsonObject
                    .getValue("error")
                    .jsonObject
                assertEquals(JsonPrimitive("execution"), error["code"])
                assertEquals(JsonPrimitive("El ámbito de navegación no está montado"), error["message"])
                assertEquals(1, llm.requests.size)
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private suspend fun assertStopsBeforeCalling(
        reason: LlmStopReason,
        errorText: String,
    ) {
        val blocks = listOf(LlmBlock.Text("Respuesta parcial"), first, second)
        val llm = FakeLlm(LlmResponse(blocks, reason), final)
        val agent = KoreAgent(
            driver,
            llm,
            "",
            beforeCall = { error("La herramienta no debe ejecutarse") },
        )
        agent.send("Hola")
        assertEquals(1, llm.requests.size)
        assertTrue(agent.messages.value.none { it is KoreAgentMessage.ToolCall })
        val error = assertIs<KoreAgentMessage.Error>(agent.messages.value.last())
        assertTrue(errorText in error.message)
        agent.send("Sigue")
        assertEquals(
            listOf(
                user("Hola"),
                LlmMessage(LlmRole.Assistant, blocks),
                LlmMessage(
                    LlmRole.User,
                    listOf(
                        LlmBlock.ToolResult(first.id, "No se ejecutó: ${error.message}", true),
                        LlmBlock.ToolResult(second.id, "No se ejecutó: ${error.message}", true),
                        LlmBlock.Text("Sigue"),
                    ),
                ),
            ),
            llm.requests.last().messages,
        )
    }

    private fun user(text: String) = LlmMessage(LlmRole.User, listOf(LlmBlock.Text(text)))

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
