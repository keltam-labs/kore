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
        throw BridgeHandshakeException(reason)
    }
}

internal suspend fun authenticateBridge(
    projectKey: ByteArray,
    hello: BridgeMessage,
    receive: suspend () -> BridgeMessage,
    send: suspend (BridgeMessage) -> Unit,
) {
    val challenge = receive()
    requireHandshake(challenge.type == "challenge" && challenge.protocol == BRIDGE_PROTOCOL, "challenge incompatible")
    val nonceCli = challenge.nonce.orEmpty()
    requireHandshake(
        nonceCli.length == 64 && nonceCli.all { it in "0123456789abcdefABCDEF" },
        "nonce de la CLI inválido",
    )
    val nonceApp = CryptographyRandom.nextBytes(32).toHexString()
    requireHandshake(
        !nonceApp.equals(
            nonceCli,
            ignoreCase = true,
        ),
        "nonce repetido",
    )
    send(
        hello.copy(
            nonce = nonceApp,
            proof = bridgeProof(projectKey, "app|$nonceCli|$nonceApp"),
        ),
    )

    val response = receive()
    if (response.type == "hello_error") {
        throw BridgeHandshakeException(
            when (response.error?.code) {
                "unsupported_protocol" -> "la CLI rechazó la versión del protocolo"
                "wrong_project" -> "la CLI está conectada a otro proyecto"
                "unauthorized" -> "la CLI rechazó la prueba de la app"
                "invalid_hello" -> "la CLI rechazó los metadatos de la app"
                else -> "la CLI rechazó hello"
            },
        )
    }
    requireHandshake(
        response.type == "hello_ok" && response.protocol == BRIDGE_PROTOCOL && !response.id.isNullOrEmpty(),
        "hello_ok inválido",
    )
    val expected = bridgeProof(projectKey, "cli|$nonceApp|$nonceCli")
    val proof = response.proof.orEmpty()
    requireHandshake(proof.length == expected.length, "prueba de la CLI inválida")
    var mismatch = 0
    for (i in expected.indices) {
        mismatch = mismatch or (expected[i].code xor proof[i].code)
    }
    requireHandshake(mismatch == 0, "prueba de la CLI inválida")
}

internal suspend fun bridgeProof(
    projectKey: ByteArray,
    transcript: String,
): String = CryptographyProvider.Default
    .get(HMAC)
    .keyDecoder(SHA256)
    .decodeFromByteArray(HMAC.Key.Format.RAW, projectKey)
    .signatureGenerator()
    .generateSignature(transcript.encodeToByteArray())
    .toHexString()

internal suspend fun handleBridgeCall(
    request: BridgeMessage,
    call: suspend (String, JsonElement) -> JsonElement,
): BridgeMessage {
    val id = requireNotNull(request.id)
    val name = request.name ?: return BridgeMessage(
        id = id,
        error = BridgeError("invalid_call", "Falta name"),
    )
    return try {
        val result = withTimeout(30_000) { call(name, request.arguments ?: JsonObject(emptyMap())) }
        val details = (result as? JsonObject)?.takeIf { it.size == 1 }?.get("error") as? JsonObject
        val code = (details?.get("code") as? JsonPrimitive)?.contentOrNull
        val message = (details?.get("message") as? JsonPrimitive)?.contentOrNull
        if (code != null && message != null) {
            BridgeMessage(
                id = id,
                error = BridgeError(code, message),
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
            error = BridgeError("timed_out", "Venció el plazo de la herramienta"),
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        BridgeMessage(
            id = id,
            error = BridgeError("tool_failed", "Falló la herramienta"),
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
    else -> generateSequence(error) { it.cause }
        .take(5)
        .joinToString(" / ") { it::class.simpleName ?: "error" }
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
            bridgeFailureReason(error)
        }
        val failure = stage() to reason
        failures = if (failure == previousFailure) failures + 1 else 1
        previousFailure = failure
        if (failures == 1 || failures % 10 == 0) {
            onFailure(reason, failures)
        }
        delay(backoff)
        backoff = (backoff * 2).coerceAtMost(8_000L)
    }
}
