package com.keltam.kore.mcp

import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js

// El motor Js rechaza el límite de frame al abrir el WebSocket. Kore lo comprueba al decodificar.
internal actual fun bridgeClient(): HttpClient = HttpClient(
    engineFactory = Js,
) { configureBridge(engineFrameLimit = false) }

internal actual val bridgePlatform: String = "web-wasm"

internal actual fun bridgeHosts(): List<String> = listOf(element = "127.0.0.1")

internal actual fun checkBridgeHost(host: String) = Unit

internal actual fun bridgeWarning(message: String) {
    warnBridgeConsole(message = "KoreMcp: $message")
}

@JsFun(code = "(message) => console.warn(message)")
private external fun warnBridgeConsole(message: String)
