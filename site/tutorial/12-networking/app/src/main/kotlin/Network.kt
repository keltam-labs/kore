package tutorial.network

import com.keltam.kore.Named
import com.keltam.kore.networking.HttpClientInstance
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.Serializable

@HttpClientInstance
fun taskClient(
    engine: HttpClientEngine,
    @Named(value = "tasks-base-url") baseUrl: String,
): HttpClient = HttpClient(engine = engine) {
    expectSuccess = true
    defaultRequest { url(urlString = baseUrl) }
    install(plugin = ContentNegotiation) { json() }
}

@Serializable
data class TaskPayload(
    val id: Int,
    val title: String,
)

@Serializable
data class TaskTitle(
    val title: String,
)
