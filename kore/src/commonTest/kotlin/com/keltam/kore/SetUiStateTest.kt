package com.keltam.kore

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * El `setUiState { }` del ViewModel: reduce sobre el estado actual y, si el estado cambia mientras el reductor
 * corre, lo vuelve a aplicar sobre el nuevo en vez de pisar el cambio.
 */
class SetUiStateTest {
    @Test
    fun givenNoConcurrentChange_whenSetUiState_thenReducerRunsOnce() = runKoreTest {
        val viewModel = LogViewModel()

        viewModel.append(entry = "a")

        assertEquals(
            expected = listOf(element = "a"),
            actual = viewModel.uiState.log,
        )
        assertEquals(
            expected = listOf(element = emptyList()),
            actual = viewModel.reducedFrom,
        )
    }

    @Test
    fun givenConcurrentChange_whenSetUiState_thenReducerRunsAgainOnNewState() = runKoreTest {
        val viewModel = LogViewModel()

        viewModel.append(
            entry = "a",
            concurrent = "otro",
        )

        assertEquals(
            expected = listOf("otro", "a"),
            actual = viewModel.uiState.log,
        )
        assertEquals(
            expected = listOf(emptyList(), listOf(element = "otro")),
            actual = viewModel.reducedFrom,
        )
    }

    @Test
    fun givenStateChanged_whenUiStateFlowRead_thenHoldsCurrentStateAndIsReadOnly() = runKoreTest {
        val viewModel = LogViewModel()

        viewModel.append(entry = "a")

        assertEquals(
            expected = listOf(element = "a"),
            actual = viewModel.uiStateFlow.value.log,
        )
        assertFalse(actual = viewModel.uiStateFlow is MutableStateFlow<*>)
    }

    private data class LogState(
        val log: List<String> = emptyList(),
    ) : UiState

    private sealed interface LogIntent : UiIntent

    private sealed interface LogEffect : UiEffect

    private class LogViewModel :
        KoreViewModel<LogState, LogIntent, LogEffect>(
            savedStateHandle = SavedStateHandle(),
            defaultUiState = { LogState() },
        ) {
        /** El estado sobre el que corrió el reductor, en cada vuelta. */
        val reducedFrom = mutableListOf<List<String>>()

        init {
            bindKoreIntents { }
        }

        /**
         * Agrega [entry] al log. Con [concurrent], la primera vuelta del reductor cambia antes el estado, como lo haría
         * otro intent que termina entretanto.
         */
        fun append(
            entry: String,
            concurrent: String? = null,
        ) = setUiState {
            reducedFrom += log
            if (concurrent != null && reducedFrom.size == 1) {
                setUiState(uiState = LogState(log = log + concurrent))
            }
            copy(log = log + entry)
        }
    }
}
