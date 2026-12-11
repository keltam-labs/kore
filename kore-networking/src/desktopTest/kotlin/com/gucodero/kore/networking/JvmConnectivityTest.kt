package com.gucodero.kore.networking

import com.gucodero.kore.output.Output
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.test.runTest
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
            assertEquals(Output.Failure(NetworkError.Connectivity(failure, timeout)), safeApiCall { throw failure })
        }
    }
}
