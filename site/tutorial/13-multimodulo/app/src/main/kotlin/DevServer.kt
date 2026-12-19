package tutorial.network

import com.sun.net.httpserver.HttpServer
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO
import kotlinx.serialization.json.Json
import java.net.InetSocketAddress

fun withDevServer(run: (HttpClientEngine, String) -> Unit) {
    val tasks = linkedMapOf(1 to "Comprar pan", 2 to "Regar las plantas")
    var nextId = 3
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/tasks") { exchange ->
        exchange.use {
            val id = exchange.requestURI.path
                .substringAfterLast(delimiter = '/')
                .toIntOrNull()

            fun title() = Json
                .decodeFromString<TaskTitle>(
                    string = exchange.requestBody.reader(charset = Charsets.UTF_8).readText(),
                ).title

            fun respond(
                status: Int,
                json: String,
            ) {
                val body = json.toByteArray()
                exchange.responseHeaders.set("Content-Type", "application/json")
                exchange.sendResponseHeaders(status, body.size.toLong())
                exchange.responseBody.write(body)
            }
            when (exchange.requestMethod) {
                "GET" -> respond(
                    status = 200,
                    json = Json.encodeToString(
                        value = tasks.map {
                            (id, title) ->
                            TaskPayload(
                                id = id,
                                title = title,
                            )
                        },
                    ),
                )
                "POST" -> {
                    val task = TaskPayload(
                        id = nextId++,
                        title = title(),
                    )
                    tasks[task.id] = task.title
                    respond(
                        status = 201,
                        json = Json.encodeToString(value = task),
                    )
                }
                "PUT" -> {
                    val task = TaskPayload(
                        id = requireNotNull(value = id),
                        title = title(),
                    )
                    tasks[task.id] = task.title
                    respond(
                        status = 200,
                        json = Json.encodeToString(value = task),
                    )
                }
                "DELETE" -> {
                    tasks.remove(key = id)
                    exchange.sendResponseHeaders(204, -1)
                }
                else -> exchange.sendResponseHeaders(405, -1)
            }
        }
    }
    try {
        server.start()
        val engine = CIO.create()
        try {
            run(engine, "http://127.0.0.1:${server.address.port}/")
        } finally {
            engine.close()
        }
    } finally {
        server.stop(0)
    }
}
