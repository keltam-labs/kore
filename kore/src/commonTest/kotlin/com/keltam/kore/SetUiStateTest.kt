package com.keltam.kore

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * The view model's `setUiState { }` reduces current state and retries on newer state to preserve concurrent changes.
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
            concurrent = "other",
        )

        assertEquals(
            expected = listOf("other", "a"),
            actual = viewModel.uiState.log,
        )
        assertEquals(
            expected = listOf(emptyList(), listOf(element = "other")),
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
        /** State seen by the reducer on each attempt. */
        val reducedFrom = mutableListOf<List<String>>()

        init {
            bindKoreIntents { }
        }

        /**
         * Appends [entry] to the log. With [concurrent], the first attempt changes state first to simulate another
         * intent completing.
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
