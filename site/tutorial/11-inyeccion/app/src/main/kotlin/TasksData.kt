package tutorial.tasks

import com.gucodero.kore.Factory
import com.gucodero.kore.Named
import com.gucodero.kore.RemoteDS
import com.gucodero.kore.Repository
import com.gucodero.kore.Single
import com.gucodero.kore.UseCase

data class Task(val id: Int, val title: String)

@Single
class TaskStore {
    internal var tasks = listOf(Task(1, "Comprar pan"), Task(2, "Regar las plantas"))
    internal var nextId = 3
}

@RemoteDS
class TasksRemoteDS(private val store: TaskStore) {
    fun list(): List<Task> = store.tasks

    fun add(title: String) {
        store.tasks = store.tasks + Task(store.nextId++, title)
    }

    fun edit(id: Int, title: String) {
        store.tasks = store.tasks.map { if (it.id == id) it.copy(title = title) else it }
    }

    fun delete(id: Int) {
        store.tasks = store.tasks.filterNot { it.id == id }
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
