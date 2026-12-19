package com.keltam.kore.test

import io.ktor.client.call.body
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FakeHttpClientTest {
    private val url = "https://example.test/notes"

    @Test
    fun givenJsonResponse_whenRequestingNotes_thenPassesRequestToHandlerAndDecodesJson() = runTest {
        fakeHttpClient { request ->
            assertEquals("/notes", request.url.encodedPath)
            respond(
                "[1,2]",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }.use { client ->
            assertEquals(listOf(1, 2), client.get(url).body<List<Int>>())
        }
    }

    @Test
    fun givenErrorStatus_whenChangingExpectSuccess_thenControlsKtorValidation() = runTest {
        fakeHttpClient { respond("", HttpStatusCode.BadRequest) }.use { client ->
            assertFailsWith<ClientRequestException> { client.get(url) }
        }
        fakeHttpClient(expectSuccess = false) { respond("", HttpStatusCode.BadRequest) }.use { client ->
            assertEquals(HttpStatusCode.BadRequest, client.get(url).status)
        }
    }
}
