package com.keltam.kore

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.keltam.kore.handler.singleJobHandler
import com.keltam.kore.test.awaitCondition
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * [KoreViewModel] shares the AndroidX `viewModelScope`. External helpers such as `singleJobHandler()` use Kore's
 * dispatcher and stop when the view model is cleared, including by its `ViewModelStore`. Uncaught errors reach
 * [UncaughtIntentErrors], including `CancellationException` unrelated to intent cancellation. Canceling the intent
 * itself is expected. `AppSignalTest` covers `onSignal()` cleanup.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelScopeTest {
    @AfterTest fun tearDown() = UncaughtIntentErrors.uninstall()

    @Test
    fun givenViewModelInStore_whenStoreCleared_thenHelperLaunchedInAndroidxViewModelScopeIsCancelled() = runKoreTest {
        val store = ViewModelStore()
        val factory = viewModelFactory { initializer { ProbeViewModel() } }
        val viewModel = ViewModelProvider.create(
            store = store,
            factory = factory,
        )[ProbeViewModel::class]
        // AndroidX wraps the supplied scope with the same context, preserving the Job and dispatcher.
        assertSame(
            expected = viewModel.koreScope.coroutineContext,
            actual = viewModel.viewModelScope.coroutineContext,
        )
        val job = viewModel.viewModelScope.launch { awaitCancellation() }
        val singleJob = viewModel.singleJobHandler()
        val debounced = mutableListOf<String>()

        // Debounce uses the test clock because AndroidX shares Kore's scope on the runKoreTest dispatcher.
        singleJob(debounce = 500.milliseconds) { debounced += "before" }
        advanceTimeBy(delayTimeMillis = 501)
        singleJob(debounce = 500.milliseconds) { debounced += "after" }
        store.clear()
        advanceTimeBy(delayTimeMillis = 501)

        assertFalse(actual = job.isActive)
        assertFalse(actual = viewModel.koreScope.isActive)
        assertEquals(
            expected = listOf(element = "before"),
            actual = debounced,
        )
    }

    @Test
    fun givenErrorNobodyCatches_whenThrownInViewModelScope_thenReachesUncaughtIntentErrors() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = ProbeViewModel()

        viewModel.viewModelScope.launch { error(message = "failed") }

        awaitCondition { recorded.isNotEmpty() }
        assertIs<IllegalStateException>(value = recorded.single())
    }

    @Test
    fun givenActionThatThrows_whenIntentExecuted_thenReachesUncaughtIntentErrorsAndNextIntentStillRuns() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = ProbeViewModel().also { vm ->
            vm.bindKoreIntents { intent ->
                when (intent) {
                    ProbeIntent.Fail -> error(message = "failed")
                    ProbeIntent.Count -> vm.count()
                    ProbeIntent.Wait -> Unit
                }
            }
        }

        viewModel.execUiIntent(intent = ProbeIntent.Fail)
        viewModel.execUiIntent(intent = ProbeIntent.Count)

        awaitIdle(owner = viewModel)
        assertEquals(
            expected = 1,
            actual = recorded.size,
        )
        assertEquals(
            expected = 1,
            actual = viewModel.uiState.value,
        )
    }

    @Test
    fun givenWithTimeoutExpiringInAction_whenIntentExecuted_thenReachesUncaughtIntentErrorsAndNextIntentRuns() =
        runKoreTest {
            val recorded = mutableListOf<Throwable>()
            UncaughtIntentErrors.install { recorded += it }
            val viewModel = probeViewModel { withTimeout(timeMillis = 10) { awaitCancellation() } }

            viewModel.execUiIntent(intent = ProbeIntent.Wait)
            viewModel.execUiIntent(intent = ProbeIntent.Count)

            awaitIdle(owner = viewModel)
            assertIs<TimeoutCancellationException>(value = recorded.single())
            assertEquals(
                expected = 1,
                actual = viewModel.uiState.value,
            )
        }

    @Test
    fun givenAwaitOnCancelledDeferredInsideAction_whenIntentExecuted_thenReachesUncaughtIntentErrors() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val cancelled = CompletableDeferred<Unit>().apply { cancel() }
        val viewModel = probeViewModel { cancelled.await() }

        viewModel.execUiIntent(intent = ProbeIntent.Wait)

        awaitIdle(owner = viewModel)
        assertEquals(
            expected = 1,
            actual = recorded.size,
        )
    }

    @Test
    fun givenIntentInProgress_whenViewModelScopeCancelled_thenNothingReachesUncaughtIntentErrors() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = probeViewModel { awaitCancellation() }
        viewModel.execUiIntent(intent = ProbeIntent.Wait)

        viewModel.viewModelScope.cancel()

        awaitIdle(owner = viewModel)
        assertTrue(
            actual = recorded.isEmpty(),
            message = "Recorded: $recorded",
        )
    }

    /** A [ProbeViewModel] whose `Wait` intent runs [wait] and whose `Count` intent increments the count. */
    private fun probeViewModel(wait: suspend () -> Unit) = ProbeViewModel().also { vm ->
        vm.bindKoreIntents { intent ->
            when (intent) {
                ProbeIntent.Fail -> error(message = "failed")
                ProbeIntent.Count -> vm.count()
                ProbeIntent.Wait -> wait()
            }
        }
    }

    private data class ProbeState(
        val value: Int = 0,
    ) : UiState

    private sealed interface ProbeIntent : UiIntent {
        data object Fail : ProbeIntent

        data object Count : ProbeIntent

        data object Wait : ProbeIntent
    }

    private sealed interface ProbeEffect : UiEffect

    private class ProbeViewModel :
        KoreViewModel<ProbeState, ProbeIntent, ProbeEffect>(
            savedStateHandle = SavedStateHandle(),
            defaultUiState = {
                ProbeState()
            },
        ) {
        /** [KoreViewModel] scope visible to actions inside the class. */
        val koreScope: CoroutineScope get() = viewModelScope

        fun count() = setUiState { copy(value = value + 1) }
    }
}
