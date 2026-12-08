package com.gucodero.kore.mcp


import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin

internal actual fun bridgeClient(): HttpClient = HttpClient(Darwin) { configureBridge() }
internal actual val bridgePlatform: String = "ios"
internal actual fun bridgeHost(): String = "127.0.0.1"
