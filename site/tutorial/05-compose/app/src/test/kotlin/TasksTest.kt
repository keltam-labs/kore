@file:OptIn(com.keltam.kore.KoreInternalApi::class)

package tutorial.tasks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import tutorial.recorder.Observer
import tutorial.recorder.Timeline
import tutorial.recorder.recordEffects
import kotlin.test.Test
import kotlin.test.assertEquals

private val initial = listOf(
    Task(
        id = 1,
        title = "Comprar pan",
    ),
    Task(
        id = 2,
        title = "Regar las plantas",
    ),
)

class TasksTest {
    @Test
    fun recordScenarios() = runKoreTest {
        Timeline(step = "05-compose").apply {
            editing(timeline = this)
            write()
        }
    }

    private suspend fun TestScope.editing(timeline: Timeline) {
        val vm = TasksViewModel(handle = SavedStateHandle())
        val observer = observe(vm = vm)
        try {
            vm.execUiIntent(intent = TasksIntent.Init)
            awaitIdle(owner = vm)
            observer.capture(
                id = "local-init",
                origin = "initialization",
                callback = "OnInit",
            )
            vm.execUiIntent(intent = TasksIntent.Draft(title = "Ordenar el escritorio"))
            awaitIdle(owner = vm)
            assertEquals(
                expected = "Ordenar el escritorio",
                actual = vm.uiState.draft,
            )
            assertEquals(
                expected = initial,
                actual = vm.uiState.tasks,
            )
            assertEquals(
                expected = emptyList(),
                actual = observer.effectsSeen(),
            )
            observer.capture(
                id = "draft",
                origin = "ui",
            )
            vm.execUiIntent(intent = TasksIntent.Add)
            awaitIdle(owner = vm)
            assertEquals(
                expected = Task(
                    id = 3,
                    title = "Ordenar el escritorio",
                ),
                actual = vm.uiState.tasks.last(),
            )
            assertEquals(
                expected = "",
                actual = vm.uiState.draft,
            )
            assertEquals(
                expected = listOf(element = TasksEffect.FocusDraft),
                actual = observer.effectsSeen(),
            )
            observer.capture(
                id = "add",
                origin = "ui",
            )

            vm.execUiIntent(intent = TasksIntent.Add)
            awaitIdle(owner = vm)
            assertEquals(
                expected = initial + Task(
                    id = 3,
                    title = "Ordenar el escritorio",
                ),
                actual = vm.uiState.tasks,
            )
            assertEquals(
                expected = listOf(element = TasksEffect.FocusDraft),
                actual = observer.effectsSeen(),
            )
            observer.capture(
                id = "empty-add",
                origin = "ui",
            )

            vm.execUiIntent(intent = TasksIntent.Draft(title = "Tender la ropa"))
            awaitIdle(owner = vm)
            observer.capture(
                id = "second-draft",
                origin = "ui",
            )
            vm.execUiIntent(intent = TasksIntent.Add)
            awaitIdle(owner = vm)
            assertEquals(
                expected =
                    initial + Task(
                        id = 3,
                        title = "Ordenar el escritorio",
                    ) + Task(
                        id = 4,
                        title = "Tender la ropa",
                    ),
                actual = vm.uiState.tasks,
            )
            assertEquals(
                expected = List(size = 2) { TasksEffect.FocusDraft },
                actual = observer.effectsSeen(),
            )
            observer.capture(
                id = "second-add",
                origin = "ui",
            )
            timeline.scenario(
                id = "editing",
                label = "Escribir y agregar una tarea",
                events = observer.events,
            )
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    private fun TestScope.observe(vm: TasksViewModel): Observer<TasksIntent, TasksEffect> {
        val observer = Observer(
            viewModel = "TasksViewModel",
            state = {
                mapOf(
                    "draft" to vm.uiState.draft,
                    "ready" to vm.uiState.ready,
                    "tasks" to vm.uiState.tasks.map(transform = Task::json),
                )
            },
            effects = recordEffects(handler = vm),
            effectJson = { effect ->
                when (effect) {
                    TasksEffect.FocusDraft -> mapOf(pair = "type" to "FocusDraft")
                }
            },
            actions = mapOf(
                "Init" to "initialize",
                "Draft" to "draft",
                "Add" to "add",
            ),
            intentName = { intent: TasksIntent ->
                when (intent) {
                    TasksIntent.Init -> "Init"
                    is TasksIntent.Draft -> "Draft"
                    TasksIntent.Add -> "Add"
                }
            },
            intentParameters = { intent ->
                when (intent) {
                    is TasksIntent.Draft -> mapOf(pair = "title" to intent.title)
                    TasksIntent.Init, TasksIntent.Add -> emptyMap()
                }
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
        return observer
    }
}

private fun Task.json() = mapOf("id" to id, "title" to title)
