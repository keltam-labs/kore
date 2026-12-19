package com.keltam.kore.sample.network

import com.keltam.kore.RemoteDS
import com.keltam.kore.networking.Get
import com.keltam.kore.networking.HttpClientInstance
import com.keltam.kore.networking.NetworkOutput
import com.keltam.kore.networking.Post
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.serialization.kotlinx.json.json

internal const val STATUS = "status"

/** Señal que publica Estado después de reiniciar las notas. */
const val NOTES_CHANGED = "notes.changed"

@HttpClientInstance
internal fun notesHttpClient(engine: HttpClientEngine): HttpClient = client(
    engine = engine,
    baseUrl = "https://notas.example/",
)

@HttpClientInstance(name = STATUS)
internal fun statusHttpClient(engine: HttpClientEngine): HttpClient = client(
    engine = engine,
    baseUrl = "https://estado.example/",
)

private fun client(
    engine: HttpClientEngine,
    baseUrl: String,
): HttpClient = HttpClient(engine = engine) {
    expectSuccess = true
    defaultRequest { url(urlString = baseUrl) }
    install(plugin = ContentNegotiation) { json() }
}

@RemoteDS(client = STATUS)
interface StatusRemoteDS {
    @Get(path = "status")
    suspend fun status(): NetworkOutput<String>

    /** Vuelve las notas del servidor a las de fábrica. */
    @Post(path = "reset")
    suspend fun reset(): NetworkOutput<Unit>
}
