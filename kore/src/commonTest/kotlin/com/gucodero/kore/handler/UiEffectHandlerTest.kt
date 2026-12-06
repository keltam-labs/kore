package com.gucodero.kore.handler

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class UiEffectHandlerTest {

    private sealed interface Effect : UiEffect {
        data object Close : Effect
        data class Open(val id: Int) : Effect
    }

    @Test
    fun givenEffectsSentBeforeListening_whenListening_thenEachOneArrivesOnceInOrder() = runTest {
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
    fun givenEffectAlreadyReceived_whenAnotherListenerStarts_thenItDoesNotArriveAgain() = runTest {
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
}
