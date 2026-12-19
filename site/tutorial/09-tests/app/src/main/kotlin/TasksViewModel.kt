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
import com.keltam.kore.onSignal
import kotlinx.coroutines.CancellationException
import kotlin.time.Duration.Companion.seconds

data class Task(
    val id: Int,
    val title: String,
)

private val initialTasks = listOf(
    Task(
        id = 1,
        title = "Comprar pan",
    ),
    Task(
        id = 2,
        title = "Regar las plantas",
    ),
)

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
    private val loadTasks: suspend (List<Task>) -> List<Task> = { it },
) : KoreViewModel<TasksState, TasksIntent, TasksEffect>(
    savedStateHandle = handle,
    defaultUiState = { TasksState() },
) {
    private var nextId = 3
    private var tasks = initialTasks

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
        disableUiSubstate<Failure>()
        isLoading = true
        try {
            val loaded = loadTasks(tasks)
            tasks = loaded
            setUiState { copy(tasks = loaded) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            Failure(message = "No se pudo completar la petición").enableOrReplace()
        } finally {
            isLoading = false
        }
    }

    @Action(TasksIntent.Draft::class)
    fun draft(intent: TasksIntent.Draft) {
        setUiState { copy(draft = intent.title) }
    }

    @Action(TasksIntent.Add::class)
    fun add() {
        val title = uiState.draft.trim()
        if (title.isEmpty()) {
            return
        }
        val updated = tasks + Task(
            id = nextId++,
            title = title,
        )
        tasks = updated
        setUiState {
            copy(
                tasks = updated,
                draft = "",
            )
        }
        TasksEffect.FocusDraft.send()
        Notice(message = "Tarea agregada").enable(duration = 3.seconds)
    }

    @Action(TasksIntent.Edit::class)
    fun edit(intent: TasksIntent.Edit) {
        EditTask(task = intent.task).enableOrReplace()
    }

    @Action(TasksIntent.Save::class)
    fun save(intent: TasksIntent.Save) {
        val title = intent.title.trim()
        if (title.isEmpty()) {
            return
        }
        val updated = tasks.map { if (it.id == intent.id) it.copy(title = title) else it }
        tasks = updated
        setUiState { copy(tasks = updated) }
        disableUiSubstate<EditTask>()
        Notice(message = "Tarea editada").enable(duration = 3.seconds)
    }

    @Action(TasksIntent.AskDelete::class)
    fun askDelete(intent: TasksIntent.AskDelete) {
        ConfirmDelete(task = intent.task).enableOrReplace()
    }

    @Action(TasksIntent.Delete::class)
    fun delete(intent: TasksIntent.Delete) {
        val updated = tasks.filterNot { it.id == intent.id }
        tasks = updated
        setUiState { copy(tasks = updated) }
        disableUiSubstate<ConfirmDelete>()
        Notice(message = "Tarea borrada").enable(duration = 3.seconds)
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
