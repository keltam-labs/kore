package com.keltam.kore.mcp

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class McpPlatformTest {
    @Test
    fun rejectsMissingMainDispatcher() {
        val missing = object : CoroutineDispatcher() {
            override fun isDispatchNeeded(context: CoroutineContext): Boolean =
                error(message = "Module with the Main dispatcher is missing")

            override fun dispatch(
                context: CoroutineContext,
                block: Runnable,
            ) = error(message = "El puente no debería llegar a ejecutarse")
        }

        assertFalse(actual = checkBridgeMain(dispatcher = missing))
        assertTrue(actual = checkBridgeMain(dispatcher = Dispatchers.Default))
    }
}
