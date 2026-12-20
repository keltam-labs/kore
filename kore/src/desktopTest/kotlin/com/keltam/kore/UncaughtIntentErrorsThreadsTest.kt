package com.keltam.kore

import java.util.Collections
import java.util.concurrent.CyclicBarrier
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Concurrent reports of the same error to [UncaughtIntentErrors] across threads are recorded once. Desktop only
 * because JS and Wasm lack threads here.
 */
class UncaughtIntentErrorsThreadsTest {
    private val recorded: MutableList<Throwable> = Collections.synchronizedList(mutableListOf())
    private val originalDefaultRecorder = UncaughtIntentErrors.defaultRecorder

    @BeforeTest fun setUp() {
        UncaughtIntentErrors.defaultRecorder = { recorded += it }
    }

    @AfterTest fun tearDown() {
        UncaughtIntentErrors.uninstall()
        UncaughtIntentErrors.defaultRecorder = originalDefaultRecorder
    }

    @Test
    fun givenSameErrorReportedFromSeveralThreadsAtOnce_whenRecorded_thenRecordedOnce() {
        val errors = List(size = ROUNDS) { round -> IllegalStateException("failed $round") }
        val barrier = CyclicBarrier(THREADS)

        List(size = THREADS) {
            thread {
                errors.forEach { error ->
                    barrier.await()
                    UncaughtIntentErrors.report(error = error)
                }
            }
        }.forEach { it.join() }

        assertEquals(
            expected = errors,
            actual = recorded.toList(),
        )
    }

    private companion object {
        const val THREADS = 8
        const val ROUNDS = 2_000
    }
}
