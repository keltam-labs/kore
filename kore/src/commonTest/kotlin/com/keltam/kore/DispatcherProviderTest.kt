package com.keltam.kore

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.handler.enableUiSubstate
import com.keltam.kore.handler.isUiSubstateEnabled
import com.keltam.kore.handler.singleJobHandler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * [DispatcherProvider] is the sole view model dispatcher source. Installing [KoreDispatchers.provider] alone without
 * `Dispatchers.setMain` runs `viewModelScope`, timed substates and `singleJobHandler()` on the test dispatcher.
 * Checking the actual dispatcher or clock detects accidental `Dispatchers.Main` use even where available.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DispatcherProviderTest {
    private val previous = KoreDispatchers.provider
    private var viewModel: ProbeViewModel? = null

    @AfterTest fun tearDown() {
        viewModel?.viewModelScope?.cancel()
        KoreDispatchers.provider = previous
    }

    @Test
    fun givenOnlyDispatcherProviderInstalled_whenViewModelScopeLaunches_thenRunsOnTestDispatcher() = runTest {
        val dispatcher = installProvider()
        val viewModel = newViewModel()
        var interceptor: ContinuationInterceptor? = null

        viewModel.viewModelScope.launch { interceptor = currentCoroutineContext()[ContinuationInterceptor] }
        runCurrent()

        assertSame(
            expected = dispatcher,
            actual = interceptor,
        )
    }

    @Test
    fun givenOnlyDispatcherProviderInstalled_whenTimedSubstateEnabled_thenTimerRunsOnTestClock() = runTest {
        installProvider()
        val viewModel = newViewModel()

        viewModel.enableUiSubstate(
            value = Toast,
            duration = 1.seconds,
        )
        runCurrent()
        assertTrue(actual = viewModel.isUiSubstateEnabled<Toast>())

        advanceTimeBy(delayTimeMillis = 1_001)

        assertFalse(actual = viewModel.isUiSubstateEnabled<Toast>())
    }

    @Test
    fun givenOnlyDispatcherProviderInstalled_whenSingleJobHandlerInvoked_thenBlockRunsOnTestClock() = runTest {
        installProvider()
        val viewModel = newViewModel()
        val ran = mutableListOf<String>()

        viewModel.singleJobHandler().invoke(debounce = 500.milliseconds) { ran += "ran" }
        advanceTimeBy(delayTimeMillis = 501)

        assertEquals(
            expected = listOf(element = "ran"),
            actual = ran,
        )
    }

    @Test
    fun givenOnlyDispatcherProviderInstalled_whenIntentExecuted_thenRunsOnTestDispatcher() = runTest {
        val dispatcher = installProvider()
        var interceptor: ContinuationInterceptor? = null
        val viewModel = newViewModel().also { vm ->
            vm.bindKoreIntents { interceptor = currentCoroutineContext()[ContinuationInterceptor] }
        }

        viewModel.execUiIntent(intent = ProbeIntent)
        runCurrent()

        assertSame(
            expected = dispatcher,
            actual = interceptor,
        )
    }

    /** Install only a dispatcher backed by the test clock in [KoreDispatchers.provider]. */
    private fun TestScope.installProvider(): CoroutineDispatcher {
        val dispatcher = StandardTestDispatcher(scheduler = testScheduler)
        KoreDispatchers.provider = object : DispatcherProvider {
            override val main: CoroutineDispatcher = dispatcher
        }
        return dispatcher
    }

    private fun newViewModel(): ProbeViewModel = ProbeViewModel().also { viewModel = it }

    private data class ProbeState(
        val value: Int = 0,
    ) : UiState

    private data object ProbeIntent : UiIntent

    private sealed interface ProbeEffect : UiEffect

    private data object Toast : UiSubstate

    private class ProbeViewModel :
        KoreViewModel<ProbeState, ProbeIntent, ProbeEffect>(
            savedStateHandle = SavedStateHandle(),
            defaultUiState = { ProbeState() },
        )
}
