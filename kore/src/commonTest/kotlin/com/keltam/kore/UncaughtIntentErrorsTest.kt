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
    /** Captures default recorder input without printing stack traces in test output. */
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
        val error = IllegalStateException("failed")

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

        UncaughtIntentErrors.report(error = IllegalStateException("one"))
        UncaughtIntentErrors.report(error = IllegalArgumentException("two"))

        assertEquals(
            expected = 2,
            actual = recorded.size,
        )
    }

    @Test
    fun givenRecorderInstalled_whenErrorReportedAgainAfterAnother_thenRecordedEachTime() {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val first = IllegalStateException("one")
        val second = IllegalArgumentException("two")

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

        UncaughtIntentErrors.report(error = IllegalStateException("failed"))

        assertTrue(actual = recordedByDefault.isEmpty())
    }

    @Test
    fun givenNoRecorderInstalled_whenErrorReported_thenReachesDefaultRecorder() {
        val error = IllegalStateException("failed")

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
        val error = IllegalStateException("failed")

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
        val error = IllegalStateException("failed")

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
        val error = IllegalStateException("failed")

        UncaughtIntentErrors.report(error = error)

        assertEquals(
            expected = listOf<Throwable>(element = error),
            actual = first + second,
        )
    }

    @Test
    fun givenNoCollector_whenTwoErrorsReported_thenLateCollectorReceivesOnlyTheLast() = runTest {
        val last = IllegalArgumentException("two")
        UncaughtIntentErrors.report(error = IllegalStateException("one"))
        UncaughtIntentErrors.report(error = last)

        val received = collectErrors()

        assertEquals(
            expected = listOf<Throwable>(element = last),
            actual = received,
        )
    }

    @Test
    fun givenErrorPending_whenUninstalled_thenLateCollectorReceivesNothing() = runTest {
        UncaughtIntentErrors.report(error = IllegalStateException("failed"))
        UncaughtIntentErrors.uninstall()

        val received = collectErrors()

        assertTrue(actual = received.isEmpty())
    }

    /** Collect errors until the test ends, receiving each as soon as it is reported. */
    private fun TestScope.collectErrors(): List<Throwable> {
        val received = mutableListOf<Throwable>()
        backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
            UncaughtIntentErrors.collect { error -> received += error }
        }
        return received
    }
}
