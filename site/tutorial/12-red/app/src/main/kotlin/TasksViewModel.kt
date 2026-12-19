package tutorial.tasks

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.AppSignal
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.UiSubstate
import com.keltam.kore.handler.disableUiSubstate
import com.keltam.kore.navigation.Navigator
import com.keltam.kore.networking.NetworkOutput
import com.keltam.kore.onSignal
import com.keltam.kore.output.getOrNull
import com.keltam.kore.output.map
import com.keltam.kore.output.onFailure
import kotlin.time.Duration.Companion.seconds

data class TasksState(
    val tasks: List<Task> = emptyList(),
    val draft: String = "",
) : UiState

sealed interface TasksIntent : UiIntent {
    data object Init : TasksIntent

    data object Reload : TasksIntent

    data object OpenRefresh : TasksIntent

    data object ReloadFromSignal : TasksIntent

    data class Draft(
        val title: String,
    ) : TasksIntent

    data object Add : TasksIntent

    data class Edit(
        val task: Task,
    ) : TasksIntent

    data class Save(
        val id: Int,
        val title: String,
    ) : TasksIntent

    data class AskDelete(
        val task: Task,
    ) : TasksIntent

    data class Delete(
        val id: Int,
    ) : TasksIntent
}

sealed interface TasksEffect : UiEffect {
    data object FocusDraft : TasksEffect
}

data class ConfirmDelete(
    val task: Task,
) : UiSubstate

data class EditTask(
    val task: Task,
) : UiSubstate

data class Notice(
    val message: String,
) : UiSubstate

data class Failure(
    val message: String,
) : UiSubstate

private const val REFRESH = "tutorial.tasks.refresh"

@KoreModel
class TasksViewModel(
    handle: SavedStateHandle,
    private val repository: TasksRepository,
    private val saveTask: SaveTaskUC,
) : KoreViewModel<TasksState, TasksIntent, TasksEffect>(
    savedStateHandle = handle,
    defaultUiState = { TasksState() },
) {
    init {
        onSignal(key = REFRESH) { TasksIntent.ReloadFromSignal.exec() }
    }

    @Action(TasksIntent.Init::class, TasksIntent.Reload::class)
    suspend fun reload() = load()

    @Action(
        TasksIntent.OpenRefresh::class,
        navigatesTo = [RefreshRoute::class],
    )
    fun openRefresh(nav: Navigator) {
        nav.navigate(route = RefreshRoute)
    }

    @Action(TasksIntent.ReloadFromSignal::class)
    suspend fun reloadFromSignal() = load()

    private suspend fun load() {
        isLoading = true
        try {
            val tasks = request { repository.reload() } ?: return
            setUiState { copy(tasks = tasks) }
        } finally {
            isLoading = false
        }
    }

    @Action(TasksIntent.Draft::class)
    fun draft(intent: TasksIntent.Draft) {
        setUiState { copy(draft = intent.title) }
    }

    @Action(TasksIntent.Add::class)
    suspend fun add() {
        val title = uiState.draft.trim()
        if (title.isEmpty()) {
            return
        }
        setUiState { copy(draft = "") }
        val task = request {
            saveTask(title = title).map { it?.task }
        } ?: run {
            setUiState { if (draft.isEmpty()) copy(draft = title) else this }
            return
        }
        setUiState { copy(tasks = tasks + task) }
        TasksEffect.FocusDraft.send()
        Notice(message = "Tarea agregada").enable(duration = 3.seconds)
    }

    @Action(TasksIntent.Edit::class)
    fun edit(intent: TasksIntent.Edit) {
        EditTask(task = intent.task).enableOrReplace()
    }

    @Action(TasksIntent.Save::class)
    suspend fun save(intent: TasksIntent.Save) {
        val task = request {
            saveTask(
                title = intent.title,
                id = intent.id,
            ).map { it?.task }
        } ?: return
        setUiState { copy(tasks = tasks.map { if (it.id == task.id) task else it }) }
        disableUiSubstate<EditTask>()
        Notice(message = "Tarea editada").enable(duration = 3.seconds)
    }

    @Action(TasksIntent.AskDelete::class)
    fun askDelete(intent: TasksIntent.AskDelete) {
        ConfirmDelete(task = intent.task).enableOrReplace()
    }

    @Action(TasksIntent.Delete::class)
    suspend fun delete(intent: TasksIntent.Delete) {
        request { repository.delete(id = intent.id) } ?: return
        setUiState { copy(tasks = tasks.filterNot { it.id == intent.id }) }
        disableUiSubstate<ConfirmDelete>()
        Notice(message = "Tarea borrada").enable(duration = 3.seconds)
    }

    private suspend fun <T> request(send: suspend () -> NetworkOutput<T>): T? {
        disableUiSubstate<Failure>()
        return send()
            .onFailure { Failure(message = "No se pudo completar la petición").enableOrReplace() }
            .getOrNull()
    }
}

object RefreshState : UiState

sealed interface RefreshIntent : UiIntent {
    data object Request : RefreshIntent

    data object Back : RefreshIntent
}

sealed interface RefreshEffect : UiEffect

@KoreModel
class RefreshViewModel(
    handle: SavedStateHandle,
) : KoreViewModel<RefreshState, RefreshIntent, RefreshEffect>(
    savedStateHandle = handle,
    defaultUiState = { RefreshState },
) {
    @Action(RefreshIntent.Back::class)
    fun back(nav: Navigator) {
        nav.back()
    }

    @Action(RefreshIntent.Request::class)
    fun refresh() {
        AppSignal.send(key = REFRESH)
    }
}
