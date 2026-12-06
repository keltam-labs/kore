package com.gucodero.kore.handler

import com.gucodero.kore.DispatcherProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** El arranque del lector de intents ([UiIntentHandler.initialize]): se hace una sola vez por handler. */
@OptIn(ExperimentalCoroutinesApi::class)
class UiIntentHandlerTest {

    private sealed interface Intent : UiIntent {
        data class Say(val text: String) : Intent
    }

    @Test
    fun givenInitializedHandler_whenInitializedAgain_thenFailsWithClearMessage() = runTest {
        val handler = uiIntentHandler<Intent>(dispatchers = testDispatchers())
        handler.initialize(backgroundScope) { }

        val error = assertFailsWith<IllegalStateException> { handler.initialize(backgroundScope) { } }

        assertTrue("una sola vez" in error.message.orEmpty(), "Mensaje: ${error.message}")
    }

    @Test
    fun givenSecondInitializeRejected_whenIntentsSent_thenAllReachTheFirstReader() = runTest {
        val handler = uiIntentHandler<Intent>(dispatchers = testDispatchers())
        val first = mutableListOf<Intent>()
        val second = mutableListOf<Intent>()
        handler.initialize(backgroundScope) { first += it }
        runCatching { handler.initialize(backgroundScope) { second += it } }

        handler.execUiIntent(Intent.Say("uno"))
        handler.execUiIntent(Intent.Say("dos"))

        assertEquals(listOf<Intent>(Intent.Say("uno"), Intent.Say("dos")), first)
        assertEquals(emptyList(), second)
    }

    /** Lee la cola y ejecuta cada intent en el hilo del test, sin esperas. */
    private fun TestScope.testDispatchers(): DispatcherProvider {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        return object : DispatcherProvider {
            override val main: CoroutineDispatcher = dispatcher
            override val default: CoroutineDispatcher = dispatcher
        }
    }
}
