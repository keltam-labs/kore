package tutorial.network

import com.gucodero.kore.Single
import com.gucodero.kore.ktorfit.KtorfitInstance
import de.jensklingenberg.ktorfit.Ktorfit
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Single
fun taskClient(engine: HttpClientEngine): HttpClient = HttpClient(engine) {
    expectSuccess = true
    install(ContentNegotiation) { json() }
}

@KtorfitInstance
fun taskKtorfit(client: HttpClient): Ktorfit =
    Ktorfit.Builder().baseUrl("https://tareas.example/").httpClient(client).build()

@Serializable
data class TaskPayload(val id: Int, val title: String)

@Serializable
data class TaskTitle(val title: String)

/** Servidor en memoria para la app y sus tests. */
class TaskServer {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
    private val mutex = Mutex()
    private val tasks = linkedMapOf(1 to "Comprar pan", 2 to "Regar las plantas")
    private var nextId = 3

    fun engine(beforeGet: suspend () -> HttpStatusCode = { HttpStatusCode.OK }): MockEngine = MockEngine { request ->
        val path = request.url.encodedPath
        if (path == "/tasks" && request.method == HttpMethod.Get) {
            val status = beforeGet()
            if (status != HttpStatusCode.OK) return@MockEngine respond("", status)
        }
        mutex.withLock {
            when (request.method) {
                HttpMethod.Get -> respond(
                    Json.encodeToString(tasks.map { (id, title) -> TaskPayload(id, title) }),
                    headers = jsonHeaders,
                )
                HttpMethod.Post -> {
                    val title = Json.decodeFromString<TaskTitle>(request.body.toByteArray().decodeToString()).title
                    val id = nextId++
                    tasks[id] = title
                    respond(Json.encodeToString(TaskPayload(id, title)), HttpStatusCode.Created, jsonHeaders)
                }
                HttpMethod.Put -> {
                    val id = path.substringAfterLast('/').toInt()
                    val title = Json.decodeFromString<TaskTitle>(request.body.toByteArray().decodeToString()).title
                    tasks[id] = title
                    respond(Json.encodeToString(TaskPayload(id, title)), headers = jsonHeaders)
                }
                HttpMethod.Delete -> {
                    tasks.remove(path.substringAfterLast('/').toInt())
                    respond("", HttpStatusCode.NoContent)
                }
                else -> respond("", HttpStatusCode.MethodNotAllowed)
            }
        }
    }
}

@Single
fun demoEngine(): HttpClientEngine = TaskServer().engine()
