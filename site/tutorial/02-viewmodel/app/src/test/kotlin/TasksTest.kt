@file:OptIn(com.keltam.kore.KoreInternalApi::class)

package tutorial

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.cancel
import tutorial.recorder.Observer
import tutorial.recorder.Timeline
import tutorial.recorder.recordEffects
import kotlin.test.Test
import kotlin.test.assertEquals

class TasksTest {
    @Test
    fun initialization() = runKoreTest {
        val vm = TasksViewModel(handle = SavedStateHandle())
        try {
            val observer = Observer(
                viewModel = "TasksViewModel",
                state = {
                    mapOf(
                        "ready" to vm.uiState.ready,
                        "tasks" to vm.uiState.tasks.map { mapOf("id" to it.id, "label" to it.label) },
                    )
                },
                effects = recordEffects(handler = vm),
                effectJson = { error(message = "This step has no effects") },
                actions = mapOf(pair = "Init" to "initialize"),
                intentName = { intent: TasksIntent ->
                    check(value = intent == TasksIntent.Init)
                    "Init"
                },
            )
            vm.bindKoreIntents {
                intent ->
                observer.dispatch(intent = intent) {
                    dispatchTasksViewModelIntent(
                        viewModel = vm,
                        intent = it,
                    )
                }
            }
            assertEquals(
                expected = TasksState(),
                actual = vm.uiState,
            )
            // The test dispatches the same intent the screen sends from OnInit.
            vm.execUiIntent(intent = TasksIntent.Init)
            awaitIdle(owner = vm)
            observer.capture(
                id = "init",
                origin = "initialization",
                callback = "OnInit",
            )
            assertEquals(
                expected = TasksState(
                    ready = true,
                    tasks = listOf(
                        Task(
                            id = 1,
                            label = "Buy bread",
                        ),
                        Task(
                            id = 2,
                            label = "Water the plants",
                        ),
                    ),
                ),
                actual = vm.uiState,
            )
            Timeline(step = "02-viewmodel").apply {
                scenario(
                    id = "initialization",
                    label = "Initialize the screen",
                    events = observer.events,
                )
                write()
            }
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
