package com.keltam.kore.test

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.KoreDispatchers
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreViewModel
import com.keltam.kore.PlatformDispatchers
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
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
 * El soporte de kore-test: [runKoreTest] corre el ViewModel con un dispatcher del reloj del test, [awaitIdle] y
 * [awaitCondition] esperan con el reloj real y fallan con un mensaje claro si se agota el tiempo, y [collectUiEffects]
 * junta los efectos que envía el ViewModel.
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

        val error = assertFailsWith<AssertionError> {
            awaitIdle(
                viewModel,
                timeout = 50.milliseconds,
            )
        }

        assertEquals(
            "ClockViewModel sigue con intents en curso después de esperar 50ms (¿falta llamar a bindKoreIntents?)",
            error.message,
        )
    }

    @Test
    fun givenConditionMetLater_whenAwaitCondition_thenReturnsOnceItHolds() = runKoreTest {
        val viewModel = ClockViewModel()
        viewModel.execUiIntent(ClockIntent.Wait)

        backgroundScope.launch { answer.complete(Unit) }
        awaitCondition { viewModel.uiState.ticks == 1 }

        assertEquals(1, viewModel.uiState.ticks)
    }

    @Test
    fun givenConditionNeverMet_whenAwaitConditionTimesOut_thenFailsWithMessage() = runKoreTest {
        val error = assertFailsWith<AssertionError> { awaitCondition(timeout = 50.milliseconds) { false } }

        assertEquals("La condición de awaitCondition no se cumplió después de esperar 50ms", error.message)
    }

    @Test
    fun givenEffectSentBeforeCollecting_whenCollectUiEffects_thenEachEffectArrivesInOrderWithoutWaiting() =
        runKoreTest {
            val viewModel = ClockViewModel()
            viewModel.execUiIntent(ClockIntent.Notify(id = 1))

            val effects = collectUiEffects(viewModel)
            viewModel.execUiIntent(ClockIntent.Notify(id = 2))

            assertEquals(listOf(ClockEffect.Notified(id = 1), ClockEffect.Notified(id = 2)), effects)
        }

    private sealed interface ClockIntent : UiIntent {
        data object Tick : ClockIntent

        data object Wait : ClockIntent

        data class Notify(
            val id: Int,
        ) : ClockIntent
    }

    private data class ClockState(
        val ticks: Int = 0,
    ) : UiState

    private sealed interface ClockEffect : UiEffect {
        data class Notified(
            val id: Int,
        ) : ClockEffect
    }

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
                    is ClockIntent.Notify -> sendUiEffect(ClockEffect.Notified(intent.id))
                }
            }
        }

        private fun tick() = setUiState { copy(ticks = ticks + 1) }
    }
}
