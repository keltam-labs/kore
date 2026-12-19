@file:OptIn(com.keltam.kore.KoreInternalApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tutorial.tasks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.handler.getUiSubstate
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import tutorial.recorder.Observer
import tutorial.recorder.Timeline
import tutorial.recorder.recordEffects
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
        Timeline(step = "06-substates").apply {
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
            assertEquals(
                expected = Notice(message = "Tarea agregada"),
                actual = vm.getUiSubstate<Notice>(),
            )
            observer.capture(
                id = "add",
                origin = "ui",
            )
            advanceTimeBy(delayTimeMillis = 3_000)
            runCurrent()
            assertNull(actual = vm.getUiSubstate<Notice>())
            observer.capture(
                id = "notice-expires",
                origin = "timer",
                callback = "enable(3.seconds)",
                related = "add",
            )

            val beforeEmptyAdd = vm.uiState
            vm.execUiIntent(intent = TasksIntent.Add)
            awaitIdle(owner = vm)
            assertEquals(
                expected = beforeEmptyAdd,
                actual = vm.uiState,
            )
            assertEquals(
                expected = listOf(element = TasksEffect.FocusDraft),
                actual = observer.effectsSeen(),
            )
            assertNull(actual = vm.getUiSubstate<Notice>())
            observer.capture(
                id = "empty-add",
                origin = "ui",
            )

            vm.execUiIntent(intent = TasksIntent.Edit(task = initial[0]))
            awaitIdle(owner = vm)
            assertEquals(
                expected = EditTask(task = initial[0]),
                actual = vm.getUiSubstate<EditTask>(),
            )
            observer.capture(
                id = "edit",
                origin = "ui",
            )
            vm.execUiIntent(intent = TasksIntent.Edit(task = initial[1]))
            awaitIdle(owner = vm)
            assertEquals(
                expected = EditTask(task = initial[1]),
                actual = vm.getUiSubstate<EditTask>(),
            )
            observer.capture(
                id = "replace-edit",
                origin = "ui",
            )
            vm.execUiIntent(
                intent = TasksIntent.Save(
                    id = 2,
                    title = "Regar el jardín",
                ),
            )
            awaitIdle(owner = vm)
            assertNull(actual = vm.getUiSubstate<EditTask>())
            assertEquals(
                expected = Task(
                    id = 2,
                    title = "Regar el jardín",
                ),
                actual = vm.uiState.tasks[1],
            )
            observer.capture(
                id = "save",
                origin = "ui",
            )

            vm.execUiIntent(intent = TasksIntent.AskDelete(task = initial[0]))
            awaitIdle(owner = vm)
            assertEquals(
                expected = ConfirmDelete(task = initial[0]),
                actual = vm.getUiSubstate<ConfirmDelete>(),
            )
            observer.capture(
                id = "ask-delete",
                origin = "ui",
            )
            vm.execUiIntent(intent = TasksIntent.Delete(id = 1))
            awaitIdle(owner = vm)
            assertNull(actual = vm.getUiSubstate<ConfirmDelete>())
            assertEquals(
                expected = listOf(2, 3),
                actual = vm.uiState.tasks.map { it.id },
            )
            observer.capture(
                id = "delete",
                origin = "ui",
            )
            timeline.scenario(
                id = "editing",
                label = "Agregar, editar y borrar tareas",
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
            substates = {
                buildMap {
                    vm.getUiSubstate<ConfirmDelete>()?.let {
                        put(
                            key = "ConfirmDelete",
                            value = it.task.json(),
                        )
                    }
                    vm.getUiSubstate<EditTask>()?.let {
                        put(
                            key = "EditTask",
                            value = it.task.json(),
                        )
                    }
                    vm.getUiSubstate<Notice>()?.let {
                        put(
                            key = "Notice",
                            value = mapOf(pair = "message" to it.message),
                        )
                    }
                }
            },
            actions = mapOf(
                "Init" to "initialize",
                "Draft" to "draft",
                "Add" to "add",
                "Edit" to "edit",
                "Save" to "save",
                "AskDelete" to "askDelete",
                "Delete" to "delete",
            ),
            intentName = { intent: TasksIntent ->
                when (intent) {
                    TasksIntent.Init -> "Init"
                    is TasksIntent.Draft -> "Draft"
                    TasksIntent.Add -> "Add"
                    is TasksIntent.Edit -> "Edit"
                    is TasksIntent.Save -> "Save"
                    is TasksIntent.AskDelete -> "AskDelete"
                    is TasksIntent.Delete -> "Delete"
                }
            },
            intentParameters = { intent ->
                when (intent) {
                    is TasksIntent.Draft -> mapOf(pair = "title" to intent.title)
                    is TasksIntent.Edit -> mapOf(pair = "task" to intent.task.json())
                    is TasksIntent.Save -> mapOf("id" to intent.id, "title" to intent.title)
                    is TasksIntent.AskDelete -> mapOf(pair = "task" to intent.task.json())
                    is TasksIntent.Delete -> mapOf(pair = "id" to intent.id)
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
