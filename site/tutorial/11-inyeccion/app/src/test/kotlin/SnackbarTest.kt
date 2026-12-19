@file:OptIn(com.keltam.kore.KoreInternalApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tutorial.tasks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.handler.getUiSubstate
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.collectUiEffects
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SnackbarTest {
    @Test
    fun addingTaskFocusesDraftAndDismissesNoticeAfterThreeSeconds() = runKoreTest {
        val fake = MemoryTasks()
        val vm =
            TasksViewModel(
                handle = SavedStateHandle(),
                repository = fake,
                saveTask = SaveTaskUC(
                    repository = fake,
                    policy = TitlePolicy(),
                ),
            )
        vm.bindKoreIntents {
            dispatchTasksViewModelIntent(
                viewModel = vm,
                intent = it,
            )
        }
        val effects = collectUiEffects(handler = vm)
        try {
            vm.execUiIntent(intent = TasksIntent.Init)
            awaitIdle(owner = vm)
            vm.execUiIntent(intent = TasksIntent.Draft(title = "  Ordenar la mesa  "))
            vm.execUiIntent(intent = TasksIntent.Add)
            runCurrent()
            assertEquals(
                expected = Notice(message = "Tarea agregada"),
                actual = vm.getUiSubstate<Notice>(),
            )
            awaitIdle(owner = vm)
            assertEquals(
                expected = Task(
                    id = 3,
                    title = "Ordenar la mesa",
                ),
                actual = vm.uiState.tasks.last(),
            )
            assertEquals(
                expected = "",
                actual = vm.uiState.draft,
            )
            assertEquals(
                expected = listOf(element = TasksEffect.FocusDraft),
                actual = effects,
            )

            advanceTimeBy(delayTimeMillis = 2_999)
            assertEquals(
                expected = Notice(message = "Tarea agregada"),
                actual = vm.getUiSubstate<Notice>(),
            )
            advanceTimeBy(delayTimeMillis = 1)
            runCurrent()
            assertNull(actual = vm.getUiSubstate<Notice>())
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
