package com.keltam.kore

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.handler.LoaderHandler
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.runKoreTest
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
        val viewModel = LoadingViewModel().also { vm -> vm.bindKoreIntents { vm.load(gate = gate) } }
        val seen = mutableListOf<Boolean>()
        backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
            viewModel.isLoadingFlow.collect { loading -> seen += loading }
        }

        viewModel.execUiIntent(intent = LoadingIntent.Load)
        assertTrue(
            actual = viewModel.isLoading,
            message = "La acción sigue en curso",
        )
        gate.complete(value = Unit)

        awaitIdle(owner = viewModel)
        assertFalse(actual = viewModel.isLoading)
        assertEquals(
            expected = listOf(false, true, false),
            actual = seen,
        )
    }

    @Test
    fun givenTwoViewModels_whenOneStartsLoading_thenTheOtherIsNotLoading() = runKoreTest {
        val loading = LoadingViewModel()
        val other = LoadingViewModel()

        loading.isLoading = true

        assertTrue(actual = loading.isLoadingFlow.value)
        assertFalse(actual = other.isLoading)
        assertFalse(actual = other.isLoadingFlow.value)
    }

    private data object LoadingState : UiState

    private sealed interface LoadingIntent : UiIntent {
        data object Load : LoadingIntent
    }

    private sealed interface LoadingEffect : UiEffect

    private class LoadingViewModel :
        KoreViewModel<LoadingState, LoadingIntent, LoadingEffect>(
            savedStateHandle = SavedStateHandle(),
            defaultUiState = { LoadingState },
        ) {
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
