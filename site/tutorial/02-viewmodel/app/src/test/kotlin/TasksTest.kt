@file:OptIn(com.gucodero.kore.KoreInternalApi::class)

package tutorial

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.gucodero.kore.test.awaitIdle
import com.gucodero.kore.test.collectUiEffects
import com.gucodero.kore.test.runKoreTest
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import tutorial.recorder.Observer
import tutorial.recorder.Timeline

class TasksTest {
    @Test
    fun initialization() = runKoreTest {
        val vm = TasksViewModel(SavedStateHandle())
        try {
            val observer = Observer(
                viewModel = "TasksViewModel",
                state = { mapOf(
                    "ready" to vm.uiState.ready,
                    "tasks" to vm.uiState.tasks.map { mapOf("id" to it.id, "label" to it.label) },
                ) },
                effects = collectUiEffects(vm),
                effectJson = { error("Este paso no tiene efectos") },
                actions = mapOf("Init" to "initialize"),
                intentName = { intent: TasksIntent -> check(intent == TasksIntent.Init); "Init" },
            )
            vm.bindKoreIntents { intent -> observer.dispatch(intent) { dispatchTasksViewModelIntent(vm, it) } }
            assertEquals(TasksState(), vm.uiState)
            // El test ejecuta el mismo intent que la pantalla envía desde OnInit.
            vm.execUiIntent(TasksIntent.Init)
            awaitIdle(vm)
            observer.capture("init", "initialization", "OnInit")
            assertEquals(TasksState(ready = true, tasks = listOf(Task(1, "Comprar pan"), Task(2, "Regar las plantas"))), vm.uiState)
            Timeline("02-viewmodel").apply {
                scenario("initialization", "Inicializar la pantalla", observer.events)
                write()
            }
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
