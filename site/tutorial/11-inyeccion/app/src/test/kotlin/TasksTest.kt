@file:OptIn(com.gucodero.kore.KoreInternalApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tutorial.tasks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.gucodero.kore.handler.getUiSubstate
import com.gucodero.kore.test.awaitCondition
import com.gucodero.kore.test.awaitIdle
import com.gucodero.kore.test.runKoreTest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import tutorial.recorder.Observer
import tutorial.recorder.Timeline
import tutorial.recorder.recordEffects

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

    @Test
    fun doubleAddCreatesOneTask() = runKoreTest {
        verifyDoubleAdd(failResponse = false)
    }

    @Test
    fun doubleAddDoesNotRetryAfterACommittedAddFailsToRespond() = runKoreTest {
        verifyDoubleAdd(failResponse = true)
    }

    private suspend fun TestScope.verifyDoubleAdd(failResponse: Boolean) {
        val response = CompletableDeferred<Unit>()
        var adds = 0
        val memory = MemoryTasks()
        val repository = object : TasksRepository by memory {
            override suspend fun add(title: String): List<Task> {
                adds++
                val tasks = memory.add(title)
                response.await()
                return tasks
            }
        }
        val vm = newViewModel(repository)
        vm.bindKoreIntents { dispatchTasksViewModelIntent(vm, it) }
        try {
            vm.execUiIntent(TasksIntent.Init)
            awaitIdle(vm)
            vm.execUiIntent(TasksIntent.Draft("Doblar la ropa"))
            repeat(2) { vm.execUiIntent(TasksIntent.Add) }
            runCurrent()
            assertEquals(1, adds)
            assertEquals(initial, vm.uiState.tasks)
            assertEquals(Notice("Espera a que termine la operación en curso"), vm.getUiSubstate<Notice>())

            if (failResponse) response.completeExceptionally(IllegalStateException("Se perdió la respuesta"))
            else response.complete(Unit)
            awaitIdle(vm)
            if (failResponse) {
                assertNotNull(vm.getUiSubstate<Failure>())
                assertEquals("Doblar la ropa", vm.uiState.draft)
                vm.execUiIntent(TasksIntent.Reload)
                awaitIdle(vm)
            } else {
                assertEquals("", vm.uiState.draft)
            }
            assertEquals(1, adds)
            assertEquals(initial + Task(3, "Doblar la ropa"), vm.uiState.tasks)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun reloadBurstKeepsOnePendingWithoutFlickerAndRejectsMutations() = runKoreTest {
        val responses = List(2) { CompletableDeferred<Unit>() }
        var loads = 0
        val memory = MemoryTasks()
        val repository = object : TasksRepository by memory {
            override suspend fun reload(): List<Task> {
                responses[loads++].await()
                return memory.reload()
            }
        }
        val vm = newViewModel(repository)
        vm.bindKoreIntents { dispatchTasksViewModelIntent(vm, it) }
        val loading = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.isLoadingFlow.collect { loading += it }
        }
        try {
            vm.execUiIntent(TasksIntent.Init)
            runCurrent()
            assertEquals(listOf(false, true), loading)
            assertEquals(1, loads)

            vm.execUiIntent(TasksIntent.Edit(initial[0]))
            vm.execUiIntent(TasksIntent.AskDelete(initial[1]))
            vm.execUiIntent(TasksIntent.Save(1, "Comprar leche"))
            runCurrent()
            assertEquals(Notice("Espera a que termine la operación en curso"), vm.getUiSubstate<Notice>())
            vm.execUiIntent(TasksIntent.Delete(2))
            repeat(20) { vm.execUiIntent(TasksIntent.Reload) }
            runCurrent()
            assertEquals(EditTask(initial[0]), vm.getUiSubstate<EditTask>())
            assertEquals(ConfirmDelete(initial[1]), vm.getUiSubstate<ConfirmDelete>())
            assertEquals(1, loads)

            responses[0].complete(Unit)
            runCurrent()
            assertEquals(2, loads)
            assertEquals(listOf(false, true), loading)

            responses[1].complete(Unit)
            awaitIdle(vm)
            assertEquals(2, loads)
            assertEquals(listOf(false, true, false), loading)
            assertEquals(initial, vm.uiState.tasks)
            assertEquals(EditTask(initial[0]), vm.getUiSubstate<EditTask>())
            assertEquals(ConfirmDelete(initial[1]), vm.getUiSubstate<ConfirmDelete>())

            vm.execUiIntent(TasksIntent.Save(1, "Comprar leche"))
            awaitIdle(vm)
            assertNull(vm.getUiSubstate<EditTask>())
            assertEquals(Task(1, "Comprar leche"), vm.uiState.tasks.first())
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun savingOneTaskKeepsTheOtherSheetOpen() = runKoreTest {
        val response = CompletableDeferred<Unit>()
        val memory = MemoryTasks()
        val repository = object : TasksRepository by memory {
            override suspend fun edit(id: Int, title: String): List<Task> {
                response.await()
                return memory.edit(id, title)
            }
        }
        val vm = newViewModel(repository)
        vm.bindKoreIntents { dispatchTasksViewModelIntent(vm, it) }
        try {
            vm.execUiIntent(TasksIntent.Init)
            awaitIdle(vm)
            vm.execUiIntent(TasksIntent.Edit(initial[0]))
            vm.execUiIntent(TasksIntent.Save(1, "Comprar leche"))
            runCurrent()
            assertTrue(vm.isLoading)

            vm.execUiIntent(TasksIntent.Edit(initial[1]))
            runCurrent()
            response.complete(Unit)
            awaitIdle(vm)
            assertEquals(EditTask(initial[1]), vm.getUiSubstate<EditTask>())
            assertEquals(Task(1, "Comprar leche"), vm.uiState.tasks.first())
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun staleSubstatesCloseById() = runKoreTest {
        val renamed = initial[1].copy(title = "Regar el jardín")
        var loads = 0
        val memory = MemoryTasks()
        val repository = object : TasksRepository by memory {
            override suspend fun reload(): List<Task> =
                if (++loads == 1) initial else listOf(renamed)
        }
        val vm = newViewModel(repository)
        vm.bindKoreIntents { dispatchTasksViewModelIntent(vm, it) }
        try {
            vm.execUiIntent(TasksIntent.Init)
            awaitIdle(vm)
            vm.execUiIntent(TasksIntent.Edit(initial[0]))
            vm.execUiIntent(TasksIntent.AskDelete(initial[0]))
            vm.execUiIntent(TasksIntent.Reload)
            awaitIdle(vm)

            vm.execUiIntent(TasksIntent.Save(1, "Comprar leche"))
            awaitIdle(vm)
            assertNull(vm.getUiSubstate<EditTask>())
            assertEquals(Notice("La tarea ya no existe"), vm.getUiSubstate<Notice>())

            vm.execUiIntent(TasksIntent.Delete(1))
            awaitIdle(vm)
            assertNull(vm.getUiSubstate<ConfirmDelete>())
            assertEquals(Notice("La tarea ya no existe"), vm.getUiSubstate<Notice>())

            vm.execUiIntent(TasksIntent.Edit(initial[1]))
            vm.execUiIntent(TasksIntent.Save(2, renamed.title))
            awaitIdle(vm)
            assertNull(vm.getUiSubstate<EditTask>())
            assertEquals(listOf(renamed), vm.uiState.tasks)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun addAfterCancelledResponseShowsTheCompleteList() = runKoreTest {
        val failedResponse = CompletableDeferred<List<Task>>()
        failedResponse.cancel(CancellationException("Respuesta cancelada"))
        val uncached = TasksRepositoryImpl(TasksRemoteDS(MemoryTaskServer()), TasksLocalDS(TaskStore()))
        val repository = object : TasksRepository by uncached {
            override suspend fun reload(): List<Task> = failedResponse.await()
        }
        val vm = newViewModel(repository)
        vm.bindKoreIntents { dispatchTasksViewModelIntent(vm, it) }
        try {
            vm.execUiIntent(TasksIntent.Init)
            awaitIdle(vm)
            assertNotNull(vm.getUiSubstate<Failure>())
            assertFalse(vm.isLoading)
            assertEquals(emptyList(), vm.uiState.tasks)

            vm.execUiIntent(TasksIntent.Draft("Doblar la ropa"))
            vm.execUiIntent(TasksIntent.Add)
            awaitIdle(vm)
            assertEquals(initial + Task(3, "Doblar la ropa"), vm.uiState.tasks)
            assertNull(vm.getUiSubstate<Failure>())
        } finally {
            vm.viewModelScope.cancel()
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
            observer.capture("notice-pending", "timer", related = "notice-expires")
            advanceTimeBy(1)
            runCurrent()
            assertNull(vm.getUiSubstate<Notice>())
            observer.capture("notice-expires", "timer", "enable(3.seconds)", related = "add")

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
            observer.capture("loading", "initialization", "OnInit", related = "error")

            response.complete(Unit)
            awaitIdle(vm)
            assertFalse(vm.isLoading)
            assertNotNull(vm.getUiSubstate<Failure>())
            observer.capture("error", "ui", related = "loading")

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
        val sender = Observer(
            viewModel = "RefreshViewModel",
            state = { mapOf("requests" to sync.uiState.requests) },
            effects = recordEffects(sync),
            effectJson = { error("La sincronización no emite efectos") },
            actions = mapOf("Request" to "refresh"),
            intentName = { intent: RefreshIntent -> when (intent) { RefreshIntent.Request -> "Request" } },
        )
        sync.bindKoreIntents { intent -> sender.dispatch(intent) { dispatchRefreshViewModelIntent(sync, it) } }

        try {
            vm.execUiIntent(TasksIntent.Init)
            awaitIdle(vm)
            receiver.capture("signal-init", "initialization", "OnInit")

            sync.execUiIntent(RefreshIntent.Request)
            awaitIdle(sync)
            assertEquals(1, sync.uiState.requests)
            sender.capture("send-refresh", "ui", "AppSignal.send", related = "receive-refresh")
            awaitCondition { receiver.lastIntent == "ReloadFromSignal" }
            awaitIdle(vm)
            assertEquals(refreshed, vm.uiState.tasks)
            receiver.capture("receive-refresh", "signal", "onSignal", related = "send-refresh")
            timeline.scenario("signal", "Recargar desde otra pantalla", receiver.events.take(1) + sender.events + receiver.events.last())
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
            state = { mapOf("draft" to vm.uiState.draft, "loading" to vm.isLoading, "tasks" to vm.uiState.tasks.map(Task::json)) },
            effects = recordEffects(vm),
            effectJson = { effect -> when (effect) { TasksEffect.FocusDraft -> mapOf("type" to "FocusDraft") } },
            substates = {
                buildMap {
                    vm.getUiSubstate<ConfirmDelete>()?.let { put("ConfirmDelete", it.task.json()) }
                    vm.getUiSubstate<EditTask>()?.let { put("EditTask", it.task.json()) }
                    vm.getUiSubstate<Notice>()?.let { put("Notice", mapOf("message" to it.message)) }
                    vm.getUiSubstate<Failure>()?.let { put("Failure", mapOf("message" to it.message)) }
                }
            },
            actions = mapOf(
                "Init" to "reload", "Reload" to "reload", "ReloadFromSignal" to "reloadFromSignal", "Draft" to "draft", "Add" to "add",
                "Edit" to "edit", "Save" to "save", "AskDelete" to "askDelete", "Delete" to "delete",
            ),
            intentName = { intent: TasksIntent ->
                when (intent) {
                    TasksIntent.Init -> "Init"
                    TasksIntent.Reload -> "Reload"
                    TasksIntent.ReloadFromSignal -> "ReloadFromSignal"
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
                    is TasksIntent.Draft -> mapOf("title" to intent.title)
                    is TasksIntent.Edit -> mapOf("task" to intent.task.json())
                    is TasksIntent.Save -> mapOf("id" to intent.id, "title" to intent.title)
                    is TasksIntent.AskDelete -> mapOf("task" to intent.task.json())
                    is TasksIntent.Delete -> mapOf("id" to intent.id)
                    TasksIntent.Init, TasksIntent.Reload, TasksIntent.ReloadFromSignal, TasksIntent.Add -> emptyMap()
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

    override suspend fun add(title: String): List<Task> {
        tasks = tasks + Task(nextId++, title)
        return tasks
    }

    override suspend fun edit(id: Int, title: String): List<Task> {
        tasks = tasks.map { if (it.id == id) it.copy(title = title) else it }
        return tasks
    }

    override suspend fun delete(id: Int): List<Task> {
        tasks = tasks.filterNot { it.id == id }
        return tasks
    }
}
