package com.gucodero.kore.mcp


import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO

internal actual fun bridgeClient(): HttpClient = HttpClient(CIO) { configureBridge() }
internal actual val bridgePlatform: String = "desktop"
internal actual fun bridgeHost(): String = "127.0.0.1"
