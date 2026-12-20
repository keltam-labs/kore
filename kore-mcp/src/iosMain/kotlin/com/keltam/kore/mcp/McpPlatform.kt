package com.keltam.kore.mcp

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin

// With Darwin, Kore checks the limit when decoding the message.
internal actual fun bridgeClient(): HttpClient =
    HttpClient(engineFactory = Darwin) { configureBridge(engineFrameLimit = false) }

internal actual val bridgePlatform: String = "ios"

internal actual fun bridgeHosts(): List<String> = listOf(element = "127.0.0.1")

internal actual fun checkBridgeHost(host: String) = Unit

internal actual fun bridgeWarning(message: String) {
    println(message = "KoreMcp: $message")
}
