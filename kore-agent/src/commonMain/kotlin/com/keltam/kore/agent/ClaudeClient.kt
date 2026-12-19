package com.keltam.kore.agent

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.headers
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Error HTTP de Claude con el estado y el tipo que devolvió el servidor. */
public class ClaudeApiException(
    public val status: Int,
    public val type: String,
    message: String,
) : IllegalStateException(message)

/**
 * Cliente HTTP de la API de mensajes de Claude.
 *
 * @param baseUrl URL base de la API o del backend de la app.
 * @param headers cabeceras de la app, resueltas una vez por llamada a [complete] y reutilizadas en sus reintentos.
 * @param apiKey clave directa solo para desarrollo. Queda expuesta en el navegador. En producción,
 * el backend conserva la clave y la app se autentica ante él con [headers].
 * @param model modelo que atiende la conversación.
 * @param maxTokens límite de tokens por respuesta.
 * @param effort esfuerzo opcional del modelo.
 * @param fallbacks activa el fallback del servidor.
 * @param httpClient cliente inyectado. Quien lo proporciona configura sus timeouts y lo cierra.
 * El cliente por defecto configura diez minutos para la petición y el socket donde el motor lo admite.
 */
public class ClaudeClient(
    private val baseUrl: String = "https://api.anthropic.com",
    private val headers: suspend () -> Map<String, String> = { emptyMap() },
    private val apiKey: String? = null,
    private val model: String = "claude-opus-5-5",
    private val maxTokens: Int = 16000,
    private val effort: String? = null,
    private val fallbacks: Boolean = true,
    httpClient: HttpClient? = null,
) : LlmClient,
    AutoCloseable {
    private val ownsClient = httpClient == null
    private val client = httpClient ?: claudeHttpClient()

    /** Envía la conversación y devuelve la respuesta. Reintenta hasta dos veces los errores transitorios. */
    override suspend fun complete(request: LlmRequest): LlmResponse {
        val payload = payload(request = request).toString()
        val extraHeaders = headers().toMap()
        var retries = 0
        while (true) {
            val retryAfter = try {
                val response = client.post(urlString = "${baseUrl.trimEnd('/')}/v1/messages") {
                    expectSuccess = false
                    contentType(type = ContentType.Application.Json)
                    headers {
                        extraHeaders.forEach { (name, value) ->
                            append(
                                name = name,
                                value = value,
                            )
                        }
                        append(
                            name = "anthropic-version",
                            value = "2026-10-21",
                        )
                        apiKey?.let {
                            append(
                                name = "x-api-key",
                                value = it,
                            )
                            set(
                                name = "anthropic-dangerous-direct-browser-access",
                                value = "true",
                            )
                        }
                        if (fallbacks) {
                            append(
                                name = "anthropic-beta",
                                value = "server-side-fallback-2026-07-01",
                            )
                        }
                    }
                    setBody(body = payload)
                }
                val status = response.status.value
                val body = response.bodyAsText()
                if (status in 200..299) {
                    return decode(body = body)
                }
                if (retries == 2 || (status != 429 && status !in 500..599)) {
                    throw decodeError(
                        status = status,
                        body = body,
                    )
                }

                response.headers[HttpHeaders.RetryAfter]
                    ?.trim()
                    ?.toLongOrNull()
                    ?.takeIf { it >= 0 }
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                if (retries == 2) {
                    throw error
                }
                null
            }
            delay(duration = retryAfter?.seconds ?: (250L shl retries).milliseconds)
            retries++
        }
    }

    /** Cierra el cliente HTTP creado por ClaudeClient. */
    override fun close() {
        if (ownsClient) {
            client.close()
        }
    }

    private fun payload(request: LlmRequest): JsonObject = buildJsonObject {
        put(
            key = "model",
            value = model,
        )
        put(
            key = "max_tokens",
            value = maxTokens,
        )
        put(
            key = "system",
            value = request.system,
        )
        put(
            key = "tools",
            element = JsonArray(
                content = request.tools.map { tool ->
                    buildJsonObject {
                        put(
                            key = "name",
                            value = tool.name,
                        )
                        put(
                            key = "description",
                            value = tool.description,
                        )
                        put(
                            key = "input_schema",
                            element = tool.inputSchema,
                        )
                    }
                },
            ),
        )
        put(
            key = "messages",
            element = JsonArray(
                content = request.messages.map { message ->
                    buildJsonObject {
                        put(
                            key = "role",
                            value = if (message.role == LlmRole.User) "user" else "assistant",
                        )
                        put(
                            key = "content",
                            element = JsonArray(content = message.content.map(transform = ::encode)),
                        )
                    }
                },
            ),
        )
        effort?.let {
            put(
                key = "output_config",
                element = buildJsonObject {
                    put(
                        key = "effort",
                        value = it,
                    )
                },
            )
        }
        put(
            key = "cache_control",
            element = buildJsonObject {
                put(
                    key = "type",
                    value = "ephemeral",
                )
            },
        )
        if (fallbacks) {
            put(
                key = "fallbacks",
                value = "default",
            )
        }
    }
}

