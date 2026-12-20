package com.keltam.kore.mcp

import com.keltam.kore.KoreInternalApi
import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.driver.KoreDriverException
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import org.koin.core.Koin
import org.koin.core.error.NoDefinitionFoundException
import kotlin.coroutines.EmptyCoroutineContext

internal expect fun bridgeClient(): HttpClient

internal expect val bridgePlatform: String

internal expect fun bridgeHosts(): List<String>

internal expect fun checkBridgeHost(host: String)

internal expect fun bridgeWarning(message: String)

internal fun checkBridgeMain(dispatcher: CoroutineDispatcher): Boolean = try {
    dispatcher.isDispatchNeeded(context = EmptyCoroutineContext)
    true
} catch (error: IllegalStateException) {
    bridgeWarning(message = "Dispatchers.Main is unavailable (${bridgeFailureReason(error = error)}).")
    false
}

private const val BRIDGE_FRAME_LIMIT = 16 * 1024 * 1024

/**
 * Only CIO supports changing the maximum frame size. OkHttp and Js throw when opening the session.
 * Other engines rely on the shared check in [decodeBridgeMessage].
 */
internal fun HttpClientConfig<*>.configureBridge(engineFrameLimit: Boolean) {
    install(plugin = WebSockets) {
        if (engineFrameLimit) {
            maxFrameSize = BRIDGE_FRAME_LIMIT.toLong()
        }
    }
    install(plugin = HttpTimeout) { connectTimeoutMillis = 5_000 }
}

private fun Frame.Text.decodeBridgeMessage(): BridgeMessage {
    require(value = data.size <= BRIDGE_FRAME_LIMIT)
    return bridgeJson.decodeFromString<BridgeMessage>(string = readText())
}

internal suspend fun <T> openBridge(
    hosts: List<String>,
    open: suspend (String) -> T,
): T {
    for (host in hosts.dropLast(n = 1)) {
        try {
            return open(host)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
        }
    }
    return open(hosts.last())
}

