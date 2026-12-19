package tutorial.network

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.serialization.json.Json

internal class TaskResponses {
    private val jsonHeaders = headersOf(
        name = HttpHeaders.ContentType,
        value = ContentType.Application.Json.toString(),
    )
    private val tasks = linkedMapOf(1 to "Comprar pan", 2 to "Regar las plantas")
    private var nextId = 3

    fun engine(beforeGet: suspend () -> HttpStatusCode = { HttpStatusCode.OK }): MockEngine = MockEngine { request ->
        val path = request.url.encodedPath
        if (path == "/tasks" && request.method == HttpMethod.Get) {
            val status = beforeGet()
            if (status != HttpStatusCode.OK) {
                return@MockEngine respond(
                    content = "",
                    status = status,
                )
            }
        }
        when (request.method) {
            HttpMethod.Get -> respond(
                content = Json.encodeToString(
                    value = tasks.map { (id, title) ->
                        TaskPayload(
                            id = id,
                            title = title,
                        )
                    },
                ),
                headers = jsonHeaders,
            )
            HttpMethod.Post -> {
                val title = Json.decodeFromString<TaskTitle>(string = request.body.toByteArray().decodeToString()).title
                val id = nextId++
                tasks[id] = title
                respond(
                    content = Json.encodeToString(
                        value = TaskPayload(
                            id = id,
                            title = title,
                        ),
                    ),
                    status = HttpStatusCode.Created,
                    headers = jsonHeaders,
                )
            }
            HttpMethod.Put -> {
                val id = path.substringAfterLast(delimiter = '/').toInt()
                val title = Json.decodeFromString<TaskTitle>(string = request.body.toByteArray().decodeToString()).title
                tasks[id] = title
                respond(
                    content = Json.encodeToString(
                        value = TaskPayload(
                            id = id,
                            title = title,
                        ),
                    ),
                    headers = jsonHeaders,
                )
            }
            HttpMethod.Delete -> {
                tasks.remove(path.substringAfterLast(delimiter = '/').toInt())
                respond(
                    content = "",
                    status = HttpStatusCode.NoContent,
                )
            }
            else -> respond(
                content = "",
                status = HttpStatusCode.MethodNotAllowed,
            )
        }
    }
}
