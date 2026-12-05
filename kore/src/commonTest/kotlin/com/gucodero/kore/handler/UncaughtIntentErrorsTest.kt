package com.gucodero.kore.handler

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class UncaughtIntentErrorsTest {

    @AfterTest fun tearDown() = UncaughtIntentErrors.uninstall()

    @Test
    fun givenRecorderInstalled_whenSameErrorReportedTwiceInARow_thenRecordedOnce() {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val error = IllegalStateException("falló")

        UncaughtIntentErrors.report(error)
        UncaughtIntentErrors.report(error)

        assertEquals(listOf<Throwable>(error), recorded)
    }

    @Test
    fun givenRecorderInstalled_whenTwoDifferentErrorsReported_thenBothRecorded() {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }

        UncaughtIntentErrors.report(IllegalStateException("uno"))
        UncaughtIntentErrors.report(IllegalArgumentException("dos"))

        assertEquals(2, recorded.size)
    }
}
