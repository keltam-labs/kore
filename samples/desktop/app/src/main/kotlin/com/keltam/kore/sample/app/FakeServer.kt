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
 * A Ktor MockEngine simulates two servers in memory. The delay makes the loading state visible.
 * `notes.example` stores notes and returns them as JSON. `status.example` reports the count and resets the list.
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
    private val initial = listOf("Buy bread", "Call Anna", "Pay the power bill")
    private var notes = mutableListOf<Note>()
    private var nextId = 1

    init {
        reset()
    }

    val engine = MockEngine { request ->
        delay(duration = latency)
        if (request.url.host == "status.example" && request.method == HttpMethod.Post) {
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
            "notes.example" to HttpMethod.Get -> if (failNotesLoad) {
                respond(
                    content = "Test error",
                    status = HttpStatusCode.InternalServerError,
                )
            } else {
                respond(
                    content = Json.encodeToString(value = notes),
                    headers = jsonHeaders,
                )
            }
            "notes.example" to HttpMethod.Post -> {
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
            "notes.example" to HttpMethod.Delete -> {
                notes.removeAll { it.id == path.substringAfter(delimiter = '/').toInt() }
                respond(
                    content = "",
                    status = HttpStatusCode.NoContent,
                )
            }
            "status.example" to HttpMethod.Get -> {
                val count = if (notes.size == 1) "1 note" else "${notes.size} notes"
                respond(
                    content = Json.encodeToString(value = "Test server · $count"),
                    headers = jsonHeaders,
                )
            }
            "status.example" to HttpMethod.Post -> {
                reset()
                respond(
                    content = "",
                    status = HttpStatusCode.NoContent,
                )
            }
            else -> respond(
                content = "No handler for ${request.method.value} ${request.url}",
                status = HttpStatusCode.NotFound,
            )
        }
    }
}

/** Provides the HTTP engine for the app and its tests. */
internal fun serverModule(server: FakeServer) = module { single<HttpClientEngine> { server.engine } }
