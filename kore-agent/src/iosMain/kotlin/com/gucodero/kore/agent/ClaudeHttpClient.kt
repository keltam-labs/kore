package com.gucodero.kore.agent

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin

internal actual fun claudeHttpClient(): HttpClient = HttpClient(Darwin) { configureClaudeTimeouts() }
