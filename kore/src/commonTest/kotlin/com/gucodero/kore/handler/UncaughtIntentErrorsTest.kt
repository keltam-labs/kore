package com.gucodero.kore.handler

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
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
    fun givenRecorderInstalled_whenErrorReportedAgainAfterAnother_thenRecordedEachTime() {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val first = IllegalStateException("uno")
        val second = IllegalArgumentException("dos")

        UncaughtIntentErrors.report(first)
        UncaughtIntentErrors.report(second)
        UncaughtIntentErrors.report(first)

        assertEquals(listOf<Throwable>(first, second, first), recorded)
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

    @Test
    fun givenCollector_whenErrorReported_thenReceivesIt() = runTest {
        val received = collectErrors()
        val error = IllegalStateException("falló")

        UncaughtIntentErrors.report(error)

        assertEquals(listOf<Throwable>(error), received)
    }

    @Test
    fun givenTwoCollectors_whenErrorReported_thenOnlyOneReceivesIt() = runTest {
        val first = collectErrors()
        val second = collectErrors()
        val error = IllegalStateException("falló")

        UncaughtIntentErrors.report(error)

        assertEquals(listOf<Throwable>(error), first + second)
    }

    @Test
    fun givenNoCollector_whenTwoErrorsReported_thenLateCollectorReceivesOnlyTheLast() = runTest {
        val last = IllegalArgumentException("dos")
        UncaughtIntentErrors.report(IllegalStateException("uno"))
        UncaughtIntentErrors.report(last)

        val received = collectErrors()

        assertEquals(listOf<Throwable>(last), received)
    }

    @Test
    fun givenErrorPending_whenUninstalled_thenLateCollectorReceivesNothing() = runTest {
        UncaughtIntentErrors.report(IllegalStateException("falló"))
        UncaughtIntentErrors.uninstall()

        val received = collectErrors()

        assertTrue(received.isEmpty())
    }

    /** Empieza a recibir los errores hasta que el test termine; cada uno llega en cuanto se informa. */
    private fun TestScope.collectErrors(): List<Throwable> {
        val received = mutableListOf<Throwable>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            UncaughtIntentErrors.collect { error -> received += error }
        }
        return received
    }
}
