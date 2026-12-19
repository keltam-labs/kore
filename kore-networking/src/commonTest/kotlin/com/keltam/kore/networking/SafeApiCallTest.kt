package com.keltam.kore.networking

import com.keltam.kore.KoreInternalApi
import com.keltam.kore.output.Output
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.SerializationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SafeApiCallTest {
    private val url = "https://example.test/notes"

    @Test
    fun given2xx_whenCallingApi_thenReturnsData() = runTest {
        HttpClient(MockEngine { respond("notas") }).use { client ->
            val result = safeApiCall { client.get(url).requireSuccess().bodyAsText() }
            assertEquals(Output.Success("notas"), result)
        }
    }

    @Test
    fun given4xxAnd5xx_whenValidatingWithKtorOrExplicitly_thenKeepsStatusBodyAndHeaders() = runTest {
        for (expectSuccess in listOf(true, false)) {
            for (status in listOf(HttpStatusCode.BadRequest, HttpStatusCode.ServiceUnavailable)) {
                val headers = headersOf("X-Trace", listOf("primera", "segunda"))
                HttpClient(MockEngine { respond("fallo", status, headers) }) {
                    this.expectSuccess = expectSuccess
                }.use { client ->
                    val result = safeApiCall {
                        val response = client.get(url)
                        if (expectSuccess) response else response.requireSuccess()
                    }
                    val error = assertIs<NetworkError.Http>(assertIs<Output.Failure<NetworkError>>(result).error)
                    assertEquals(status.value, error.code)
                    assertEquals("fallo", error.body)
                    assertEquals(
                        listOf("primera", "segunda"),
                        error.headers.entries
                            .single()
                            .value,
                    )
                }
            }
        }
    }

    @Test
    fun givenUnreadableErrorBody_whenValidatingResponse_thenReturnsEmptyText() = runTest {
        val error = assertIs<NetworkError.Http>(failedBody(IOException("lectura interrumpida")))
        assertEquals("", error.body)
        assertEquals(502, error.code)
    }

    @Test
    fun givenCancellationDuringBodyRead_whenValidatingResponse_thenRethrowsCancellation() = runTest {
        val reading = CompletableDeferred<Unit>()
        val body = ByteChannel()
        HttpClient(MockEngine { respond(body, HttpStatusCode.BadGateway) }).use { client ->
            var rethrown = false
            val call = launch {
                client.prepareGet(url).execute { response ->
                    assertFailsWith<CancellationException> {
                        safeApiCall {
                            reading.complete(Unit)
                            response.requireSuccess()
                        }
                    }
                    rethrown = true
                }
            }
            reading.await()
            call.cancelAndJoin()
            assertTrue(rethrown)
        }
    }

    private suspend fun failedBody(cause: Throwable): NetworkError {
        HttpClient(
            MockEngine {
                val body = ByteChannel().apply { cancel(cause) }
                respond(body, HttpStatusCode.BadGateway)
            },
        ).use { client ->
            return client.prepareGet(url).execute { response ->
                val result = safeApiCall { response.requireSuccess() }
                assertIs<Output.Failure<NetworkError>>(result).error
            }
        }
    }

    @Test
    fun givenRequestTimeout_whenEngineWaits_thenReturnsConnectivityTimeout() = runTest {
        HttpClient(MockEngine { awaitCancellation() }) {
            install(HttpTimeout) { requestTimeoutMillis = 30 }
        }.use { client ->
            val result = safeApiCall { client.get(url) }
            assertEquals(
                true,
                assertIs<NetworkError.Connectivity>(assertIs<Output.Failure<NetworkError>>(result).error).isTimeout,
            )
        }
    }

    @Test
    fun givenWrappedIoFailure_whenEngineThrows_thenReturnsConnectivity() = runTest {
        HttpClient(MockEngine { throw IllegalStateException("transporte", IOException("conexión perdida")) }).use {
            client ->
            val result = safeApiCall { client.get(url) }
            assertEquals(
                false,
                assertIs<NetworkError.Connectivity>(assertIs<Output.Failure<NetworkError>>(result).error).isTimeout,
            )
        }
    }

    @Test
    fun givenNestedCancellationInTransportFailure_whenCoroutineIsActive_thenReturnsConnectivity() = runTest {
        val failure = IOException("transporte interrumpido", CancellationException("lectura cancelada"))
        HttpClient(MockEngine { throw failure }).use { client ->
            val result = safeApiCall { client.get(url) }
            val error = assertIs<NetworkError.Connectivity>(assertIs<Output.Failure<NetworkError>>(result).error)
            assertEquals(false, error.isTimeout)
        }
    }

    @Test
    fun givenInvalidJson_whenDecodingResponse_thenReturnsSerializationFailure() = runTest {
        HttpClient(
            MockEngine {
                respond(
                    "[",
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            },
        ) {
            install(ContentNegotiation) { json() }
        }.use { client ->
            val result = safeApiCall { client.get(url).body<List<Int>>() }
            assertIs<NetworkError.Serialization>(assertIs<Output.Failure<NetworkError>>(result).error)
        }
    }

    @Test
    fun givenIoWithNestedError_whenCallingApi_thenPropagatesOriginalFailure() = runTest {
        val failure = IOException("transporte", AssertionError("invariante"))
        assertTrue(assertFailsWith<IOException> { safeApiCall { throw failure } } === failure)
    }

    @Test
    fun givenSerializationWithNestedError_whenCallingApi_thenPropagatesOriginalFailure() = runTest {
        val failure = SerializationException("datos", IllegalStateException(AssertionError("invariante")))
        assertTrue(assertFailsWith<SerializationException> { safeApiCall { throw failure } } === failure)
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenDtoMapperWithNestedError_whenCallingApi_thenPropagatesOriginalFailure() = runTest {
        val failure = IllegalStateException("mapper", IllegalArgumentException(AssertionError("invariante")))
        val thrown = assertFailsWith<IllegalStateException> {
            safeApiCall { mapNetworkDto { throw failure } }
        }
        assertTrue(thrown === failure)
    }

    @Test
    fun givenCancellationOrError_whenCallingApi_thenPropagatesIt() = runTest {
        assertFailsWith<CancellationException> { safeApiCall { throw CancellationException("cancelada") } }
        assertFailsWith<AssertionError> { safeApiCall { throw AssertionError("invariante") } }
    }

    @Test
    fun givenHttpError_whenDecodingBody_thenReturnsValueOrNull() {
        val error = NetworkError.Http(400, "[1,2]", emptyMap())
        assertEquals(listOf(1, 2), error.decodeBody<List<Int>>())
        assertNull(error.decodeBody<Int>())
    }

    @Test
    fun givenMapper_whenCallFails_thenReturnsMappedError() = runTest {
        val mapped = NetworkError.Http(401, "", emptyMap())
        val mapper = NetworkErrorMapper {
            assertIs<NetworkError.Unexpected>(it)
            mapped
        }
        assertEquals(Output.Failure(mapped), safeApiCall(mapper) { error("fallo de la llamada") })
        assertEquals(Output.Success("ok"), safeApiCall(mapper) { "ok" })
    }
}
