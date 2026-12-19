package tutorial

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.runKoreTest
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.cancel
import org.koin.core.Koin
import org.koin.core.context.stopKoin
import org.koin.core.parameter.parametersOf
import org.koin.core.qualifier.named
import org.koin.dsl.module
import tutorial.network.TaskResponses
import tutorial.tasks.RefreshViewModel
import tutorial.tasks.SaveTaskUC
import tutorial.tasks.Task
import tutorial.tasks.TasksIntent
import tutorial.tasks.TasksRemoteDS
import tutorial.tasks.TasksRepository
import tutorial.tasks.TasksViewModel
import tutorial.tasks.TitlePolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class DiscoveryTest {
    @Test
    fun resolvesLayersAndDispatchesThroughDiscoveredModules() = runKoreTest {
        val engine = TaskResponses().engine()
        val app = startKore {
            modules(
                modules = module {
                    single<HttpClientEngine> { engine }
                    single(qualifier = named(name = "tasks-base-url")) { "https://tareas.example/" }
                },
            )
        }
        try {
            val koin = app.koin
            assertLayers(koin = koin)
            val vm = koin.get<TasksViewModel> { parametersOf(SavedStateHandle()) }
            val refresh = koin.get<RefreshViewModel> { parametersOf(SavedStateHandle()) }
            try {
                vm.execUiIntent(intent = TasksIntent.Init)
                awaitIdle(owner = vm)
                assertEquals(
                    expected = listOf(
                        Task(
                            id = 1,
                            title = "Comprar pan",
                        ),
                        Task(
                            id = 2,
                            title = "Regar las plantas",
                        ),
                    ),
                    actual = vm.uiState.tasks,
                )
            } finally {
                vm.viewModelScope.cancel()
                refresh.viewModelScope.cancel()
            }
        } finally {
            stopKoin()
            engine.close()
        }
    }

    private fun assertLayers(koin: Koin) {
        assertSame(
            expected = koin.get<HttpClient>(),
            actual = koin.get<HttpClient>(),
        )
        assertNotSame(
            illegal = koin.get<TasksRemoteDS>(),
            actual = koin.get<TasksRemoteDS>(),
        )
        assertNotSame(
            illegal = koin.get<TasksRepository>(),
            actual = koin.get<TasksRepository>(),
        )
        assertNotSame(
            illegal = koin.get<SaveTaskUC>(),
            actual = koin.get<SaveTaskUC>(),
        )
        val qualifier = named(name = "task-title")
        assertNotSame(
            illegal = koin.get<TitlePolicy>(qualifier = qualifier),
            actual = koin.get<TitlePolicy>(qualifier = qualifier),
        )
    }
}
