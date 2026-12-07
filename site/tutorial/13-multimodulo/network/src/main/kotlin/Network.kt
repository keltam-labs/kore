package tutorial.network

import com.gucodero.kore.Named
import com.gucodero.kore.Single
import com.gucodero.kore.ktorfit.KtorfitInstance
import de.jensklingenberg.ktorfit.Ktorfit
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.Serializable

@Single
fun taskClient(engine: HttpClientEngine): HttpClient = HttpClient(engine) {
    expectSuccess = true
    install(ContentNegotiation) { json() }
}

data class TaskEndpoint(val url: String)

@Single
fun taskEndpoint(@Named("tasks-base-url") url: String): TaskEndpoint = TaskEndpoint(url)

@KtorfitInstance
fun taskKtorfit(client: HttpClient, endpoint: TaskEndpoint): Ktorfit =
    Ktorfit.Builder().baseUrl(endpoint.url).httpClient(client).build()

@Serializable
data class TaskPayload(val id: Int, val title: String)

@Serializable
data class TaskTitle(val title: String)
