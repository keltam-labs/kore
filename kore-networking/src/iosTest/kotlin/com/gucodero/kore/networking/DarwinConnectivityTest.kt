package com.gucodero.kore.networking

import com.gucodero.kore.output.Output
import io.ktor.client.engine.darwin.DarwinHttpRequestException
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSError
import platform.Foundation.NSURLErrorCannotConnectToHost
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorTimedOut
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalForeignApi::class)
class DarwinConnectivityTest {
    @Test
    fun givenDarwinUrlErrors_whenWrapped_thenDistinguishesTimeout() = runTest {
        for ((code, isTimeout) in listOf(NSURLErrorCannotConnectToHost to false, NSURLErrorTimedOut to true)) {
            val cause = DarwinHttpRequestException(NSError(NSURLErrorDomain, code, null))
            val failure = IllegalStateException("transporte", cause)
            assertEquals(Output.Failure(NetworkError.Connectivity(failure, isTimeout)), safeApiCall { throw failure })
        }
    }
}
