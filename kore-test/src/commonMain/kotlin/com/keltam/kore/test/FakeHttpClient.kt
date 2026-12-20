package com.keltam.kore.test

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

/**
 * Creates a network-free client that delegates requests to [handler] and configures ContentNegotiation with [json].
 * [expectSuccess] enables Ktor HTTP status validation. The caller must close the client.
 *
 * ```kotlin
 * val client = fakeHttpClient { request ->
 *     assertEquals("/notes", request.url.encodedPath)
 *     respond("[]", headers = headersOf(HttpHeaders.ContentType, "application/json"))
 * }
 * ```
 */
public fun fakeHttpClient(
    expectSuccess: Boolean = true,
    json: Json = Json,
    handler: MockRequestHandler,
): HttpClient = HttpClient(engineFactory = MockEngine) {
    engine { addHandler(handler = handler) }
    this.expectSuccess = expectSuccess
    install(plugin = ContentNegotiation) { json(json = json) }
}
