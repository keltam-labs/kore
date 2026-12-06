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
import kotlin.time.Duration.Companion.seconds

data class Task(val id: Int, val title: String)

private val initialTasks = listOf(Task(1, "Comprar pan"), Task(2, "Regar las plantas"))

data class TasksState(val tasks: List<Task> = emptyList(), val draft: String = "") : UiState

sealed interface TasksIntent : UiIntent {
    data object Init : TasksIntent
    data object Reload : TasksIntent
    data object ReloadFromSignal : TasksIntent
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
data class Failure(val message: String, val fromMutation: Boolean = false) : UiSubstate

private const val REFRESH = "tutorial.tasks.refresh"

@KoreModel
class TasksViewModel(
    handle: SavedStateHandle,
    private val loadTasks: suspend (List<Task>) -> List<Task> = { tasks ->
        delay(250)
        tasks
    },
    private val storeTasks: suspend (List<Task>) -> Unit = {},
) : KoreViewModel<TasksState, TasksIntent, TasksEffect>(handle, defaultUiState = { TasksState() }) {
    private var nextId = 3
    private var tasks = initialTasks
    private var reloadPending = false

    init {
        onSignal(REFRESH) { TasksIntent.ReloadFromSignal.exec() }
    }

    @Action(TasksIntent.Init::class, TasksIntent.Reload::class)
    suspend fun reload() = enqueueReload(explicit = true)

    @Action(TasksIntent.ReloadFromSignal::class)
    suspend fun reloadFromSignal() = enqueueReload(explicit = false)

    private suspend fun enqueueReload(explicit: Boolean) {
        if (isLoading) {
            reloadPending = true
            return
        }
        if (explicit) disableUiSubstate<Failure>()
        runRequests(first = ::load)
    }

    private suspend fun load() {
        tasks = loadTasks(tasks)
        setUiState { copy(tasks = this@TasksViewModel.tasks) }
    }

    @Action(TasksIntent.Draft::class)
    fun draft(intent: TasksIntent.Draft) {
        setUiState { copy(draft = intent.title) }
    }

    @Action(TasksIntent.Add::class)
    suspend fun add() {
        if (mutationBlocked()) return
        val submitted = uiState.draft
        val title = submitted.trim()
        if (title.isEmpty()) return
        runRequests(fromMutation = true) {
            val task = Task(nextId++, title)
            updateTasks(tasks + task)
            setUiState { copy(tasks = this@TasksViewModel.tasks, draft = if (draft == submitted) "" else draft) }
            TasksEffect.FocusDraft.send()
            Notice("Tarea agregada").enable(3.seconds)
        }
    }

    @Action(TasksIntent.Edit::class)
    fun edit(intent: TasksIntent.Edit) {
        EditTask(intent.task).enableOrReplace()
    }

    @Action(TasksIntent.Save::class)
    suspend fun save(intent: TasksIntent.Save) {
        if (mutationBlocked()) return
        val title = intent.title.trim()
        val task = tasks.firstOrNull { it.id == intent.id }
        if (task == null) {
            closeEdit(intent.id)
            Notice("La tarea ya no existe").enable(3.seconds)
            return
        }
        if (title.isEmpty()) return
        if (task.title == title) {
            closeEdit(intent.id)
            return
        }
        runRequests(fromMutation = true) {
            updateTasks(tasks.map { if (it.id == intent.id) it.copy(title = title) else it })
            setUiState { copy(tasks = this@TasksViewModel.tasks) }
            closeEdit(intent.id)
            Notice("Tarea editada").enable(3.seconds)
        }
    }

    @Action(TasksIntent.AskDelete::class)
    fun askDelete(intent: TasksIntent.AskDelete) {
        ConfirmDelete(intent.task).enableOrReplace()
    }

    @Action(TasksIntent.Delete::class)
    suspend fun delete(intent: TasksIntent.Delete) {
        if (mutationBlocked()) return
        if (tasks.none { it.id == intent.id }) {
            closeConfirmDelete(intent.id)
            Notice("La tarea ya no existe").enable(3.seconds)
            return
        }
        runRequests(fromMutation = true) {
            updateTasks(tasks.filterNot { it.id == intent.id })
            setUiState { copy(tasks = this@TasksViewModel.tasks) }
            closeConfirmDelete(intent.id)
            Notice("Tarea borrada").enable(3.seconds)
        }
    }

    private suspend fun updateTasks(updated: List<Task>) {
        storeTasks(updated)
        tasks = updated
    }

    private fun closeEdit(id: Int) {
        if (getUiSubstate<EditTask>()?.task?.id == id) disableUiSubstate<EditTask>()
    }

    private fun closeConfirmDelete(id: Int) {
        if (getUiSubstate<ConfirmDelete>()?.task?.id == id) disableUiSubstate<ConfirmDelete>()
    }

    private fun mutationBlocked(): Boolean {
        if (!isLoading) return false
        Notice("Espera a que termine la operación en curso").enable(3.seconds)
        return true
    }

    private suspend fun runRequests(fromMutation: Boolean = false, first: suspend () -> Unit) {
        isLoading = true
        try {
            request(fromMutation, first)
            while (reloadPending) {
                reloadPending = false
                request(block = ::load)
            }
        } finally {
            reloadPending = false
            isLoading = false
        }
    }

    private suspend fun request(fromMutation: Boolean = false, block: suspend () -> Unit) {
        if (getUiSubstate<Failure>()?.fromMutation != true) disableUiSubstate<Failure>()
        try {
            block()
        } catch (error: Exception) {
            if (error is CancellationException && !currentCoroutineContext().isActive) throw error
            val failure = Failure("No se pudo completar la petición", fromMutation)
            if (fromMutation) failure.enableOrReplace() else failure.enable()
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
