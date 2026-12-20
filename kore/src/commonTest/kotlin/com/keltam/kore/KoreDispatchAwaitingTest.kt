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
            setUiState { State(value = intent.value) }
            Effect(value = intent.value).send()
            navigatorForAction(
                viewModel = "Model",
                action = "open",
                navigatesTo = setOf(element = Route::class),
                returnsResult = emptySet(),
                context = currentCoroutineContext(),
            ).navigate(route = Route)
        }

        val result = model.dispatchAwaiting(
            type = "set",
            json = "7",
            timeout = 1.seconds,
        )
        assertEquals(
            expected = State(value = 7),
            actual = result.state,
        )
        assertEquals(
            expected = listOf<UiEffect>(element = Effect(value = 7)),
            actual = result.effects,
        )
        val command = assertIs<NavCommand.Navigate>(value = result.navigationCommands.single())
        assertEquals(
            expected = Route,
            actual = command.route,
        )
        assertEquals(
            expected = "open",
            actual = command.action,
        )
        assertNull(actual = result.error)
        assertEquals(
            expected = command,
            actual = model.navigationCommands.first(),
        )
        val delivered = CompletableDeferred<Effect>()
        val collect = backgroundScope.async { model.collectUiEffects { delivered.complete(value = it) } }
        assertEquals(
            expected = Effect(value = 7),
            actual = delivered.await(),
        )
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
            Effect(value = intent.value).send()
            if (intent.value == 3) {
                third.complete(value = Unit)
            }
            if (intent.value == 2) {
                entered.complete(value = Unit)
                finish.await()
                sendUiEffect(effect = Effect(value = 4))
            }
        }

        model.execUiIntent(intent = Intent(value = 0))
        model.dispatch(
            type = "set",
            json = "1",
        )
        val awaited = async {
            model.dispatchAwaiting(
                type = "set",
                json = "2",
                timeout = 1.seconds,
            )
        }
        entered.await()
        model.dispatch(
            type = "set",
            json = "3",
        )
        third.await()
        finish.complete(value = Unit)

        assertEquals(
            expected = listOf(0, 1, 2, 3),
            actual = order,
        )
        assertEquals(
            expected = listOf<UiEffect>(Effect(value = 2), Effect(value = 4)),
            actual = awaited.await().effects,
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun givenActionWithExplicitMain_whenEmittingThere_thenOnlyNavigatorOrderIsAttributed() = runKoreTest {
        Dispatchers.setMain(dispatcher = StandardTestDispatcher(scheduler = testScheduler))
        try {
            val model = Model()
            val effects = collectUiEffects(handler = model)
            model.bind {
                withContext(context = Dispatchers.Main) {
                    val navigator = navigatorForAction(
                        viewModel = "Model",
                        action = "open",
                        navigatesTo = setOf(element = Route::class),
                        returnsResult = emptySet(),
                        context = currentCoroutineContext(),
                    )
                    Effect(value = it.value).send()
                    navigator.navigate(route = Route)
                }
            }

            val result = model.dispatchAwaiting(
                type = "set",
                json = "7",
                timeout = 1.seconds,
            )

            assertNull(actual = result.error)
            assertEquals(
                expected = emptyList(),
                actual = result.effects,
            )
            assertEquals(
                expected = listOf(element = Effect(value = 7)),
                actual = effects,
            )
            val command = assertIs<NavCommand.Navigate>(value = result.navigationCommands.single())
            assertEquals(
                expected = Route,
                actual = command.route,
            )
            assertEquals(
                expected = command,
                actual = model.navigationCommands.first(),
            )
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun givenActionWithDefaultWork_whenSendingAfterReturning_thenEffectIsAttributed() = runKoreTest {
        val model = Model()
        val effects = collectUiEffects(handler = model)
        model.bind {
            val effect = withContext(context = Dispatchers.Default) { Effect(value = it.value) }
            effect.send()
        }

        val result = model.dispatchAwaiting(
            type = "set",
            json = "7",
            timeout = INFINITE,
        )

        assertNull(actual = result.error)
        assertEquals(
            expected = listOf<UiEffect>(element = Effect(value = 7)),
            actual = result.effects,
        )
        assertEquals(
            expected = listOf(element = Effect(value = 7)),
            actual = effects,
        )
    }

    @Test
    fun givenNavigatorFromAnotherAction_whenUsedDuringAwaitedAction_thenOrderKeepsItsOrigin() = runKoreTest {
        val model = Model()
        lateinit var earlier: Navigator
        model.bind { intent ->
            if (intent.value == 1) {
                earlier = navigatorForAction(
                    viewModel = "Model",
                    action = "earlier",
                    navigatesTo = setOf(element = Route::class),
                    returnsResult = emptySet(),
                    context = currentCoroutineContext(),
                )
            } else {
                earlier.navigate(route = Route)
            }
        }
        model.dispatch(
            type = "set",
            json = "1",
        )
        awaitIdle(owner = model)

        val result = model.dispatchAwaiting(
            type = "set",
            json = "2",
            timeout = 1.seconds,
        )

        assertNull(actual = result.error)
        assertEquals(
            expected = emptyList(),
            actual = result.navigationCommands,
        )
        assertEquals(
            expected = "earlier",
            actual = assertIs<NavCommand.Navigate>(value = model.navigationCommands.first()).action,
        )
    }

    @Test
    fun givenInvalidText_whenAwaited_thenReturnsDecodingError() = runKoreTest {
        val model = Model()
        model.bind { error(message = "The action must not run") }
        val error =
            assertIs<KoreIntentDecodingException>(
                value = model
                    .dispatchAwaiting(
                        type = "set",
                        json = "invalid",
                        timeout = 1.seconds,
                    ).error,
            )
        assertEquals(
            expected = "Could not decode the intent (type: set)",
            actual = error.message,
        )
    }

    @Test
    fun givenRejectedInput_whenAwaited_thenReturnsValidationError() = runKoreTest {
        val model = Model()
        model.bind { error(message = "The action must not run") }
        val result = model.dispatchAwaiting(
            type = "set",
            json = "-1",
            timeout = 1.seconds,
        )
        assertFalse(actual = result.mayHaveRun)
        val error = assertIs<KoreIntentValidationException>(value = result.error)
        assertEquals(
            expected = "Intent 'set' violates its constraints: /value: Must be positive",
            actual = error.message,
        )
        assertEquals(
            expected = State(value = 0),
            actual = result.state,
        )
    }

    @Test
    fun givenActionThatFails_whenAwaited_thenReturnsErrorAndPriorEmissions() = runKoreTest {
        val model = Model()
        model.bind {
            sendUiEffect(effect = Effect(value = it.value))
            error(message = "Action failed")
        }

        val result = model.dispatchAwaiting(
            type = "set",
            json = "1",
            timeout = 1.seconds,
        )
        assertEquals(
            expected = "Action failed",
            actual = assertIs<IllegalStateException>(value = result.error).message,
        )
        assertEquals(
            expected = listOf<UiEffect>(element = Effect(value = 1)),
            actual = result.effects,
        )
    }

    @Test
    fun givenPausedIntentQueue_whenDeadlineExpires_thenSkipsTheExpiredIntent() = runKoreTest {
        val queue = TestCoroutineScheduler()
        val model = modelOnQueue(queue = queue)
        val handled = mutableListOf<Int>()
        model.bind { handled += it.value }

        val result = model.dispatchAwaiting(
            type = "set",
            json = "1",
            timeout = 10.milliseconds,
        )
        assertFalse(actual = result.mayHaveRun)
        assertTrue(actual = result.timedOut)
        assertFalse(actual = assertIs<KoreDispatchTimeoutException>(value = result.error).started)
        queue.runCurrent()
        assertEquals(
            expected = emptyList(),
            actual = handled,
        )
        assertTrue(actual = model.pendingWork.isIdle)

        model.dispatch(
            type = "set",
            json = "1",
        )
        queue.runCurrent()
        assertEquals(
            expected = listOf(element = 1),
            actual = handled,
        )
    }

    @Test
    fun givenTimeoutThrownByAction_whenDispatched_thenOwnDeadlineDidNotExpire() = runKoreTest {
        val model = Model()
        val nested = KoreDispatchTimeoutException(
            timeout = 10.milliseconds,
            started = true,
        )
        model.bind { throw nested }

        val result = model.dispatchAwaiting(
            type = "set",
            json = "1",
            timeout = 1.seconds,
        )
        assertTrue(actual = result.mayHaveRun)
        assertFalse(actual = result.timedOut)
        assertEquals(
            expected = nested,
            actual = result.error,
        )
    }

    @Test
    fun givenNestedTimeout_whenCallerCancelsBeforeReceivingResult_thenReportsItOnce() = runKoreTest {
        val queue = TestCoroutineScheduler()
        val model = modelOnQueue(queue = queue)
        val nested = KoreDispatchTimeoutException(
            timeout = 10.milliseconds,
            started = true,
        )
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        try {
            model.bind { throw nested }
            val caller = async {
                model.dispatchAwaiting(
                    type = "set",
                    json = "1",
                    timeout = INFINITE,
                )
            }
            testScheduler.runCurrent()
            assertFalse(actual = model.pendingWork.isIdle)
            // La cola completa el resultado sin reanudar al llamador en su planificador.
            queue.runCurrent()
            assertTrue(actual = model.pendingWork.isIdle)
            assertTrue(actual = caller.isActive)
            assertTrue(actual = errors.isEmpty())

            caller.cancel()
            testScheduler.runCurrent()
            assertTrue(actual = caller.isCancelled)
            assertEquals(
                expected = nested,
                actual = errors.single(),
            )
        } finally {
            UncaughtIntentErrors.uninstall()
        }
    }

    @Test
    fun givenSlowAction_whenDeadlineExpires_thenReturnsTimeoutAndActionCanFinish() = runKoreTest {
        val model = Model()
        model.bind {
            sendUiEffect(effect = Effect(value = it.value))
            delay(duration = 20.milliseconds)
            setUiState { State(value = it.value) }
        }

        val result = model.dispatchAwaiting(
            type = "set",
            json = "1",
            timeout = 10.milliseconds,
        )
        val timeout = assertIs<KoreDispatchTimeoutException>(value = result.error)
        assertTrue(actual = result.mayHaveRun)
        assertTrue(actual = result.timedOut)
        assertTrue(actual = timeout.started)
        assertEquals(
            expected = "Dispatch did not finish within 10ms",
            actual = timeout.message,
        )
        assertEquals(
            expected = State(value = 0),
            actual = result.state,
        )
        assertEquals(
            expected = listOf<UiEffect>(element = Effect(value = 1)),
            actual = result.effects,
        )
        awaitIdle(owner = model)
        assertEquals(
            expected = State(value = 1),
            actual = model.uiState,
        )
    }

    @Test
    fun givenSuspendedAction_whenItFailsAfterDeadline_thenReportsTheError() = runKoreTest {
        val model = Model()
        val resume = CompletableDeferred<Unit>()
        val failure = IllegalStateException("Failed after the deadline")
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        try {
            model.bind {
                resume.await()
                throw failure
            }

            val result = model.dispatchAwaiting(
                type = "set",
                json = "1",
                timeout = 10.milliseconds,
            )
            assertTrue(actual = assertIs<KoreDispatchTimeoutException>(value = result.error).started)
            assertEquals(
                expected = emptyList(),
                actual = errors,
            )
            resume.complete(value = Unit)
            awaitIdle(owner = model)
            // Coroutines may copy exceptions during stack trace recovery, so compare type and message.
            val reported = errors.single()
            assertEquals(
                expected = failure::class,
                actual = reported::class,
            )
            assertEquals(
                expected = failure.message,
                actual = reported.message,
            )
        } finally {
            UncaughtIntentErrors.uninstall()
        }
    }

    @Test
    fun givenValidationFailsAfterDeadline_whenItResumes_thenDoesNotReportAnUncaughtError() = runKoreTest {
        val model = Model()
        val resume = CompletableDeferred<Unit>()
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        try {
            model.bind { error(message = "Validation should have prevented the action") }
            val result = model.dispatchAwaiting(
                type = "set",
                json = "1",
                timeout = 10.milliseconds,
            ) {
                resume.await()
                error(message = "The instance is no longer active")
            }

            assertTrue(actual = assertIs<KoreDispatchTimeoutException>(value = result.error).started)
            resume.complete(value = Unit)
            awaitIdle(owner = model)
            assertTrue(actual = errors.isEmpty())
        } finally {
            UncaughtIntentErrors.uninstall()
        }
    }

    private fun modelOnQueue(queue: TestCoroutineScheduler): Model {
        val previous = KoreDispatchers.provider
        KoreDispatchers.provider = object : DispatcherProvider {
            override val main = StandardTestDispatcher(scheduler = queue)
        }
        return try {
            Model()
        } finally {
            KoreDispatchers.provider = previous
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

    private class Model :
        KoreViewModel<State, Intent, Effect>(
            savedStateHandle = SavedStateHandle(),
            defaultUiState = { State(value = 0) },
        ) {
        fun bind(action: suspend Model.(Intent) -> Unit) {
            bindKoreIntents(
                decoder = KoreIntentDecoder { type, json ->
                    val value = json.toInt()
                    if (value < 0) {
                        throw KoreIntentValidationException(
                            type = type,
                            violations = listOf(
                                element = KoreIntentViolation(
                                    field = "/value",
                                    rule = "min",
                                    message = "Must be positive",
                                ),
                            ),
                        )
                    }
                    Intent(value = value)
                },
            ) { action(it) }
        }
    }
}
