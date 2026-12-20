package com.keltam.kore.test

import com.keltam.kore.DispatcherProvider
import com.keltam.kore.KoreDispatchers
import com.keltam.kore.KoreViewModel
import com.keltam.kore.PendingWork
import com.keltam.kore.PendingWorkOwner
import com.keltam.kore.UiEffect
import com.keltam.kore.handler.UiEffectHandler
import com.keltam.kore.navigation.NavCommand
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.reflect.KClass
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Runs a view model test with `runTest`. During [testBody], [KoreDispatchers.provider] uses an
 * `UnconfinedTestDispatcher` on `main` with the test clock (`testScheduler`). Restores the previous provider even on
 * failure.
 *
 * ```kotlin
 * @Test
 * fun givenSession_whenClose_thenSendsClosed() = runKoreTest {
 *     val viewModel = SessionViewModel(SavedStateHandle(), FakeSessions())
 *     viewModel.bindKoreIntents { intent -> dispatchSessionViewModelIntent(viewModel, intent) }
 *
 *     viewModel.execUiIntent(SessionUiIntent.Close)
 *     awaitIdle(viewModel)
 *
 *     assertEquals(SessionUiState(open = false), viewModel.uiState)
 * }
 * ```
 *
 * Construct the view model inside the block. It captures the provider at construction and keeps it for its lifetime.
 *
 * Each intent starts inside `execUiIntent` and runs until its first suspension without advancing time. The
 * `viewModelScope`, timed substates and `singleJobHandler()` use the test clock. Advance them with `advanceTimeBy`
 * and `runCurrent`. While the test waits, `runTest` skips their delays.
 *
 * After suspension, execution continues on the resuming thread, potentially a Default worker after
 * `withContext(Dispatchers.Default)`. To check what runs on `main`, install a [DispatcherProvider] with a dispatcher
 * distinct from the one used by `runTest`.
 *
 * Kore does not need `Dispatchers.Main`. If your code launches there directly, call
 * `Dispatchers.setMain(StandardTestDispatcher())` before the test and `Dispatchers.resetMain()` afterward.
 *
 * When the block ends, `runTest` drains pending work on the test clock. Cancel `viewModelScope` first if it polls
 * indefinitely with `delay`. Tests that change the process-wide [KoreDispatchers.provider] must run sequentially.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public fun runKoreTest(testBody: suspend TestScope.() -> Unit): TestResult = runTest {
    // Replace and restore the provider inside runTest. On js and wasmJs runTest returns a promise,
    // so an outer finally would restore the provider before the test runs.
    val previous = KoreDispatchers.provider
    KoreDispatchers.provider = TestDispatchers(dispatcher = UnconfinedTestDispatcher(scheduler = testScheduler))
    try {
        testBody()
    } finally {
        KoreDispatchers.provider = previous
    }
}

/**
 * Waits for [owner] (a `KoreViewModel`) to finish all intents tracked by [PendingWork], from submission through
 * completion of each coroutine and its children. After [timeout], throws an `AssertionError` suggesting a common
 * cause, a manually constructed view model missing `bindKoreIntents` whose intents remain queued.
 *
 * Returns immediately if idle. Otherwise uses real time because an intent may be waiting for another thread via
 * `withContext(Dispatchers.Default)` and virtual time would expire immediately. While suspended, `runTest` advances
 * the test clock. Inspect timed substates before waiting if they might expire.
 */
public suspend fun awaitIdle(
    owner: PendingWorkOwner,
    timeout: Duration = DEFAULT_AWAIT_TIMEOUT,
) {
    if (owner.pendingWork.isIdle) {
        return
    }
    val idle = withContext(context = Dispatchers.Default) {
        withTimeoutOrNull(timeout = timeout) { owner.pendingWork.awaitIdle() }
    }
    if (idle == null) {
        throw AssertionError(
            "${owner::class.simpleName} still has pending intents after waiting $timeout " +
                "(did you forget to call bindKoreIntents?)",
        )
    }
}

/**
 * Waits for [condition] to observe the expected state, effect, `UncaughtIntentErrors` report or signal. Throws an
 * `AssertionError` after [timeout]. Returns immediately if already satisfied, otherwise polls every few real
 * milliseconds on `Dispatchers.Default` for the same reason as [awaitIdle].
 *
 * Use for work outside intent tracking, such as separate `viewModelScope` launches. For pending intents, [awaitIdle]
 * gives a more specific failure message.
 */
