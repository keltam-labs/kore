package tutorial.tasks

import com.gucodero.kore.RemoteDS
import com.gucodero.kore.Repository
import com.gucodero.kore.UseCase

data class Task(val id: Int, val title: String)

@RemoteDS
class TasksRemoteDS {
    private var tasks = listOf(Task(1, "Comprar pan"), Task(2, "Regar las plantas"))
    private var nextId = 3

    fun list(): List<Task> = tasks

    fun add(title: String) {
        tasks = tasks + Task(nextId++, title)
    }

    fun edit(id: Int, title: String) {
        tasks = tasks.map { if (it.id == id) it.copy(title = title) else it }
    }

    fun delete(id: Int) {
        tasks = tasks.filterNot { it.id == id }
    }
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

@UseCase
class SaveTaskUC(private val repository: TasksRepository) {
    suspend operator fun invoke(title: String, id: Int? = null): SaveTaskResult? {
        val normalized = title.trim()
        if (normalized.isBlank()) return null
        return SaveTaskResult(if (id == null) repository.add(normalized) else repository.edit(id, normalized))
    }
}

data class SaveTaskResult(val tasks: List<Task>)
