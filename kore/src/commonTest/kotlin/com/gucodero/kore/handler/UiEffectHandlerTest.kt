package com.gucodero.kore.handler

import com.gucodero.kore.test.runKoreTest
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
        data class Open(val id: Int) : Effect
    }

    @AfterTest fun tearDown() {
        UncaughtIntentErrors.uninstall()
    }

    @Test
    fun givenEffectsSentBeforeListening_whenListening_thenEachOneArrivesOnceInOrder() = runKoreTest {
        val handler = uiEffectHandler<Effect>()
        with(handler) {
            Effect.Open(id = 1).send()
            Effect.Close.send()
        }
        val seen = mutableListOf<Effect>()

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { handler.collectUiEffects { seen += it } }

        assertEquals(listOf(Effect.Open(id = 1), Effect.Close), seen)
    }

    @Test
    fun givenEffectAlreadyReceived_whenAnotherListenerStarts_thenItDoesNotArriveAgain() = runKoreTest {
        val handler = uiEffectHandler<Effect>()
        handler.sendUiEffect(Effect.Close)
        val first = mutableListOf<Effect>()
        val second = mutableListOf<Effect>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { handler.collectUiEffects { first += it } }
        job.cancel()

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { handler.collectUiEffects { second += it } }

        assertEquals(listOf<Effect>(Effect.Close), first)
        assertEquals(emptyList(), second)
    }

    @Test
    fun givenHandlerStillRunning_whenAnotherEffectArrives_thenWaitsAndBothFinishInOrder() = runKoreTest {
        val handler = uiEffectHandler<Effect>()
        val steps = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            handler.collectUiEffects { effect ->
                val id = (effect as Effect.Open).id
                steps += "empieza $id"
                delay(HANDLE_MILLIS)
                steps += "termina $id"
            }
        }

        handler.sendUiEffect(Effect.Open(id = 1))
        handler.sendUiEffect(Effect.Open(id = 2))
        advanceTimeBy(HANDLE_MILLIS / 2)

        assertEquals(listOf("empieza 1"), steps)

        advanceTimeBy(HANDLE_MILLIS)

        assertEquals(listOf("empieza 1", "termina 1", "empieza 2"), steps)

        advanceTimeBy(HANDLE_MILLIS)
        runCurrent()

        assertEquals(listOf("empieza 1", "termina 1", "empieza 2", "termina 2"), steps)
    }

    @Test
    fun givenNoListener_whenMoreEffectsThanBufferSent_thenExtraOneIsReportedAndTheRestArriveInOrder() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val handler = uiEffectHandler<Effect>()

        repeat(BUFFER_CAPACITY + 1) { handler.sendUiEffect(Effect.Open(id = it)) }
        val seen = mutableListOf<Effect>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { handler.collectUiEffects { seen += it } }

        assertEquals(List<Effect>(BUFFER_CAPACITY) { Effect.Open(id = it) }, seen)
        val error = assertIs<IllegalStateException>(recorded.single())
        assertTrue(error.message.orEmpty().contains("Open"))
    }

    @Test
    fun givenBufferFull_whenListenerDrainsIt_thenNewEffectsArriveWithoutReport() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val handler = uiEffectHandler<Effect>()
        repeat(BUFFER_CAPACITY) { handler.sendUiEffect(Effect.Open(id = it)) }
        val seen = mutableListOf<Effect>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { handler.collectUiEffects { seen += it } }

        handler.sendUiEffect(Effect.Close)

        assertEquals<Effect>(Effect.Close, seen.last())
        assertEquals(BUFFER_CAPACITY + 1, seen.size)
        assertTrue(recorded.isEmpty())
    }

    private companion object {
        const val HANDLE_MILLIS = 100L
        const val BUFFER_CAPACITY = 64
    }
}
