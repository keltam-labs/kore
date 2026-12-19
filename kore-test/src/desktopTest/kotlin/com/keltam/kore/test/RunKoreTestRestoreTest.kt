package com.keltam.kore.test

import com.keltam.kore.DispatcherProvider
import com.keltam.kore.KoreDispatchers
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/**
 * [runKoreTest] deja el [DispatcherProvider] que había al terminar, también si el test falla. Va en escritorio porque
 * ahí `runTest` bloquea hasta que el test termina; en js y wasmJs devuelve una promesa.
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

        assertFailsWith<IllegalStateException> { runKoreTest { error(message = "falló") } }

        assertSame(
            expected = previous,
            actual = KoreDispatchers.provider,
        )
    }
}
