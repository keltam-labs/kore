package com.keltam.kore.networking

import com.keltam.kore.output.Output
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class OkHttpConnectivityTest {
    private val loopback = InetAddress.getByName("127.0.0.1")

    @Test
    fun givenClosedPort_whenOkHttpConnects_thenReturnsConnectivity() = runBlocking {
        val port = ServerSocket(0, 1, loopback).use { it.localPort }
        HttpClient(OkHttp).use { client ->
            val result = withTimeout(5_000) { safeApiCall { client.get("http://127.0.0.1:$port/") } }
            val error = assertIs<NetworkError.Connectivity>(assertIs<Output.Failure<NetworkError>>(result).error)
            assertEquals(false, error.isTimeout)
        }
    }

    @Test
    fun givenSilentServer_whenRequestTimesOut_thenReturnsConnectivityTimeout() = runBlocking {
        ServerSocket(0, 1, loopback).use { server ->
            server.soTimeout = 5_000
            val accepted = async(Dispatchers.IO) { server.accept() }
            try {
                HttpClient(OkHttp) {
                    install(HttpTimeout) { requestTimeoutMillis = 1_000 }
                }.use { client ->
                    val result = withTimeout(5_000) {
                        safeApiCall { client.get("http://127.0.0.1:${server.localPort}/") }
                    }
                    val error =
                        assertIs<NetworkError.Connectivity>(assertIs<Output.Failure<NetworkError>>(result).error)
                    assertEquals(true, error.isTimeout)
                }
            } finally {
                accepted.await().close()
            }
        }
    }
}
