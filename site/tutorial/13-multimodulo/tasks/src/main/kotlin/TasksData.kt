package tutorial.tasks

import com.keltam.kore.Factory
import com.keltam.kore.Named
import com.keltam.kore.RemoteDS
import com.keltam.kore.Repository
import com.keltam.kore.UseCase
import com.keltam.kore.networking.Body
import com.keltam.kore.networking.Delete
import com.keltam.kore.networking.DtoMapper
import com.keltam.kore.networking.Get
import com.keltam.kore.networking.NetworkOutput
import com.keltam.kore.networking.Path
import com.keltam.kore.networking.Post
import com.keltam.kore.networking.Put
import com.keltam.kore.output.Output
import com.keltam.kore.output.map
import tutorial.network.TaskPayload
import tutorial.network.TaskTitle

data class Task(
    val id: Int,
    val title: String,
)

data class TaskDraft(
    val title: String,
)

@DtoMapper
fun TaskPayload.toTask(): Task = Task(id, title)

@DtoMapper
fun TaskDraft.toTaskTitle(): TaskTitle = TaskTitle(title)

@RemoteDS
interface TasksRemoteDS {
    @Get("tasks")
    suspend fun list(): NetworkOutput<List<Task>>

    @Post("tasks")
    suspend fun add(
        @Body draft: TaskDraft,
    ): NetworkOutput<Task>

    @Put("tasks/{id}")
    suspend fun edit(
        @Path id: Int,
        @Body draft: TaskDraft,
    ): NetworkOutput<Task>

    @Delete("tasks/{id}")
    suspend fun delete(
        @Path id: Int,
    ): NetworkOutput<Unit>
}

interface TasksRepository {
    suspend fun reload(): NetworkOutput<List<Task>>

    suspend fun add(title: String): NetworkOutput<Task>

    suspend fun edit(
        id: Int,
        title: String,
    ): NetworkOutput<Task>

    suspend fun delete(id: Int): NetworkOutput<Unit>
}

@Repository
class TasksRepositoryImpl(
    private val remote: TasksRemoteDS,
) : TasksRepository {
    override suspend fun reload(): NetworkOutput<List<Task>> = remote.list()

    override suspend fun add(title: String): NetworkOutput<Task> = remote.add(TaskDraft(title))

    override suspend fun edit(
        id: Int,
        title: String,
    ): NetworkOutput<Task> = remote.edit(id, TaskDraft(title))

    override suspend fun delete(id: Int): NetworkOutput<Unit> = remote.delete(id)
}

class TitlePolicy {
    fun normalize(title: String): String = title.trim()
}

@Factory(name = "task-title")
fun taskTitlePolicy(): TitlePolicy = TitlePolicy()

data class SaveTaskResult(
    val task: Task,
)

@UseCase
class SaveTaskUC(
    private val repository: TasksRepository,
    @Named("task-title") private val policy: TitlePolicy,
) {
    suspend operator fun invoke(
        title: String,
        id: Int? = null,
    ): NetworkOutput<SaveTaskResult?> {
        val normalized = policy.normalize(title)
        if (normalized.isBlank()) {
            return Output.Success(null)
        }
        val task = if (id == null) repository.add(normalized) else repository.edit(id, normalized)
        return task.map(::SaveTaskResult)
    }
}
