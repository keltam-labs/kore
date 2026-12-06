package tutorial.tasks

import com.gucodero.kore.LocalDS
import com.gucodero.kore.RemoteDS
import com.gucodero.kore.Repository
import com.gucodero.kore.UseCase
import kotlinx.coroutines.delay

data class Task(val id: Int, val title: String)

@LocalDS
class TasksLocalDS {
    var tasks: List<Task>? = null
        private set

    fun replace(tasks: List<Task>) {
        this.tasks = tasks
    }
}

@RemoteDS
class TasksRemoteDS {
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
        val tasks = cache.tasks ?: reload()
        return (tasks + remote.add(title)).also(cache::replace)
    }

    override suspend fun edit(id: Int, title: String): List<Task> {
        val updated = remote.edit(id, title)
        val tasks = cache.tasks ?: return reload()
        return tasks.map { if (it.id == id) updated else it }.also(cache::replace)
    }

    override suspend fun delete(id: Int): List<Task> {
        remote.delete(id)
        val tasks = cache.tasks ?: return reload()
        return tasks.filterNot { it.id == id }.also(cache::replace)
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
