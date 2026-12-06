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
import com.gucodero.kore.test.awaitCondition
import com.gucodero.kore.test.awaitIdle
import com.gucodero.kore.test.runKoreTest
import com.gucodero.kore.util.singleJobHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.milliseconds

/**
 * El scope de [KoreViewModel] es el `viewModelScope` de androidx: lo que lanza un helper fuera de la clase
 * (`singleJobHandler()`) corre en el dispatcher de Kore y muere al limpiar el ViewModel, y un error que nadie atrapa
 * llega a [UncaughtIntentErrors]. Que un `onSignal()` deja de escuchar al limpiar el ViewModel lo prueba
 * `AppSignalTest`.
 */
class ViewModelScopeTest {

    @AfterTest fun tearDown() = UncaughtIntentErrors.uninstall()

    @Test
    fun givenViewModelInStore_whenStoreCleared_thenHelperLaunchedInAndroidxViewModelScopeIsCancelled() = runKoreTest {
        val store = ViewModelStore()
        val factory = viewModelFactory { initializer { ProbeViewModel() } }
        val viewModel = ViewModelProvider.create(store, factory)[ProbeViewModel::class]
        // androidx envuelve el scope que recibe en el suyo, con el mismo contexto: el mismo Job y el mismo dispatcher.
        assertSame(viewModel.koreScope.coroutineContext, viewModel.viewModelScope.coroutineContext)
        val job = viewModel.viewModelScope.launch { awaitCancellation() }
        val debounce = viewModel.singleJobHandler()
        val debounced = mutableListOf<String>()

        // El debounce corre con el reloj del test: el scope de androidx es el de Kore, en el dispatcher de runKoreTest.
        debounce(duration = 500.milliseconds) { debounced += "antes" }
        advanceTimeBy(501)
        debounce(duration = 500.milliseconds) { debounced += "después" }
        store.clear()
        advanceTimeBy(501)

        assertFalse(job.isActive)
        assertFalse(viewModel.koreScope.isActive)
        assertEquals(listOf("antes"), debounced)
    }

    @Test
    fun givenErrorNobodyCatches_whenThrownInViewModelScope_thenReachesUncaughtIntentErrors() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = ProbeViewModel()

        viewModel.viewModelScope.launch { error("falló") }

        awaitCondition { recorded.isNotEmpty() }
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
        /** El scope propio de [KoreViewModel], el que ven las acciones dentro de la clase. */
        val koreScope: CoroutineScope get() = viewModelScope

        fun count() = setUiState { copy(value = value + 1) }
    }
}
