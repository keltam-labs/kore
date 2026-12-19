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
        answer.complete(value = Unit)
    }

    @Test
    fun givenRunKoreTest_whenViewModelScopeLaunches_thenRunsOnTestDispatcherWithTestClock() = runKoreTest {
        assertNotSame(
            illegal = PlatformDispatchers,
            actual = KoreDispatchers.provider,
        )
        val viewModel = ClockViewModel()
        var interceptor: ContinuationInterceptor? = null
        val ticks = mutableListOf<Long>()

        viewModel.viewModelScope.launch {
            interceptor = currentCoroutineContext()[ContinuationInterceptor]
            delay(timeMillis = 1_000)
            ticks += testScheduler.currentTime
        }
        advanceTimeBy(delayTimeMillis = 1_001)

        assertSame(
            expected = testScheduler,
            actual = assertIs<TestDispatcher>(value = interceptor).scheduler,
        )
        assertEquals(
            expected = listOf(element = 1_000L),
            actual = ticks,
        )
        viewModel.viewModelScope.cancel()
    }

    @Test
    fun givenRunKoreTest_whenIntentExecuted_thenStartsInsideExecUiIntent() = runKoreTest {
        val viewModel = ClockViewModel()

        viewModel.execUiIntent(intent = ClockIntent.Tick)

        assertEquals(
            expected = 1,
            actual = viewModel.uiState.ticks,
        )
    }

    @Test
    fun givenIntentWaitingForAnswer_whenAnswerArrivesFromAnotherCoroutine_thenAwaitIdleReturns() = runKoreTest {
        val viewModel = ClockViewModel()
        viewModel.execUiIntent(intent = ClockIntent.Wait)

        backgroundScope.launch { answer.complete(value = Unit) }
        awaitIdle(owner = viewModel)

        assertTrue(actual = viewModel.pendingWork.isIdle)
        assertEquals(
            expected = 1,
            actual = viewModel.uiState.ticks,
        )
    }

    @Test
    fun givenIntentThatNeverEnds_whenAwaitIdleTimesOut_thenFailsSayingWhichViewModel() = runKoreTest {
        val viewModel = ClockViewModel()
        viewModel.execUiIntent(intent = ClockIntent.Wait)

        val error = assertFailsWith<AssertionError> {
            awaitIdle(
                owner = viewModel,
                timeout = 50.milliseconds,
            )
        }

        assertEquals(
            expected = "ClockViewModel sigue con intents en curso después de esperar 50ms " +
                "(¿falta llamar a bindKoreIntents?)",
            actual = error.message,
        )
    }

    @Test
    fun givenConditionMetLater_whenAwaitCondition_thenReturnsOnceItHolds() = runKoreTest {
        val viewModel = ClockViewModel()
        viewModel.execUiIntent(intent = ClockIntent.Wait)

        backgroundScope.launch { answer.complete(value = Unit) }
        awaitCondition { viewModel.uiState.ticks == 1 }

        assertEquals(
            expected = 1,
            actual = viewModel.uiState.ticks,
        )
    }

    @Test
    fun givenConditionNeverMet_whenAwaitConditionTimesOut_thenFailsWithMessage() = runKoreTest {
        val error = assertFailsWith<AssertionError> { awaitCondition(timeout = 50.milliseconds) { false } }

        assertEquals(
            expected = "La condición de awaitCondition no se cumplió después de esperar 50ms",
            actual = error.message,
        )
    }

    @Test
    fun givenEffectSentBeforeCollecting_whenCollectUiEffects_thenEachEffectArrivesInOrderWithoutWaiting() =
        runKoreTest {
            val viewModel = ClockViewModel()
            viewModel.execUiIntent(intent = ClockIntent.Notify(id = 1))

            val effects = collectUiEffects(handler = viewModel)
            viewModel.execUiIntent(intent = ClockIntent.Notify(id = 2))

            assertEquals(
                expected = listOf(ClockEffect.Notified(id = 1), ClockEffect.Notified(id = 2)),
                actual = effects,
            )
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
        KoreViewModel<ClockState, ClockIntent, ClockEffect>(
            savedStateHandle = SavedStateHandle(),
            defaultUiState = { ClockState() },
        ) {
        init {
            bindKoreIntents { intent ->
                when (intent) {
                    ClockIntent.Tick -> tick()
                    ClockIntent.Wait -> {
                        answer.await()
                        tick()
                    }
                    is ClockIntent.Notify -> sendUiEffect(effect = ClockEffect.Notified(id = intent.id))
                }
            }
        }

        private fun tick() = setUiState { copy(ticks = ticks + 1) }
    }
}
