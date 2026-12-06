package tutorial.tasks

import com.gucodero.kore.Factory
import com.gucodero.kore.LocalDS
import com.gucodero.kore.Named
import com.gucodero.kore.RemoteDS
import com.gucodero.kore.Repository
import com.gucodero.kore.Single
import com.gucodero.kore.UseCase
import com.gucodero.kore.ktorfit.Api
import de.jensklingenberg.ktorfit.http.Body
import de.jensklingenberg.ktorfit.http.DELETE
import de.jensklingenberg.ktorfit.http.GET
import de.jensklingenberg.ktorfit.http.POST
import de.jensklingenberg.ktorfit.http.PUT
import de.jensklingenberg.ktorfit.http.Path

data class Task(val id: Int, val title: String)

@Api
interface TasksApi {
    @GET("tasks")
    suspend fun list(): String

    @POST("tasks")
    suspend fun add(@Body title: String): String

    @PUT("tasks/{id}")
    suspend fun edit(@Path("id") id: Int, @Body title: String): String

    @DELETE("tasks/{id}")
    suspend fun delete(@Path("id") id: Int): String
}

@Single
class TaskStore {
    internal var tasks: List<Task> = emptyList()
}

@LocalDS
class TasksLocalDS(private val store: TaskStore) {
    val tasks: List<Task> get() = store.tasks

    fun replace(tasks: List<Task>) {
        store.tasks = tasks
    }
}

@RemoteDS
class TasksRemoteDS(private val api: TasksApi) {
    suspend fun list(): List<Task> = api.list().lineSequence().filter(String::isNotBlank).map { it.task() }.toList()
    suspend fun add(title: String): Task = api.add(title).task()
    suspend fun edit(id: Int, title: String): Task = api.edit(id, title).task()
    suspend fun delete(id: Int) {
        api.delete(id)
    }

    private fun String.task() = Task(substringBefore('|').toInt(), substringAfter('|'))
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
    override suspend fun add(title: String): List<Task> = (cache.tasks + remote.add(title)).also(cache::replace)
    override suspend fun edit(id: Int, title: String): List<Task> {
        val updated = remote.edit(id, title)
        return cache.tasks.map { if (it.id == id) updated else it }.also(cache::replace)
    }
    override suspend fun delete(id: Int): List<Task> {
        remote.delete(id)
        return cache.tasks.filterNot { it.id == id }.also(cache::replace)
    }
}

class TitlePolicy {
    fun normalize(title: String): String = title.trim().replace('|', ' ').replace('\n', ' ').trim()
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
