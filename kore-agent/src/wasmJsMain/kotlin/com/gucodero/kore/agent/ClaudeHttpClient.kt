package com.gucodero.kore.agent

import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js

internal actual fun claudeHttpClient(): HttpClient = HttpClient(Js) { configureClaudeTimeouts() }
