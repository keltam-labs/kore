package tutorial

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.cancel
import org.koin.core.context.stopKoin
import org.koin.core.parameter.parametersOf
import org.koin.core.qualifier.named
import tutorial.tasks.Task
import tutorial.tasks.TaskStore
import tutorial.tasks.TasksIntent
import tutorial.tasks.TasksRemoteDS
import tutorial.tasks.TasksViewModel
import tutorial.tasks.TitlePolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class InjectionTest {
    @Test
    fun resolvesQualifiedPolicyAndSharesStoreAcrossFactories() = runKoreTest {
        val app = startKore()
        try {
            val koin = app.koin
            val qualifier = named(name = "task-title")
            assertSame(
                expected = koin.get<TaskStore>(),
                actual = koin.get<TaskStore>(),
            )
            assertNotSame(
                illegal = koin.get<TasksRemoteDS>(),
                actual = koin.get<TasksRemoteDS>(),
            )
            assertNotSame(
                illegal = koin.get<TitlePolicy>(qualifier = qualifier),
                actual = koin.get<TitlePolicy>(qualifier = qualifier),
            )

            val vm = koin.get<TasksViewModel> { parametersOf(SavedStateHandle()) }
            try {
                vm.execUiIntent(intent = TasksIntent.Init)
                awaitIdle(owner = vm)
                val initial = listOf(
                    Task(
                        id = 1,
                        title = "Comprar pan",
                    ),
                    Task(
                        id = 2,
                        title = "Regar las plantas",
                    ),
                )
                assertEquals(
                    expected = initial,
                    actual = vm.uiState.tasks,
                )

                vm.execUiIntent(intent = TasksIntent.Draft(title = "  Ordenar la mesa  "))
                vm.execUiIntent(intent = TasksIntent.Add)
                awaitIdle(owner = vm)
                val updated = initial + Task(
                    id = 3,
                    title = "Ordenar la mesa",
                )
                assertEquals(
                    expected = updated,
                    actual = vm.uiState.tasks,
                )
                assertEquals(
                    expected = updated,
                    actual = koin.get<TasksRemoteDS>().list(),
                )

                vm.execUiIntent(intent = TasksIntent.Reload)
                awaitIdle(owner = vm)
                assertEquals(
                    expected = updated,
                    actual = vm.uiState.tasks,
                )
            } finally {
                vm.viewModelScope.cancel()
            }
        } finally {
            stopKoin()
        }
    }
}
