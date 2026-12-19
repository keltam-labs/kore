package tutorial.tasks

import com.keltam.kore.RemoteDS
import com.keltam.kore.Repository
import com.keltam.kore.UseCase

data class Task(
    val id: Int,
    val title: String,
)

@RemoteDS
class TasksRemoteDS {
    private var tasks = listOf(
        Task(
            id = 1,
            title = "Comprar pan",
        ),
        Task(
            id = 2,
            title = "Regar las plantas",
        ),
    )
    private var nextId = 3

    fun list(): List<Task> = tasks

    fun add(title: String): Task {
        val task = Task(
            id = nextId++,
            title = title,
        )
        tasks = tasks + task
        return task
    }

    fun edit(
        id: Int,
        title: String,
    ): Task {
        val task = Task(
            id = id,
            title = title,
        )
        tasks = tasks.map { if (it.id == id) task else it }
        return task
    }

    fun delete(id: Int) {
        tasks = tasks.filterNot { it.id == id }
    }
}

interface TasksRepository {
    suspend fun reload(): List<Task>

    suspend fun add(title: String): Task

    suspend fun edit(
        id: Int,
        title: String,
    ): Task

    suspend fun delete(id: Int)
}

@Repository
class TasksRepositoryImpl(
    private val remote: TasksRemoteDS,
) : TasksRepository {
    override suspend fun reload(): List<Task> = remote.list()

    override suspend fun add(title: String): Task = remote.add(title = title)

    override suspend fun edit(
        id: Int,
        title: String,
    ): Task = remote.edit(
        id = id,
        title = title,
    )

    override suspend fun delete(id: Int) = remote.delete(id = id)
}

data class SaveTaskResult(
    val task: Task,
)

@UseCase
class SaveTaskUC(
    private val repository: TasksRepository,
) {
    suspend operator fun invoke(
        title: String,
        id: Int? = null,
    ): SaveTaskResult? {
        val normalized = title.trim()
        if (normalized.isBlank()) {
            return null
        }
        val task = if (id == null) {
            repository.add(title = normalized)
        } else {
            repository.edit(
                id = id,
                title = normalized,
            )
        }
        return SaveTaskResult(task = task)
    }
}
