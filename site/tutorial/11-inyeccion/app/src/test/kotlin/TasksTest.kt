@file:OptIn(com.keltam.kore.KoreInternalApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tutorial.tasks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.handler.getUiSubstate
import com.keltam.kore.test.awaitCondition
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.collectNavigation
import com.keltam.kore.test.runKoreTest
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verifySuspend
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

internal fun buildTask(
    id: Int = 1,
    title: String = "Comprar pan",
): Task = Task(
    id = id,
    title = title,
)

private val initial = listOf(
    buildTask(),
    buildTask(
        id = 2,
        title = "Regar las plantas",
    ),
)

class TasksTest {
    @Test
    fun recordScenarios() = runKoreTest {
        Timeline(step = "11-inyeccion").apply {
            editing(timeline = this)
            reload(timeline = this)
            signal(timeline = this)
            write()
        }
    }

    private suspend fun TestScope.editing(timeline: Timeline) {
        val repository = mock<TasksRepository>()
        val added = buildTask(
            id = 3,
            title = "Ordenar el escritorio",
        )
        val edited = buildTask(
            id = 2,
            title = "Regar el jardín",
        )
        everySuspend { repository.reload() } returns initial
        everySuspend { repository.add(title = added.title) } returns added
        everySuspend {
            repository.edit(
                id = edited.id,
                title = edited.title,
            )
        } returns edited
        everySuspend { repository.delete(id = 1) } returns Unit
        val vm = newViewModel(repository = repository)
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
                expected = added,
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
            advanceTimeBy(delayTimeMillis = 2_999)
            assertEquals(
                expected = Notice(message = "Tarea agregada"),
                actual = vm.getUiSubstate<Notice>(),
            )
            observer.capture(
                id = "notice-pending",
                origin = "timer",
                related = "notice-expires",
            )
            advanceTimeBy(delayTimeMillis = 1)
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
                expected = edited,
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
            verifySuspend {
                repository.reload()
                repository.add(title = added.title)
                repository.edit(
                    id = edited.id,
                    title = edited.title,
                )
                repository.delete(id = 1)
            }
            timeline.scenario(
                id = "editing",
                label = "Agregar, editar y borrar tareas",
                events = observer.events,
            )
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    private suspend fun TestScope.reload(timeline: Timeline) {
        val response = CompletableDeferred<Unit>()
        var attempts = 0
        val repository = mock<TasksRepository>()
        everySuspend { repository.reload() } calls {
            if (++attempts == 1) {
                response.await()
                error(message = "Fallo simulado de carga")
            }
            initial
        }
        val vm = newViewModel(repository = repository)
        val observer = observe(vm = vm)
        try {
            vm.execUiIntent(intent = TasksIntent.Init)
            runCurrent()
            assertTrue(actual = vm.isLoading)
            assertEquals(
                expected = emptyList(),
                actual = vm.uiState.tasks,
            )
            observer.capture(
                id = "loading",
                origin = "initialization",
                callback = "OnInit",
                related = "error",
            )

            response.complete(value = Unit)
            awaitIdle(owner = vm)
            assertFalse(actual = vm.isLoading)
            assertNotNull(actual = vm.getUiSubstate<Failure>())
            observer.capture(
                id = "error",
                origin = "ui",
                related = "loading",
            )

            vm.execUiIntent(intent = TasksIntent.Reload)
            awaitIdle(owner = vm)
            assertEquals(
                expected = 2,
                actual = attempts,
            )
            assertFalse(actual = vm.isLoading)
            assertNull(actual = vm.getUiSubstate<Failure>())
            assertEquals(
                expected = initial,
                actual = vm.uiState.tasks,
            )
            observer.capture(
                id = "retry",
                origin = "ui",
            )
            timeline.scenario(
                id = "reload",
                label = "Carga, error y reintento",
                events = observer.events,
            )
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    private suspend fun TestScope.signal(timeline: Timeline) {
        val refreshed = initial + buildTask(
            id = 3,
            title = "Doblar la ropa",
        )
        var loads = 0
        val repository = mock<TasksRepository>()
        everySuspend { repository.reload() } calls { if (++loads == 1) initial else refreshed }
        val vm = newViewModel(repository = repository)
        val sync = RefreshViewModel(handle = SavedStateHandle())
        val receiver = observe(vm = vm)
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
            awaitIdle(owner = vm)
            receiver.capture(
                id = "signal-init",
                origin = "initialization",
                callback = "OnInit",
            )

            vm.execUiIntent(intent = TasksIntent.OpenRefresh)
            awaitIdle(owner = vm)
            tasksNavigation.assertNavigated(route = RefreshRoute)
            receiver.capture(
                id = "open-refresh",
                origin = "ui",
            )
            val openRefresh = receiver.events.last()

            sync.execUiIntent(intent = RefreshIntent.Request)
            awaitIdle(owner = sync)
            sender.capture(
                id = "send-refresh",
                origin = "ui",
                callback = "AppSignal.send",
                related = "receive-refresh",
            )
            awaitCondition { receiver.lastIntent == "ReloadFromSignal" }
            awaitIdle(owner = vm)
            assertEquals(
                expected = refreshed,
                actual = vm.uiState.tasks,
            )
            receiver.capture(
                id = "receive-refresh",
                origin = "signal",
                callback = "onSignal",
                related = "send-refresh",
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
                events = receiver.events.take(n = 1) +
                    listOf(openRefresh, sender.events.first(), receiver.events.last(), sender.events.last()),
            )
        } finally {
            vm.viewModelScope.cancel()
            sync.viewModelScope.cancel()
        }
    }

    private fun newViewModel(repository: TasksRepository) = TasksViewModel(
        handle = SavedStateHandle(),
        repository = repository,
        saveTask = SaveTaskUC(
            repository = repository,
            policy = TitlePolicy(),
        ),
    )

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
