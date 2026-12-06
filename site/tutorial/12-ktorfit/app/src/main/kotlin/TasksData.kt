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
    suspend fun list(): List<Task> = api.list().map { it.toTask() }
    suspend fun add(title: String): Task = api.add(TaskTitle(title)).toTask()
    suspend fun edit(id: Int, title: String): Task = api.edit(id, TaskTitle(title)).toTask()
    suspend fun delete(id: Int) = api.delete(id)

    private fun TaskPayload.toTask() = Task(id, title)
}

interface TasksRepository {
    suspend fun reload(): List<Task>
    suspend fun add(title: String): Task
    suspend fun edit(id: Int, title: String): Task
    suspend fun delete(id: Int)
}

@Repository
class TasksRepositoryImpl(private val remote: TasksRemoteDS) : TasksRepository {
    override suspend fun reload(): List<Task> = remote.list()

    override suspend fun add(title: String): Task = remote.add(title)

    override suspend fun edit(id: Int, title: String): Task = remote.edit(id, title)

    override suspend fun delete(id: Int) = remote.delete(id)
}

class TitlePolicy {
    fun normalize(title: String): String = title.trim()
}

@Factory(name = "task-title")
fun taskTitlePolicy(): TitlePolicy = TitlePolicy()

data class SaveTaskResult(val task: Task)

@UseCase
class SaveTaskUC(private val repository: TasksRepository, @Named("task-title") private val policy: TitlePolicy) {
    suspend operator fun invoke(title: String, id: Int? = null): SaveTaskResult? {
        val normalized = policy.normalize(title)
        if (normalized.isBlank()) return null
        val task = if (id == null) repository.add(normalized) else repository.edit(id, normalized)
        return SaveTaskResult(task)
    }
}
