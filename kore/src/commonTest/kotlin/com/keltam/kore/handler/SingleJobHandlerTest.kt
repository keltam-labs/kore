package com.keltam.kore.handler

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class SingleJobHandlerTest {
    @Test
    fun givenTwoQuickInvocations_whenDebounceExpires_thenOnlyTheLastRuns() = runTest {
        val handler = SingleJobHandler(coroutineScope = backgroundScope)
        val executed = mutableListOf<String>()

        handler(debounce = 350.milliseconds) { executed += "primera" }
        handler(debounce = 350.milliseconds) { executed += "segunda" }

        advanceTimeBy(delayTimeMillis = 349)
        runCurrent()
        assertTrue(actual = executed.isEmpty())
        advanceTimeBy(delayTimeMillis = 1)
        runCurrent()
        assertEquals(
            expected = listOf(element = "segunda"),
            actual = executed,
        )
    }

    @Test
    fun givenPendingSearch_whenAnotherInvalidatedByConditionArrives_thenCancelsThePrevious() = runTest {
        val handler = SingleJobHandler(coroutineScope = backgroundScope)
        val executed = mutableListOf<String>()

        handler(debounce = 350.milliseconds) { executed += "primera" }
        handler(
            condition = { false },
            debounce = 350.milliseconds,
        ) { executed += "segunda" }

        advanceTimeBy(delayTimeMillis = 350)
        runCurrent()
        assertTrue(actual = executed.isEmpty())
    }

    @Test
    fun givenValidInvocation_whenScheduled_thenOnStartRunsBeforeDebounce() = runTest {
        val handler = SingleJobHandler(coroutineScope = backgroundScope)
        val states = mutableListOf<String>()

        handler(
            debounce = 350.milliseconds,
            onStart = { states += "loading" },
        ) { states += "loaded" }

        assertEquals(
            expected = listOf(element = "loading"),
            actual = states,
        )
        advanceTimeBy(delayTimeMillis = 350)
        runCurrent()
        assertEquals(
            expected = listOf("loading", "loaded"),
            actual = states,
        )
    }
}
