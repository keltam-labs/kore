package com.gucodero.kore.mcp

import android.os.Build
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp

internal actual fun bridgeClient(): HttpClient = HttpClient(OkHttp) { configureBridge() }
internal actual val bridgePlatform: String = "android"

internal actual fun bridgeHost(): String =
    if (Build.FINGERPRINT.startsWith("generic") || Build.HARDWARE in setOf("goldfish", "ranchu")) "10.0.2.2"
    else "127.0.0.1"
