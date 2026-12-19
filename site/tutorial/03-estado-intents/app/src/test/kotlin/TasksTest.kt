@file:OptIn(com.keltam.kore.KoreInternalApi::class)

package tutorial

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

private val initial = listOf(Task(1, "Comprar pan"), Task(2, "Regar las plantas"))

class TasksTest {
    @Test
    fun recordScenarios() = runKoreTest {
        Timeline("03-estado-intents").apply {
            editing(this)
            write()
        }
    }

    private suspend fun TestScope.editing(timeline: Timeline) {
        val vm = TasksViewModel(SavedStateHandle())
        val observer = observe(vm)
        try {
            vm.execUiIntent(TasksIntent.Init)
            awaitIdle(vm)
            observer.capture("local-init", "initialization", "OnInit")
            vm.execUiIntent(TasksIntent.Draft("Ordenar el escritorio"))
            awaitIdle(vm)
            assertEquals("Ordenar el escritorio", vm.uiState.draft)
            assertEquals(initial, vm.uiState.tasks)
            observer.capture("draft", "ui")
            vm.execUiIntent(TasksIntent.Add)
            awaitIdle(vm)
            assertEquals(Task(3, "Ordenar el escritorio"), vm.uiState.tasks.last())
            assertEquals("", vm.uiState.draft)
            observer.capture("add", "ui")
            timeline.scenario("editing", "Escribir y agregar una tarea", observer.events)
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
                    "tasks" to vm.uiState.tasks.map(Task::json),
                )
            },
            effects = recordEffects(vm),
            effectJson = { error("Este paso no emite efectos") },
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
                    is TasksIntent.Draft -> mapOf("title" to intent.title)
                    TasksIntent.Init, TasksIntent.Add -> emptyMap()
                }
            },
        )
        vm.bindKoreIntents { intent -> observer.dispatch(intent) { dispatchTasksViewModelIntent(vm, it) } }
        return observer
    }
}

private fun Task.json() = mapOf("id" to id, "title" to title)
