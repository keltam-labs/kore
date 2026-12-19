package com.keltam.kore.mcp

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO

// CIO permite configurar el límite de 16 MiB por frame.
internal actual fun bridgeClient(): HttpClient = HttpClient(
    engineFactory = CIO,
) { configureBridge(engineFrameLimit = true) }

internal actual val bridgePlatform: String = "desktop"

internal actual fun bridgeHosts(): List<String> = listOf(element = "127.0.0.1")

internal actual fun checkBridgeHost(host: String) = Unit

internal actual fun bridgeWarning(message: String) {
    System.err.println("KoreMcp: $message")
}
