package com.keltam.kore.test

import com.keltam.kore.DispatcherProvider
import com.keltam.kore.KoreDispatchers
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/**
 * [runKoreTest] restores the previous [DispatcherProvider] even on failure. This test runs on desktop where
 * `runTest` blocks until completion. On js and wasmJs it returns a promise.
 */
class RunKoreTestRestoreTest {
    @Test
    fun givenProviderInstalled_whenRunKoreTestEnds_thenPreviousProviderIsBack() {
        val previous = KoreDispatchers.provider
        var during: DispatcherProvider? = null

        runKoreTest { during = KoreDispatchers.provider }

        assertNotSame(
            illegal = previous,
            actual = during,
        )
        assertSame(
            expected = previous,
            actual = KoreDispatchers.provider,
        )
    }

    @Test
    fun givenTestThatFails_whenRunKoreTestEnds_thenPreviousProviderIsBack() {
        val previous = KoreDispatchers.provider

        assertFailsWith<IllegalStateException> { runKoreTest { error(message = "failed") } }

        assertSame(
            expected = previous,
            actual = KoreDispatchers.provider,
        )
    }
}