public suspend fun awaitCondition(
    timeout: Duration = DEFAULT_AWAIT_TIMEOUT,
    condition: () -> Boolean,
) {
    if (condition()) {
        return
    }
    val met = withContext(context = Dispatchers.Default) {
        withTimeoutOrNull(timeout = timeout) {
            while (!condition()) delay(duration = POLL_INTERVAL)
        }
    }
    if (met == null) {
        throw AssertionError("awaitCondition was not satisfied after waiting $timeout")
    }
}

/**
 * Collects effects from [handler] (a `KoreViewModel`) until the test ends, returning a list that grows in arrival
 * order.
 *
 * ```kotlin
 * val effects = collectUiEffects(viewModel)
 * viewModel.execUiIntent(SessionUiIntent.Close)
 * awaitIdle(viewModel)
 * assertEquals(listOf<SessionUiEffect>(SessionUiEffect.Closed), effects)
 * ```
 *
 * Collection runs in the test's `backgroundScope` with an `UnconfinedTestDispatcher` on the test clock. Effects
 * appear immediately without advancing time, including earlier effects waiting for a receiver. Each effect is
 * delivered once, so another `viewModel.collectUiEffects { }` collector would split deliveries with this list.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public fun <E : UiEffect> TestScope.collectUiEffects(handler: UiEffectHandler<E>): List<E> {
    val effects = mutableListOf<E>()
    backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
        handler.collectUiEffects { effect -> effects += effect }
    }
    return effects
}

/** Collects navigation commands in the test's background scope, including pending commands. */
@OptIn(ExperimentalCoroutinesApi::class)
public fun TestScope.collectNavigation(viewModel: KoreViewModel<*, *, *>): NavigationAssertions {
    val pending = ArrayDeque<NavCommand>()
    backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
        viewModel.navigationCommands.collect { pending.addLast(element = it) }
    }
    return NavigationAssertions(pending = pending)
}

/** Checks commands in emission order. Each match consumes the first pending command. */
public class NavigationAssertions internal constructor(
    private val pending: ArrayDeque<NavCommand>,
) {
    /** Checks that the next command opens [route]. */
    public fun assertNavigated(route: Any): Unit =
        assertNext(expected = "Navigate($route)") { it is NavCommand.Navigate && it.route == route }

    /** Checks that the next command goes back with [result]. */
    public fun assertBack(result: Any? = null): Unit =
        assertNext(expected = "Back($result)") { it is NavCommand.Back && it.result == result }

    /** Checks that the next command goes back to [route] with the specified [inclusive] value. */
    public fun assertBackTo(
        route: KClass<*>,
        inclusive: Boolean = false,
    ): Unit = assertNext(expected = "BackTo(${route.simpleName}, inclusive=$inclusive)") {
        it is NavCommand.BackTo && it.route == route && it.inclusive == inclusive
    }

    /** Checks that the next command goes back to [R] with the specified [inclusive] value. */
    public inline fun <reified R : Any> assertBackTo(inclusive: Boolean = false): Unit = assertBackTo(
        route = R::class,
        inclusive = inclusive,
    )

    /** Checks that the next command replaces the back stack with [route]. */
    public fun assertReplacedAll(route: Any): Unit =
        assertNext(expected = "ReplaceAll($route)") { it is NavCommand.ReplaceAll && it.route == route }

    /** Checks that no commands remain unverified. */
    public fun assertNoNavigation(): Unit {
        val actual = pending.firstOrNull() ?: return
        throw AssertionError("Expected no navigation but received $actual")
    }

    private fun assertNext(
        expected: String,
        matches: (NavCommand) -> Boolean,
    ) {
        val actual =
            pending.firstOrNull() ?: throw AssertionError("Expected $expected but received no command")
        if (!matches(actual)) {
            throw AssertionError("Expected $expected but received $actual")
        }
        pending.removeFirst()
    }
}

private class TestDispatchers(
    dispatcher: CoroutineDispatcher,
) : DispatcherProvider {
    override val main: CoroutineDispatcher = dispatcher
}

private val DEFAULT_AWAIT_TIMEOUT = 10.seconds

private val POLL_INTERVAL = 5.milliseconds
