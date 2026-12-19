package com.keltam.kore

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.navigation.NavCommand
import com.keltam.kore.navigation.Navigator
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.collectUiEffects
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.INFINITE
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class KoreDispatchAwaitingTest {
    @Test
    fun givenActionThatEmitsAndNavigates_whenDispatched_thenReturnsStateAndKeepsDeliveries() = runKoreTest {
        val model = Model()
        model.bind { intent ->
            setUiState { State(intent.value) }
            Effect(intent.value).send()
            navigatorForAction("Model", "open", setOf(Route::class), emptySet(), currentCoroutineContext())
                .navigate(Route)
        }

        val result = model.dispatchAwaiting("set", "7", 1.seconds)
        assertEquals(State(7), result.state)
        assertEquals(listOf<UiEffect>(Effect(7)), result.effects)
        val command = assertIs<NavCommand.Navigate>(result.navigationCommands.single())
        assertEquals(Route, command.route)
        assertEquals("open", command.action)
        assertNull(result.error)
        assertEquals(command, model.navigationCommands.first())
        val delivered = CompletableDeferred<Effect>()
        val collect = backgroundScope.async { model.collectUiEffects { delivered.complete(it) } }
        assertEquals(Effect(7), delivered.await())
        collect.cancel()
    }

    @Test
    fun givenEarlierAndOverlappingDispatches_whenAwaited_thenKeepsQueueOrderAndOnlyItsOwnEffects() = runKoreTest {
        val model = Model()
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val third = CompletableDeferred<Unit>()
        val order = mutableListOf<Int>()
        model.bind { intent ->
            order += intent.value
            Effect(intent.value).send()
            if (intent.value == 3) {
                third.complete(Unit)
            }
            if (intent.value == 2) {
                entered.complete(Unit)
                finish.await()
                sendUiEffect(Effect(4))
            }
        }

        model.execUiIntent(Intent(0))
        model.dispatch("set", "1")
        val awaited = async { model.dispatchAwaiting("set", "2", 1.seconds) }
        entered.await()
        model.dispatch("set", "3")
        third.await()
        finish.complete(Unit)

        assertEquals(listOf(0, 1, 2, 3), order)
        assertEquals(listOf<UiEffect>(Effect(2), Effect(4)), awaited.await().effects)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun givenActionWithExplicitMain_whenEmittingThere_thenOnlyNavigatorOrderIsAttributed() = runKoreTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val model = Model()
            val effects = collectUiEffects(model)
            model.bind {
                withContext(Dispatchers.Main) {
                    val navigator = navigatorForAction(
                        "Model",
                        "open",
                        setOf(Route::class),
                        emptySet(),
                        currentCoroutineContext(),
                    )
                    Effect(it.value).send()
                    navigator.navigate(Route)
                }
            }

            val result = model.dispatchAwaiting("set", "7", 1.seconds)

            assertNull(result.error)
            assertEquals(emptyList(), result.effects)
            assertEquals(listOf(Effect(7)), effects)
            val command = assertIs<NavCommand.Navigate>(result.navigationCommands.single())
            assertEquals(Route, command.route)
            assertEquals(command, model.navigationCommands.first())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun givenActionWithDefaultWork_whenSendingAfterReturning_thenEffectIsAttributed() = runKoreTest {
        val model = Model()
        val effects = collectUiEffects(model)
        model.bind {
            val effect = withContext(Dispatchers.Default) { Effect(it.value) }
            effect.send()
        }

        val result = model.dispatchAwaiting("set", "7", INFINITE)

        assertNull(result.error)
        assertEquals(listOf<UiEffect>(Effect(7)), result.effects)
        assertEquals(listOf(Effect(7)), effects)
    }

    @Test
    fun givenNavigatorFromAnotherAction_whenUsedDuringAwaitedAction_thenOrderKeepsItsOrigin() = runKoreTest {
        val model = Model()
        lateinit var earlier: Navigator
        model.bind { intent ->
            if (intent.value == 1) {
                earlier = navigatorForAction(
                    "Model",
                    "earlier",
                    setOf(Route::class),
                    emptySet(),
                    currentCoroutineContext(),
                )
            } else {
                earlier.navigate(Route)
            }
        }
        model.dispatch("set", "1")
        awaitIdle(model)

        val result = model.dispatchAwaiting("set", "2", 1.seconds)

        assertNull(result.error)
        assertEquals(emptyList(), result.navigationCommands)
        assertEquals("earlier", assertIs<NavCommand.Navigate>(model.navigationCommands.first()).action)
    }

    @Test
    fun givenInvalidText_whenAwaited_thenReturnsDecodingError() = runKoreTest {
        val model = Model()
        model.bind { error("No debe ejecutar la acción") }
        val error = assertIs<KoreIntentDecodingException>(model.dispatchAwaiting("set", "mal", 1.seconds).error)
        assertEquals("No se pudo decodificar el intent (type: set)", error.message)
    }

    @Test
    fun givenRejectedInput_whenAwaited_thenReturnsValidationError() = runKoreTest {
        val model = Model()
        model.bind { error("No debe ejecutar la acción") }
        val result = model.dispatchAwaiting("set", "-1", 1.seconds)
        val error = assertIs<KoreIntentValidationException>(result.error)
        assertEquals("El intent «set» incumple sus restricciones: /value: Debe ser positivo", error.message)
        assertEquals(State(0), result.state)
    }

    @Test
    fun givenActionThatFails_whenAwaited_thenReturnsErrorAndPriorEmissions() = runKoreTest {
        val model = Model()
        model.bind {
            sendUiEffect(Effect(it.value))
            error("Falló la acción")
        }

        val result = model.dispatchAwaiting("set", "1", 1.seconds)
        assertEquals("Falló la acción", assertIs<IllegalStateException>(result.error).message)
        assertEquals(listOf<UiEffect>(Effect(1)), result.effects)
    }

    @Test
    fun givenPausedIntentQueue_whenDeadlineExpires_thenSkipsTheExpiredIntent() = runKoreTest {
        val queue = TestCoroutineScheduler()
        val previous = KoreDispatchers.provider
        KoreDispatchers.provider = object : DispatcherProvider {
            override val main = StandardTestDispatcher(queue)
        }
        val model = try {
            Model()
        } finally {
            KoreDispatchers.provider = previous
        }
        val handled = mutableListOf<Int>()
        model.bind { handled += it.value }

        val result = model.dispatchAwaiting("set", "1", 10.milliseconds)
        assertFalse(assertIs<KoreDispatchTimeoutException>(result.error).started)
        queue.runCurrent()
        assertEquals(emptyList(), handled)
        assertTrue(model.pendingWork.isIdle)

        model.dispatch("set", "1")
        queue.runCurrent()
        assertEquals(listOf(1), handled)
    }

    @Test
    fun givenSlowAction_whenDeadlineExpires_thenReturnsTimeoutAndActionCanFinish() = runKoreTest {
        val model = Model()
        model.bind {
            sendUiEffect(Effect(it.value))
            delay(20.milliseconds)
            setUiState { State(it.value) }
        }

        val result = model.dispatchAwaiting("set", "1", 10.milliseconds)
        val timeout = assertIs<KoreDispatchTimeoutException>(result.error)
        assertTrue(timeout.started)
        assertEquals("El despacho no terminó en 10ms", timeout.message)
        assertEquals(State(0), result.state)
        assertEquals(listOf<UiEffect>(Effect(1)), result.effects)
        awaitIdle(model)
        assertEquals(State(1), model.uiState)
    }

    @Test
    fun givenSuspendedAction_whenItFailsAfterDeadline_thenReportsTheError() = runKoreTest {
        val model = Model()
        val resume = CompletableDeferred<Unit>()
        val failure = IllegalStateException("Falló después del plazo")
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        try {
            model.bind {
                resume.await()
                throw failure
            }

            val result = model.dispatchAwaiting("set", "1", 10.milliseconds)
            assertTrue(assertIs<KoreDispatchTimeoutException>(result.error).started)
            assertEquals(emptyList(), errors)
            resume.complete(Unit)
            awaitIdle(model)
            // Las corrutinas pueden copiar la excepción para recuperar la traza: se compara tipo y mensaje.
            val reported = errors.single()
            assertEquals(failure::class, reported::class)
            assertEquals(failure.message, reported.message)
        } finally {
            UncaughtIntentErrors.uninstall()
        }
    }

    @Test
    fun givenValidationFailsAfterDeadline_whenItResumes_thenDoesNotReportAnUncaughtError() = runKoreTest {
        val model = Model()
        val resume = CompletableDeferred<Unit>()
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        try {
            model.bind { error("La validación debía impedir la acción") }
            val result = model.dispatchAwaiting("set", "1", 10.milliseconds) {
                resume.await()
                error("La instancia dejó de estar activa")
            }

            assertTrue(assertIs<KoreDispatchTimeoutException>(result.error).started)
            resume.complete(Unit)
            awaitIdle(model)
            assertTrue(errors.isEmpty())
        } finally {
            UncaughtIntentErrors.uninstall()
        }
    }

    private data class State(
        val value: Int,
    ) : UiState

    private data class Intent(
        val value: Int,
    ) : UiIntent

    private data class Effect(
        val value: Int,
    ) : UiEffect

    private data object Route

    private class Model : KoreViewModel<State, Intent, Effect>(SavedStateHandle(), { State(0) }) {
        fun bind(action: suspend Model.(Intent) -> Unit) {
            bindKoreIntents(
                KoreIntentDecoder { type, json ->
                    val value = json.toInt()
                    if (value < 0) {
                        throw KoreIntentValidationException(
                            type,
                            listOf(KoreIntentViolation("/value", "min", "Debe ser positivo")),
                        )
                    }
                    Intent(value)
                },
            ) { action(it) }
        }
    }
}
