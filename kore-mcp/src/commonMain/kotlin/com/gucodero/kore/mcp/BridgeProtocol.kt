package com.gucodero.kore.mcp

import com.gucodero.kore.driver.KoreTool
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

internal const val BridgeProtocol = 2
internal val bridgeJson = Json { ignoreUnknownKeys = true }

@Serializable
internal data class BridgeError(val code: String, val message: String)

@Serializable
internal data class BridgeMessage(
    val type: String? = null,
    val protocol: Int? = null,
    val nonce: String? = null,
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

internal suspend fun authenticateBridge(
    token: String,
    hello: BridgeMessage,
    receive: suspend () -> BridgeMessage,
    send: suspend (BridgeMessage) -> Unit,
) {
    val challenge = receive()
    check(challenge.type == "challenge" && challenge.protocol == BridgeProtocol)
    val nonceCli = checkNotNull(challenge.nonce)
    check(nonceCli.length == 64 && nonceCli.all { it in "0123456789abcdefABCDEF" })
    val nonceApp = CryptographyRandom.nextBytes(32).toHexString()
    check(!nonceApp.equals(nonceCli, ignoreCase = true))
    send(hello.copy(nonce = nonceApp, proof = bridgeProof(token, "app|$nonceCli|$nonceApp")))

    val response = receive()
    check(response.type == "hello_ok" && response.protocol == BridgeProtocol && !response.id.isNullOrEmpty())
    val expected = bridgeProof(token, "cli|$nonceApp|$nonceCli")
    val proof = checkNotNull(response.proof)
    check(proof.length == expected.length)
    var mismatch = 0
    for (i in expected.indices) {
        mismatch = mismatch or (expected[i].code xor proof[i].code)
    }
    check(mismatch == 0)
}

internal suspend fun bridgeProof(token: String, transcript: String): String =
    CryptographyProvider.Default.get(HMAC).keyDecoder(SHA256)
        .decodeFromByteArray(HMAC.Key.Format.RAW, token.encodeToByteArray())
        .signatureGenerator().generateSignature(transcript.encodeToByteArray()).toHexString()

internal suspend fun handleBridgeCall(
    request: BridgeMessage,
    call: suspend (String, JsonElement) -> JsonElement,
): BridgeMessage {
    val id = requireNotNull(request.id)
    val name = request.name ?: return BridgeMessage(id = id, error = BridgeError("invalid_call", "Falta name"))
    return try {
        val result = withTimeout(30_000) { call(name, request.arguments ?: JsonObject(emptyMap())) }
        val details = (result as? JsonObject)?.takeIf { it.size == 1 }?.get("error") as? JsonObject
        val code = (details?.get("code") as? JsonPrimitive)?.contentOrNull
        val message = (details?.get("message") as? JsonPrimitive)?.contentOrNull
        if (code != null && message != null) BridgeMessage(id = id, error = BridgeError(code, message))
        else BridgeMessage(id = id, result = result)
    } catch (_: TimeoutCancellationException) {
        BridgeMessage(id = id, error = BridgeError("timed_out", "Venció el plazo de la herramienta"))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        BridgeMessage(id = id, error = BridgeError("tool_failed", "Falló la herramienta"))
    }
}

internal suspend fun retryBridge(connect: suspend (connected: () -> Unit) -> Unit) {
    var backoff = 250L
    while (true) {
        try {
            connect { backoff = 250L }
        } catch (_: CancellationException) {
            // El motor puede cancelar una sesión al fallar. El dueño del puente todavía puede reintentar.
            currentCoroutineContext().ensureActive()
        } catch (_: Exception) {
            // El servidor es opcional. Sus errores no interrumpen la aplicación.
        }
        delay(backoff)
        backoff = (backoff * 2).coerceAtMost(8_000L)
    }
}
