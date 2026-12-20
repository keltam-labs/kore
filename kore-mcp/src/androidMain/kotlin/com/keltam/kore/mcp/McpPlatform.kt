package com.keltam.kore.mcp

import android.os.Build
import android.security.NetworkSecurityPolicy
import android.util.Log
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO

// CIO supports setting a 16 MiB limit per frame.
internal actual fun bridgeClient(): HttpClient =
    HttpClient(engineFactory = CIO) { configureBridge(engineFrameLimit = true) }

internal actual val bridgePlatform: String = "android"

internal actual fun bridgeHosts(): List<String> = androidBridgeHosts(
    emulator = Build.FINGERPRINT.startsWith(prefix = "generic") || Build.HARDWARE in setOf("goldfish", "ranchu"),
)

internal fun androidBridgeHosts(emulator: Boolean): List<String> =
    if (emulator) listOf("127.0.0.1", "10.0.2.2") else listOf(element = "127.0.0.1")

internal actual fun checkBridgeHost(host: String) {
    if (!NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(host)) {
        bridgeWarning(message = "Android network policy blocks traffic without TLS to $host.")
    }
}

internal actual fun bridgeWarning(message: String) {
    Log.w("KoreMcp", message)
}
