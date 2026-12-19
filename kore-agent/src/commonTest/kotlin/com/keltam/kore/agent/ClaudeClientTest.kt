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
    private val input = json("""{"name":"Compras","nested":{"count":2}}""")
    private val tool = KoreTool("crear", "Agrega una nota", json("""{"type":"object"}"""))
    private val opaque = json("""{"type":"thinking","signature":"firma","thinking":"plan"}""")
    private val request =
        LlmRequest("Sistema", listOf(LlmMessage(LlmRole.User, listOf(LlmBlock.Text("Hola")))), listOf(tool))

    @Test
    fun givenClaudeRequest_whenCompleted_thenSendsExactPayloadAndParsesBlocks() = runTest {
        val wireBlocks = """[$opaque,{"type":"text","text":"Voy","citations":[]},""" +
            """{"type":"tool_use","id":"t","name":"crear","input":$input}]"""
        var calls = 0
        HttpClient(
            MockEngine { http ->
                calls++
                assertEquals("https://app.example/llm/v1/messages", http.url.toString())
                assertEquals(HttpMethod.Post, http.method)
                assertEquals(ContentType.Application.Json, http.body.contentType)
                assertEquals("2026-10-21", http.headers["anthropic-version"])
                assertEquals("clave-de-prueba", http.headers["x-api-key"])
                assertEquals("true", http.headers["anthropic-dangerous-direct-browser-access"])
                assertEquals("Bearer sesión", http.headers[HttpHeaders.Authorization])
                assertEquals("server-side-fallback-2026-07-01", http.headers["anthropic-beta"])
                val expectedMessages = if (calls == 1) {
                    """[{"role":"user","content":[{"type":"text","text":"Hola"}]}]"""
                } else {
                    """[{"role":"user","content":[{"type":"text","text":"Hola"}]},
                    {"role":"assistant","content":$wireBlocks},
                    {"role":"user","content":[{"type":"tool_result","tool_use_id":"t","content":"creada","is_error":false}]}]"""
                }
                assertEquals(
                    json(
                        """{
                    "model":"claude-opus-5-5","max_tokens":16000,"system":"Sistema",
                    "tools":[{"name":"crear","description":"Agrega una nota","input_schema":{"type":"object"}}],
                    "messages":$expectedMessages,
                    "output_config":{"effort":"high"},"cache_control":{"type":"ephemeral"},"fallbacks":"default"
                }""",
                    ),
                    json(http.body.toByteArray().decodeToString()),
                )
                if (calls == 1) {
                    respond("""{"content":$wireBlocks,"stop_reason":"tool_use"}""")
                } else {
                    respond("""{"content":[],"stop_reason":"end_turn"}""")
                }
            },
        ).use { http ->
            val client = ClaudeClient(
                baseUrl = "https://app.example/llm/",
                headers = { mapOf(HttpHeaders.Authorization to "Bearer sesión") },
                apiKey = "clave-de-prueba",
                effort = "high",
                httpClient = http,
            )
            val response = client.complete(request)
            assertEquals(
                LlmResponse(
                    listOf(LlmBlock.Opaque(opaque), LlmBlock.Text("Voy"), LlmBlock.ToolUse("t", "crear", input)),
                    LlmStopReason.ToolUse,
                ),
                response,
            )
            val followUp = request.copy(
                messages = request.messages + listOf(
                    LlmMessage(LlmRole.Assistant, response.content),
                    LlmMessage(LlmRole.User, listOf(LlmBlock.ToolResult("t", "creada", false))),
                ),
            )
            assertEquals(LlmStopReason.EndTurn, client.complete(followUp).stopReason)
        }
    }

    @Test
    fun givenBackendWithoutKeyOrFallback_whenCompleted_thenOmitsTheirFields() = runTest {
        HttpClient(
            MockEngine { http ->
                assertEquals("https://api.anthropic.com/v1/messages", http.url.toString())
                assertNull(http.headers["x-api-key"])
                assertNull(http.headers["anthropic-dangerous-direct-browser-access"])
                assertNull(http.headers["anthropic-beta"])
                val body = json(http.body.toByteArray().decodeToString())
                assertNull(body["fallbacks"])
                assertNull(body["output_config"])
                respond("""{"content":[{"type":"fallback","metadata":[1,2]}],"stop_reason":"pause_turn"}""")
            },
        ).use { http ->
            val response = ClaudeClient(
                fallbacks = false,
                httpClient = http,
            ).complete(request)
            assertEquals(LlmStopReason.PauseTurn, response.stopReason)
            assertEquals(LlmBlock.Opaque(json("""{"type":"fallback","metadata":[1,2]}""")), response.content.single())
        }
    }

    @Test
    fun givenIdentityChangesAfter429_whenRetried_thenKeepsOriginalHeaders() = runTest {
        val sessionHeaders = mutableMapOf(HttpHeaders.Authorization to "Bearer original")
        var headerCalls = 0
        var calls = 0
        HttpClient(
            MockEngine { http ->
                assertEquals("Bearer original", http.headers[HttpHeaders.Authorization])
                when (++calls) {
                    1 -> {
                        sessionHeaders[HttpHeaders.Authorization] = "Bearer nueva"
                        respond("{}", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "2"))
                    }
                    2 -> respond("{}", HttpStatusCode(529, "Overloaded"), headersOf(HttpHeaders.RetryAfter, "3"))
                    else -> respond("""{"content":[],"stop_reason":"end_turn"}""")
                }
            },
        ).use { http ->
            ClaudeClient(
                headers = {
                    headerCalls++
                    sessionHeaders
                },
                httpClient = http,
            ).complete(request)
        }
        assertEquals(1, headerCalls)
        assertEquals(3, calls)
        assertEquals(5_000L, currentTime)
    }

    @Test
    fun givenTransportFailures_whenRetried_thenUsesTheSameBackoffAsHttpErrors() = runTest {
        var calls = 0
        HttpClient(
            MockEngine { http ->
                when (++calls) {
                    1 -> throw IOException("Conexión interrumpida")
                    2 -> throw HttpRequestTimeoutException(http)
                    else -> respond("""{"content":[],"stop_reason":"end_turn"}""")
                }
            },
        ).use { http ->
            assertEquals(LlmStopReason.EndTurn, ClaudeClient(httpClient = http).complete(request).stopReason)
        }
        assertEquals(3, calls)
        assertEquals(750L, currentTime)
    }

    @Test
    fun givenCancellation_whenCompleting_thenPropagatesWithoutRetry() = runTest {
        var calls = 0
        HttpClient(
            MockEngine {
                calls++
                throw CancellationException("Petición cancelada")
            },
        ).use { http ->
            assertFailsWith<CancellationException> { ClaudeClient(httpClient = http).complete(request) }
        }
        assertEquals(1, calls)
        assertEquals(0L, currentTime)
    }

    @Test
    fun givenPersistentServerError_whenCompleted_thenRetriesTwiceWithBackoff() = runTest {
        var calls = 0
        HttpClient(
            MockEngine {
                calls++
                respond("{}", HttpStatusCode.InternalServerError)
            },
        ).use { http ->
            val error = assertFailsWith<ClaudeApiException> { ClaudeClient(httpClient = http).complete(request) }
            assertEquals(500, error.status)
        }
        assertEquals(3, calls)
        assertEquals(750L, currentTime)
    }

    @Test
    fun givenBadRequest_whenCompleted_thenReturnsTypedErrorWithoutRetry() = runTest {
        var calls = 0
        HttpClient(
            MockEngine {
                calls++
                respond(
                    """{"type":"error","error":{"type":"invalid_request_error","message":"Petición inválida"}}""",
                    HttpStatusCode.BadRequest,
                )
            },
        ) { expectSuccess = true }.use { http ->
            val error = assertFailsWith<ClaudeApiException> { ClaudeClient(httpClient = http).complete(request) }
            assertEquals(400, error.status)
            assertEquals("invalid_request_error", error.type)
            assertEquals("Petición inválida", error.message)
        }
        assertEquals(1, calls)
    }

    @Test
    fun givenOtherStopReasons_whenDecoded_thenMapsKnownReasonsAndKeepsUnknownAsOther() = runTest {
        for ((reason, expected) in mapOf(
            "max_tokens" to LlmStopReason.MaxTokens,
            "refusal" to LlmStopReason.Refusal,
            "nuevo" to LlmStopReason.Other,
        )) {
            HttpClient(MockEngine { respond("""{"content":[],"stop_reason":"$reason"}""") }).use { http ->
                assertEquals(expected, ClaudeClient(httpClient = http).complete(request).stopReason)
            }
        }
    }

    private fun json(value: String) = Json.parseToJsonElement(value).jsonObject
}
