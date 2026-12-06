package tutorial.tasks

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.Action
import com.gucodero.kore.AppSignal
import com.gucodero.kore.KoreModel
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.UiEffect
import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState
import com.gucodero.kore.UiSubstate
import com.gucodero.kore.handler.disableUiSubstate
import com.gucodero.kore.handler.getUiSubstate
import com.gucodero.kore.onSignal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.seconds

data class Task(val id: Int, val title: String)

private val initialTasks = listOf(Task(1, "Comprar pan"), Task(2, "Regar las plantas"))

data class TasksState(val tasks: List<Task> = emptyList(), val draft: String = "") : UiState

sealed interface TasksIntent : UiIntent {
    data object Init : TasksIntent
    data object Reload : TasksIntent
    data class Draft(val title: String) : TasksIntent
    data object Add : TasksIntent
    data class Edit(val task: Task) : TasksIntent
    data class Save(val id: Int, val title: String) : TasksIntent
    data class AskDelete(val task: Task) : TasksIntent
    data class Delete(val id: Int) : TasksIntent
}

sealed interface TasksEffect : UiEffect {
    data object FocusDraft : TasksEffect
}

data class ConfirmDelete(val task: Task) : UiSubstate
data class EditTask(val task: Task) : UiSubstate
data class Notice(val message: String) : UiSubstate
data class Failure(val message: String) : UiSubstate

private const val REFRESH = "tutorial.tasks.refresh"

@KoreModel
class TasksViewModel(
    handle: SavedStateHandle,
    private val loadTasks: suspend (List<Task>) -> List<Task> = { tasks ->
        delay(250)
        tasks
    },
) : KoreViewModel<TasksState, TasksIntent, TasksEffect>(handle, defaultUiState = { TasksState() }) {
    private var nextId = 3
    private var tasks = initialTasks
    private val requests = Mutex()
    private var reloadPending = false

    init {
        onSignal(REFRESH) { TasksIntent.Reload.exec() }
    }

    @Action(TasksIntent.Init::class, TasksIntent.Reload::class)
    suspend fun reload() {
        if (reloadPending) return
        reloadPending = true
        try {
            requests.lock()
        } finally {
            reloadPending = false
        }
        try {
            request {
                tasks = loadTasks(tasks)
                setUiState { copy(tasks = this@TasksViewModel.tasks) }
            }
        } finally {
            requests.unlock()
        }
    }

    @Action(TasksIntent.Draft::class)
    fun draft(intent: TasksIntent.Draft) {
        setUiState { copy(draft = intent.title) }
    }

    @Action(TasksIntent.Add::class)
    suspend fun add() {
        requests.withLock {
            val submitted = uiState.draft
            val title = submitted.trim()
            if (title.isEmpty()) return
            request {
                val task = Task(nextId++, title)
                tasks = tasks + task
                setUiState { copy(tasks = this@TasksViewModel.tasks, draft = if (draft == submitted) "" else draft) }
                TasksEffect.FocusDraft.send()
                Notice("Tarea agregada").enable(3.seconds)
            }
        }
    }

    @Action(TasksIntent.Edit::class)
    fun edit(intent: TasksIntent.Edit) {
        EditTask(intent.task).enableOrReplace()
    }

    @Action(TasksIntent.Save::class)
    suspend fun save(intent: TasksIntent.Save) {
        requests.withLock {
            val title = intent.title.trim()
            if (title.isEmpty()) return
            val task = tasks.firstOrNull { it.id == intent.id } ?: return
            if (task.title == title) {
                if (getUiSubstate<EditTask>()?.task == task) disableUiSubstate<EditTask>()
                return
            }
            request {
                tasks = tasks.map { if (it.id == intent.id) it.copy(title = title) else it }
                setUiState { copy(tasks = this@TasksViewModel.tasks) }
                disableUiSubstate<EditTask>()
                Notice("Tarea editada").enable(3.seconds)
            }
        }
    }

    @Action(TasksIntent.AskDelete::class)
    fun askDelete(intent: TasksIntent.AskDelete) {
        ConfirmDelete(intent.task).enableOrReplace()
    }

    @Action(TasksIntent.Delete::class)
    suspend fun delete(intent: TasksIntent.Delete) {
        requests.withLock {
            if (tasks.none { it.id == intent.id }) return
            request {
                tasks = tasks.filterNot { it.id == intent.id }
                setUiState { copy(tasks = this@TasksViewModel.tasks) }
                disableUiSubstate<ConfirmDelete>()
                Notice("Tarea borrada").enable(3.seconds)
            }
        }
    }

    private suspend fun request(block: suspend () -> Unit) {
        try {
            disableUiSubstate<Failure>()
            isLoading = true
            block()
        } catch (error: Exception) {
            if (error is CancellationException && !currentCoroutineContext().isActive) throw error
            Failure("No se pudo completar la petición").enable()
        } finally {
            isLoading = false
        }
    }
}

data class RefreshState(val requests: Int = 0) : UiState

sealed interface RefreshIntent : UiIntent {
    data object Request : RefreshIntent
}

sealed interface RefreshEffect : UiEffect

@KoreModel
class RefreshViewModel(handle: SavedStateHandle) :
    KoreViewModel<RefreshState, RefreshIntent, RefreshEffect>(handle, defaultUiState = { RefreshState() }) {

    @Action(RefreshIntent.Request::class)
    fun refresh() {
        setUiState { copy(requests = requests + 1) }
        AppSignal.send(REFRESH)
    }
}
