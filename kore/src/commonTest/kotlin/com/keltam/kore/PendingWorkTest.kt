package com.keltam.kore

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.test.awaitCondition
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [KoreViewModel] tracks each intent in `pendingWork` from submission through completion of its coroutine and
 * children.
 */
class PendingWorkTest {
    /** Response awaited by the `Wait` intent. */
    private val answer = CompletableDeferred<Unit>()

    @AfterTest fun tearDown() {
        answer.complete(value = Unit)
    }

    @Test
    fun givenNewViewModel_whenNoIntentSent_thenIsIdle() = runKoreTest {
        val viewModel = WorkViewModel()

        assertTrue(actual = viewModel.pendingWork.isIdle)
    }

    @Test
    fun givenIntentWaitingForAnswer_whenSent_thenIsNotIdle() = runKoreTest {
        val viewModel = WorkViewModel()

        viewModel.execUiIntent(intent = WorkIntent.Wait)
        awaitCondition { viewModel.uiState.log == listOf(element = "waiting") }

        assertFalse(actual = viewModel.pendingWork.isIdle)
    }

    @Test
    fun givenIntentWaiting_whenAnswerArrives_thenAwaitIdleReturnsWithIntentDone() = runKoreTest {
        val viewModel = WorkViewModel()
        viewModel.execUiIntent(intent = WorkIntent.Wait)
        awaitCondition { viewModel.uiState.log == listOf(element = "waiting") }

        answer.complete(value = Unit)
        awaitIdle(owner = viewModel)

        assertEquals(
            expected = listOf("waiting", "answered"),
            actual = viewModel.uiState.log,
        )
        assertTrue(actual = viewModel.pendingWork.isIdle)
    }

    @Test
    fun givenParallelLoadWithCoroutineScope_whenAwaitIdle_thenAllPartsFinished() = runKoreTest {
        val viewModel = WorkViewModel()

        viewModel.execUiIntent(intent = WorkIntent.LoadInParallel)
        awaitIdle(owner = viewModel)

        assertEquals(
            expected = listOf("fast", "slow"),
            actual = viewModel.uiState.log,
        )
    }

    @Test
    fun givenIntentThatSendsAnother_whenAwaitIdle_thenChainedOneFinishedToo() = runKoreTest {
        val viewModel = WorkViewModel()

        viewModel.execUiIntent(intent = WorkIntent.Chain)
        awaitIdle(owner = viewModel)

        assertEquals(
            expected = listOf("chain", "fast", "slow"),
            actual = viewModel.uiState.log,
        )
    }

    private sealed interface WorkIntent : UiIntent {
        data object Wait : WorkIntent

        data object LoadInParallel : WorkIntent

        data object Chain : WorkIntent
    }

    private data class WorkState(
        val log: List<String> = emptyList(),
    ) : UiState

    private sealed interface WorkEffect : UiEffect

    private inner class WorkViewModel :
        KoreViewModel<WorkState, WorkIntent, WorkEffect>(
            savedStateHandle = SavedStateHandle(),
            defaultUiState = {
                WorkState()
            },
        ) {
        init {
            bindKoreIntents { intent ->
                when (intent) {
                    WorkIntent.Wait -> waitForAnswer()
                    WorkIntent.LoadInParallel -> loadInParallel()
                    WorkIntent.Chain -> chain()
                }
            }
        }

        private fun log(entry: String) = setUiState { copy(log = log + entry) }

        private suspend fun waitForAnswer() {
            log(entry = "waiting")
            answer.await()
            log(entry = "answered")
        }

        /** Several parts load in parallel. The slowest writes last. */
        private suspend fun loadInParallel() = coroutineScope {
            launch { log(entry = "fast") }
            launch {
                withContext(context = Dispatchers.Default) { delay(timeMillis = 50) }
                log(entry = "slow")
            }
        }

        private fun chain() {
            log(entry = "chain")
            execUiIntent(intent = WorkIntent.LoadInParallel)
        }
    }
}
