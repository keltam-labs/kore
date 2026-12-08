package com.gucodero.kore.mcp

import com.gucodero.kore.driver.KoreDriver
import com.gucodero.kore.driver.KoreDriverException
import com.gucodero.kore.driver.KoreDriverPolicy
import com.gucodero.kore.navigation.KoreNavigation
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import org.koin.core.Koin

internal expect fun bridgeClient(): HttpClient
internal expect val bridgePlatform: String
internal expect fun bridgeHost(): String

internal fun HttpClientConfig<*>.configureBridge() {
    install(WebSockets) { maxFrameSize = 16L shl 20 }
    install(HttpTimeout) { connectTimeoutMillis = 5_000 }
}

/** Punto de entrada del build de desarrollo. Comparte el ámbito de navegación de Koin. */
public fun startKoreMcp(
    koin: Koin,
    spec: () -> String,
    name: String,
    version: String,
    port: Int,
    token: String,
    hasJvm: Boolean,
): Job = CoroutineScope(Dispatchers.Main).launch(start = CoroutineStart.UNDISPATCHED) {
    val driver = try {
        koin.getOrNull<KoreDriver>() ?: KoreDriver(
            koin.getOrNull<KoreNavigation>() ?: KoreNavigation().also { koin.declare(it) },
            spec(),
            koin.getOrNull<KoreDriverPolicy>(),
        )
    } catch (_: Exception) {
        return@launch
    }
    val client = try {
        bridgeClient()
    } catch (_: Exception) {
        return@launch
    }
    // Se conserva entre conexiones para no volver a publicar el búfer del router.
    var seen = driver.historyJson()
    try {
        retryBridge { connected ->
            val session = withTimeout(5_000) { client.webSocketSession("ws://${bridgeHost()}:$port/") }
            try {
                suspend fun send(message: BridgeMessage) {
                    session.send(Frame.Text(bridgeJson.encodeToString(message)))
                }
                withTimeout(5_000) {
                    send(BridgeMessage("hello", BridgeProtocol, token, name, bridgePlatform, version, hasJvm))
                    val reply = session.incoming.receive() as? Frame.Text
                    val response = reply?.let { bridgeJson.decodeFromString<BridgeMessage>(it.readText()) }
                    check(response?.type == "hello_ok" && response.protocol == BridgeProtocol)
                }
                connected()
                val tools = driver.tools()
                val specMessage = try {
                    BridgeMessage(type = "spec", spec = driver.spec(), tools = tools)
                } catch (error: KoreDriverException) {
                    BridgeMessage(type = "spec", error = BridgeError(error.code, error.message.orEmpty()), tools = tools)
                }
                withTimeout(5_000) { send(specMessage) }
                coroutineScope {
                    val calls = Semaphore(16)
                    val events = launch {
                        val history = try {
                            driver.history()
                        } catch (_: KoreDriverException) {
                            return@launch
                        }
                        try {
                            history.collect {
                                val snapshot = driver.historyJson()
                                for (event in newHistory(seen, snapshot)) {
                                    withTimeout(5_000) { send(BridgeMessage(type = "navigation", event = event)) }
                                    seen = (seen + event).takeLast(50)
                                }
                                seen = snapshot
                            }
                        } catch (_: KoreDriverException) {
                            // La política puede retirar el permiso en ejecución.
                        }
                    }
                    try {
                        for (frame in session.incoming) {
                            if (frame !is Frame.Text) continue
                            val request = bridgeJson.decodeFromString<BridgeMessage>(frame.readText())
                            if (request.id == null) continue
                            if (!calls.tryAcquire()) {
                                withTimeout(5_000) {
                                    send(BridgeMessage(id = request.id, error = BridgeError("busy", "Demasiadas llamadas pendientes")))
                                }
                                continue
                            }
                            launch {
                                try {
                                    val reply = handleBridgeCall(request, driver::call)
                                    withTimeout(5_000) { send(reply) }
                                } finally {
                                    calls.release()
                                }
                            }
                        }
                    } finally {
                        events.cancel()
                        coroutineContext.cancelChildren()
                    }
                }
            } finally {
                session.cancel()
            }
        }
    } finally {
        client.close()
    }
}

private suspend fun KoreDriver.historyJson(): List<JsonElement> =
    (call("kore_history") as? JsonArray).orEmpty()

internal fun newHistory(previous: List<JsonElement>, current: List<JsonElement>): List<JsonElement> {
    val overlap = (minOf(previous.size, current.size) downTo 1).firstOrNull { count ->
        previous.takeLast(count) == current.take(count)
    } ?: 0
    return current.drop(overlap)
}
