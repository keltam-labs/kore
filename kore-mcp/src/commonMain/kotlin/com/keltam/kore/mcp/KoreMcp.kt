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
    bridgeWarning(message = "Dispatchers.Main no está disponible (${bridgeFailureReason(error = error)}).")
    false
}

private const val BRIDGE_FRAME_LIMIT = 16 * 1024 * 1024

/**
 * Solo CIO admite cambiar el tamaño máximo de frame: OkHttp y el motor Js lanzan al abrir la sesión. Los demás motores
 * dependen de la comprobación común de [decodeBridgeMessage].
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

/** Punto de entrada del build de desarrollo. Comparte el ámbito de navegación de Koin. */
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
            bridgeWarning(message = "Koin no tiene una definición de KoreDriver.")
            return@launch
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            bridgeWarning(message = "Koin no pudo crear KoreDriver (${bridgeFailureReason(error = error)}).")
            return@launch
        }
        val client = try {
            bridgeClient()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            bridgeWarning(message = "No se pudo crear el cliente WebSocket (${bridgeFailureReason(error = error)}).")
            return@launch
        }
        try {
            // Se conserva entre conexiones para no volver a publicar el búfer del router.
            var seen: List<JsonElement> = try {
                driver.historyJson().orEmpty()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                bridgeWarning(message = "No se pudo leer el historial inicial (${bridgeFailureReason(error = error)}).")
                emptyList()
            }
            val hosts = bridgeHosts()
            val checkedHosts = mutableSetOf<String>()
            var endpoint = ""
            var stage = "apertura del WebSocket"
            retryBridge(
                onFailure = { reason, count ->
                    bridgeWarning(message = "Fallo en $stage en $endpoint ($reason, ocurrencia $count).")
                },
                stage = { stage },
            ) { connected ->
                stage = "apertura del WebSocket"
                val session = openBridge(hosts = hosts) { host ->
                    endpoint = "ws://$host:$port/"
                    if (checkedHosts.add(element = host)) {
                        checkBridgeHost(host = host)
                    }
                    withTimeout(timeMillis = 5_000) { client.webSocketSession(urlString = endpoint) }
                }
                try {
                    stage = "autenticación"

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
                    stage = "envío del catálogo"
                    withTimeout(timeMillis = 5_000) { send(message = driver.bridgeCatalog()) }
                    stage = "sesión WebSocket"
                    coroutineScope {
                        val calls = Semaphore(permits = 16)
                        val events = launch historyEvents@{
                            val history = try {
                                driver.history()
                            } catch (error: KoreDriverException) {
                                bridgeWarning(
                                    message = "Historial de navegación no disponible (${bridgeFailureReason(
                                        error = error,
                                    )}).",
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
                                    message = "Se interrumpió el historial de navegación (${bridgeFailureReason(
                                        error = error,
                                    )}).",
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
                                                    message = "Demasiadas llamadas pendientes",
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

/** Responde con el permiso adquirido por la sesión. Un envío vencido invalida toda la conexión. */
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
