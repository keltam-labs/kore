package com.keltam.kore.handler

import com.keltam.kore.UiEffect
import com.keltam.kore.UncaughtIntentErrors
import com.keltam.kore.test.collectUiEffects
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class UiEffectHandlerTest {
    private sealed interface Effect : UiEffect {
        data object Close : Effect

        data class Open(
            val id: Int,
        ) : Effect
    }

    @AfterTest fun tearDown() {
        UncaughtIntentErrors.uninstall()
    }

    @Test
    fun givenEffectsSentBeforeListening_whenListening_thenEachOneArrivesOnceInOrder() = runKoreTest {
        val handler = uiEffectHandler<Effect>()
        with(receiver = handler) {
            Effect.Open(id = 1).send()
            Effect.Close.send()
        }

        val seen = collectUiEffects(handler = handler)

        assertEquals(
            expected = listOf(Effect.Open(id = 1), Effect.Close),
            actual = seen,
        )
    }

    @Test
    fun givenEffectAlreadyReceived_whenAnotherListenerStarts_thenItDoesNotArriveAgain() = runKoreTest {
        val handler = uiEffectHandler<Effect>()
        handler.sendUiEffect(effect = Effect.Close)
        val first = mutableListOf<Effect>()
        val job = backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
            handler.collectUiEffects { first += it }
        }
        job.cancel()

        val second = collectUiEffects(handler = handler)

        assertEquals(
            expected = listOf<Effect>(element = Effect.Close),
            actual = first,
        )
        assertEquals(
            expected = emptyList(),
            actual = second,
        )
    }

    @Test
    fun givenHandlerStillRunning_whenAnotherEffectArrives_thenWaitsAndBothFinishInOrder() = runKoreTest {
        val handler = uiEffectHandler<Effect>()
        val steps = mutableListOf<String>()
        backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
            handler.collectUiEffects { effect ->
                val id = (effect as Effect.Open).id
                steps += "empieza $id"
                delay(timeMillis = HANDLE_MILLIS)
                steps += "termina $id"
            }
        }

        handler.sendUiEffect(effect = Effect.Open(id = 1))
        handler.sendUiEffect(effect = Effect.Open(id = 2))
        advanceTimeBy(delayTimeMillis = HANDLE_MILLIS / 2)

        assertEquals(
            expected = listOf(element = "empieza 1"),
            actual = steps,
        )

        advanceTimeBy(delayTimeMillis = HANDLE_MILLIS)

        assertEquals(
            expected = listOf("empieza 1", "termina 1", "empieza 2"),
            actual = steps,
        )

        advanceTimeBy(delayTimeMillis = HANDLE_MILLIS)
        runCurrent()

        assertEquals(
            expected = listOf("empieza 1", "termina 1", "empieza 2", "termina 2"),
            actual = steps,
        )
    }

    @Test
    fun givenNoListener_whenMoreEffectsThanBufferSent_thenExtraOneIsReportedAndTheRestArriveInOrder() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val handler = uiEffectHandler<Effect>()

        repeat(times = BUFFER_CAPACITY + 1) { handler.sendUiEffect(effect = Effect.Open(id = it)) }
        val seen = mutableListOf<Effect>()
        backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
            handler.collectUiEffects {
                seen +=
                    it
            }
        }

        assertEquals(
            expected = List<Effect>(size = BUFFER_CAPACITY) { Effect.Open(id = it) },
            actual = seen,
        )
        val error = assertIs<IllegalStateException>(value = recorded.single())
        assertTrue(actual = error.message.orEmpty().contains(other = "Open"))
    }

    @Test
    fun givenBufferFull_whenListenerDrainsIt_thenNewEffectsArriveWithoutReport() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val handler = uiEffectHandler<Effect>()
        repeat(times = BUFFER_CAPACITY) { handler.sendUiEffect(effect = Effect.Open(id = it)) }
        val seen = mutableListOf<Effect>()
        backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
            handler.collectUiEffects {
                seen +=
                    it
            }
        }

        handler.sendUiEffect(effect = Effect.Close)

        assertEquals<Effect>(
            expected = Effect.Close,
            actual = seen.last(),
        )
        assertEquals(
            expected = BUFFER_CAPACITY + 1,
            actual = seen.size,
        )
        assertTrue(actual = recorded.isEmpty())
    }

    private companion object {
        const val HANDLE_MILLIS = 100L
        const val BUFFER_CAPACITY = 64
    }
}
