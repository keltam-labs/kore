package tutorial.network

import com.gucodero.kore.Single
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import java.net.InetSocketAddress
import kotlinx.serialization.json.Json

private var client: HttpClient? = null
private var endpoint: TaskEndpoint? = null

@Single
fun devEndpoint(): TaskEndpoint = checkNotNull(endpoint)

@Single
fun devClient(): HttpClient = checkNotNull(client)

fun withDevServer(run: () -> Unit) {
    val tasks = linkedMapOf(1 to "Comprar pan", 2 to "Regar las plantas")
    var nextId = 3
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/tasks") { exchange ->
        exchange.use {
            val id = exchange.requestURI.path.substringAfterLast('/').toIntOrNull()
            fun title() = Json.decodeFromString<TaskTitle>(exchange.requestBody.reader(Charsets.UTF_8).readText()).title
            fun respond(status: Int, json: String) {
                val body = json.toByteArray()
                exchange.responseHeaders.set("Content-Type", "application/json")
                exchange.sendResponseHeaders(status, body.size.toLong())
                exchange.responseBody.write(body)
            }
            when (exchange.requestMethod) {
                "GET" -> respond(200, Json.encodeToString(tasks.map { (id, title) -> TaskPayload(id, title) }))
                "POST" -> {
                    val task = TaskPayload(nextId++, title())
                    tasks[task.id] = task.title
                    respond(201, Json.encodeToString(task))
                }
                "PUT" -> {
                    val task = TaskPayload(requireNotNull(id), title())
                    tasks[task.id] = task.title
                    respond(200, Json.encodeToString(task))
                }
                "DELETE" -> {
                    tasks.remove(id)
                    exchange.sendResponseHeaders(204, -1)
                }
                else -> exchange.sendResponseHeaders(405, -1)
            }
        }
    }
    endpoint = TaskEndpoint("http://127.0.0.1:${server.address.port}/")
    try {
        server.start()
        val engine = CIO.create()
        try {
            val http = taskClient(engine)
            client = http
            try {
                run()
            } finally {
                client = null
                http.close()
            }
        } finally {
            engine.close()
        }
    } finally {
        server.stop(0)
        endpoint = null
    }
}
