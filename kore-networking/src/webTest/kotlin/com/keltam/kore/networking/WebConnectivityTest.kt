package com.keltam.kore.networking

import com.keltam.kore.output.Output
import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import io.ktor.client.request.get
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class WebConnectivityTest {
    @Test
    fun givenKtorFetchRejectionWithArbitraryMessage_whenCallingApi_thenReturnsConnectivity() = runTest {
        val rejection =
            Error(
                message = "mensaje independiente del navegador",
                cause = IllegalStateException(message = "rechazo de fetch"),
            )
        assertEquals(
            expected = Output.Failure(
                error = NetworkError.Connectivity(
                    cause = rejection,
                    isTimeout = false,
                ),
            ),
            actual = safeApiCall { throw rejection },
        )
    }

    @Test
    fun givenFetchWrapperWithNestedAssertionError_whenCallingApi_thenPropagatesOriginalFailure() = runTest {
        val failure = Error(
            message = "rechazo",
            cause = AssertionError(message = "invariante"),
        )
        assertEquals(
            expected = failure,
            actual = assertFailsWith<Error> { safeApiCall { throw failure } },
        )
    }

    @Test
    fun givenClosedLoopbackPort_whenBrowserFetches_thenReturnsConnectivity() = runTest {
        HttpClient(engineFactory = Js).use { client ->
            // Karma no usa este puerto. Debe quedar libre al ejecutar la suite.
            val result = safeApiCall { client.get(urlString = "http://127.0.0.1:65534/") }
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
}
