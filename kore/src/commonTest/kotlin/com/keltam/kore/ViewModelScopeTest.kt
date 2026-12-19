package com.keltam.kore

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.keltam.kore.handler.singleJobHandler
import com.keltam.kore.test.awaitCondition
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * El scope de [KoreViewModel] es el `viewModelScope` de androidx: lo que lanza un helper fuera de la clase
 * (`singleJobHandler()`) corre en el dispatcher de Kore y muere con el ViewModel, también cuando lo limpia su
 * `ViewModelStore`, y un error que nadie atrapa llega a [UncaughtIntentErrors], también una `CancellationException`
 * que no viene de cancelar el intent. La cancelación del intent no es un error. Que un `onSignal()` deja de escuchar
 * al limpiar el ViewModel lo prueba `AppSignalTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelScopeTest {
    @AfterTest fun tearDown() = UncaughtIntentErrors.uninstall()

    @Test
    fun givenViewModelInStore_whenStoreCleared_thenHelperLaunchedInAndroidxViewModelScopeIsCancelled() = runKoreTest {
        val store = ViewModelStore()
        val factory = viewModelFactory { initializer { ProbeViewModel() } }
        val viewModel = ViewModelProvider.create(
            store = store,
            factory = factory,
        )[ProbeViewModel::class]
        // androidx envuelve el scope que recibe en el suyo, con el mismo contexto: el mismo Job y el mismo dispatcher.
        assertSame(
            expected = viewModel.koreScope.coroutineContext,
            actual = viewModel.viewModelScope.coroutineContext,
        )
        val job = viewModel.viewModelScope.launch { awaitCancellation() }
        val singleJob = viewModel.singleJobHandler()
        val debounced = mutableListOf<String>()

        // El debounce corre con el reloj del test: el scope de androidx es el de Kore, en el dispatcher de runKoreTest.
        singleJob(debounce = 500.milliseconds) { debounced += "antes" }
        advanceTimeBy(delayTimeMillis = 501)
        singleJob(debounce = 500.milliseconds) { debounced += "después" }
        store.clear()
        advanceTimeBy(delayTimeMillis = 501)

        assertFalse(actual = job.isActive)
        assertFalse(actual = viewModel.koreScope.isActive)
        assertEquals(
            expected = listOf(element = "antes"),
            actual = debounced,
        )
    }

    @Test
    fun givenErrorNobodyCatches_whenThrownInViewModelScope_thenReachesUncaughtIntentErrors() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = ProbeViewModel()

        viewModel.viewModelScope.launch { error(message = "falló") }

        awaitCondition { recorded.isNotEmpty() }
        assertIs<IllegalStateException>(value = recorded.single())
    }

    @Test
    fun givenActionThatThrows_whenIntentExecuted_thenReachesUncaughtIntentErrorsAndNextIntentStillRuns() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = ProbeViewModel().also { vm ->
            vm.bindKoreIntents { intent ->
                when (intent) {
                    ProbeIntent.Fail -> error(message = "falló")
                    ProbeIntent.Count -> vm.count()
                    ProbeIntent.Wait -> Unit
                }
            }
        }

        viewModel.execUiIntent(intent = ProbeIntent.Fail)
        viewModel.execUiIntent(intent = ProbeIntent.Count)

        awaitIdle(owner = viewModel)
        assertEquals(
            expected = 1,
            actual = recorded.size,
        )
        assertEquals(
            expected = 1,
            actual = viewModel.uiState.value,
        )
    }

    @Test
    fun givenWithTimeoutExpiringInAction_whenIntentExecuted_thenReachesUncaughtIntentErrorsAndNextIntentRuns() =
        runKoreTest {
            val recorded = mutableListOf<Throwable>()
            UncaughtIntentErrors.install { recorded += it }
            val viewModel = probeViewModel { withTimeout(timeMillis = 10) { awaitCancellation() } }

            viewModel.execUiIntent(intent = ProbeIntent.Wait)
            viewModel.execUiIntent(intent = ProbeIntent.Count)

            awaitIdle(owner = viewModel)
            assertIs<TimeoutCancellationException>(value = recorded.single())
            assertEquals(
                expected = 1,
                actual = viewModel.uiState.value,
            )
        }

    @Test
    fun givenAwaitOnCancelledDeferredInsideAction_whenIntentExecuted_thenReachesUncaughtIntentErrors() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val cancelled = CompletableDeferred<Unit>().apply { cancel() }
        val viewModel = probeViewModel { cancelled.await() }

        viewModel.execUiIntent(intent = ProbeIntent.Wait)

        awaitIdle(owner = viewModel)
        assertEquals(
            expected = 1,
            actual = recorded.size,
        )
    }

    @Test
    fun givenIntentInProgress_whenViewModelScopeCancelled_thenNothingReachesUncaughtIntentErrors() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = probeViewModel { awaitCancellation() }
        viewModel.execUiIntent(intent = ProbeIntent.Wait)

        viewModel.viewModelScope.cancel()

        awaitIdle(owner = viewModel)
        assertTrue(
            actual = recorded.isEmpty(),
            message = "Registrado: $recorded",
        )
    }

    /** Un [ProbeViewModel] cuyo intent `Wait` corre [wait] y cuyo intent `Count` suma uno. */
    private fun probeViewModel(wait: suspend () -> Unit) = ProbeViewModel().also { vm ->
        vm.bindKoreIntents { intent ->
            when (intent) {
                ProbeIntent.Fail -> error(message = "falló")
                ProbeIntent.Count -> vm.count()
                ProbeIntent.Wait -> wait()
            }
        }
    }

    private data class ProbeState(
        val value: Int = 0,
    ) : UiState

    private sealed interface ProbeIntent : UiIntent {
        data object Fail : ProbeIntent

        data object Count : ProbeIntent

        data object Wait : ProbeIntent
    }

    private sealed interface ProbeEffect : UiEffect

    private class ProbeViewModel :
        KoreViewModel<ProbeState, ProbeIntent, ProbeEffect>(
            savedStateHandle = SavedStateHandle(),
            defaultUiState = {
                ProbeState()
            },
        ) {
        /** El scope propio de [KoreViewModel], el que ven las acciones dentro de la clase. */
        val koreScope: CoroutineScope get() = viewModelScope

        fun count() = setUiState { copy(value = value + 1) }
    }
}
