@file:OptIn(com.keltam.kore.KoreInternalApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tutorial.tasks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.handler.getUiSubstate
import com.keltam.kore.networking.NetworkOutput
import com.keltam.kore.output.Output
import com.keltam.kore.output.getOrNull
import com.keltam.kore.test.awaitCondition
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.collectNavigation
import com.keltam.kore.test.fakeHttpClient
import com.keltam.kore.test.runKoreTest
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tutorial.network.TaskResponses
import tutorial.network.taskClient
import tutorial.recorder.Observer
import tutorial.recorder.Timeline
import tutorial.recorder.recordEffects
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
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
        Timeline("12-red").apply {
            http(this)
            editing(this)
            write()
        }
    }

    @Test
    fun readsTasksThroughHttp() = runTest {
        fakeHttpClient { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/tasks", request.url.encodedPath)
            respond(
                """[{"id":1,"title":"Comprar pan"}]""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }.use { client ->
            val remote = TasksRemoteDSImpl(client, null)
            assertEquals(Output.Success(listOf(Task(1, "Comprar pan"))), remote.list())
        }
    }

    @Test
    fun titlesRoundTripThroughJson() = runTest {
        val engine = TaskResponses().engine()
        val client = taskClient(engine, "https://tareas.example/")
        try {
            val repository = TasksRepositoryImpl(TasksRemoteDSImpl(client, null))
            val save = SaveTaskUC(repository, TitlePolicy())
            repository.reload()
            val added = Task(3, "a\rb")
            val edited = added.copy(title = "a\nb")
            assertEquals(added, save(added.title).getOrNull()?.task)
            assertEquals(initial + added, repository.reload().getOrNull())
            assertEquals(edited, save(edited.title, edited.id).getOrNull()?.task)
            assertEquals(initial + edited, repository.reload().getOrNull())
        } finally {
            client.close()
            engine.close()
        }
    }

    @Test
    fun twoAddsSubmitOnceAndKeepTheNextDraft() = runKoreTest {
        val posted = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val engine = MockEngine { request ->
            check(request.method == HttpMethod.Post)
            posted.complete(Unit)
            release.await()
            respond(
                """{"id":3,"title":"Ordenar el escritorio"}""",
                HttpStatusCode.Created,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = taskClient(engine, "https://tareas.example/")
        val repository = TasksRepositoryImpl(TasksRemoteDSImpl(client, null))
        val vm = TasksViewModel(SavedStateHandle(), repository, SaveTaskUC(repository, TitlePolicy()))
        vm.bindKoreIntents { dispatchTasksViewModelIntent(vm, it) }

        try {
            vm.execUiIntent(TasksIntent.Draft("Ordenar el escritorio"))
            awaitIdle(vm)
            vm.execUiIntent(TasksIntent.Add)
            awaitCondition { posted.isCompleted }
            vm.execUiIntent(TasksIntent.Add)
            runCurrent()
            assertEquals("", vm.uiState.draft)
            assertTrue(vm.uiState.tasks.isEmpty())

            vm.execUiIntent(TasksIntent.Draft("Doblar la ropa"))
            runCurrent()
            assertEquals("Doblar la ropa", vm.uiState.draft)
            release.complete(Unit)
            awaitIdle(vm)

            assertEquals(listOf(HttpMethod.Post), engine.requestHistory.map { it.method })
            assertEquals(listOf(Task(3, "Ordenar el escritorio")), vm.uiState.tasks)
            assertEquals("Doblar la ropa", vm.uiState.draft)
        } finally {
            vm.viewModelScope.cancel()
            client.close()
            engine.close()
        }
    }

    @Test
    fun httpMutationFailureKeepsTheTaskListAndShowsFailure() = runKoreTest {
        val engine = MockEngine { request ->
            if (request.method == HttpMethod.Get) {
                respond(
                    """[{"id":1,"title":"Comprar pan"}]""",
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            } else {
                respond("", HttpStatusCode.ServiceUnavailable)
            }
        }
        val client = taskClient(engine, "https://tareas.example/")
        val repository = TasksRepositoryImpl(TasksRemoteDSImpl(client, null))
        val vm = TasksViewModel(SavedStateHandle(), repository, SaveTaskUC(repository, TitlePolicy()))
        vm.bindKoreIntents { dispatchTasksViewModelIntent(vm, it) }

        try {
            val task = Task(1, "Comprar pan")
            vm.execUiIntent(TasksIntent.Init)
            awaitIdle(vm)

            vm.execUiIntent(TasksIntent.Edit(task))
            vm.execUiIntent(TasksIntent.Save(task.id, "Comprar leche"))
            awaitIdle(vm)
            assertNotNull(vm.getUiSubstate<Failure>())
            assertNotNull(vm.getUiSubstate<EditTask>())
            assertEquals(listOf(task), vm.uiState.tasks)

            vm.execUiIntent(TasksIntent.Reload)
            awaitIdle(vm)
            assertNull(vm.getUiSubstate<Failure>())

            vm.execUiIntent(TasksIntent.AskDelete(task))
            vm.execUiIntent(TasksIntent.Delete(task.id))
            awaitIdle(vm)
            assertNotNull(vm.getUiSubstate<Failure>())
            assertNotNull(vm.getUiSubstate<ConfirmDelete>())
            assertEquals(listOf(task), vm.uiState.tasks)
            assertEquals(
                listOf(HttpMethod.Get, HttpMethod.Put, HttpMethod.Get, HttpMethod.Delete),
                engine.requestHistory.map { it.method },
            )
        } finally {
            vm.viewModelScope.cancel()
            client.close()
            engine.close()
        }
    }

    @Test
    fun networkErrorShowsRetryAndReloadRecovers() = runKoreTest {
        val fail = AtomicBoolean(true)
        val engine = TaskResponses().engine {
            if (fail.get()) {
                throw IOException("Sin conexión")
            }
            HttpStatusCode.OK
        }
        val client = taskClient(engine, "https://tareas.example/")
        val repository = TasksRepositoryImpl(TasksRemoteDSImpl(client, null))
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

    private suspend fun TestScope.http(timeline: Timeline) {
        val response = CompletableDeferred<HttpStatusCode>()
        var requests = 0
        val engine = TaskResponses().engine {
            if (++requests == 1) response.await() else HttpStatusCode.OK
        }
        val client = taskClient(engine, "https://tareas.example/")
        val repository = TasksRepositoryImpl(TasksRemoteDSImpl(client, null))
        val vm = TasksViewModel(SavedStateHandle(), repository, SaveTaskUC(repository, TitlePolicy()))
        val sync = RefreshViewModel(SavedStateHandle())
        val observer = observe(vm)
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
            runCurrent()
            assertTrue(vm.isLoading)
            observer.capture(
                "http-loading",
                "initialization",
                "OnInit",
                related = "http-error",
            )

            response.complete(HttpStatusCode.ServiceUnavailable)
            awaitIdle(vm)
            assertFalse(vm.isLoading)
            assertNotNull(vm.getUiSubstate<Failure>())
            observer.capture(
                "http-error",
                "http",
                "HTTP 503",
                related = "http-loading",
            )
            vm.execUiIntent(TasksIntent.Reload)
            awaitIdle(vm)
            assertEquals(initial, vm.uiState.tasks)
            assertNull(vm.getUiSubstate<Failure>())
            observer.capture("http-retry", "ui")

            vm.execUiIntent(TasksIntent.OpenRefresh)
            awaitIdle(vm)
            tasksNavigation.assertNavigated(RefreshRoute)
            observer.capture("open-refresh", "ui")
            val openRefresh = observer.events.last()

            sync.execUiIntent(RefreshIntent.Request)
            awaitIdle(sync)
            sender.capture(
                "send-refresh",
                "ui",
                related = "receive-refresh",
            )
            awaitCondition { observer.lastIntent == "ReloadFromSignal" }
            awaitIdle(vm)
            observer.capture(
                "receive-refresh",
                "signal",
                "onSignal",
                related = "send-refresh",
            )
            assertEquals(initial, vm.uiState.tasks)
            timeline.scenario("http", "Carga, error y reintento", observer.events.take(3))
            sync.execUiIntent(RefreshIntent.Back)
            awaitIdle(sync)
            refreshNavigation.assertBack()
            sender.capture("back-to-tasks", "ui")
            timeline.scenario(
                "signal",
                "Recargar desde otra pantalla",
                listOf(openRefresh, sender.events.first(), observer.events.last(), sender.events.last()),
            )

            val added = Task(3, "Ordenar el escritorio")
            val edited = added.copy(title = "Ordenar la mesa")
            assertEquals(added, repository.add(added.title).getOrNull())
            assertEquals(edited, repository.edit(added.id, edited.title).getOrNull())
            assertEquals(initial + edited, repository.reload().getOrNull())
            repository.delete(added.id)
            assertEquals(initial, repository.reload().getOrNull())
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

private class MemoryTasks : TasksRepository {
    private var tasks = initial
    private var nextId = 3

    override suspend fun reload(): NetworkOutput<List<Task>> = Output.Success(tasks)

    override suspend fun add(title: String): NetworkOutput<Task> {
        val task = Task(nextId++, title)
        tasks = tasks + task
        return Output.Success(task)
    }

    override suspend fun edit(
        id: Int,
        title: String,
    ): NetworkOutput<Task> {
        val task = Task(id, title)
        tasks = tasks.map { if (it.id == id) task else it }
        return Output.Success(task)
    }

    override suspend fun delete(id: Int): NetworkOutput<Unit> {
        tasks = tasks.filterNot { it.id == id }
        return Output.Success(Unit)
    }
}
