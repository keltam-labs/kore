package com.keltam.kore.agent

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp

internal actual fun claudeHttpClient(): HttpClient = HttpClient(engineFactory = OkHttp) { configureClaudeTimeouts() }
