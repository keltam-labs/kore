package tutorial.tasks

import com.gucodero.kore.Factory
import com.gucodero.kore.LocalDS
import com.gucodero.kore.Named
import com.gucodero.kore.RemoteDS
import com.gucodero.kore.Repository
import com.gucodero.kore.Single
import com.gucodero.kore.UseCase
import kotlinx.coroutines.delay

data class Task(val id: Int, val title: String)

@Single
class TaskStore {
    internal var tasks: List<Task>? = null
}

@LocalDS
class TasksLocalDS(private val store: TaskStore) {
    val tasks: List<Task>? get() = store.tasks

    fun replace(tasks: List<Task>) {
        store.tasks = tasks
    }
}

@Single
class MemoryTaskServer {
    private var tasks = listOf(Task(1, "Comprar pan"), Task(2, "Regar las plantas"))
    private var nextId = 3

    suspend fun list(): List<Task> {
        delay(250)
        return tasks
    }

    fun add(title: String): Task = Task(nextId++, title).also { tasks = tasks + it }

    fun edit(id: Int, title: String): Task {
        val updated = tasks.first { it.id == id }.copy(title = title)
        tasks = tasks.map { if (it.id == id) updated else it }
        return updated
    }

    fun delete(id: Int) {
        tasks = tasks.filterNot { it.id == id }
    }
}

@RemoteDS
class TasksRemoteDS(private val server: MemoryTaskServer) {
    suspend fun list(): List<Task> = server.list()
    fun add(title: String): Task = server.add(title)
    fun edit(id: Int, title: String): Task = server.edit(id, title)
    fun delete(id: Int) = server.delete(id)
}

interface TasksRepository {
    suspend fun reload(): List<Task>
    suspend fun add(title: String): List<Task>
    suspend fun edit(id: Int, title: String): List<Task>
    suspend fun delete(id: Int): List<Task>
}

@Repository
class TasksRepositoryImpl(private val remote: TasksRemoteDS, private val cache: TasksLocalDS) : TasksRepository {
    override suspend fun reload(): List<Task> = remote.list().also(cache::replace)
    override suspend fun add(title: String): List<Task> {
        if (cache.tasks == null) reload()
        val added = remote.add(title)
        return (checkNotNull(cache.tasks) + added).also(cache::replace)
    }

    override suspend fun edit(id: Int, title: String): List<Task> {
        if (cache.tasks == null) reload()
        val updated = remote.edit(id, title)
        val tasks = checkNotNull(cache.tasks)
        return tasks.map { if (it.id == id) updated else it }.also(cache::replace)
    }

    override suspend fun delete(id: Int): List<Task> {
        if (cache.tasks == null) reload()
        remote.delete(id)
        val tasks = checkNotNull(cache.tasks)
        return tasks.filterNot { it.id == id }.also(cache::replace)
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
