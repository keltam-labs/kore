package tutorial.network

import com.gucodero.kore.Single
import com.gucodero.kore.ktorfit.KtorfitInstance
import de.jensklingenberg.ktorfit.Ktorfit
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Single
fun taskClient(engine: HttpClientEngine): HttpClient = HttpClient(engine) { expectSuccess = true }

@KtorfitInstance
fun taskKtorfit(client: HttpClient): Ktorfit =
    Ktorfit.Builder().baseUrl("https://tareas.example/").httpClient(client).build()

/** Servidor en memoria para la app y sus tests. Cada línea usa el formato id|título. */
class TaskServer {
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
                HttpMethod.Get -> respond(tasks.entries.joinToString("\n") { (id, title) -> "$id|$title" })
                HttpMethod.Post -> {
                    val title = request.body.toByteArray().decodeToString()
                    val id = nextId++
                    tasks[id] = title
                    respond("$id|$title", HttpStatusCode.Created)
                }
                HttpMethod.Put -> {
                    val id = path.substringAfterLast('/').toInt()
                    val title = request.body.toByteArray().decodeToString()
                    tasks[id] = title
                    respond("$id|$title")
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