/** Development build entry point. Shares the Koin navigation scope. */
@KoreInternalApi
public fun startKoreMcp(
    koin: Koin,
    name: String,
    version: String,
    port: Int,
    projectId: String,
    projectKey: String,
    hasJvm: Boolean,
): Job = if (!checkBridgeMain(dispatcher = Dispatchers.Main)) {
    Job().apply { complete() }
} else {
    CoroutineScope(context = Dispatchers.Main).launch(start = CoroutineStart.UNDISPATCHED) {
        val key = projectKey.hexToByteArray()
        val driver = try {
            koin.get<KoreDriver>()
        } catch (_: NoDefinitionFoundException) {
            bridgeWarning(message = "Koin has no definition for KoreDriver.")
            return@launch
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            bridgeWarning(message = "Koin could not create KoreDriver (${bridgeFailureReason(error = error)}).")
            return@launch
        }
        val client = try {
            bridgeClient()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            bridgeWarning(message = "Could not create the WebSocket client (${bridgeFailureReason(error = error)}).")
            return@launch
        }
        try {
            // Keep this across connections to avoid republishing the router buffer.
            var seen: List<JsonElement> = try {
                driver.historyJson().orEmpty()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                bridgeWarning(message = "Could not read the initial history (${bridgeFailureReason(error = error)}).")
                emptyList()
            }
            val hosts = bridgeHosts()
            val checkedHosts = mutableSetOf<String>()
            var endpoint = ""
            var stage = "opening the WebSocket"
            retryBridge(
                onFailure = { reason, count ->
                    bridgeWarning(message = "Failure during $stage at $endpoint ($reason, occurrence $count).")
                },
                stage = { stage },
            ) { connected ->
                stage = "opening the WebSocket"
                val session = openBridge(hosts = hosts) { host ->
                    endpoint = "ws://$host:$port/"
                    if (checkedHosts.add(element = host)) {
                        checkBridgeHost(host = host)
                    }
                    withTimeout(timeMillis = 5_000) { client.webSocketSession(urlString = endpoint) }
                }
                try {
                    stage = "authentication"

                    suspend fun send(message: BridgeMessage) {
                        session.send(frame = Frame.Text(text = bridgeJson.encodeToString(value = message)))
                    }
                    withTimeout(timeMillis = 5_000) {
                        authenticateBridge(
                            projectKey = key,
                            hello = BridgeMessage(
                                type = "hello",
                                protocol = BRIDGE_PROTOCOL,
                                project = projectId,
                                name = name,
                                platform = bridgePlatform,
                                version = version,
                                hasJvm = hasJvm,
                            ),
                            receive = {
                                val frame = session.incoming.receive() as Frame.Text
                                frame.decodeBridgeMessage()
                            },
                            send = ::send,
                        )
                    }
                    connected()
                    stage = "sending the catalog"
                    withTimeout(timeMillis = 5_000) { send(message = driver.bridgeCatalog()) }
                    stage = "WebSocket session"
                    coroutineScope {
                        val calls = Semaphore(permits = 16)
                        val events = launch historyEvents@{
                            val history = try {
                                driver.history()
                            } catch (error: KoreDriverException) {
                                bridgeWarning(
                                    message = "Navigation history unavailable (${bridgeFailureReason(error = error)}).",
                                )
                                return@historyEvents
                            }
                            try {
                                history.collect {
                                    val snapshot = driver.historyJson() ?: return@collect
                                    for (event in newHistory(
                                        previous = seen,
                                        current = snapshot,
                                    )) {
                                        withTimeoutOrNull(timeMillis = 5_000) {
                                            send(
                                                message = BridgeMessage(
                                                    type = "navigation",
                                                    event = event,
                                                ),
                                            )
                                        } ?: throw BridgeEventTimeout()
                                        seen = (seen + event).takeLast(n = 50)
                                    }
                                    seen = snapshot
                                }
                            } catch (error: KoreDriverException) {
                                bridgeWarning(
                                    message = "Navigation history interrupted (${bridgeFailureReason(error = error)}).",
                                )
                            }
                        }
                        try {
                            for (frame in session.incoming) {
                                if (frame !is Frame.Text) {
                                    continue
                                }
                                val request = frame.decodeBridgeMessage()
                                if (request.id == null) {
                                    continue
                                }
                                if (!calls.tryAcquire()) {
                                    withTimeout(timeMillis = 5_000) {
                                        send(
                                            message = BridgeMessage(
                                                id = request.id,
                                                error = BridgeError(
                                                    code = BridgeErrorCode.Busy.wire,
                                                    message = "Too many pending calls",
                                                ),
                                            ),
                                        )
                                    }
                                    continue
                                }
                                launch {
                                    replyToBridgeCall(
                                        request = request,
                                        calls = calls,
                                        call = driver::call,
                                        send = ::send,
                                    )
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
}

/** Respond with the permit acquired by the session. A send timeout invalidates the entire connection. */
internal suspend fun replyToBridgeCall(
    request: BridgeMessage,
    calls: Semaphore,
    call: suspend (String, JsonElement) -> JsonElement,
    send: suspend (BridgeMessage) -> Unit,
) {
    try {
        val reply = handleBridgeCall(
            request = request,
            call = call,
        )
        withTimeoutOrNull(timeMillis = 5_000) { send(reply) } ?: throw BridgeReplyTimeout()
    } finally {
        calls.release()
    }
}

internal suspend fun KoreDriver.historyJson(): JsonArray? = call(name = "kore_history") as? JsonArray

internal fun KoreDriver.bridgeCatalog(): BridgeMessage {
    val tools = tools()
    return try {
        BridgeMessage(
            type = "spec",
            spec = spec(),
            tools = tools,
        )
    } catch (error: KoreDriverException) {
        BridgeMessage(
            type = "spec",
            error = BridgeError(
                code = BridgeErrorCode.Forbidden.wire,
                message = error.message.orEmpty(),
            ),
            tools = tools,
        )
    }
}

internal fun newHistory(
    previous: List<JsonElement>,
    current: List<JsonElement>,
): List<JsonElement> {
    val overlap = (
        minOf(
            a = previous.size,
            b = current.size,
        ) downTo 1
    ).firstOrNull { count ->
        previous.takeLast(n = count) == current.take(n = count)
    } ?: 0
    return current.drop(n = overlap)
}
