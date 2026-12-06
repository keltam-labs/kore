package com.gucodero.kore.test

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.gucodero.kore.KoreDispatchers
import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.PlatformDispatchers
import com.gucodero.kore.handler.UiEffect
import com.gucodero.kore.handler.UiIntent
import com.gucodero.kore.handler.UiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * El soporte de kore-test: [runKoreTest] corre el ViewModel con un dispatcher del reloj del test, y [awaitIdle] y
 * [awaitUiState] esperan con el reloj real y fallan con un mensaje claro si se agota el tiempo.
 */
@OptIn(ExperimentalCoroutinesApi::class, KoreInternalApi::class)
class KoreTestTest {

    /** La respuesta que espera el intent `Wait`. */
    private val answer = CompletableDeferred<Unit>()

    @AfterTest fun tearDown() {
        answer.complete(Unit)
    }

    @Test
    fun givenRunKoreTest_whenViewModelScopeLaunches_thenRunsOnTestDispatcherWithTestClock() = runKoreTest {
        assertNotSame(PlatformDispatchers, KoreDispatchers.provider)
        val viewModel = ClockViewModel()
        var interceptor: ContinuationInterceptor? = null
        val ticks = mutableListOf<Long>()

        viewModel.viewModelScope.launch {
            interceptor = currentCoroutineContext()[ContinuationInterceptor]
            delay(1_000)
            ticks += testScheduler.currentTime
        }
        advanceTimeBy(1_001)

        assertSame(testScheduler, assertIs<TestDispatcher>(interceptor).scheduler)
        assertEquals(listOf(1_000L), ticks)
        viewModel.viewModelScope.cancel()
    }

    @Test
    fun givenRunKoreTest_whenIntentExecuted_thenStartsInsideExecUiIntent() = runKoreTest {
        val viewModel = ClockViewModel()

        viewModel.execUiIntent(ClockIntent.Tick)

        assertEquals(1, viewModel.uiState.ticks)
    }

    @Test
    fun givenIntentWaitingForAnswer_whenAnswerArrivesFromAnotherCoroutine_thenAwaitIdleReturns() = runKoreTest {
        val viewModel = ClockViewModel()
        viewModel.execUiIntent(ClockIntent.Wait)

        backgroundScope.launch { answer.complete(Unit) }
        awaitIdle(viewModel)

        assertTrue(viewModel.pendingWork.isIdle)
        assertEquals(1, viewModel.uiState.ticks)
    }

    @Test
    fun givenIntentThatNeverEnds_whenAwaitIdleTimesOut_thenFailsSayingWhichViewModel() = runKoreTest {
        val viewModel = ClockViewModel()
        viewModel.execUiIntent(ClockIntent.Wait)

        val error = assertFailsWith<AssertionError> { awaitIdle(viewModel, timeout = 50.milliseconds) }

        assertEquals(
            "ClockViewModel sigue con intents en curso después de esperar 50ms (¿falta llamar a bindKoreIntents?)",
            error.message,
        )
    }

    @Test
    fun givenConditionMetLater_whenAwaitUiState_thenReturnsOnceItHolds() = runKoreTest {
        val viewModel = ClockViewModel()
        viewModel.execUiIntent(ClockIntent.Wait)

        backgroundScope.launch { answer.complete(Unit) }
        awaitUiState { viewModel.uiState.ticks == 1 }

        assertEquals(1, viewModel.uiState.ticks)
    }

    @Test
    fun givenConditionNeverMet_whenAwaitUiStateTimesOut_thenFailsWithMessage() = runKoreTest {
        val error = assertFailsWith<AssertionError> { awaitUiState(timeout = 50.milliseconds) { false } }

        assertEquals("La condición de awaitUiState no se cumplió después de esperar 50ms", error.message)
    }

    private sealed interface ClockIntent : UiIntent {
        data object Tick : ClockIntent
        data object Wait : ClockIntent
    }

    private data class ClockState(val ticks: Int = 0) : UiState

    private sealed interface ClockEffect : UiEffect

    private inner class ClockViewModel :
        KoreViewModel<ClockState, ClockIntent, ClockEffect>(SavedStateHandle(), { ClockState() }) {

        init {
            bindKoreIntents { intent ->
                when (intent) {
                    ClockIntent.Tick -> tick()
                    ClockIntent.Wait -> {
                        answer.await()
                        tick()
                    }
                }
            }
        }

        private fun tick() = setUiState { copy(ticks = ticks + 1) }
    }
}
