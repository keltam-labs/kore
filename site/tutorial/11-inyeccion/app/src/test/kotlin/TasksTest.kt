@file:OptIn(com.keltam.kore.KoreInternalApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tutorial.tasks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.handler.getUiSubstate
import com.keltam.kore.test.awaitCondition
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.collectNavigation
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import tutorial.recorder.Observer
import tutorial.recorder.Timeline
import tutorial.recorder.recordEffects
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val initial = listOf(Task(1, "Comprar pan"), Task(2, "Regar las plantas"))

class TasksTest {
    @Test
    fun recordScenarios() = runKoreTest {
        Timeline("11-inyeccion").apply {
            editing(this)
            reload(this)
            signal(this)
            write()
        }
    }

    private suspend fun TestScope.editing(timeline: Timeline) {
        val vm = newViewModel(MemoryTasks())
        val observer = observe(vm)
        try {
            vm.execUiIntent(TasksIntent.Init)
            awaitIdle(vm)
            observer.capture("local-init", "initialization", "OnInit")
            vm.execUiIntent(TasksIntent.Draft("Ordenar el escritorio"))
            awaitIdle(vm)
            assertEquals("Ordenar el escritorio", vm.uiState.draft)
            assertEquals(initial, vm.uiState.tasks)
            assertEquals(emptyList(), observer.effectsSeen())
            observer.capture("draft", "ui")
            vm.execUiIntent(TasksIntent.Add)
            awaitIdle(vm)
            assertEquals(Task(3, "Ordenar el escritorio"), vm.uiState.tasks.last())
            assertEquals("", vm.uiState.draft)
            assertEquals(listOf(TasksEffect.FocusDraft), observer.effectsSeen())
            assertEquals(Notice("Tarea agregada"), vm.getUiSubstate<Notice>())
            observer.capture("add", "ui")
            advanceTimeBy(2_999)
            assertEquals(Notice("Tarea agregada"), vm.getUiSubstate<Notice>())
            observer.capture(
                "notice-pending",
                "timer",
                related = "notice-expires",
            )
            advanceTimeBy(1)
            runCurrent()
            assertNull(vm.getUiSubstate<Notice>())
            observer.capture(
                "notice-expires",
                "timer",
                "enable(3.seconds)",
                related = "add",
            )

            val beforeEmptyAdd = vm.uiState
            vm.execUiIntent(TasksIntent.Add)
            awaitIdle(vm)
            assertEquals(beforeEmptyAdd, vm.uiState)
            assertEquals(listOf(TasksEffect.FocusDraft), observer.effectsSeen())
            assertNull(vm.getUiSubstate<Notice>())
            observer.capture("empty-add", "ui")

            vm.execUiIntent(TasksIntent.Edit(initial[0]))
            awaitIdle(vm)
            assertEquals(EditTask(initial[0]), vm.getUiSubstate<EditTask>())
            observer.capture("edit", "ui")
            vm.execUiIntent(TasksIntent.Edit(initial[1]))
            awaitIdle(vm)
            assertEquals(EditTask(initial[1]), vm.getUiSubstate<EditTask>())
            observer.capture("replace-edit", "ui")
            vm.execUiIntent(TasksIntent.Save(2, "Regar el jardín"))
            awaitIdle(vm)
            assertNull(vm.getUiSubstate<EditTask>())
            assertEquals(Task(2, "Regar el jardín"), vm.uiState.tasks[1])
            observer.capture("save", "ui")

            vm.execUiIntent(TasksIntent.AskDelete(initial[0]))
            awaitIdle(vm)
            assertEquals(ConfirmDelete(initial[0]), vm.getUiSubstate<ConfirmDelete>())
            observer.capture("ask-delete", "ui")
            vm.execUiIntent(TasksIntent.Delete(1))
            awaitIdle(vm)
            assertNull(vm.getUiSubstate<ConfirmDelete>())
            assertEquals(listOf(2, 3), vm.uiState.tasks.map { it.id })
            observer.capture("delete", "ui")
            timeline.scenario("editing", "Agregar, editar y borrar tareas", observer.events)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    private suspend fun TestScope.reload(timeline: Timeline) {
        val response = CompletableDeferred<Unit>()
        var attempts = 0
        val vm = newViewModel(object : TasksRepository by MemoryTasks() {
            override suspend fun reload(): List<Task> {
                if (++attempts == 1) {
                    response.await()
                    error("Fallo simulado de carga")
                }
                return initial
            }
        })
        val observer = observe(vm)
        try {
            vm.execUiIntent(TasksIntent.Init)
            runCurrent()
            assertTrue(vm.isLoading)
            assertEquals(emptyList(), vm.uiState.tasks)
            observer.capture(
                "loading",
                "initialization",
                "OnInit",
                related = "error",
            )

            response.complete(Unit)
            awaitIdle(vm)
            assertFalse(vm.isLoading)
            assertNotNull(vm.getUiSubstate<Failure>())
            observer.capture(
                "error",
                "ui",
                related = "loading",
            )

            vm.execUiIntent(TasksIntent.Reload)
            awaitIdle(vm)
            assertEquals(2, attempts)
            assertFalse(vm.isLoading)
            assertNull(vm.getUiSubstate<Failure>())
            assertEquals(initial, vm.uiState.tasks)
            observer.capture("retry", "ui")
            timeline.scenario("reload", "Carga, error y reintento", observer.events)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    private suspend fun TestScope.signal(timeline: Timeline) {
        val refreshed = initial + Task(3, "Doblar la ropa")
        var loads = 0
        val vm = newViewModel(object : TasksRepository by MemoryTasks() {
            override suspend fun reload(): List<Task> = if (++loads == 1) initial else refreshed
        })
        val sync = RefreshViewModel(SavedStateHandle())
        val receiver = observe(vm)
        val tasksNavigation = collectNavigation(vm)
        val refreshNavigation = collectNavigation(sync)
        val sender = Observer(
            viewModel = "RefreshViewModel",
            state = { emptyMap() },
            effects = recordEffects(sync),
            effectJson = { error("La sincronización no emite efectos") },
            actions = mapOf("Request" to "refresh", "Back" to "back"),
            intentName = { intent: RefreshIntent ->
                when (intent) {
                    RefreshIntent.Request -> "Request"
                    RefreshIntent.Back -> "Back"
                }
            },
        )
        sync.bindKoreIntents { intent -> sender.dispatch(intent) { dispatchRefreshViewModelIntent(sync, it) } }

        try {
            vm.execUiIntent(TasksIntent.Init)
            awaitIdle(vm)
            receiver.capture("signal-init", "initialization", "OnInit")

            vm.execUiIntent(TasksIntent.OpenRefresh)
            awaitIdle(vm)
            tasksNavigation.assertNavigated(RefreshRoute)
            receiver.capture("open-refresh", "ui")
            val openRefresh = receiver.events.last()

            sync.execUiIntent(RefreshIntent.Request)
            awaitIdle(sync)
            sender.capture(
                "send-refresh",
                "ui",
                "AppSignal.send",
                related = "receive-refresh",
            )
            awaitCondition { receiver.lastIntent == "ReloadFromSignal" }
            awaitIdle(vm)
            assertEquals(refreshed, vm.uiState.tasks)
            receiver.capture(
                "receive-refresh",
                "signal",
                "onSignal",
                related = "send-refresh",
            )
            sync.execUiIntent(RefreshIntent.Back)
            awaitIdle(sync)
            refreshNavigation.assertBack()
            sender.capture("back-to-tasks", "ui")
            timeline.scenario(
                "signal",
                "Recargar desde otra pantalla",
                receiver.events.take(1) +
                    listOf(openRefresh, sender.events.first(), receiver.events.last(), sender.events.last()),
            )
        } finally {
            vm.viewModelScope.cancel()
            sync.viewModelScope.cancel()
        }
    }

    private fun newViewModel(repository: TasksRepository) =
        TasksViewModel(SavedStateHandle(), repository, SaveTaskUC(repository, TitlePolicy()))

    private fun TestScope.observe(vm: TasksViewModel): Observer<TasksIntent, TasksEffect> {
        val observer = Observer(
            viewModel = "TasksViewModel",
            state = {
                mapOf(
                    "draft" to vm.uiState.draft,
                    "loading" to vm.isLoading,
                    "tasks" to vm.uiState.tasks.map(Task::json),
                )
            },
            effects = recordEffects(vm),
            effectJson = { effect ->
                when (effect) {
                    TasksEffect.FocusDraft -> mapOf("type" to "FocusDraft")
                }
            },
            substates = {
                buildMap {
                    vm.getUiSubstate<ConfirmDelete>()?.let { put("ConfirmDelete", it.task.json()) }
                    vm.getUiSubstate<EditTask>()?.let { put("EditTask", it.task.json()) }
                    vm.getUiSubstate<Notice>()?.let { put("Notice", mapOf("message" to it.message)) }
                    vm.getUiSubstate<Failure>()?.let { put("Failure", mapOf("message" to it.message)) }
                }
            },
            actions = mapOf(
                "Init" to "reload",
                "Reload" to "reload",
                "ReloadFromSignal" to "reloadFromSignal",
                "Draft" to "draft",
                "Add" to "add",
                "OpenRefresh" to "openRefresh",
                "Edit" to "edit",
                "Save" to "save",
                "AskDelete" to "askDelete",
                "Delete" to "delete",
            ),
            intentName = { intent: TasksIntent ->
                when (intent) {
                    TasksIntent.Init -> "Init"
                    TasksIntent.Reload -> "Reload"
                    TasksIntent.ReloadFromSignal -> "ReloadFromSignal"
                    is TasksIntent.Draft -> "Draft"
                    TasksIntent.Add -> "Add"
                    TasksIntent.OpenRefresh -> "OpenRefresh"
                    is TasksIntent.Edit -> "Edit"
                    is TasksIntent.Save -> "Save"
                    is TasksIntent.AskDelete -> "AskDelete"
                    is TasksIntent.Delete -> "Delete"
                }
            },
            intentParameters = { intent ->
                when (intent) {
                    is TasksIntent.Draft -> mapOf("title" to intent.title)
                    is TasksIntent.Edit -> mapOf("task" to intent.task.json())
                    is TasksIntent.Save -> mapOf("id" to intent.id, "title" to intent.title)
                    is TasksIntent.AskDelete -> mapOf("task" to intent.task.json())
                    is TasksIntent.Delete -> mapOf("id" to intent.id)
                    TasksIntent.Init,
                    TasksIntent.Reload,
                    TasksIntent.ReloadFromSignal,
                    TasksIntent.Add,
                    TasksIntent.OpenRefresh,
                    -> emptyMap()
                }
            },
        )
        vm.bindKoreIntents { intent -> observer.dispatch(intent) { dispatchTasksViewModelIntent(vm, it) } }
        return observer
    }
}

private fun Task.json() = mapOf("id" to id, "title" to title)

internal class MemoryTasks : TasksRepository {
    private var tasks = initial
    private var nextId = 3

    override suspend fun reload() = tasks

    override suspend fun add(title: String): Task {
        val task = Task(nextId++, title)
        tasks = tasks + task
        return task
    }

    override suspend fun edit(
        id: Int,
        title: String,
    ): Task {
        val task = Task(id, title)
        tasks = tasks.map { if (it.id == id) task else it }
        return task
    }

    override suspend fun delete(id: Int) {
        tasks = tasks.filterNot { it.id == id }
    }
}
