package tutorial.tasks

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState

data class Task(
    val id: Int,
    val title: String,
)

data class TasksState(
    val ready: Boolean = false,
    val tasks: List<Task> = emptyList(),
    val draft: String = "",
) : UiState

sealed interface TasksIntent : UiIntent {
    data object Init : TasksIntent

    data class Draft(
        val title: String,
    ) : TasksIntent

    data object Add : TasksIntent
}

sealed interface TasksEffect : UiEffect {
    data object FocusDraft : TasksEffect
}

@KoreModel
class TasksViewModel(
    handle: SavedStateHandle,
) : KoreViewModel<TasksState, TasksIntent, TasksEffect>(
    savedStateHandle = handle,
    defaultUiState = { TasksState() },
) {
    private var nextId = 3

    @Action(TasksIntent.Init::class)
    fun initialize() {
        setUiState {
            copy(
                ready = true,
                tasks = listOf(
                    Task(
                        id = 1,
                        title = "Comprar pan",
                    ),
                    Task(
                        id = 2,
                        title = "Regar las plantas",
                    ),
                ),
            )
        }
    }

    @Action(TasksIntent.Draft::class)
    fun draft(intent: TasksIntent.Draft) {
        setUiState { copy(draft = intent.title) }
    }

    @Action(TasksIntent.Add::class)
    fun add() {
        val title = uiState.draft.trim()
        if (title.isNotEmpty()) {
            val task = Task(
                id = nextId++,
                title = title,
            )
            setUiState {
                copy(
                    tasks = tasks + task,
                    draft = "",
                )
            }
            TasksEffect.FocusDraft.send()
        }
    }
}
