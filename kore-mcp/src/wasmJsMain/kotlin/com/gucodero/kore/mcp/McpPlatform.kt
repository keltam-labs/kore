package com.gucodero.kore.mcp


import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js

internal actual fun bridgeClient(): HttpClient = HttpClient(Js) { configureBridge() }
internal actual val bridgePlatform: String = "web-wasm"
internal actual fun bridgeHost(): String = "127.0.0.1"
