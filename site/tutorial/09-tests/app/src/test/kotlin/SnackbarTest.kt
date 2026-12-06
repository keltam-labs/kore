@file:OptIn(com.gucodero.kore.KoreInternalApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tutorial.tasks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.gucodero.kore.handler.getUiSubstate
import com.gucodero.kore.test.awaitIdle
import com.gucodero.kore.test.collectUiEffects
import com.gucodero.kore.test.runKoreTest
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SnackbarTest {
    @Test
    fun addingTaskFocusesDraftAndDismissesNoticeAfterThreeSeconds() = runKoreTest {
        val fake = FakeTaskLoader()
        val vm = TasksViewModel(SavedStateHandle(), loadTasks = fake::load)
        vm.bindKoreIntents { dispatchTasksViewModelIntent(vm, it) }
        val effects = collectUiEffects(vm)
        try {
            vm.execUiIntent(TasksIntent.Init)
            awaitIdle(vm)
            vm.execUiIntent(TasksIntent.Draft("  Ordenar la mesa  "))
            vm.execUiIntent(TasksIntent.Add)
            runCurrent()
            assertEquals(Notice("Tarea agregada"), vm.getUiSubstate<Notice>())
            awaitIdle(vm)
            assertEquals(Task(3, "Ordenar la mesa"), vm.uiState.tasks.last())
            assertEquals("", vm.uiState.draft)
            assertEquals(listOf(TasksEffect.FocusDraft), effects)

            advanceTimeBy(2_999)
            assertEquals(Notice("Tarea agregada"), vm.getUiSubstate<Notice>())
            advanceTimeBy(1)
            runCurrent()
            assertNull(vm.getUiSubstate<Notice>())
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}

private class FakeTaskLoader {
    suspend fun load(tasks: List<Task>): List<Task> = tasks
}
