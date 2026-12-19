package tutorial.tasks

import com.keltam.kore.Factory
import com.keltam.kore.Named
import com.keltam.kore.RemoteDS
import com.keltam.kore.Repository
import com.keltam.kore.Single
import com.keltam.kore.UseCase

data class Task(
    val id: Int,
    val title: String,
)

@Single
class TaskStore {
    internal var tasks = listOf(
        Task(
            id = 1,
            title = "Comprar pan",
        ),
        Task(
            id = 2,
            title = "Regar las plantas",
        ),
    )
    internal var nextId = 3
}

@RemoteDS
class TasksRemoteDS(
    private val store: TaskStore,
) {
    fun list(): List<Task> = store.tasks

    fun add(title: String): Task {
        val task = Task(
            id = store.nextId++,
            title = title,
        )
        store.tasks = store.tasks + task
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
        store.tasks = store.tasks.map { if (it.id == id) task else it }
        return task
    }

    fun delete(id: Int) {
        store.tasks = store.tasks.filterNot { it.id == id }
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
    @Named(value = "task-title") private val policy: TitlePolicy,
) {
    suspend operator fun invoke(
        title: String,
        id: Int? = null,
    ): SaveTaskResult? {
        val normalized = policy.normalize(title = title)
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
