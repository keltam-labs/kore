package com.keltam.kore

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

        UncaughtIntentErrors.report(error = error)
        UncaughtIntentErrors.report(error = error)

        assertEquals(
            expected = listOf<Throwable>(element = error),
            actual = recorded,
        )
    }

    @Test
    fun givenRecorderInstalled_whenTwoDifferentErrorsReported_thenBothRecorded() {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }

        UncaughtIntentErrors.report(error = IllegalStateException("uno"))
        UncaughtIntentErrors.report(error = IllegalArgumentException("dos"))

        assertEquals(
            expected = 2,
            actual = recorded.size,
        )
    }

    @Test
    fun givenRecorderInstalled_whenErrorReportedAgainAfterAnother_thenRecordedEachTime() {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val first = IllegalStateException("uno")
        val second = IllegalArgumentException("dos")

        UncaughtIntentErrors.report(error = first)
        UncaughtIntentErrors.report(error = second)
        UncaughtIntentErrors.report(error = first)

        assertEquals(
            expected = listOf<Throwable>(first, second, first),
            actual = recorded,
        )
    }

    @Test
    fun givenRecorderInstalled_whenErrorReported_thenDefaultRecorderNotCalled() {
        UncaughtIntentErrors.install {}

        UncaughtIntentErrors.report(error = IllegalStateException("falló"))

        assertTrue(actual = recordedByDefault.isEmpty())
    }

    @Test
    fun givenNoRecorderInstalled_whenErrorReported_thenReachesDefaultRecorder() {
        val error = IllegalStateException("falló")

        UncaughtIntentErrors.report(error = error)

        assertEquals(
            expected = listOf<Throwable>(element = error),
            actual = recordedByDefault,
        )
    }

    @Test
    fun givenRecorderUninstalled_whenErrorReported_thenReachesDefaultRecorderAgain() {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        UncaughtIntentErrors.uninstall()
        val error = IllegalStateException("falló")

        UncaughtIntentErrors.report(error = error)

        assertEquals(
            expected = listOf<Throwable>(element = error),
            actual = recordedByDefault,
        )
        assertTrue(actual = recorded.isEmpty())
    }

    @Test
    fun givenCollector_whenErrorReported_thenReceivesIt() = runTest {
        val received = collectErrors()
        val error = IllegalStateException("falló")

        UncaughtIntentErrors.report(error = error)

        assertEquals(
            expected = listOf<Throwable>(element = error),
            actual = received,
        )
    }

    @Test
    fun givenTwoCollectors_whenErrorReported_thenOnlyOneReceivesIt() = runTest {
        val first = collectErrors()
        val second = collectErrors()
        val error = IllegalStateException("falló")

        UncaughtIntentErrors.report(error = error)

        assertEquals(
            expected = listOf<Throwable>(element = error),
            actual = first + second,
        )
    }

    @Test
    fun givenNoCollector_whenTwoErrorsReported_thenLateCollectorReceivesOnlyTheLast() = runTest {
        val last = IllegalArgumentException("dos")
        UncaughtIntentErrors.report(error = IllegalStateException("uno"))
        UncaughtIntentErrors.report(error = last)

        val received = collectErrors()

        assertEquals(
            expected = listOf<Throwable>(element = last),
            actual = received,
        )
    }

    @Test
    fun givenErrorPending_whenUninstalled_thenLateCollectorReceivesNothing() = runTest {
        UncaughtIntentErrors.report(error = IllegalStateException("falló"))
        UncaughtIntentErrors.uninstall()

        val received = collectErrors()

        assertTrue(actual = received.isEmpty())
    }

    /** Empieza a recibir los errores hasta que el test termine; cada uno llega en cuanto se informa. */
    private fun TestScope.collectErrors(): List<Throwable> {
        val received = mutableListOf<Throwable>()
        backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
            UncaughtIntentErrors.collect { error -> received += error }
        }
        return received
    }
}
