package com.keltam.kore

import java.util.Collections
import java.util.concurrent.CyclicBarrier
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [UncaughtIntentErrors] se usa desde cualquier hilo: el mismo error informado desde varios hilos a la vez se registra
 * una sola vez. Es de escritorio porque en JS y Wasm no hay hilos.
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
        val errors = List(size = ROUNDS) { round -> IllegalStateException("falló $round") }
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
