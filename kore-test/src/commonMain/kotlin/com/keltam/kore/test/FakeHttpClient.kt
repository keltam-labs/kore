package com.keltam.kore.test

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

/**
 * Crea un cliente sin red que atiende cada petición con [handler] y configura ContentNegotiation
 * con [json]. [expectSuccess] activa la validación de estados HTTP de Ktor. Quien crea el cliente lo cierra.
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
