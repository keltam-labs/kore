package com.gucodero.kore

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.handler.LoaderHandler
import com.gucodero.kore.handler.UiEffect
import com.gucodero.kore.handler.UiIntent
import com.gucodero.kore.handler.UiState
import com.gucodero.kore.test.awaitIdle
import com.gucodero.kore.test.runKoreTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** La carga global ([LoaderHandler]) dentro de un [KoreViewModel]: la enciende una acción y es de cada ViewModel. */
@OptIn(ExperimentalCoroutinesApi::class)
class KoreViewModelLoaderTest {

    @Test
    fun givenActionThatLoads_whenIntentExecuted_thenLoadingWhileItRunsAndOffWhenItEnds() = runKoreTest {
        val gate = CompletableDeferred<Unit>()
        val viewModel = LoadingViewModel().also { vm -> vm.bindKoreIntents { vm.load(gate) } }
        val seen = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.isLoadingFlow.collect { loading -> seen += loading }
        }

        viewModel.execUiIntent(LoadingIntent.Load)
        assertTrue(viewModel.isLoading, "La acción sigue en curso")
        gate.complete(Unit)

        awaitIdle(viewModel)
        assertFalse(viewModel.isLoading)
        assertEquals(listOf(false, true, false), seen)
    }

    @Test
    fun givenTwoViewModels_whenOneStartsLoading_thenTheOtherIsNotLoading() = runKoreTest {
        val loading = LoadingViewModel()
        val other = LoadingViewModel()

        loading.isLoading = true

        assertTrue(loading.isLoadingFlow.value)
        assertFalse(other.isLoading)
        assertFalse(other.isLoadingFlow.value)
    }

    private data object LoadingState : UiState

    private sealed interface LoadingIntent : UiIntent {
        data object Load : LoadingIntent
    }

    private sealed interface LoadingEffect : UiEffect

    private class LoadingViewModel :
        KoreViewModel<LoadingState, LoadingIntent, LoadingEffect>(SavedStateHandle(), { LoadingState }) {
        suspend fun load(gate: CompletableDeferred<Unit>) {
            isLoading = true
            try {
                gate.await()
            } finally {
                isLoading = false
            }
        }
    }
}
