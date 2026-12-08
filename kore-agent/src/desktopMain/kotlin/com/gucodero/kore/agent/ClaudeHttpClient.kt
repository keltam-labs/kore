package com.gucodero.kore.agent

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO

internal actual fun claudeHttpClient(): HttpClient = HttpClient(CIO) { configureClaudeTimeouts() }
