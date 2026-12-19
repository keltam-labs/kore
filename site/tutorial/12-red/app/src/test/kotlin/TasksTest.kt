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
        Timeline(step = "12-red").apply {
            http(timeline = this)
            editing(timeline = this)
            write()
        }
    }

    @Test
    fun readsTasksThroughHttp() = runTest {
        fakeHttpClient { request ->
            assertEquals(
                expected = HttpMethod.Get,
                actual = request.method,
            )
            assertEquals(
                expected = "/tasks",
                actual = request.url.encodedPath,
            )
            respond(
                content = """[{"id":1,"title":"Comprar pan"}]""",
                headers = headersOf(
                    name = HttpHeaders.ContentType,
                    value = "application/json",
                ),
            )
        }.use { client ->
            val remote = TasksRemoteDSImpl(
                client = client,
                errorMapper = null,
            )
            assertEquals(
                expected = Output.Success(
                    data = listOf(
                        element = Task(
                            id = 1,
                            title = "Comprar pan",
                        ),
                    ),
                ),
                actual = remote.list(),
            )
        }
    }

    @Test
    fun titlesRoundTripThroughJson() = runTest {
        val engine = TaskResponses().engine()
        val client = taskClient(
            engine = engine,
            baseUrl = "https://tareas.example/",
        )
        try {
            val repository = TasksRepositoryImpl(
                remote = TasksRemoteDSImpl(
                    client = client,
                    errorMapper = null,
                ),
            )
            val save = SaveTaskUC(
                repository = repository,
                policy = TitlePolicy(),
            )
            repository.reload()
            val added = Task(
                id = 3,
                title = "a\rb",
            )
            val edited = added.copy(title = "a\nb")
            assertEquals(
                expected = added,
                actual = save(title = added.title).getOrNull()?.task,
            )
            assertEquals(
                expected = initial + added,
                actual = repository.reload().getOrNull(),
            )
            assertEquals(
                expected = edited,
                actual = save(
                    title = edited.title,
                    id = edited.id,
                ).getOrNull()?.task,
            )
            assertEquals(
                expected = initial + edited,
                actual = repository.reload().getOrNull(),
            )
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
            check(value = request.method == HttpMethod.Post)
            posted.complete(value = Unit)
            release.await()
            respond(
                content = """{"id":3,"title":"Ordenar el escritorio"}""",
                status = HttpStatusCode.Created,
                headers = headersOf(
                    name = HttpHeaders.ContentType,
                    value = "application/json",
                ),
            )
        }
        val client = taskClient(
            engine = engine,
            baseUrl = "https://tareas.example/",
        )
        val repository = TasksRepositoryImpl(
            remote = TasksRemoteDSImpl(
                client = client,
                errorMapper = null,
            ),
        )
        val vm =
            TasksViewModel(
                handle = SavedStateHandle(),
                repository = repository,
                saveTask = SaveTaskUC(
                    repository = repository,
                    policy = TitlePolicy(),
                ),
            )
        vm.bindKoreIntents {
            dispatchTasksViewModelIntent(
                viewModel = vm,
                intent = it,
            )
        }

        try {
            vm.execUiIntent(intent = TasksIntent.Draft(title = "Ordenar el escritorio"))
            awaitIdle(owner = vm)
            vm.execUiIntent(intent = TasksIntent.Add)
            awaitCondition { posted.isCompleted }
            vm.execUiIntent(intent = TasksIntent.Add)
            runCurrent()
            assertEquals(
                expected = "",
                actual = vm.uiState.draft,
            )
            assertTrue(actual = vm.uiState.tasks.isEmpty())

            vm.execUiIntent(intent = TasksIntent.Draft(title = "Doblar la ropa"))
            runCurrent()
            assertEquals(
                expected = "Doblar la ropa",
                actual = vm.uiState.draft,
            )
            release.complete(value = Unit)
            awaitIdle(owner = vm)

            assertEquals(
                expected = listOf(element = HttpMethod.Post),
                actual = engine.requestHistory.map { it.method },
            )
            assertEquals(
                expected = listOf(
                    element = Task(
                        id = 3,
                        title = "Ordenar el escritorio",
                    ),
                ),
                actual = vm.uiState.tasks,
            )
            assertEquals(
                expected = "Doblar la ropa",
                actual = vm.uiState.draft,
            )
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
                    content = """[{"id":1,"title":"Comprar pan"}]""",
                    headers = headersOf(
                        name = HttpHeaders.ContentType,
                        value = "application/json",
                    ),
                )
            } else {
                respond(
                    content = "",
                    status = HttpStatusCode.ServiceUnavailable,
                )
            }
        }
        val client = taskClient(
            engine = engine,
            baseUrl = "https://tareas.example/",
        )
        val repository = TasksRepositoryImpl(
            remote = TasksRemoteDSImpl(
                client = client,
                errorMapper = null,
            ),
        )
        val vm =
            TasksViewModel(
                handle = SavedStateHandle(),
                repository = repository,
                saveTask = SaveTaskUC(
                    repository = repository,
                    policy = TitlePolicy(),
                ),
            )
        vm.bindKoreIntents {
            dispatchTasksViewModelIntent(
                viewModel = vm,
                intent = it,
            )
        }

        try {
            val task = Task(
                id = 1,
                title = "Comprar pan",
            )
            vm.execUiIntent(intent = TasksIntent.Init)
            awaitIdle(owner = vm)

            vm.execUiIntent(intent = TasksIntent.Edit(task = task))
            vm.execUiIntent(
                intent = TasksIntent.Save(
                    id = task.id,
                    title = "Comprar leche",
                ),
            )
            awaitIdle(owner = vm)
            assertNotNull(actual = vm.getUiSubstate<Failure>())
            assertNotNull(actual = vm.getUiSubstate<EditTask>())
            assertEquals(
                expected = listOf(element = task),
                actual = vm.uiState.tasks,
            )

            vm.execUiIntent(intent = TasksIntent.Reload)
            awaitIdle(owner = vm)
            assertNull(actual = vm.getUiSubstate<Failure>())

            vm.execUiIntent(intent = TasksIntent.AskDelete(task = task))
            vm.execUiIntent(intent = TasksIntent.Delete(id = task.id))
            awaitIdle(owner = vm)
            assertNotNull(actual = vm.getUiSubstate<Failure>())
            assertNotNull(actual = vm.getUiSubstate<ConfirmDelete>())
            assertEquals(
                expected = listOf(element = task),
                actual = vm.uiState.tasks,
            )
            assertEquals(
                expected = listOf(HttpMethod.Get, HttpMethod.Put, HttpMethod.Get, HttpMethod.Delete),
                actual = engine.requestHistory.map { it.method },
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
        val client = taskClient(
            engine = engine,
            baseUrl = "https://tareas.example/",
        )
        val repository = TasksRepositoryImpl(
            remote = TasksRemoteDSImpl(
                client = client,
                errorMapper = null,
            ),
        )
        val vm =
            TasksViewModel(
                handle = SavedStateHandle(),
                repository = repository,
                saveTask = SaveTaskUC(
                    repository = repository,
                    policy = TitlePolicy(),
                ),
            )
        vm.bindKoreIntents {
            dispatchTasksViewModelIntent(
                viewModel = vm,
                intent = it,
            )
        }
        try {
            vm.execUiIntent(intent = TasksIntent.Init)
            awaitIdle(owner = vm)
            assertNotNull(actual = vm.getUiSubstate<Failure>())
            assertFalse(actual = vm.isLoading)

            fail.set(false)
            vm.execUiIntent(intent = TasksIntent.Reload)
            awaitIdle(owner = vm)
            assertNull(actual = vm.getUiSubstate<Failure>())
            assertEquals(
                expected = initial,
                actual = vm.uiState.tasks,
            )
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
        val client = taskClient(
            engine = engine,
            baseUrl = "https://tareas.example/",
        )
        val repository = TasksRepositoryImpl(
            remote = TasksRemoteDSImpl(
                client = client,
                errorMapper = null,
            ),
        )
        val vm =
            TasksViewModel(
                handle = SavedStateHandle(),
                repository = repository,
                saveTask = SaveTaskUC(
                    repository = repository,
                    policy = TitlePolicy(),
                ),
            )
        val sync = RefreshViewModel(handle = SavedStateHandle())
        val observer = observe(vm = vm)
        val tasksNavigation = collectNavigation(viewModel = vm)
        val refreshNavigation = collectNavigation(viewModel = sync)
        val sender = Observer(
            viewModel = "RefreshViewModel",
            state = { emptyMap() },
            effects = recordEffects(handler = sync),
            effectJson = { error(message = "La sincronización no emite efectos") },
            actions = mapOf("Request" to "refresh", "Back" to "back"),
            intentName = { intent: RefreshIntent ->
                when (intent) {
                    RefreshIntent.Request -> "Request"
                    RefreshIntent.Back -> "Back"
                }
            },
        )
        sync.bindKoreIntents {
            intent ->
            sender.dispatch(intent = intent) {
                dispatchRefreshViewModelIntent(
                    viewModel = sync,
                    intent = it,
                )
            }
        }

        try {
            vm.execUiIntent(intent = TasksIntent.Init)
            runCurrent()
            assertTrue(actual = vm.isLoading)
            observer.capture(
                id = "http-loading",
                origin = "initialization",
                callback = "OnInit",
                related = "http-error",
            )

            response.complete(value = HttpStatusCode.ServiceUnavailable)
            awaitIdle(owner = vm)
            assertFalse(actual = vm.isLoading)
            assertNotNull(actual = vm.getUiSubstate<Failure>())
            observer.capture(
                id = "http-error",
                origin = "http",
                callback = "HTTP 503",
                related = "http-loading",
            )
            vm.execUiIntent(intent = TasksIntent.Reload)
            awaitIdle(owner = vm)
            assertEquals(
                expected = initial,
                actual = vm.uiState.tasks,
            )
            assertNull(actual = vm.getUiSubstate<Failure>())
            observer.capture(
                id = "http-retry",
                origin = "ui",
            )

            vm.execUiIntent(intent = TasksIntent.OpenRefresh)
            awaitIdle(owner = vm)
            tasksNavigation.assertNavigated(route = RefreshRoute)
            observer.capture(
                id = "open-refresh",
                origin = "ui",
            )
            val openRefresh = observer.events.last()

            sync.execUiIntent(intent = RefreshIntent.Request)
            awaitIdle(owner = sync)
            sender.capture(
                id = "send-refresh",
                origin = "ui",
                related = "receive-refresh",
            )
            awaitCondition { observer.lastIntent == "ReloadFromSignal" }
            awaitIdle(owner = vm)
            observer.capture(
                id = "receive-refresh",
                origin = "signal",
                callback = "onSignal",
                related = "send-refresh",
            )
            assertEquals(
                expected = initial,
                actual = vm.uiState.tasks,
            )
            timeline.scenario(
                id = "http",
                label = "Carga, error y reintento",
                events = observer.events.take(n = 3),
            )
            sync.execUiIntent(intent = RefreshIntent.Back)
            awaitIdle(owner = sync)
            refreshNavigation.assertBack()
            sender.capture(
                id = "back-to-tasks",
                origin = "ui",
            )
            timeline.scenario(
                id = "signal",
                label = "Recargar desde otra pantalla",
                events = listOf(openRefresh, sender.events.first(), observer.events.last(), sender.events.last()),
            )

            val added = Task(
                id = 3,
                title = "Ordenar el escritorio",
            )
            val edited = added.copy(title = "Ordenar la mesa")
            assertEquals(
                expected = added,
                actual = repository.add(title = added.title).getOrNull(),
            )
            assertEquals(
                expected = edited,
                actual = repository
                    .edit(
                        id = added.id,
                        title = edited.title,
                    ).getOrNull(),
            )
            assertEquals(
                expected = initial + edited,
                actual = repository.reload().getOrNull(),
            )
            repository.delete(id = added.id)
            assertEquals(
                expected = initial,
                actual = repository.reload().getOrNull(),
            )
        } finally {
            vm.viewModelScope.cancel()
            sync.viewModelScope.cancel()
            client.close()
            engine.close()
        }
    }

    private suspend fun TestScope.editing(timeline: Timeline) {
        val repository = MemoryTasks()
        val vm =
            TasksViewModel(
                handle = SavedStateHandle(),
                repository = repository,
                saveTask = SaveTaskUC(
                    repository = repository,
                    policy = TitlePolicy(),
                ),
            )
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
                    "loading" to vm.isLoading,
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
                    vm.getUiSubstate<Failure>()?.let {
                        put(
                            key = "Failure",
                            value = mapOf(pair = "message" to it.message),
                        )
                    }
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
                    is TasksIntent.Draft -> mapOf(pair = "title" to intent.title)
                    is TasksIntent.Edit -> mapOf(pair = "task" to intent.task.json())
                    is TasksIntent.Save -> mapOf("id" to intent.id, "title" to intent.title)
                    is TasksIntent.AskDelete -> mapOf(pair = "task" to intent.task.json())
                    is TasksIntent.Delete -> mapOf(pair = "id" to intent.id)
                    TasksIntent.Init,
                    TasksIntent.Reload,
                    TasksIntent.ReloadFromSignal,
                    TasksIntent.Add,
                    TasksIntent.OpenRefresh,
                    -> emptyMap()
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

private class MemoryTasks : TasksRepository {
    private var tasks = initial
    private var nextId = 3

    override suspend fun reload(): NetworkOutput<List<Task>> = Output.Success(data = tasks)

    override suspend fun add(title: String): NetworkOutput<Task> {
        val task = Task(
            id = nextId++,
            title = title,
        )
        tasks = tasks + task
        return Output.Success(data = task)
    }

    override suspend fun edit(
        id: Int,
        title: String,
    ): NetworkOutput<Task> {
        val task = Task(
            id = id,
            title = title,
        )
        tasks = tasks.map { if (it.id == id) task else it }
        return Output.Success(data = task)
    }

    override suspend fun delete(id: Int): NetworkOutput<Unit> {
        tasks = tasks.filterNot { it.id == id }
        return Output.Success(data = Unit)
    }
}
