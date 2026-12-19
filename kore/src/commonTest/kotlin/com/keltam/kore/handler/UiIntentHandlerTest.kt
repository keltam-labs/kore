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
 * El manejador de intents por defecto ([uiIntentHandler]): cada intent corre en su propia corrutina en `main`, sin
 * cancelar a los anteriores; la cola no descarta intents por llena; al cancelarse el scope, [PendingWork] vuelve a
 * quedar ocioso aunque haya intents en curso o en la cola; y [UiIntentHandler.initialize] se hace una sola vez por
 * handler.
 *
 * `main` es un dispatcher de test propio, distinto del de `runTest`, sobre el mismo reloj: cada test ve si el intent
 * corrió en él, y nada avanza hasta `runCurrent()`.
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

        handler.execUiIntent(intent = Intent.Say(text = "uno"))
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
        // Más que los 64 del búfer por defecto de un Channel, todos antes de que el lector arranque.
        val burst = List(size = BURST_SIZE) { Intent.Say(text = "intent $it") }

        burst.forEach(action = handler::execUiIntent)
        assertFalse(
            actual = pendingWork.isIdle,
            message = "Los intents siguen en la cola",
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
            events += "empieza $text"
            if (text == "uno") {
                gate.await()
            }
            events += "termina $text"
        }

        handler.execUiIntent(intent = Intent.Say(text = "uno"))
        runCurrent()
        handler.execUiIntent(intent = Intent.Say(text = "dos"))
        runCurrent()

        assertEquals(
            expected = listOf("empieza uno", "empieza dos", "termina dos"),
            actual = events,
        )
        assertFalse(
            actual = pendingWork.isIdle,
            message = "El primer intent sigue en curso",
        )

        gate.complete(value = Unit)
        runCurrent()

        assertEquals(
            expected = listOf("empieza uno", "empieza dos", "termina dos", "termina uno"),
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
        handler.execUiIntent(intent = Intent.Say(text = "uno"))
        runCurrent()
        assertFalse(
            actual = pendingWork.isIdle,
            message = "El intent sigue en curso",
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
        runCurrent() // El lector ya espera en la cola.

        handler.execUiIntent(intent = Intent.Say(text = "uno"))
        handler.execUiIntent(intent = Intent.Say(text = "dos"))
        handler.execUiIntent(intent = Intent.Say(text = "tres"))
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

        handler.execUiIntent(intent = Intent.Say(text = "antes"))
        scope.cancel()
        runCurrent()
        handler.execUiIntent(intent = Intent.Say(text = "después"))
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
            actual = "una sola vez" in error.message.orEmpty(),
            message = "Mensaje: ${error.message}",
        )
    }

    @Test
    fun givenSecondInitializeRejected_whenIntentsSent_thenAllReachTheFirstReader() = runTest {
        val handler = uiIntentHandler<Intent>(dispatchers = TestDispatchers(scheduler = testScheduler))
        val first = mutableListOf<Intent>()
        val second = mutableListOf<Intent>()
        handler.initialize(scope = backgroundScope) { first += it }
        runCatching { handler.initialize(scope = backgroundScope) { second += it } }

        handler.execUiIntent(intent = Intent.Say(text = "uno"))
        handler.execUiIntent(intent = Intent.Say(text = "dos"))
        runCurrent()

        assertEquals(
            expected = listOf<Intent>(Intent.Say(text = "uno"), Intent.Say(text = "dos")),
            actual = first,
        )
        assertEquals(
            expected = emptyList(),
            actual = second,
        )
    }

    /** Un `main` propio y con nombre, sobre el reloj del test: nada corre hasta `runCurrent()`. */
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
