package tutorial

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.gucodero.kore.test.awaitIdle
import com.gucodero.kore.test.runKoreTest
import kotlinx.coroutines.cancel
import org.koin.core.parameter.parametersOf
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import tutorial.tasks.Task
import tutorial.tasks.TaskStore
import tutorial.tasks.TasksIntent
import tutorial.tasks.TasksLocalDS
import tutorial.tasks.TasksViewModel
import tutorial.tasks.TitlePolicy

class InjectionTest {
    @Test
    fun resolvesQualifiedPolicyAndSharesStoreAcrossFactories() = runKoreTest {
        val app = koinApplication { modules(koreModules) }
        try {
            val koin = app.koin
            val qualifier = named("task-title")
            assertSame(koin.get<TaskStore>(), koin.get<TaskStore>())
            assertNotSame(koin.get<TasksLocalDS>(), koin.get<TasksLocalDS>())
            assertNotSame(koin.get<TitlePolicy>(qualifier), koin.get<TitlePolicy>(qualifier))

            val vm = koin.get<TasksViewModel> { parametersOf(SavedStateHandle()) }
            try {
                vm.execUiIntent(TasksIntent.Init)
                awaitIdle(vm)
                val initial = listOf(Task(1, "Comprar pan"), Task(2, "Regar las plantas"))
                assertEquals(initial, vm.uiState.tasks)

                vm.execUiIntent(TasksIntent.Draft("  Ordenar la mesa  "))
                vm.execUiIntent(TasksIntent.Add)
                awaitIdle(vm)
                val updated = initial + Task(3, "Ordenar la mesa")
                assertEquals(updated, vm.uiState.tasks)
                assertEquals(updated, koin.get<TasksLocalDS>().tasks)

                vm.execUiIntent(TasksIntent.Reload)
                awaitIdle(vm)
                assertEquals(updated, vm.uiState.tasks)
            } finally {
                vm.viewModelScope.cancel()
            }
        } finally {
            app.close()
        }
    }
}
