package tutorial

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.gucodero.kore.test.awaitIdle
import com.gucodero.kore.test.runKoreTest
import kotlinx.coroutines.cancel
import org.koin.core.Koin
import org.koin.core.context.loadKoinModules
import org.koin.core.context.stopKoin
import org.koin.core.parameter.parametersOf
import org.koin.core.qualifier.named
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import tutorial.network.TaskEndpoint
import tutorial.network.TaskResponses
import tutorial.network.taskClient
import tutorial.tasks.RefreshViewModel
import tutorial.tasks.SaveTaskUC
import tutorial.tasks.Task
import tutorial.tasks.TasksApi
import tutorial.tasks.TasksIntent
import tutorial.tasks.TasksRemoteDS
import tutorial.tasks.TasksRepository
import tutorial.tasks.TasksViewModel
import tutorial.tasks.TitlePolicy

class DiscoveryTest {
    @Test
    fun resolvesLayersAndDispatchesThroughDiscoveredModules() = runKoreTest {
        val engine = TaskResponses().engine()
        val client = taskClient(engine)
        try {
            val app = startKore()
            loadKoinModules(module {
                single { client }
                single { TaskEndpoint("https://tareas.example/") }
            })
            val koin = app.koin
            assertLayers(koin)
            val vm = koin.get<TasksViewModel> { parametersOf(SavedStateHandle()) }
            val refresh = koin.get<RefreshViewModel> { parametersOf(SavedStateHandle()) }
            try {
                vm.execUiIntent(TasksIntent.Init)
                awaitIdle(vm)
                assertEquals(listOf(Task(1, "Comprar pan"), Task(2, "Regar las plantas")), vm.uiState.tasks)
            } finally {
                vm.viewModelScope.cancel()
                refresh.viewModelScope.cancel()
            }
        } finally {
            stopKoin()
            client.close()
            engine.close()
        }
    }

    private fun assertLayers(koin: Koin) {
        assertSame(koin.get<TasksApi>(), koin.get<TasksApi>())
        assertNotSame(koin.get<TasksRemoteDS>(), koin.get<TasksRemoteDS>())
        assertNotSame(koin.get<TasksRepository>(), koin.get<TasksRepository>())
        assertNotSame(koin.get<SaveTaskUC>(), koin.get<SaveTaskUC>())
        val qualifier = named("task-title")
        assertNotSame(koin.get<TitlePolicy>(qualifier), koin.get<TitlePolicy>(qualifier))
    }
}
