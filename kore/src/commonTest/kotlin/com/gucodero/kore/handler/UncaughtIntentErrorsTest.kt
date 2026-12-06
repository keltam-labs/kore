package com.gucodero.kore.handler

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UncaughtIntentErrorsTest {

    /** Lo que llega al registro por defecto. Se reemplaza para no imprimir trazas en la salida de los tests. */
    private val recordedByDefault = mutableListOf<Throwable>()
    private val originalDefaultRecorder = UncaughtIntentErrors.defaultRecorder

    @BeforeTest fun setUp() {
        UncaughtIntentErrors.defaultRecorder = { recordedByDefault += it }
    }

    @AfterTest fun tearDown() {
        UncaughtIntentErrors.uninstall()
        UncaughtIntentErrors.defaultRecorder = originalDefaultRecorder
    }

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

    @Test
    fun givenRecorderInstalled_whenErrorReported_thenDefaultRecorderNotCalled() {
        UncaughtIntentErrors.install {}

        UncaughtIntentErrors.report(IllegalStateException("falló"))

        assertTrue(recordedByDefault.isEmpty())
    }

    @Test
    fun givenNoRecorderInstalled_whenErrorReported_thenReachesDefaultRecorder() {
        val error = IllegalStateException("falló")

        UncaughtIntentErrors.report(error)

        assertEquals(listOf<Throwable>(error), recordedByDefault)
    }

    @Test
    fun givenRecorderUninstalled_whenErrorReported_thenReachesDefaultRecorderAgain() {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        UncaughtIntentErrors.uninstall()
        val error = IllegalStateException("falló")

        UncaughtIntentErrors.report(error)

        assertEquals(listOf<Throwable>(error), recordedByDefault)
        assertTrue(recorded.isEmpty())
    }
}
