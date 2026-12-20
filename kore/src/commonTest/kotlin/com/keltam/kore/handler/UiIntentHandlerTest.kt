package com.keltam.kore.handler

import com.keltam.kore.DispatcherProvider
import com.keltam.kore.PendingWork
import com.keltam.kore.UiIntent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The default [uiIntentHandler] runs each intent in its own `main` coroutine without canceling earlier ones. The
 * queue never overflows. Scope cancellation returns [PendingWork] to idle even with running or queued intents.
 * [UiIntentHandler.initialize] runs once per handler.
 *
 * A dedicated `main` test dispatcher shares the `runTest` clock. Each test can verify the dispatcher used and
 * nothing advances until `runCurrent()`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UiIntentHandlerTest {
    private sealed interface Intent : UiIntent {
        data class Say(
            val text: String,
        ) : Intent
    }

    @Test
    fun givenOwnMainDispatcher_whenIntentSent_thenRunsOnMain() = runTest {
        val dispatchers = TestDispatchers(scheduler = testScheduler)
        val handler = uiIntentHandler<Intent>(dispatchers = dispatchers)
        var interceptor: ContinuationInterceptor? = null
        handler.initialize(scope = backgroundScope) { interceptor = currentCoroutineContext()[ContinuationInterceptor] }

        handler.execUiIntent(intent = Intent.Say(text = "one"))
        runCurrent()

        assertSame(
            expected = dispatchers.main,
            actual = interceptor,
        )
    }

    @Test
    fun givenReaderNotStarted_whenBurstLargerThanChannelBufferSent_thenAllRunInOrderAndPendingWorkIdle() = runTest {
        val pendingWork = PendingWork()
        val handler =
            uiIntentHandler<Intent>(
                pendingWork = pendingWork,
                dispatchers = TestDispatchers(scheduler = testScheduler),
            )
        val ran = mutableListOf<Intent>()
        handler.initialize(scope = backgroundScope) { ran += it }
        // Exceed the default Channel buffer of 64 before starting the reader.
        val burst = List(size = BURST_SIZE) { Intent.Say(text = "intent $it") }

        burst.forEach(action = handler::execUiIntent)
        assertFalse(
            actual = pendingWork.isIdle,
            message = "Intents are still queued",
        )
        runCurrent()

        assertEquals<List<Intent>>(
            expected = burst,
            actual = ran,
        )
        assertTrue(actual = pendingWork.isIdle)
    }

    @Test
    fun givenFirstIntentSuspended_whenSecondIntentSent_thenNeitherIsCancelledAndBothFinish() = runTest {
        val pendingWork = PendingWork()
        val handler =
            uiIntentHandler<Intent>(
                pendingWork = pendingWork,
                dispatchers = TestDispatchers(scheduler = testScheduler),
            )
        val gate = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        handler.initialize(scope = backgroundScope) { intent ->
            val text = (intent as Intent.Say).text
            events += "start $text"
            if (text == "one") {
                gate.await()
            }
            events += "end $text"
        }

        handler.execUiIntent(intent = Intent.Say(text = "one"))
        runCurrent()
        handler.execUiIntent(intent = Intent.Say(text = "two"))
        runCurrent()

        assertEquals(
            expected = listOf("start one", "start two", "end two"),
            actual = events,
        )
        assertFalse(
            actual = pendingWork.isIdle,
            message = "The first intent is still running",
        )

        gate.complete(value = Unit)
        runCurrent()

        assertEquals(
            expected = listOf("start one", "start two", "end two", "end one"),
            actual = events,
        )
        assertTrue(actual = pendingWork.isIdle)
    }

    @Test
    fun givenIntentInProgress_whenScopeCancelled_thenPendingWorkIdle() = runTest {
        val pendingWork = PendingWork()
        val handler =
            uiIntentHandler<Intent>(
                pendingWork = pendingWork,
                dispatchers = TestDispatchers(scheduler = testScheduler),
            )
        val scope = CoroutineScope(context = Job())
        handler.initialize(scope = scope) { awaitCancellation() }
        handler.execUiIntent(intent = Intent.Say(text = "one"))
        runCurrent()
        assertFalse(
            actual = pendingWork.isIdle,
            message = "The intent is still running",
        )

        scope.cancel()
        runCurrent()

        assertTrue(actual = pendingWork.isIdle)
    }

    @Test
    fun givenIntentsStillQueued_whenScopeCancelled_thenNotRunAndPendingWorkIdle() = runTest {
        val pendingWork = PendingWork()
        val handler =
            uiIntentHandler<Intent>(
                pendingWork = pendingWork,
                dispatchers = TestDispatchers(scheduler = testScheduler),
            )
        val scope = CoroutineScope(context = Job())
        val ran = mutableListOf<Intent>()
        handler.initialize(scope = scope) { ran += it }
        runCurrent() // The reader is already waiting on the queue.

        handler.execUiIntent(intent = Intent.Say(text = "one"))
        handler.execUiIntent(intent = Intent.Say(text = "two"))
        handler.execUiIntent(intent = Intent.Say(text = "three"))
        scope.cancel()
        runCurrent()

        assertEquals(
            expected = emptyList(),
            actual = ran,
        )
        assertTrue(actual = pendingWork.isIdle)
    }

    @Test
    fun givenScopeCancelledBeforeReaderStarts_whenIntentsSent_thenNotRunAndPendingWorkIdle() = runTest {
        val pendingWork = PendingWork()
        val handler =
            uiIntentHandler<Intent>(
                pendingWork = pendingWork,
                dispatchers = TestDispatchers(scheduler = testScheduler),
            )
        val scope = CoroutineScope(context = Job())
        val ran = mutableListOf<Intent>()
        handler.initialize(scope = scope) { ran += it }

        handler.execUiIntent(intent = Intent.Say(text = "before"))
        scope.cancel()
        runCurrent()
        handler.execUiIntent(intent = Intent.Say(text = "after"))
        runCurrent()

        assertEquals(
            expected = emptyList(),
            actual = ran,
        )
        assertTrue(actual = pendingWork.isIdle)
    }

    @Test
    fun givenInitializedHandler_whenInitializedAgain_thenFailsWithClearMessage() = runTest {
        val handler = uiIntentHandler<Intent>(dispatchers = TestDispatchers(scheduler = testScheduler))
        handler.initialize(scope = backgroundScope) { }

        val error = assertFailsWith<IllegalStateException> { handler.initialize(scope = backgroundScope) { } }

        assertTrue(
            actual = "only once" in error.message.orEmpty(),
            message = "Message: ${error.message}",
        )
    }

    @Test
    fun givenSecondInitializeRejected_whenIntentsSent_thenAllReachTheFirstReader() = runTest {
        val handler = uiIntentHandler<Intent>(dispatchers = TestDispatchers(scheduler = testScheduler))
        val first = mutableListOf<Intent>()
        val second = mutableListOf<Intent>()
        handler.initialize(scope = backgroundScope) { first += it }
        runCatching { handler.initialize(scope = backgroundScope) { second += it } }

        handler.execUiIntent(intent = Intent.Say(text = "one"))
        handler.execUiIntent(intent = Intent.Say(text = "two"))
        runCurrent()

        assertEquals(
            expected = listOf<Intent>(Intent.Say(text = "one"), Intent.Say(text = "two")),
            actual = first,
        )
        assertEquals(
            expected = emptyList(),
            actual = second,
        )
    }

    /** Dedicated named `main` on the test clock. Nothing runs until `runCurrent()`. */
    private class TestDispatchers(
        scheduler: TestCoroutineScheduler,
    ) : DispatcherProvider {
        override val main: CoroutineDispatcher = StandardTestDispatcher(
            scheduler = scheduler,
            name = "main",
        )
    }

    private companion object {
        const val BURST_SIZE = 200
    }
}
