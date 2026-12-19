package tutorial

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState

data class Task(
    val id: Int,
    val label: String,
)

data class TasksState(
    val ready: Boolean = false,
    val tasks: List<Task> = emptyList(),
) : UiState

sealed interface TasksIntent : UiIntent {
    data object Init : TasksIntent
}

sealed interface TasksEffect : UiEffect

@KoreModel
class TasksViewModel(
    handle: SavedStateHandle,
) : KoreViewModel<TasksState, TasksIntent, TasksEffect>(
    savedStateHandle = handle,
    defaultUiState = { TasksState() },
) {
    @Action(TasksIntent.Init::class)
    fun initialize() {
        setUiState {
            copy(
                ready = true,
                tasks = listOf(
                    Task(
                        id = 1,
                        label = "Comprar pan",
                    ),
                    Task(
                        id = 2,
                        label = "Regar las plantas",
                    ),
                ),
            )
        }
    }
}
