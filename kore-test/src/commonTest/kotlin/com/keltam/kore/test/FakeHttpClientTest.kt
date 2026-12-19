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
            assertEquals(
                expected = "/notes",
                actual = request.url.encodedPath,
            )
            respond(
                content = "[1,2]",
                headers = headersOf(
                    name = HttpHeaders.ContentType,
                    value = "application/json",
                ),
            )
        }.use { client ->
            assertEquals(
                expected = listOf(1, 2),
                actual = client.get(urlString = url).body<List<Int>>(),
            )
        }
    }

    @Test
    fun givenErrorStatus_whenChangingExpectSuccess_thenControlsKtorValidation() = runTest {
        fakeHttpClient {
            respond(
                content = "",
                status = HttpStatusCode.BadRequest,
            )
        }.use { client ->
            assertFailsWith<ClientRequestException> { client.get(urlString = url) }
        }
        fakeHttpClient(expectSuccess = false) {
            respond(
                content = "",
                status = HttpStatusCode.BadRequest,
            )
        }.use {
            client ->
            assertEquals(
                expected = HttpStatusCode.BadRequest,
                actual = client.get(urlString = url).status,
            )
        }
    }
}
