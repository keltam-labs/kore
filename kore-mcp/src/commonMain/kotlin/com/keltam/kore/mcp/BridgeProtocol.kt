package com.keltam.kore.mcp

import com.keltam.kore.driver.KoreTool
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.HMAC
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal const val BRIDGE_PROTOCOL = 3
internal val bridgeJson = Json { ignoreUnknownKeys = true }

internal enum class BridgeErrorCode(
    val wire: String,
) {
    Busy(wire = "busy"),
    Forbidden(wire = "forbidden"),
    InvalidCall(wire = "invalid_call"),
    InvalidHello(wire = "invalid_hello"),
    TimedOut(wire = "timed_out"),
    ToolFailed(wire = "tool_failed"),
    Unauthorized(wire = "unauthorized"),
    UnsupportedProtocol(wire = "unsupported_protocol"),
    WrongProject(wire = "wrong_project"),
}

@Serializable
internal data class BridgeError(
    val code: String,
    val message: String,
)

@Serializable
internal data class BridgeMessage(
    val type: String? = null,
    val protocol: Int? = null,
    val nonce: String? = null,
    val project: String? = null,
    val proof: String? = null,
    val name: String? = null,
    val platform: String? = null,
    val version: String? = null,
    val hasJvm: Boolean? = null,
    val id: String? = null,
    val arguments: JsonElement? = null,
    val result: JsonElement? = null,
    val error: BridgeError? = null,
    val spec: JsonObject? = null,
    val event: JsonElement? = null,
    val tools: List<KoreTool>? = null,
) {
    override fun toString(): String = "BridgeMessage(type=$type, id=$id)"
}

private class BridgeHandshakeException(
    val reason: String,
) : IllegalStateException(reason)

private fun requireHandshake(
    condition: Boolean,
    reason: String,
) {
    if (!condition) {
        throw BridgeHandshakeException(reason = reason)
    }
}

internal suspend fun authenticateBridge(
    projectKey: ByteArray,
    hello: BridgeMessage,
    receive: suspend () -> BridgeMessage,
    send: suspend (BridgeMessage) -> Unit,
) {
    val challenge = receive()
    requireHandshake(
        condition = challenge.type == "challenge" && challenge.protocol == BRIDGE_PROTOCOL,
        reason = "challenge incompatible",
    )
    val nonceCli = challenge.nonce.orEmpty()
    requireHandshake(
        condition = nonceCli.length == 64 && nonceCli.all { it in "0123456789abcdefABCDEF" },
        reason = "nonce de la CLI inválido",
    )
    val nonceApp = CryptographyRandom.nextBytes(size = 32).toHexString()
    requireHandshake(
        condition = !nonceApp.equals(
            other = nonceCli,
            ignoreCase = true,
        ),
        reason = "nonce repetido",
    )
    send(
        hello.copy(
            nonce = nonceApp,
            proof = bridgeProof(
                projectKey = projectKey,
                transcript = "app|$nonceCli|$nonceApp",
            ),
        ),
    )

    val response = receive()
    if (response.type == "hello_error") {
        throw BridgeHandshakeException(
            reason = when (response.error?.code) {
                BridgeErrorCode.UnsupportedProtocol.wire -> "la CLI rechazó la versión del protocolo"
                BridgeErrorCode.WrongProject.wire -> "la CLI está conectada a otro proyecto"
                BridgeErrorCode.Unauthorized.wire -> "la CLI rechazó la prueba de la app"
                BridgeErrorCode.InvalidHello.wire -> "la CLI rechazó los metadatos de la app"
                else -> "la CLI rechazó hello"
            },
        )
    }
    requireHandshake(
        condition = response.type == "hello_ok" && response.protocol == BRIDGE_PROTOCOL && !response.id.isNullOrEmpty(),
        reason = "hello_ok inválido",
    )
    val expected = bridgeProof(
        projectKey = projectKey,
        transcript = "cli|$nonceApp|$nonceCli",
    )
    val proof = response.proof.orEmpty()
    requireHandshake(
        condition = proof.length == expected.length,
        reason = "prueba de la CLI inválida",
    )
    var mismatch = 0
    for (i in expected.indices) {
        mismatch = mismatch or (expected[i].code xor proof[i].code)
    }
    requireHandshake(
        condition = mismatch == 0,
        reason = "prueba de la CLI inválida",
    )
}

