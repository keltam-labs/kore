package tutorial.tasks

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.Action
import com.gucodero.kore.navigation.Navigator
import com.gucodero.kore.AppSignal
import com.gucodero.kore.KoreModel
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.UiEffect
import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState
import com.gucodero.kore.UiSubstate
import com.gucodero.kore.handler.disableUiSubstate
import com.gucodero.kore.onSignal
import kotlinx.coroutines.CancellationException
import kotlin.time.Duration.Companion.seconds

data class TasksState(val tasks: List<Task> = emptyList(), val draft: String = "") : UiState

sealed interface TasksIntent : UiIntent {
    data object Init : TasksIntent
    data object Reload : TasksIntent
    data object OpenRefresh : TasksIntent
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
data class Failure(val message: String) : UiSubstate

private const val REFRESH = "tutorial.tasks.refresh"

@KoreModel
class TasksViewModel(
    handle: SavedStateHandle,
    private val repository: TasksRepository,
    private val saveTask: SaveTaskUC,
) : KoreViewModel<TasksState, TasksIntent, TasksEffect>(handle, defaultUiState = { TasksState() }) {

    init {
        onSignal(REFRESH) { TasksIntent.ReloadFromSignal.exec() }
    }

    @Action(TasksIntent.Init::class, TasksIntent.Reload::class)
    suspend fun reload() = load()

    @Action(TasksIntent.OpenRefresh::class, navigatesTo = [RefreshRoute::class])
    fun openRefresh(nav: Navigator) {
        nav.navigate(RefreshRoute)
    }

    @Action(TasksIntent.ReloadFromSignal::class)
    suspend fun reloadFromSignal() = load()

    private suspend fun load() {
        disableUiSubstate<Failure>()
        isLoading = true
        try {
            val tasks = repository.reload()
            setUiState { copy(tasks = tasks) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            Failure("No se pudo completar la petición").enableOrReplace()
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
        if (title.isEmpty()) return
        setUiState { copy(draft = "") }
        val task = request {
            saveTask(title)?.task
        } ?: run {
            setUiState { if (draft.isEmpty()) copy(draft = title) else this }
            return
        }
        setUiState { copy(tasks = tasks + task) }
        TasksEffect.FocusDraft.send()
        Notice("Tarea agregada").enable(3.seconds)
    }

    @Action(TasksIntent.Edit::class)
    fun edit(intent: TasksIntent.Edit) {
        EditTask(intent.task).enableOrReplace()
    }

    @Action(TasksIntent.Save::class)
    suspend fun save(intent: TasksIntent.Save) {
        val task = request { saveTask(intent.title, intent.id)?.task } ?: return
        setUiState { copy(tasks = tasks.map { if (it.id == task.id) task else it }) }
        disableUiSubstate<EditTask>()
        Notice("Tarea editada").enable(3.seconds)
    }

    @Action(TasksIntent.AskDelete::class)
    fun askDelete(intent: TasksIntent.AskDelete) {
        ConfirmDelete(intent.task).enableOrReplace()
    }

    @Action(TasksIntent.Delete::class)
    suspend fun delete(intent: TasksIntent.Delete) {
        request { repository.delete(intent.id) } ?: return
        setUiState { copy(tasks = tasks.filterNot { it.id == intent.id }) }
        disableUiSubstate<ConfirmDelete>()
        Notice("Tarea borrada").enable(3.seconds)
    }

    private suspend fun <T> request(send: suspend () -> T): T? {
        disableUiSubstate<Failure>()
        return try {
            send()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            Failure("No se pudo completar la petición").enableOrReplace()
            null
        }
    }
}

object RefreshState : UiState

sealed interface RefreshIntent : UiIntent {
    data object Request : RefreshIntent
    data object Back : RefreshIntent
}

sealed interface RefreshEffect : UiEffect

@KoreModel
class RefreshViewModel(handle: SavedStateHandle) :
    KoreViewModel<RefreshState, RefreshIntent, RefreshEffect>(handle, defaultUiState = { RefreshState }) {

    @Action(RefreshIntent.Back::class)
    fun back(nav: Navigator) {
        nav.back()
    }

    @Action(RefreshIntent.Request::class)
    fun refresh() {
        AppSignal.send(REFRESH)
    }
}
