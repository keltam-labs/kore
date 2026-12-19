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
        val dispatchers = TestDispatchers(testScheduler)
        val handler = uiIntentHandler<Intent>(dispatchers = dispatchers)
        var interceptor: ContinuationInterceptor? = null
        handler.initialize(backgroundScope) { interceptor = currentCoroutineContext()[ContinuationInterceptor] }

        handler.execUiIntent(Intent.Say("uno"))
        runCurrent()

        assertSame(dispatchers.main, interceptor)
    }

    @Test
    fun givenReaderNotStarted_whenBurstLargerThanChannelBufferSent_thenAllRunInOrderAndPendingWorkIdle() = runTest {
        val pendingWork = PendingWork()
        val handler = uiIntentHandler<Intent>(pendingWork, TestDispatchers(testScheduler))
        val ran = mutableListOf<Intent>()
        handler.initialize(backgroundScope) { ran += it }
        // Más que los 64 del búfer por defecto de un Channel, todos antes de que el lector arranque.
        val burst = List(BURST_SIZE) { Intent.Say("intent $it") }

        burst.forEach(handler::execUiIntent)
        assertFalse(pendingWork.isIdle, "Los intents siguen en la cola")
        runCurrent()

        assertEquals<List<Intent>>(burst, ran)
        assertTrue(pendingWork.isIdle)
    }

    @Test
    fun givenFirstIntentSuspended_whenSecondIntentSent_thenNeitherIsCancelledAndBothFinish() = runTest {
        val pendingWork = PendingWork()
        val handler = uiIntentHandler<Intent>(pendingWork, TestDispatchers(testScheduler))
        val gate = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        handler.initialize(backgroundScope) { intent ->
            val text = (intent as Intent.Say).text
            events += "empieza $text"
            if (text == "uno") {
                gate.await()
            }
            events += "termina $text"
        }

        handler.execUiIntent(Intent.Say("uno"))
        runCurrent()
        handler.execUiIntent(Intent.Say("dos"))
        runCurrent()

        assertEquals(listOf("empieza uno", "empieza dos", "termina dos"), events)
        assertFalse(pendingWork.isIdle, "El primer intent sigue en curso")

        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf("empieza uno", "empieza dos", "termina dos", "termina uno"), events)
        assertTrue(pendingWork.isIdle)
    }

    @Test
    fun givenIntentInProgress_whenScopeCancelled_thenPendingWorkIdle() = runTest {
        val pendingWork = PendingWork()
        val handler = uiIntentHandler<Intent>(pendingWork, TestDispatchers(testScheduler))
        val scope = CoroutineScope(Job())
        handler.initialize(scope) { awaitCancellation() }
        handler.execUiIntent(Intent.Say("uno"))
        runCurrent()
        assertFalse(pendingWork.isIdle, "El intent sigue en curso")

        scope.cancel()
        runCurrent()

        assertTrue(pendingWork.isIdle)
    }

    @Test
    fun givenIntentsStillQueued_whenScopeCancelled_thenNotRunAndPendingWorkIdle() = runTest {
        val pendingWork = PendingWork()
        val handler = uiIntentHandler<Intent>(pendingWork, TestDispatchers(testScheduler))
        val scope = CoroutineScope(Job())
        val ran = mutableListOf<Intent>()
        handler.initialize(scope) { ran += it }
        runCurrent() // El lector ya espera en la cola.

        handler.execUiIntent(Intent.Say("uno"))
        handler.execUiIntent(Intent.Say("dos"))
        handler.execUiIntent(Intent.Say("tres"))
        scope.cancel()
        runCurrent()

        assertEquals(emptyList(), ran)
        assertTrue(pendingWork.isIdle)
    }

    @Test
    fun givenScopeCancelledBeforeReaderStarts_whenIntentsSent_thenNotRunAndPendingWorkIdle() = runTest {
        val pendingWork = PendingWork()
        val handler = uiIntentHandler<Intent>(pendingWork, TestDispatchers(testScheduler))
        val scope = CoroutineScope(Job())
        val ran = mutableListOf<Intent>()
        handler.initialize(scope) { ran += it }

        handler.execUiIntent(Intent.Say("antes"))
        scope.cancel()
        runCurrent()
        handler.execUiIntent(Intent.Say("después"))
        runCurrent()

        assertEquals(emptyList(), ran)
        assertTrue(pendingWork.isIdle)
    }

    @Test
    fun givenInitializedHandler_whenInitializedAgain_thenFailsWithClearMessage() = runTest {
        val handler = uiIntentHandler<Intent>(dispatchers = TestDispatchers(testScheduler))
        handler.initialize(backgroundScope) { }

        val error = assertFailsWith<IllegalStateException> { handler.initialize(backgroundScope) { } }

        assertTrue("una sola vez" in error.message.orEmpty(), "Mensaje: ${error.message}")
    }

    @Test
    fun givenSecondInitializeRejected_whenIntentsSent_thenAllReachTheFirstReader() = runTest {
        val handler = uiIntentHandler<Intent>(dispatchers = TestDispatchers(testScheduler))
        val first = mutableListOf<Intent>()
        val second = mutableListOf<Intent>()
        handler.initialize(backgroundScope) { first += it }
        runCatching { handler.initialize(backgroundScope) { second += it } }

        handler.execUiIntent(Intent.Say("uno"))
        handler.execUiIntent(Intent.Say("dos"))
        runCurrent()

        assertEquals(listOf<Intent>(Intent.Say("uno"), Intent.Say("dos")), first)
        assertEquals(emptyList(), second)
    }

    /** Un `main` propio y con nombre, sobre el reloj del test: nada corre hasta `runCurrent()`. */
    private class TestDispatchers(
        scheduler: TestCoroutineScheduler,
    ) : DispatcherProvider {
        override val main: CoroutineDispatcher = StandardTestDispatcher(
            scheduler,
            name = "main",
        )
    }

    private companion object {
        const val BURST_SIZE = 200
    }
}
