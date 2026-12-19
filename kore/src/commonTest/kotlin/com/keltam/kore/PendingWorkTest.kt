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
 * El trabajo en curso de [KoreViewModel] (`pendingWork`): cada intent cuenta desde que se envía hasta que termina su
 * corrutina, con lo que lanzó dentro.
 */
class PendingWorkTest {
    /** La respuesta que espera el intent `Wait`. */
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
        awaitCondition { viewModel.uiState.log == listOf(element = "esperando") }

        assertFalse(actual = viewModel.pendingWork.isIdle)
    }

    @Test
    fun givenIntentWaiting_whenAnswerArrives_thenAwaitIdleReturnsWithIntentDone() = runKoreTest {
        val viewModel = WorkViewModel()
        viewModel.execUiIntent(intent = WorkIntent.Wait)
        awaitCondition { viewModel.uiState.log == listOf(element = "esperando") }

        answer.complete(value = Unit)
        awaitIdle(owner = viewModel)

        assertEquals(
            expected = listOf("esperando", "respondido"),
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
            expected = listOf("rapida", "lenta"),
            actual = viewModel.uiState.log,
        )
    }

    @Test
    fun givenIntentThatSendsAnother_whenAwaitIdle_thenChainedOneFinishedToo() = runKoreTest {
        val viewModel = WorkViewModel()

        viewModel.execUiIntent(intent = WorkIntent.Chain)
        awaitIdle(owner = viewModel)

        assertEquals(
            expected = listOf("encadena", "rapida", "lenta"),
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
            log(entry = "esperando")
            answer.await()
            log(entry = "respondido")
        }

        /** Varias partes que cargan a la par: la lenta escribe al final. */
        private suspend fun loadInParallel() = coroutineScope {
            launch { log(entry = "rapida") }
            launch {
                withContext(context = Dispatchers.Default) { delay(timeMillis = 50) }
                log(entry = "lenta")
            }
        }

        private fun chain() {
            log(entry = "encadena")
            execUiIntent(intent = WorkIntent.LoadInParallel)
        }
    }
}
