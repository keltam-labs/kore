package com.keltam.kore.networking

import com.keltam.kore.output.Output
import kotlinx.coroutines.test.runTest
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals

class JvmConnectivityTest {
    @Test
    fun givenJvmNetworkExceptions_whenWrapped_thenRecognizesConnectivity() = runTest {
        for ((cause, timeout) in listOf(
            ConnectException() to false,
            UnknownHostException() to false,
            SocketTimeoutException() to true,
        )) {
            val failure = IllegalStateException("fallo de transporte", cause)
            assertEquals(
                expected = Output.Failure(
                    error = NetworkError.Connectivity(
                        cause = failure,
                        isTimeout = timeout,
                    ),
                ),
                actual = safeApiCall { throw failure },
            )
        }
    }
}
