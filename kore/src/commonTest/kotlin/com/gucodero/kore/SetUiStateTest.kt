package com.gucodero.kore

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.handler.UiEffect
import com.gucodero.kore.handler.UiIntent
import com.gucodero.kore.handler.UiState
import com.gucodero.kore.test.runKoreTest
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

        assertEquals(listOf("a"), viewModel.uiState.log)
        assertEquals(listOf(emptyList()), viewModel.reducedFrom)
    }

    @Test
    fun givenConcurrentChange_whenSetUiState_thenReducerRunsAgainOnNewState() = runKoreTest {
        val viewModel = LogViewModel()

        viewModel.append(entry = "a", concurrent = "otro")

        assertEquals(listOf("otro", "a"), viewModel.uiState.log)
        assertEquals(listOf(emptyList(), listOf("otro")), viewModel.reducedFrom)
    }

    @Test
    fun givenStateChanged_whenUiStateFlowRead_thenHoldsCurrentStateAndIsReadOnly() = runKoreTest {
        val viewModel = LogViewModel()

        viewModel.append(entry = "a")

        assertEquals(listOf("a"), viewModel.uiStateFlow.value.log)
        assertFalse(viewModel.uiStateFlow is MutableStateFlow<*>)
    }

    private data class LogState(val log: List<String> = emptyList()) : UiState

    private sealed interface LogIntent : UiIntent

    private sealed interface LogEffect : UiEffect

    private class LogViewModel : KoreViewModel<LogState, LogIntent, LogEffect>(SavedStateHandle(), { LogState() }) {

        /** El estado sobre el que corrió el reductor, en cada vuelta. */
        val reducedFrom = mutableListOf<List<String>>()

        init {
            bindKoreIntents { }
        }

        /**
         * Agrega [entry] al log. Con [concurrent], la primera vuelta del reductor cambia antes el estado, como lo haría
         * otro intent que termina entretanto.
         */
        fun append(entry: String, concurrent: String? = null) = setUiState {
            reducedFrom += log
            if (concurrent != null && reducedFrom.size == 1) setUiState(LogState(log = log + concurrent))
            copy(log = log + entry)
        }
    }
}
