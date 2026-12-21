package com.keltam.kore.networking

import com.keltam.kore.output.Output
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
            val cause =
                DarwinHttpRequestException(
                    origin = NSError(
                        domain = NSURLErrorDomain,
                        code = code,
                        userInfo = null,
                    ),
                )
            val failure = IllegalStateException("transport", cause)
            assertEquals(
                expected = Output.Failure(
                    error = NetworkError.Connectivity(
                        cause = failure,
                        isTimeout = isTimeout,
                    ),
                ),
                actual = safeApiCall { throw failure },
            )
        }
    }
}
