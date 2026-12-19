package com.keltam.kore.agent

import com.keltam.kore.driver.KoreTool
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class ClaudeClientTest {
    private val input = json(value = """{"name":"Compras","nested":{"count":2}}""")
    private val tool =
        KoreTool(
            name = "crear",
            description = "Agrega una nota",
            inputSchema = json(value = """{"type":"object"}"""),
        )
    private val opaque = json(value = """{"type":"thinking","signature":"firma","thinking":"plan"}""")
    private val request =
        LlmRequest(
            system = "Sistema",
            messages = listOf(
                element = LlmMessage(
                    role = LlmRole.User,
                    content = listOf(element = LlmBlock.Text(text = "Hola")),
                ),
            ),
            tools = listOf(element = tool),
        )

    @Test
    fun givenClaudeRequest_whenCompleted_thenSendsExactPayloadAndParsesBlocks() = runTest {
        val wireBlocks = """[$opaque,{"type":"text","text":"Voy","citations":[]},""" +
            """{"type":"tool_use","id":"t","name":"crear","input":$input}]"""
        var calls = 0
        HttpClient(
            engine = MockEngine { http ->
                calls++
                assertEquals(
                    expected = "https://app.example/llm/v1/messages",
                    actual = http.url.toString(),
                )
                assertEquals(
                    expected = HttpMethod.Post,
                    actual = http.method,
                )
                assertEquals(
                    expected = ContentType.Application.Json,
                    actual = http.body.contentType,
                )
                assertEquals(
                    expected = "2026-10-21",
                    actual = http.headers["anthropic-version"],
                )
                assertEquals(
                    expected = "clave-de-prueba",
                    actual = http.headers["x-api-key"],
                )
                assertEquals(
                    expected = "true",
                    actual = http.headers["anthropic-dangerous-direct-browser-access"],
                )
                assertEquals(
                    expected = "Bearer sesión",
                    actual = http.headers[HttpHeaders.Authorization],
                )
                assertEquals(
                    expected = "server-side-fallback-2026-07-01",
                    actual = http.headers["anthropic-beta"],
                )
                val expectedMessages = if (calls == 1) {
                    """[{"role":"user","content":[{"type":"text","text":"Hola"}]}]"""
                } else {
                    """[{"role":"user","content":[{"type":"text","text":"Hola"}]},
                    {"role":"assistant","content":$wireBlocks},
                    {"role":"user","content":[{"type":"tool_result","tool_use_id":"t",""" +
                        """"content":"creada","is_error":false}]}]"""
                }
                assertEquals(
                    expected = json(
                        value = """{
                    "model":"claude-opus-5-5","max_tokens":16000,"system":"Sistema",
                    "tools":[{"name":"crear","description":"Agrega una nota","input_schema":{"type":"object"}}],
                    "messages":$expectedMessages,
                    "output_config":{"effort":"high"},"cache_control":{"type":"ephemeral"},"fallbacks":"default"
                }""",
                    ),
                    actual = json(value = http.body.toByteArray().decodeToString()),
                )
                if (calls == 1) {
                    respond(content = """{"content":$wireBlocks,"stop_reason":"tool_use"}""")
                } else {
                    respond(content = """{"content":[],"stop_reason":"end_turn"}""")
                }
            },
        ).use { http ->
            val client = ClaudeClient(
                baseUrl = "https://app.example/llm/",
                headers = { mapOf(pair = HttpHeaders.Authorization to "Bearer sesión") },
                apiKey = "clave-de-prueba",
                effort = "high",
                httpClient = http,
            )
            val response = client.complete(request = request)
            assertEquals(
                expected = LlmResponse(
                    content = listOf(
                        LlmBlock.Opaque(
                            json = opaque,
                        ),
                        LlmBlock.Text(text = "Voy"),
                        LlmBlock.ToolUse(
                            id = "t",
                            name = "crear",
                            input = input,
                        ),
                    ),
                    stopReason = LlmStopReason.ToolUse,
                ),
                actual = response,
            )
            val followUp = request.copy(
                messages = request.messages + listOf(
                    LlmMessage(
                        role = LlmRole.Assistant,
                        content = response.content,
                    ),
                    LlmMessage(
                        role = LlmRole.User,
                        content = listOf(
                            element = LlmBlock.ToolResult(
                                toolUseId = "t",
                                content = "creada",
                                isError = false,
                            ),
                        ),
                    ),
                ),
            )
            assertEquals(
                expected = LlmStopReason.EndTurn,
                actual = client.complete(request = followUp).stopReason,
            )
        }
    }

    @Test
    fun givenBackendWithoutKeyOrFallback_whenCompleted_thenOmitsTheirFields() = runTest {
        HttpClient(
            engine = MockEngine { http ->
                assertEquals(
                    expected = "https://api.anthropic.com/v1/messages",
                    actual = http.url.toString(),
                )
                assertNull(actual = http.headers["x-api-key"])
                assertNull(actual = http.headers["anthropic-dangerous-direct-browser-access"])
                assertNull(actual = http.headers["anthropic-beta"])
                val body = json(value = http.body.toByteArray().decodeToString())
                assertNull(actual = body["fallbacks"])
                assertNull(actual = body["output_config"])
                respond(content = """{"content":[{"type":"fallback","metadata":[1,2]}],"stop_reason":"pause_turn"}""")
            },
        ).use { http ->
            val response = ClaudeClient(
                fallbacks = false,
                httpClient = http,
            ).complete(request = request)
            assertEquals(
                expected = LlmStopReason.PauseTurn,
                actual = response.stopReason,
            )
            assertEquals(
                expected = LlmBlock.Opaque(json = json(value = """{"type":"fallback","metadata":[1,2]}""")),
                actual = response.content.single(),
            )
        }
    }

    @Test
    fun givenIdentityChangesAfter429_whenRetried_thenKeepsOriginalHeaders() = runTest {
        val sessionHeaders = mutableMapOf(HttpHeaders.Authorization to "Bearer original")
        var headerCalls = 0
        var calls = 0
        HttpClient(
            engine = MockEngine { http ->
                assertEquals(
                    expected = "Bearer original",
                    actual = http.headers[HttpHeaders.Authorization],
                )
                when (++calls) {
                    1 -> {
                        sessionHeaders[HttpHeaders.Authorization] = "Bearer nueva"
                        respond(
                            content = "{}",
                            status = HttpStatusCode.TooManyRequests,
                            headers = headersOf(
                                name = HttpHeaders.RetryAfter,
                                value = "2",
                            ),
                        )
                    }
                    2 -> respond(
                        content = "{}",
                        status = HttpStatusCode(
                            value = 529,
                            description = "Overloaded",
                        ),
                        headers = headersOf(
                            name = HttpHeaders.RetryAfter,
                            value = "3",
                        ),
                    )
                    else -> respond(content = """{"content":[],"stop_reason":"end_turn"}""")
                }
            },
        ).use { http ->
            ClaudeClient(
                headers = {
                    headerCalls++
                    sessionHeaders
                },
                httpClient = http,
            ).complete(request = request)
        }
        assertEquals(
            expected = 1,
            actual = headerCalls,
        )
        assertEquals(
            expected = 3,
            actual = calls,
        )
        assertEquals(
            expected = 5_000L,
            actual = currentTime,
        )
    }

    @Test
    fun givenTransportFailures_whenRetried_thenUsesTheSameBackoffAsHttpErrors() = runTest {
        var calls = 0
        HttpClient(
            engine = MockEngine { http ->
                when (++calls) {
                    1 -> throw IOException("Conexión interrumpida")
                    2 -> throw HttpRequestTimeoutException(request = http)
                    else -> respond(content = """{"content":[],"stop_reason":"end_turn"}""")
                }
            },
        ).use { http ->
            assertEquals(
                expected = LlmStopReason.EndTurn,
                actual = ClaudeClient(httpClient = http).complete(request = request).stopReason,
            )
        }
        assertEquals(
            expected = 3,
            actual = calls,
        )
        assertEquals(
            expected = 750L,
            actual = currentTime,
        )
    }

    @Test
    fun givenCancellation_whenCompleting_thenPropagatesWithoutRetry() = runTest {
        var calls = 0
        HttpClient(
            engine = MockEngine {
                calls++
                throw CancellationException("Petición cancelada")
            },
        ).use { http ->
            assertFailsWith<CancellationException> { ClaudeClient(httpClient = http).complete(request = request) }
        }
        assertEquals(
            expected = 1,
            actual = calls,
        )
        assertEquals(
            expected = 0L,
            actual = currentTime,
        )
    }

    @Test
    fun givenPersistentServerError_whenCompleted_thenRetriesTwiceWithBackoff() = runTest {
        var calls = 0
        HttpClient(
            engine = MockEngine {
                calls++
                respond(
                    content = "{}",
                    status = HttpStatusCode.InternalServerError,
                )
            },
        ).use { http ->
            val error =
                assertFailsWith<ClaudeApiException> { ClaudeClient(httpClient = http).complete(request = request) }
            assertEquals(
                expected = 500,
                actual = error.status,
            )
        }
        assertEquals(
            expected = 3,
            actual = calls,
        )
        assertEquals(
            expected = 750L,
            actual = currentTime,
        )
    }

    @Test
    fun givenBadRequest_whenCompleted_thenReturnsTypedErrorWithoutRetry() = runTest {
        var calls = 0
        HttpClient(
            engine = MockEngine {
                calls++
                respond(
                    content = """{"type":"error","error":{"type":"invalid_request_error",""" +
                        """"message":"Petición inválida"}}""",
                    status = HttpStatusCode.BadRequest,
                )
            },
        ) { expectSuccess = true }.use { http ->
            val error =
                assertFailsWith<ClaudeApiException> { ClaudeClient(httpClient = http).complete(request = request) }
            assertEquals(
                expected = 400,
                actual = error.status,
            )
            assertEquals(
                expected = "invalid_request_error",
                actual = error.type,
            )
            assertEquals(
                expected = "Petición inválida",
                actual = error.message,
            )
        }
        assertEquals(
            expected = 1,
            actual = calls,
        )
    }

    @Test
    fun givenOtherStopReasons_whenDecoded_thenMapsKnownReasonsAndKeepsUnknownAsOther() = runTest {
        for ((reason, expected) in mapOf(
            "max_tokens" to LlmStopReason.MaxTokens,
            "refusal" to LlmStopReason.Refusal,
            "nuevo" to LlmStopReason.Other,
        )) {
            HttpClient(engine = MockEngine { respond(content = """{"content":[],"stop_reason":"$reason"}""") }).use {
                http ->
                assertEquals(
                    expected = expected,
                    actual = ClaudeClient(httpClient = http).complete(request = request).stopReason,
                )
            }
        }
    }

    private fun json(value: String) = Json.parseToJsonElement(string = value).jsonObject
}
