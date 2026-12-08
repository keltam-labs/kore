package com.gucodero.kore.mcp


import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js

internal actual fun bridgeClient(): HttpClient = HttpClient(Js) { configureBridge() }
internal actual val bridgePlatform: String = "web-wasm"
internal actual fun bridgeHosts(): List<String> = listOf("127.0.0.1")

internal actual fun checkBridgeHost(host: String) = Unit

internal actual fun bridgeWarning(message: String) {
    warnBridgeConsole("KoreMcp: $message")
}

@JsFun("(message) => console.warn(message)")
private external fun warnBridgeConsole(message: String)
