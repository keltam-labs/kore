package com.gucodero.kore.sample.app

import com.gucodero.kore.sample.notes.domain.Note
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import org.koin.dsl.module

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
    private val initial = listOf("Comprar pan", "Llamar a Ana", "Pagar la luz")
    private var notes = mutableListOf<Note>()
    private var nextId = 1

    init {
        reset()
    }

    val engine = MockEngine { request ->
        delay(latency)
        handle(request)
    }

    private fun reset() {
        notes = initial.mapIndexed { index, text -> Note(index + 1, text) }.toMutableList()
        nextId = notes.size + 1
    }

    private suspend fun MockRequestHandleScope.handle(request: HttpRequestData): HttpResponseData {
        val path = request.url.encodedPath.trim('/')
        return when (request.url.host to request.method) {
            "notas.example" to HttpMethod.Get -> if (failNotesLoad) {
                respond("Error de prueba", HttpStatusCode.InternalServerError)
            } else {
                respond(Json.encodeToString(notes))
            }
            "notas.example" to HttpMethod.Post -> {
                val text = (request.body as TextContent).text
                val note = Note(nextId++, text)
                notes += note
                respond(Json.encodeToString(note), HttpStatusCode.Created)
            }
            "notas.example" to HttpMethod.Delete -> {
                notes.removeAll { it.id == path.substringAfter('/').toInt() }
                respond("", HttpStatusCode.NoContent)
            }
            "estado.example" to HttpMethod.Get -> respond("Servidor de prueba · ${notes.size} notas")
            "estado.example" to HttpMethod.Post -> {
                beforeReset()
                reset()
                respond("")
            }
            else -> respond("No existe ${request.method.value} ${request.url}", HttpStatusCode.NotFound)
        }
    }
}

/** El motor que la app y las pruebas entregan a la red. */
internal fun serverModule(server: FakeServer) = module { single<HttpClientEngine> { server.engine } }
