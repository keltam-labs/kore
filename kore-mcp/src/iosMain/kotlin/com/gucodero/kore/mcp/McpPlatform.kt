package com.gucodero.kore.mcp


import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin

// Con Darwin, Kore comprueba el límite al decodificar el mensaje.
internal actual fun bridgeClient(): HttpClient = HttpClient(Darwin) { configureBridge(engineFrameLimit = false) }
internal actual val bridgePlatform: String = "ios"
internal actual fun bridgeHosts(): List<String> = listOf("127.0.0.1")

internal actual fun checkBridgeHost(host: String) = Unit

internal actual fun bridgeWarning(message: String) {
    println("KoreMcp: $message")
}