internal expect fun claudeHttpClient(): HttpClient

internal fun HttpClientConfig<*>.configureClaudeTimeouts() {
    install(plugin = HttpTimeout) {
        requestTimeoutMillis = 10.minutes.inWholeMilliseconds
        socketTimeoutMillis = 10.minutes.inWholeMilliseconds
    }
}

private fun encode(block: LlmBlock): JsonObject = when (block) {
    is LlmBlock.Text -> block.originalJson ?: buildJsonObject {
        put(
            key = "type",
            value = "text",
        )
        put(
            key = "text",
            value = block.text,
        )
    }
    is LlmBlock.ToolUse -> block.originalJson ?: buildJsonObject {
        put(
            key = "type",
            value = "tool_use",
        )
        put(
            key = "id",
            value = block.id,
        )
        put(
            key = "name",
            value = block.name,
        )
        put(
            key = "input",
            element = block.input,
        )
    }
    is LlmBlock.ToolResult -> buildJsonObject {
        put(
            key = "type",
            value = "tool_result",
        )
        put(
            key = "tool_use_id",
            value = block.toolUseId,
        )
        put(
            key = "content",
            value = block.content,
        )
        put(
            key = "is_error",
            value = block.isError,
        )
    }
    is LlmBlock.Opaque -> block.json
}

private fun decode(body: String): LlmResponse {
    val json = Json.parseToJsonElement(string = body).jsonObject
    val content = json.getValue(key = "content").jsonArray.map {
        val block = it.jsonObject
        when (block.string(key = "type")) {
            "text" -> LlmBlock.Text(text = block.requiredString(key = "text")).apply { originalJson = block }
            "tool_use" ->
                LlmBlock
                    .ToolUse(
                        id = block.requiredString(key = "id"),
                        name = block.requiredString(key = "name"),
                        input = block.getValue(key = "input").jsonObject,
                    ).apply { originalJson = block }
            else -> LlmBlock.Opaque(json = block)
        }
    }
    val reason = when (json.string(key = "stop_reason")) {
        "end_turn" -> LlmStopReason.EndTurn
        "tool_use" -> LlmStopReason.ToolUse
        "max_tokens" -> LlmStopReason.MaxTokens
        "pause_turn" -> LlmStopReason.PauseTurn
        "refusal" -> LlmStopReason.Refusal
        else -> LlmStopReason.Other
    }
    return LlmResponse(
        content = content,
        stopReason = reason,
    )
}

private fun decodeError(
    status: Int,
    body: String,
): ClaudeApiException {
    val envelope = runCatching { Json.parseToJsonElement(string = body) as? JsonObject }.getOrNull()
    val error = envelope?.get(key = "error") as? JsonObject
    return ClaudeApiException(
        status = status,
        type = error?.string(key = "type") ?: "http_error",
        message = error?.string(key = "message") ?: "Claude devolvió HTTP $status",
    )
}

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonObject.requiredString(key: String): String =
    requireNotNull(value = string(key = key)) { "La respuesta de Claude requiere el campo «$key»" }
