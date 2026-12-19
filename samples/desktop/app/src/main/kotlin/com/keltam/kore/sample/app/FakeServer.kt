package com.keltam.kore.sample.app

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koin.dsl.module
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Los dos servidores de la app, de mentira: un `MockEngine` de Ktor que responde en memoria, con una demora para que
 * se vea la carga. `notas.example` guarda las notas y las devuelve en JSON. `estado.example` dice cuántas hay
 * y las reinicia.
 */
internal class FakeServer(
    private val latency: Duration = 400.milliseconds,
    private val failNotesLoad: Boolean = false,
    private val beforeReset: suspend () -> Unit = {},
) {
    @Serializable
    private data class Note(
        val id: Int,
        val text: String,
    )

    @Serializable
    private data class NewNote(
        val text: String,
    )

    private val mutex = Mutex()
    private val jsonHeaders = headersOf(
        name = HttpHeaders.ContentType,
        value = "application/json",
    )
    private val initial = listOf("Comprar pan", "Llamar a Ana", "Pagar la luz")
    private var notes = mutableListOf<Note>()
    private var nextId = 1

    init {
        reset()
    }

    val engine = MockEngine { request ->
        delay(duration = latency)
        if (request.url.host == "estado.example" && request.method == HttpMethod.Post) {
            beforeReset()
        }
        mutex.withLock { handle(request = request) }
    }

    private fun reset() {
        notes = initial
            .mapIndexed { index, text ->
                Note(
                    id = index + 1,
                    text = text,
                )
            }.toMutableList()
        nextId = notes.size + 1
    }

    private suspend fun MockRequestHandleScope.handle(request: HttpRequestData): HttpResponseData {
        val path = request.url.encodedPath.trim('/')
        return when (request.url.host to request.method) {
            "notas.example" to HttpMethod.Get -> if (failNotesLoad) {
                respond(
                    content = "Error de prueba",
                    status = HttpStatusCode.InternalServerError,
                )
            } else {
                respond(
                    content = Json.encodeToString(value = notes),
                    headers = jsonHeaders,
                )
            }
            "notas.example" to HttpMethod.Post -> {
                val body = request.body.toByteArray().decodeToString()
                val text = Json.decodeFromString<NewNote>(string = body).text
                val note = Note(
                    id = nextId++,
                    text = text,
                )
                notes += note
                respond(
                    content = Json.encodeToString(value = note),
                    status = HttpStatusCode.Created,
                    headers = jsonHeaders,
                )
            }
            "notas.example" to HttpMethod.Delete -> {
                notes.removeAll { it.id == path.substringAfter(delimiter = '/').toInt() }
                respond(
                    content = "",
                    status = HttpStatusCode.NoContent,
                )
            }
            "estado.example" to HttpMethod.Get -> respond(
                content = Json.encodeToString(value = "Servidor de prueba · ${notes.size} notas"),
                headers = jsonHeaders,
            )
            "estado.example" to HttpMethod.Post -> {
                reset()
                respond(
                    content = "",
                    status = HttpStatusCode.NoContent,
                )
            }
            else -> respond(
                content = "No existe ${request.method.value} ${request.url}",
                status = HttpStatusCode.NotFound,
            )
        }
    }
}

/** El motor que la app y las pruebas entregan a la red. */
internal fun serverModule(server: FakeServer) = module { single<HttpClientEngine> { server.engine } }
