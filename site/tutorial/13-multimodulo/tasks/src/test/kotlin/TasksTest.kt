@file:OptIn(com.gucodero.kore.KoreInternalApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tutorial.tasks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.gucodero.kore.handler.getUiSubstate
import com.gucodero.kore.test.awaitCondition
import com.gucodero.kore.test.awaitIdle
import com.gucodero.kore.test.runKoreTest
import io.ktor.http.HttpStatusCode
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import tutorial.network.TaskServer
import tutorial.network.taskClient
import tutorial.network.taskKtorfit
import tutorial.recorder.Observer
import tutorial.recorder.Timeline
import tutorial.recorder.recordEffects

private val initial = listOf(Task(1, "Comprar pan"), Task(2, "Regar las plantas"))

class TasksTest {
    @Test
    fun recordScenarios() = runKoreTest {
        Timeline("13-multimodulo").apply {
            http(this)
            editing(this)
            write()
        }
    }

    @Test
    fun titlesRoundTripThroughJson() = runTest {
        val engine = TaskServer().engine()
        val client = taskClient(engine)
        try {
            val repository = TasksRepositoryImpl(TasksRemoteDS(taskKtorfit(client).createTasksApi()), TasksLocalDS(TaskStore()))
            val save = SaveTaskUC(repository, TitlePolicy())
            repository.reload()
            val added = Task(3, "a\rb")
            val edited = added.copy(title = "a\nb")
            assertEquals(initial + added, save(added.title)?.tasks)
            assertEquals(initial + added, repository.reload())
            assertEquals(initial + edited, save(edited.title, edited.id)?.tasks)
            assertEquals(initial + edited, repository.reload())
        } finally {
            client.close()
            engine.close()
        }
    }

    @Test
    fun networkErrorShowsRetryAndReloadRecovers() = runKoreTest {
        val fail = AtomicBoolean(true)
        val engine = TaskServer().engine {
            if (fail.get()) throw IOException("Sin conexión")
            HttpStatusCode.OK
        }
        val client = taskClient(engine)
        val repository = TasksRepositoryImpl(TasksRemoteDS(taskKtorfit(client).createTasksApi()), TasksLocalDS(TaskStore()))
        val vm = TasksViewModel(SavedStateHandle(), repository, SaveTaskUC(repository, TitlePolicy()))
        vm.bindKoreIntents { dispatchTasksViewModelIntent(vm, it) }
        try {
            vm.execUiIntent(TasksIntent.Init)
            awaitIdle(vm)
            assertNotNull(vm.getUiSubstate<Failure>())
            assertFalse(vm.isLoading)

            fail.set(false)
            vm.execUiIntent(TasksIntent.Reload)
            awaitIdle(vm)
            assertNull(vm.getUiSubstate<Failure>())
            assertEquals(initial, vm.uiState.tasks)
        } finally {
            vm.viewModelScope.cancel()
            client.close()
            engine.close()
        }
    }

    @Test
    fun addingAfterNetworkErrorLoadsTheMissingCache() = runKoreTest {
        val fail = AtomicBoolean(true)
        val engine = TaskServer().engine {
            if (fail.get()) throw IOException("Sin conexión")
            HttpStatusCode.OK
        }
        val client = taskClient(engine)
        val repository = TasksRepositoryImpl(TasksRemoteDS(taskKtorfit(client).createTasksApi()), TasksLocalDS(TaskStore()))
        val vm = TasksViewModel(SavedStateHandle(), repository, SaveTaskUC(repository, TitlePolicy()))
        vm.bindKoreIntents { dispatchTasksViewModelIntent(vm, it) }
        try {
            vm.execUiIntent(TasksIntent.Init)
            awaitIdle(vm)
            assertNotNull(vm.getUiSubstate<Failure>())
            assertFalse(vm.isLoading)

            fail.set(false)
            vm.execUiIntent(TasksIntent.Draft("Doblar la ropa"))
            vm.execUiIntent(TasksIntent.Add)
            awaitIdle(vm)
            assertNull(vm.getUiSubstate<Failure>())
            assertEquals(initial + Task(3, "Doblar la ropa"), vm.uiState.tasks)
        } finally {
            vm.viewModelScope.cancel()
            client.close()
            engine.close()
        }
    }

    @Test
    fun refreshSignalBurstKeepsOnePendingRequest() = runKoreTest {
        val response = CompletableDeferred<List<Task>>()
        var requests = 0
        val repository = object : TasksRepository by MemoryTasks() {
            override suspend fun reload(): List<Task> =
                if (++requests == 1) response.await() else initial
        }
        val vm = TasksViewModel(SavedStateHandle(), repository, SaveTaskUC(repository, TitlePolicy()))
        val sync = RefreshViewModel(SavedStateHandle())
        val observer = observe(vm)
        sync.bindKoreIntents { dispatchRefreshViewModelIntent(sync, it) }
        try {
            vm.execUiIntent(TasksIntent.Init)
            runCurrent()
            assertTrue(vm.isLoading)

            repeat(20) { sync.execUiIntent(RefreshIntent.Request) }
            awaitIdle(sync)
            awaitCondition { observer.lastIntent == "Reload" }
            assertEquals(20, sync.uiState.requests)
            runCurrent()
            assertEquals(1, requests)

            response.complete(emptyList())
            awaitIdle(vm)
            assertEquals(2, requests)
            assertEquals(initial, vm.uiState.tasks)
        } finally {
            vm.viewModelScope.cancel()
            sync.viewModelScope.cancel()
        }
    }

    @Test
    fun twoQueuedAddsCreateOneTask() = runKoreTest {
        val response = CompletableDeferred<Unit>()
        var saves = 0
        val memory = MemoryTasks()
        val repository = object : TasksRepository by memory {
            override suspend fun add(title: String): List<Task> {
                if (++saves == 1) response.await()
                return memory.add(title)
            }
        }
        val vm = TasksViewModel(SavedStateHandle(), repository, SaveTaskUC(repository, TitlePolicy()))
        vm.bindKoreIntents { dispatchTasksViewModelIntent(vm, it) }
        try {
            vm.execUiIntent(TasksIntent.Init)
            awaitIdle(vm)
            vm.execUiIntent(TasksIntent.Draft("Doblar la ropa"))
            vm.execUiIntent(TasksIntent.Add)
            runCurrent()
            assertEquals(1, saves)

            vm.execUiIntent(TasksIntent.Add)
            runCurrent()
            assertEquals(initial, vm.uiState.tasks)

            response.complete(Unit)
            awaitIdle(vm)
            assertEquals(1, saves)
            assertEquals(initial + Task(3, "Doblar la ropa"), vm.uiState.tasks)
            assertEquals("", vm.uiState.draft)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun reloadBurstKeepsOnePendingAndDoesNotDropSave() = runKoreTest {
        val response = CompletableDeferred<Unit>()
        var loads = 0
        val memory = MemoryTasks()
        val repository = object : TasksRepository by memory {
            override suspend fun reload(): List<Task> {
                if (++loads == 1) response.await()
                return memory.reload()
            }
        }
        val vm = TasksViewModel(SavedStateHandle(), repository, SaveTaskUC(repository, TitlePolicy()))
        vm.bindKoreIntents { dispatchTasksViewModelIntent(vm, it) }
        try {
            vm.execUiIntent(TasksIntent.Init)
            runCurrent()
            assertTrue(vm.isLoading)
            assertEquals(1, loads)

            vm.execUiIntent(TasksIntent.Edit(initial[0]))
            vm.execUiIntent(TasksIntent.Save(1, "Comprar leche"))
            repeat(20) { vm.execUiIntent(TasksIntent.Reload) }
            runCurrent()
            assertEquals(EditTask(initial[0]), vm.getUiSubstate<EditTask>())
            assertEquals(1, loads)

            response.complete(Unit)
            runCurrent()
            awaitIdle(vm)
            assertEquals(2, loads)
            assertNull(vm.getUiSubstate<EditTask>())
            assertEquals(Task(1, "Comprar leche"), vm.uiState.tasks.first())
            assertEquals(Notice("Tarea editada"), vm.getUiSubstate<Notice>())
            assertFalse(vm.isLoading)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun addAfterCancelledResponseShowsTheCompleteList() = runKoreTest {
        val failedResponse = CompletableDeferred<List<Task>>()
        failedResponse.cancel(CancellationException("Respuesta cancelada"))
        val memory = MemoryTasks()
        val repository = object : TasksRepository by memory {
            override suspend fun reload(): List<Task> = failedResponse.await()
        }
        val vm = TasksViewModel(SavedStateHandle(), repository, SaveTaskUC(repository, TitlePolicy()))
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

    private suspend fun TestScope.http(timeline: Timeline) {
        val response = CompletableDeferred<HttpStatusCode>()
        var requests = 0
        val engine = TaskServer().engine {
            if (++requests == 1) response.await() else HttpStatusCode.OK
        }
        val client = taskClient(engine)
        val api = taskKtorfit(client).createTasksApi()
        val repository = TasksRepositoryImpl(TasksRemoteDS(api), TasksLocalDS(TaskStore()))
        val vm = TasksViewModel(SavedStateHandle(), repository, SaveTaskUC(repository, TitlePolicy()))
        val sync = RefreshViewModel(SavedStateHandle())
        val observer = observe(vm)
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
            runCurrent()
            assertTrue(vm.isLoading)
            observer.capture("http-loading", "initialization", "OnInit", related = "http-error")

            response.complete(HttpStatusCode.ServiceUnavailable)
            awaitIdle(vm)
            assertFalse(vm.isLoading)
            assertNotNull(vm.getUiSubstate<Failure>())
            observer.capture("http-error", "http", "MockEngine", related = "http-loading")
            vm.execUiIntent(TasksIntent.Reload)
            awaitIdle(vm)
            assertEquals(initial, vm.uiState.tasks)
            assertNull(vm.getUiSubstate<Failure>())
            observer.capture("http-retry", "ui")

            sync.execUiIntent(RefreshIntent.Request)
            awaitIdle(sync)
            assertEquals(1, sync.uiState.requests)
            sender.capture("send-refresh", "ui", related = "receive-refresh")
            awaitCondition { observer.lastIntent == "Reload" }
            awaitIdle(vm)
            observer.capture("receive-refresh", "signal", "onSignal", related = "send-refresh")
            assertEquals(initial, vm.uiState.tasks)
            timeline.scenario("http", "Carga, error y reintento", observer.events.take(3))
            timeline.scenario("signal", "Recargar desde otra pantalla", sender.events + observer.events.last())

            val added = Task(3, "Ordenar el escritorio")
            val edited = added.copy(title = "Ordenar la mesa")
            assertEquals(initial + added, repository.add(added.title))
            assertEquals(initial + edited, repository.edit(added.id, edited.title))
            assertEquals(initial + edited, repository.reload())
            assertEquals(initial, repository.delete(added.id))
            assertEquals(initial, repository.reload())
        } finally {
            vm.viewModelScope.cancel()
            sync.viewModelScope.cancel()
            client.close()
            engine.close()
        }
    }

    private suspend fun TestScope.editing(timeline: Timeline) {
        val repository = MemoryTasks()
        val vm = TasksViewModel(SavedStateHandle(), repository, SaveTaskUC(repository, TitlePolicy()))
        val observer = observe(vm)
        try {
            vm.execUiIntent(TasksIntent.Init)
            awaitIdle(vm)
            observer.capture("local-init", "initialization", "OnInit")
            vm.execUiIntent(TasksIntent.Draft("Ordenar el escritorio"))
            awaitIdle(vm)
            observer.capture("draft", "ui")
            vm.execUiIntent(TasksIntent.Add)
            awaitIdle(vm)
            assertEquals(Task(3, "Ordenar el escritorio"), vm.uiState.tasks.last())
            assertEquals("", vm.uiState.draft)
            assertEquals(listOf(TasksEffect.FocusDraft), observer.effectsSeen())
            assertEquals(Notice("Tarea agregada"), vm.getUiSubstate<Notice>())
            observer.capture("add", "ui")
            advanceTimeBy(3_000)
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
                "Init" to "reload", "Reload" to "reload", "Draft" to "draft", "Add" to "add",
                "Edit" to "edit", "Save" to "save", "AskDelete" to "askDelete", "Delete" to "delete",
            ),
            intentName = { intent: TasksIntent ->
                when (intent) {
                    TasksIntent.Init -> "Init"
                    TasksIntent.Reload -> "Reload"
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
                    TasksIntent.Init, TasksIntent.Reload, TasksIntent.Add -> emptyMap()
                }
            },
        )
        vm.bindKoreIntents { intent -> observer.dispatch(intent) { dispatchTasksViewModelIntent(vm, it) } }
        return observer
    }
}

private fun Task.json() = mapOf("id" to id, "title" to title)

private class MemoryTasks : TasksRepository {
    private var tasks = initial
    override suspend fun reload() = tasks
    override suspend fun add(title: String): List<Task> {
        tasks = tasks + Task(3, title)
        return tasks
    }
    override suspend fun edit(id: Int, title: String): List<Task> {
        tasks = tasks.map { if (it.id == id) Task(id, title) else it }
        return tasks
    }
    override suspend fun delete(id: Int): List<Task> {
        tasks = tasks.filterNot { it.id == id }
        return tasks
    }
}
