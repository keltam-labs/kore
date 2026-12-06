package com.gucodero.kore.test

import com.gucodero.kore.DispatcherProvider
import com.gucodero.kore.KoreDispatchers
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

        assertNotSame(previous, during)
        assertSame(previous, KoreDispatchers.provider)
    }

    @Test
    fun givenTestThatFails_whenRunKoreTestEnds_thenPreviousProviderIsBack() {
        val previous = KoreDispatchers.provider

        assertFailsWith<IllegalStateException> { runKoreTest { error("falló") } }

        assertSame(previous, KoreDispatchers.provider)
    }
}
