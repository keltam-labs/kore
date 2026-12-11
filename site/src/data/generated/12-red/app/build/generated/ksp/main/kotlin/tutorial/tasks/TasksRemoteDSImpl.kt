// Generado por Kore (kore-compiler). No editar.
@file:OptIn(KoreInternalApi::class)

package tutorial.tasks

import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.networking.NetworkError
import com.gucodero.kore.networking.NetworkErrorMapper
import com.gucodero.kore.networking.mapNetworkDto
import com.gucodero.kore.networking.requireSuccess
import com.gucodero.kore.networking.safeApiCall
import com.gucodero.kore.output.Output
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import kotlin.Int
import kotlin.OptIn
import kotlin.Unit
import kotlin.collections.List
import tutorial.network.TaskPayload
import tutorial.tasks.toTask as mapTask
import tutorial.tasks.toTaskTitle as mapTaskTitle

internal class TasksRemoteDSImpl(
  client: HttpClient,
  errorMapper: NetworkErrorMapper?,
) : TasksRemoteDS {
  private val httpClient: HttpClient = client

  private val networkErrorMapper: NetworkErrorMapper? = errorMapper

  override suspend fun list(): Output<List<Task>, NetworkError> = safeApiCall(networkErrorMapper) {
    val response = httpClient.request("tasks") {
      this.method = HttpMethod.Get
    }.requireSuccess()
    val decoded = response.body<List<TaskPayload>>()
    mapNetworkDto { decoded.map { element -> element.mapTask() } }
  }

  override suspend fun add(draft: TaskDraft): Output<Task, NetworkError> = safeApiCall(networkErrorMapper) {
    val encoded = mapNetworkDto { draft.mapTaskTitle() }
    val response = httpClient.request("tasks") {
      this.method = HttpMethod.Post
      this.contentType(ContentType.Application.Json)
      this.setBody(encoded)
    }.requireSuccess()
    val decoded = response.body<TaskPayload>()
    mapNetworkDto { decoded.mapTask() }
  }

  override suspend fun edit(id: Int, draft: TaskDraft): Output<Task, NetworkError> = safeApiCall(networkErrorMapper) {
    val encoded = mapNetworkDto { draft.mapTaskTitle() }
    val response = httpClient.request("tasks/" + id.toString().encodeURLParameter()) {
      this.method = HttpMethod.Put
      this.contentType(ContentType.Application.Json)
      this.setBody(encoded)
    }.requireSuccess()
    val decoded = response.body<TaskPayload>()
    mapNetworkDto { decoded.mapTask() }
  }

  override suspend fun delete(id: Int): Output<Unit, NetworkError> = safeApiCall(networkErrorMapper) {
    httpClient.request("tasks/" + id.toString().encodeURLParameter()) {
      this.method = HttpMethod.Delete
    }.requireSuccess()
    Unit
  }
}
