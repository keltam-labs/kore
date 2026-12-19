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
        val rejection = Error("mensaje independiente del navegador", IllegalStateException("rechazo de fetch"))
        assertEquals(Output.Failure(NetworkError.Connectivity(rejection, false)), safeApiCall { throw rejection })
    }

    @Test
    fun givenFetchWrapperWithNestedAssertionError_whenCallingApi_thenPropagatesOriginalFailure() = runTest {
        val failure = Error("rechazo", AssertionError("invariante"))
        assertEquals(failure, assertFailsWith<Error> { safeApiCall { throw failure } })
    }

    @Test
    fun givenClosedLoopbackPort_whenBrowserFetches_thenReturnsConnectivity() = runTest {
        HttpClient(Js).use { client ->
            // Karma no usa este puerto. Debe quedar libre al ejecutar la suite.
            val result = safeApiCall { client.get("http://127.0.0.1:65534/") }
            val error = assertIs<NetworkError.Connectivity>(assertIs<Output.Failure<NetworkError>>(result).error)
            assertEquals(false, error.isTimeout)
        }
    }
}
