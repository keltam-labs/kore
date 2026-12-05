package com.gucodero.kore

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.handler.UiEffect
import com.gucodero.kore.handler.UiIntent
import com.gucodero.kore.handler.UiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * El trabajo en curso de [KoreViewModel] (`pendingWork`): cada intent cuenta desde que se envía hasta que termina su
 * corrutina, con lo que lanzó dentro.
 */
class PendingWorkTest {

    private val main = MainDispatcherEnvironment()

    /** La respuesta que espera el intent `Wait`. */
    private val answer = CompletableDeferred<Unit>()

    @BeforeTest fun setUp() = main.install()

    @AfterTest fun tearDown() {
        answer.complete(Unit)
        main.uninstall()
    }

    @Test
    fun givenNewViewModel_whenNoIntentSent_thenIsIdle() {
        val viewModel = WorkViewModel()

        assertTrue(viewModel.pendingWork.isIdle)
    }

    @Test
    fun givenIntentWaitingForAnswer_whenSent_thenIsNotIdle() = runTest {
        val viewModel = WorkViewModel()

        viewModel.execUiIntent(WorkIntent.Wait)
        awaitUiState { viewModel.uiState.log == listOf("esperando") }

        assertFalse(viewModel.pendingWork.isIdle)
    }

    @Test
    fun givenIntentWaiting_whenAnswerArrives_thenAwaitIdleReturnsWithIntentDone() = runTest {
        val viewModel = WorkViewModel()
        viewModel.execUiIntent(WorkIntent.Wait)
        awaitUiState { viewModel.uiState.log == listOf("esperando") }

        answer.complete(Unit)
        awaitIdle(viewModel)

        assertEquals(listOf("esperando", "respondido"), viewModel.uiState.log)
        assertTrue(viewModel.pendingWork.isIdle)
    }

    @Test
    fun givenParallelLoadWithCoroutineScope_whenAwaitIdle_thenAllPartsFinished() = runTest {
        val viewModel = WorkViewModel()

        viewModel.execUiIntent(WorkIntent.LoadInParallel)
        awaitIdle(viewModel)

        assertEquals(listOf("rapida", "lenta"), viewModel.uiState.log)
    }

    @Test
    fun givenIntentThatSendsAnother_whenAwaitIdle_thenChainedOneFinishedToo() = runTest {
        val viewModel = WorkViewModel()

        viewModel.execUiIntent(WorkIntent.Chain)
        awaitIdle(viewModel)

        assertEquals(listOf("encadena", "rapida", "lenta"), viewModel.uiState.log)
    }

    private sealed interface WorkIntent : UiIntent {
        data object Wait : WorkIntent
        data object LoadInParallel : WorkIntent
        data object Chain : WorkIntent
    }

    private data class WorkState(val log: List<String> = emptyList()) : UiState

    private sealed interface WorkEffect : UiEffect

    private inner class WorkViewModel : KoreViewModel<WorkState, WorkIntent, WorkEffect>(SavedStateHandle(), { WorkState() }) {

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
            log("esperando")
            answer.await()
            log("respondido")
        }

        /** Varias partes que cargan a la par: la lenta escribe al final. */
        private suspend fun loadInParallel() = coroutineScope {
            launch { log("rapida") }
            launch {
                withContext(Dispatchers.Default) { delay(50) }
                log("lenta")
            }
        }

        private fun chain() {
            log("encadena")
            execUiIntent(WorkIntent.LoadInParallel)
        }
    }
}
