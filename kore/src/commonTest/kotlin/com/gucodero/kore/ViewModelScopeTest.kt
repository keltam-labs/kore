package com.gucodero.kore

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gucodero.kore.handler.UiEffect
import com.gucodero.kore.handler.UiIntent
import com.gucodero.kore.handler.UiState
import com.gucodero.kore.handler.UncaughtIntentErrors
import com.gucodero.kore.test.awaitIdle
import com.gucodero.kore.test.awaitUiState
import com.gucodero.kore.test.runKoreTest
import com.gucodero.kore.util.singleJobHandler
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.time.Duration

/**
 * El scope de [KoreViewModel] es el `viewModelScope` de androidx: lo que lanza un helper fuera de la clase
 * (`singleJobHandler()`, `onSignal()`) muere con el ViewModel, también cuando lo limpia su `ViewModelStore`, y un
 * error que nadie atrapa llega a [UncaughtIntentErrors].
 */
class ViewModelScopeTest {

    @AfterTest fun tearDown() = UncaughtIntentErrors.uninstall()

    @Test
    fun givenHelperLaunch_whenAndroidxViewModelScopeCancelled_thenItIsCancelledToo() = runKoreTest {
        val viewModel = ProbeViewModel()
        val job = viewModel.viewModelScope.launch { awaitCancellation() }
        val debounced = mutableListOf<String>()
        viewModel.singleJobHandler().invoke(duration = Duration.INFINITE) { debounced += "corrió" }

        viewModel.viewModelScope.cancel()

        assertFalse(job.isActive)
        assertFalse(viewModel.viewModelScope.isActive)
        assertEquals(emptyList(), debounced)
    }

    @Test
    fun givenViewModelInStore_whenStoreCleared_thenViewModelScopeIsCancelled() = runKoreTest {
        val store = ViewModelStore()
        val factory = viewModelFactory { initializer { ProbeViewModel() } }
        val viewModel = ViewModelProvider.create(store, factory)[ProbeViewModel::class]
        val job = viewModel.viewModelScope.launch { awaitCancellation() }
        val debounced = mutableListOf<String>()
        viewModel.singleJobHandler().invoke(duration = Duration.INFINITE) { debounced += "corrió" }

        store.clear()

        assertFalse(job.isActive)
        assertFalse(viewModel.viewModelScope.isActive)
        assertEquals(emptyList(), debounced)
    }

    @Test
    fun givenErrorNobodyCatches_whenThrownInViewModelScope_thenReachesUncaughtIntentErrors() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = ProbeViewModel()

        viewModel.viewModelScope.launch { error("falló") }

        awaitUiState { recorded.isNotEmpty() }
        assertIs<IllegalStateException>(recorded.single())
    }

    @Test
    fun givenActionThatThrows_whenIntentExecuted_thenReachesUncaughtIntentErrorsAndNextIntentStillRuns() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = ProbeViewModel().also { vm ->
            vm.bindKoreIntents { intent ->
                when (intent) {
                    ProbeIntent.Fail -> error("falló")
                    ProbeIntent.Count -> vm.count()
                }
            }
        }

        viewModel.execUiIntent(ProbeIntent.Fail)
        viewModel.execUiIntent(ProbeIntent.Count)

        awaitIdle(viewModel)
        assertEquals(1, recorded.size)
        assertEquals(1, viewModel.uiState.value)
    }

    private data class ProbeState(val value: Int = 0) : UiState

    private sealed interface ProbeIntent : UiIntent {
        data object Fail : ProbeIntent
        data object Count : ProbeIntent
    }

    private sealed interface ProbeEffect : UiEffect

    private class ProbeViewModel : KoreViewModel<ProbeState, ProbeIntent, ProbeEffect>(SavedStateHandle(), { ProbeState() }) {
        fun count() = setUiState { copy(value = value + 1) }
    }
}
