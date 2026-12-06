package tutorial.tasks

import com.gucodero.kore.Factory
import com.gucodero.kore.Named
import com.gucodero.kore.RemoteDS
import com.gucodero.kore.Repository
import com.gucodero.kore.UseCase
import com.gucodero.kore.ktorfit.Api
import de.jensklingenberg.ktorfit.http.Body
import de.jensklingenberg.ktorfit.http.DELETE
import de.jensklingenberg.ktorfit.http.GET
import de.jensklingenberg.ktorfit.http.Headers
import de.jensklingenberg.ktorfit.http.POST
import de.jensklingenberg.ktorfit.http.PUT
import de.jensklingenberg.ktorfit.http.Path
import tutorial.network.TaskPayload
import tutorial.network.TaskTitle

data class Task(val id: Int, val title: String)

@Api
interface TasksApi {
    @GET("tasks")
    suspend fun list(): List<TaskPayload>

    @Headers("Content-Type: application/json")
    @POST("tasks")
    suspend fun add(@Body title: TaskTitle): TaskPayload

    @Headers("Content-Type: application/json")
    @PUT("tasks/{id}")
    suspend fun edit(@Path("id") id: Int, @Body title: TaskTitle): TaskPayload

    @DELETE("tasks/{id}")
    suspend fun delete(@Path("id") id: Int)
}

@RemoteDS
class TasksRemoteDS(private val api: TasksApi) {
    suspend fun list(): List<Task> = api.list().map { Task(it.id, it.title) }
    suspend fun add(title: String) { api.add(TaskTitle(title)) }
    suspend fun edit(id: Int, title: String) { api.edit(id, TaskTitle(title)) }
    suspend fun delete(id: Int) { api.delete(id) }
}

interface TasksRepository {
    suspend fun reload(): List<Task>
    suspend fun add(title: String): List<Task>
    suspend fun edit(id: Int, title: String): List<Task>
    suspend fun delete(id: Int): List<Task>
}

@Repository
class TasksRepositoryImpl(private val remote: TasksRemoteDS) : TasksRepository {
    override suspend fun reload(): List<Task> = remote.list()

    override suspend fun add(title: String): List<Task> {
        remote.add(title)
        return remote.list()
    }

    override suspend fun edit(id: Int, title: String): List<Task> {
        remote.edit(id, title)
        return remote.list()
    }

    override suspend fun delete(id: Int): List<Task> {
        remote.delete(id)
        return remote.list()
    }
}

class TitlePolicy {
    fun normalize(title: String): String = title.trim()
}

@Factory(name = "task-title")
fun taskTitlePolicy(): TitlePolicy = TitlePolicy()

@UseCase
class SaveTaskUC(private val repository: TasksRepository, @Named("task-title") private val policy: TitlePolicy) {
    suspend operator fun invoke(title: String, id: Int? = null): SaveTaskResult? {
        val normalized = policy.normalize(title)
        if (normalized.isBlank()) return null
        return SaveTaskResult(if (id == null) repository.add(normalized) else repository.edit(id, normalized))
    }
}

data class SaveTaskResult(val tasks: List<Task>)