internal suspend fun bridgeProof(
    projectKey: ByteArray,
    transcript: String,
): String = CryptographyProvider.Default
    .get(identifier = HMAC)
    .keyDecoder(digest = SHA256)
    .decodeFromByteArray(
        format = HMAC.Key.Format.RAW,
        bytes = projectKey,
    ).signatureGenerator()
    .generateSignature(data = transcript.encodeToByteArray())
    .toHexString()

internal suspend fun handleBridgeCall(
    request: BridgeMessage,
    call: suspend (String, JsonElement) -> JsonElement,
): BridgeMessage {
    val id = requireNotNull(value = request.id)
    val name = request.name ?: return BridgeMessage(
        id = id,
        error = BridgeError(
            code = BridgeErrorCode.InvalidCall.wire,
            message = "Falta name",
        ),
    )
    return try {
        val result =
            withTimeout(timeMillis = 30_000) { call(name, request.arguments ?: JsonObject(content = emptyMap())) }
        val details = (result as? JsonObject)?.takeIf { it.size == 1 }?.get(key = "error") as? JsonObject
        val code = (details?.get(key = "code") as? JsonPrimitive)?.contentOrNull
        val message = (details?.get(key = "message") as? JsonPrimitive)?.contentOrNull
        if (code != null && message != null) {
            BridgeMessage(
                id = id,
                error = BridgeError(
                    code = code,
                    message = message,
                ),
            )
        } else {
            BridgeMessage(
                id = id,
                result = result,
            )
        }
    } catch (_: TimeoutCancellationException) {
        BridgeMessage(
            id = id,
            error = BridgeError(
                code = BridgeErrorCode.TimedOut.wire,
                message = "Venció el plazo de la herramienta",
            ),
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        BridgeMessage(
            id = id,
            error = BridgeError(
                code = BridgeErrorCode.ToolFailed.wire,
                message = "Falló la herramienta",
            ),
        )
    }
}

internal class BridgeReplyTimeout : IllegalStateException()

internal class BridgeEventTimeout : IllegalStateException()

// Los mensajes de excepciones y las respuestas remotas pueden contener datos sensibles.
internal fun bridgeFailureReason(error: Throwable): String = when (error) {
    is BridgeHandshakeException -> error.reason
    is BridgeReplyTimeout -> "venció el plazo de envío de una respuesta"
    is BridgeEventTimeout -> "venció el plazo de envío de un evento de navegación"
    is TimeoutCancellationException -> "venció el plazo"
    else -> generateSequence(seed = error) { it.cause }
        .take(n = 5)
        .joinToString(separator = " / ") { it::class.simpleName ?: "error" }
}

internal suspend fun retryBridge(
    onFailure: (reason: String, count: Int) -> Unit = { _, _ -> },
    stage: () -> String = { "" },
    connect: suspend (connected: () -> Unit) -> Unit,
) {
    var backoff = 250L
    var previousFailure: Pair<String, String>? = null
    var failures = 0
    while (true) {
        val reason = try {
            connect { backoff = 250L }
            "conexión cerrada"
        } catch (error: Exception) {
            // Una cancelación del motor permite reintentar. La del dueño del puente termina el bucle.
            currentCoroutineContext().ensureActive()
            bridgeFailureReason(error = error)
        }
        val failure = stage() to reason
        failures = if (failure == previousFailure) failures + 1 else 1
        previousFailure = failure
        if (failures == 1 || failures % 10 == 0) {
            onFailure(reason, failures)
        }
        delay(timeMillis = backoff)
        backoff = (backoff * 2).coerceAtMost(maximumValue = 8_000L)
    }
}
