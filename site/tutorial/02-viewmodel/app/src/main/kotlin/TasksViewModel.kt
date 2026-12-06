package tutorial

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.Action
import com.gucodero.kore.KoreModel
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.UiEffect
import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState

data class Task(val id: Int, val label: String)
data class TasksState(val ready: Boolean = false, val tasks: List<Task> = emptyList()) : UiState

sealed interface TasksIntent : UiIntent {
    data object Init : TasksIntent
}

sealed interface TasksEffect : UiEffect

@KoreModel
class TasksViewModel(handle: SavedStateHandle) : KoreViewModel<TasksState, TasksIntent, TasksEffect>(
    savedStateHandle = handle,
    defaultUiState = { TasksState() },
) {
    @Action(TasksIntent.Init::class)
    fun initialize() {
        setUiState { copy(ready = true, tasks = listOf(Task(1, "Comprar pan"), Task(2, "Regar las plantas"))) }
    }
}
