package com.gucodero.kore.sample.network

import com.gucodero.kore.RemoteDS
import com.gucodero.kore.networking.Get
import com.gucodero.kore.networking.HttpClientInstance
import com.gucodero.kore.networking.NetworkOutput
import com.gucodero.kore.networking.Post
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.serialization.kotlinx.json.json

internal const val STATUS = "status"

/** Señal que publica Estado después de reiniciar las notas. */
const val NOTES_CHANGED = "notes.changed"

@HttpClientInstance
internal fun notesHttpClient(engine: HttpClientEngine): HttpClient = client(engine, "https://notas.example/")

@HttpClientInstance(STATUS)
internal fun statusHttpClient(engine: HttpClientEngine): HttpClient = client(engine, "https://estado.example/")

private fun client(engine: HttpClientEngine, baseUrl: String): HttpClient = HttpClient(engine) {
    expectSuccess = true
    defaultRequest { url(baseUrl) }
    install(ContentNegotiation) { json() }
}

@RemoteDS(client = STATUS)
interface StatusRemoteDS {
    @Get("status")
    suspend fun status(): NetworkOutput<String>

    /** Vuelve las notas del servidor a las de fábrica. */
    @Post("reset")
    suspend fun reset(): NetworkOutput<Unit>
}
