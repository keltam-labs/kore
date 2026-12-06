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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration

/**
 * El scope de [KoreViewModel] es el `viewModelScope` de androidx: lo que lanza un helper fuera de la clase
 * (`singleJobHandler()`, `onSignal()`) muere con el ViewModel, también cuando lo limpia su `ViewModelStore`, y un
 * error que nadie atrapa llega a [UncaughtIntentErrors], también una `CancellationException` que no viene de cancelar
 * el intent. La cancelación del intent no es un error.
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
                    ProbeIntent.Wait -> Unit
                }
            }
        }

        viewModel.execUiIntent(ProbeIntent.Fail)
        viewModel.execUiIntent(ProbeIntent.Count)

        awaitIdle(viewModel)
        assertEquals(1, recorded.size)
        assertEquals(1, viewModel.uiState.value)
    }

    @Test
    fun givenWithTimeoutExpiringInAction_whenIntentExecuted_thenReachesUncaughtIntentErrorsAndNextIntentRuns() =
        runKoreTest {
            val recorded = mutableListOf<Throwable>()
            UncaughtIntentErrors.install { recorded += it }
            val viewModel = probeViewModel { withTimeout(10) { awaitCancellation() } }

            viewModel.execUiIntent(ProbeIntent.Wait)
            viewModel.execUiIntent(ProbeIntent.Count)

            awaitIdle(viewModel)
            assertIs<TimeoutCancellationException>(recorded.single())
            assertEquals(1, viewModel.uiState.value)
        }

    @Test
    fun givenAwaitOnCancelledDeferredInsideAction_whenIntentExecuted_thenReachesUncaughtIntentErrors() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val cancelled = CompletableDeferred<Unit>().apply { cancel() }
        val viewModel = probeViewModel { cancelled.await() }

        viewModel.execUiIntent(ProbeIntent.Wait)

        awaitIdle(viewModel)
        assertEquals(1, recorded.size)
    }

    @Test
    fun givenIntentInProgress_whenViewModelScopeCancelled_thenNothingReachesUncaughtIntentErrors() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = probeViewModel { awaitCancellation() }
        viewModel.execUiIntent(ProbeIntent.Wait)

        viewModel.viewModelScope.cancel()

        awaitIdle(viewModel)
        assertTrue(recorded.isEmpty(), "Registrado: $recorded")
    }

    /** Un [ProbeViewModel] cuyo intent `Wait` corre [wait] y cuyo intent `Count` suma uno. */
    private fun probeViewModel(wait: suspend () -> Unit) = ProbeViewModel().also { vm ->
        vm.bindKoreIntents { intent ->
            when (intent) {
                ProbeIntent.Fail -> error("falló")
                ProbeIntent.Count -> vm.count()
                ProbeIntent.Wait -> wait()
            }
        }
    }

    private data class ProbeState(val value: Int = 0) : UiState

    private sealed interface ProbeIntent : UiIntent {
        data object Fail : ProbeIntent
        data object Count : ProbeIntent
        data object Wait : ProbeIntent
    }

    private sealed interface ProbeEffect : UiEffect

    private class ProbeViewModel : KoreViewModel<ProbeState, ProbeIntent, ProbeEffect>(SavedStateHandle(), { ProbeState() }) {
        fun count() = setUiState { copy(value = value + 1) }
    }
}
