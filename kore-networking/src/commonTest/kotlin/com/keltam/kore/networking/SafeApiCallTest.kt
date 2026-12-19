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
        HttpClient(engine = MockEngine { respond(content = "notas") }).use { client ->
            val result = safeApiCall { client.get(urlString = url).requireSuccess().bodyAsText() }
            assertEquals(
                expected = Output.Success(data = "notas"),
                actual = result,
            )
        }
    }

    @Test
    fun given4xxAnd5xx_whenValidatingWithKtorOrExplicitly_thenKeepsStatusBodyAndHeaders() = runTest {
        for (expectSuccess in listOf(true, false)) {
            for (status in listOf(HttpStatusCode.BadRequest, HttpStatusCode.ServiceUnavailable)) {
                val headers = headersOf(
                    name = "X-Trace",
                    values = listOf("primera", "segunda"),
                )
                HttpClient(
                    engine = MockEngine {
                        respond(
                            content = "fallo",
                            status = status,
                            headers = headers,
                        )
                    },
                ) {
                    this.expectSuccess = expectSuccess
                }.use { client ->
                    val result = safeApiCall {
                        val response = client.get(urlString = url)
                        if (expectSuccess) response else response.requireSuccess()
                    }
                    val error =
                        assertIs<NetworkError.Http>(
                            value = assertIs<Output.Failure<NetworkError>>(value = result).error,
                        )
                    assertEquals(
                        expected = status.value,
                        actual = error.code,
                    )
                    assertEquals(
                        expected = "fallo",
                        actual = error.body,
                    )
                    assertEquals(
                        expected = listOf("primera", "segunda"),
                        actual = error.headers.entries
                            .single()
                            .value,
                    )
                }
            }
        }
    }

    @Test
    fun givenUnreadableErrorBody_whenValidatingResponse_thenReturnsEmptyText() = runTest {
        val error =
            assertIs<NetworkError.Http>(value = failedBody(cause = IOException("lectura interrumpida")))
        assertEquals(
            expected = "",
            actual = error.body,
        )
        assertEquals(
            expected = 502,
            actual = error.code,
        )
    }

    @Test
    fun givenCancellationDuringBodyRead_whenValidatingResponse_thenRethrowsCancellation() = runTest {
        val reading = CompletableDeferred<Unit>()
        val body = ByteChannel()
        HttpClient(
            engine = MockEngine {
                respond(
                    content = body,
                    status = HttpStatusCode.BadGateway,
                )
            },
        ).use { client ->
            var rethrown = false
            val call = launch {
                client.prepareGet(urlString = url).execute { response ->
                    assertFailsWith<CancellationException> {
                        safeApiCall {
                            reading.complete(value = Unit)
                            response.requireSuccess()
                        }
                    }
                    rethrown = true
                }
            }
            reading.await()
            call.cancelAndJoin()
            assertTrue(actual = rethrown)
        }
    }

    private suspend fun failedBody(cause: Throwable): NetworkError {
        HttpClient(
            engine = MockEngine {
                val body = ByteChannel().apply { cancel(cause = cause) }
                respond(
                    content = body,
                    status = HttpStatusCode.BadGateway,
                )
            },
        ).use { client ->
            return client.prepareGet(urlString = url).execute { response ->
                val result = safeApiCall { response.requireSuccess() }
                assertIs<Output.Failure<NetworkError>>(value = result).error
            }
        }
    }

    @Test
    fun givenRequestTimeout_whenEngineWaits_thenReturnsConnectivityTimeout() = runTest {
        HttpClient(engine = MockEngine { awaitCancellation() }) {
            install(plugin = HttpTimeout) { requestTimeoutMillis = 30 }
        }.use { client ->
            val result = safeApiCall { client.get(urlString = url) }
            assertEquals(
                expected = true,
                actual = assertIs<NetworkError.Connectivity>(
                    value = assertIs<Output.Failure<NetworkError>>(value = result).error,
                ).isTimeout,
            )
        }
    }

    @Test
    fun givenWrappedIoFailure_whenEngineThrows_thenReturnsConnectivity() = runTest {
        HttpClient(
            engine = MockEngine {
                throw IllegalStateException(
                    "transporte",
                    IOException("conexión perdida"),
                )
            },
        ).use {
            client ->
            val result = safeApiCall { client.get(urlString = url) }
            assertEquals(
                expected = false,
                actual = assertIs<NetworkError.Connectivity>(
                    value = assertIs<Output.Failure<NetworkError>>(value = result).error,
                ).isTimeout,
            )
        }
    }

    @Test
    fun givenNestedCancellationInTransportFailure_whenCoroutineIsActive_thenReturnsConnectivity() = runTest {
        val failure =
            IOException(
                "transporte interrumpido",
                CancellationException("lectura cancelada"),
            )
        HttpClient(engine = MockEngine { throw failure }).use { client ->
            val result = safeApiCall { client.get(urlString = url) }
            val error =
                assertIs<NetworkError.Connectivity>(
                    value = assertIs<Output.Failure<NetworkError>>(value = result).error,
                )
            assertEquals(
                expected = false,
                actual = error.isTimeout,
            )
        }
    }

    @Test
    fun givenInvalidJson_whenDecodingResponse_thenReturnsSerializationFailure() = runTest {
        HttpClient(
            engine = MockEngine {
                respond(
                    content = "[",
                    headers = headersOf(
                        name = HttpHeaders.ContentType,
                        value = "application/json",
                    ),
                )
            },
        ) {
            install(plugin = ContentNegotiation) { json() }
        }.use { client ->
            val result = safeApiCall { client.get(urlString = url).body<List<Int>>() }
            assertIs<NetworkError.Serialization>(value = assertIs<Output.Failure<NetworkError>>(value = result).error)
        }
    }

    @Test
    fun givenIoWithNestedError_whenCallingApi_thenPropagatesOriginalFailure() = runTest {
        val failure = IOException(
            "transporte",
            AssertionError("invariante"),
        )
        assertTrue(actual = assertFailsWith<IOException> { safeApiCall { throw failure } } === failure)
    }

    @Test
    fun givenSerializationWithNestedError_whenCallingApi_thenPropagatesOriginalFailure() = runTest {
        val failure =
            SerializationException(
                message = "datos",
                cause = IllegalStateException(AssertionError("invariante")),
            )
        assertTrue(actual = assertFailsWith<SerializationException> { safeApiCall { throw failure } } === failure)
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenDtoMapperWithNestedError_whenCallingApi_thenPropagatesOriginalFailure() = runTest {
        val failure =
            IllegalStateException(
                "mapper",
                IllegalArgumentException(AssertionError("invariante")),
            )
        val thrown = assertFailsWith<IllegalStateException> {
            safeApiCall { mapNetworkDto { throw failure } }
        }
        assertTrue(actual = thrown === failure)
    }

    @Test
    fun givenCancellationOrError_whenCallingApi_thenPropagatesIt() = runTest {
        assertFailsWith<CancellationException> { safeApiCall { throw CancellationException("cancelada") } }
        assertFailsWith<AssertionError> { safeApiCall { throw AssertionError("invariante") } }
    }

    @Test
    fun givenHttpError_whenDecodingBody_thenReturnsValueOrNull() {
        val error = NetworkError.Http(
            code = 400,
            body = "[1,2]",
            headers = emptyMap(),
        )
        assertEquals(
            expected = listOf(1, 2),
            actual = error.decodeBody<List<Int>>(),
        )
        assertNull(actual = error.decodeBody<Int>())
    }

    @Test
    fun givenMapper_whenCallFails_thenReturnsMappedError() = runTest {
        val mapped = NetworkError.Http(
            code = 401,
            body = "",
            headers = emptyMap(),
        )
        val mapper = NetworkErrorMapper {
            assertIs<NetworkError.Unexpected>(value = it)
            mapped
        }
        assertEquals(
            expected = Output.Failure(error = mapped),
            actual = safeApiCall(mapper = mapper) { error(message = "fallo de la llamada") },
        )
        assertEquals(
            expected = Output.Success(data = "ok"),
            actual = safeApiCall(mapper = mapper) { "ok" },
        )
    }
}
