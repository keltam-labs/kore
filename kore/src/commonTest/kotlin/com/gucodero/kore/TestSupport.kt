package com.gucodero.kore

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * El entorno de un test de ViewModel: `Dispatchers.Main` y [KoreDispatchers.provider] en un dispatcher de test, para
 * que el ViewModel lea su cola de intents y los ejecute en el hilo del test. Se instala antes de construir el
 * ViewModel y se quita al terminar.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MainDispatcherEnvironment {
    private val dispatcher: TestDispatcher = UnconfinedTestDispatcher()
    private var previous: DispatcherProvider? = null

    fun install() {
        Dispatchers.setMain(dispatcher)
        previous = KoreDispatchers.provider
        KoreDispatchers.provider = TestDispatchers(dispatcher)
    }

    fun uninstall() {
        previous?.let { KoreDispatchers.provider = it }
        previous = null
        Dispatchers.resetMain()
    }
}

private class TestDispatchers(dispatcher: CoroutineDispatcher) : DispatcherProvider {
    override val main: CoroutineDispatcher = dispatcher
    override val default: CoroutineDispatcher = dispatcher
}

/**
 * Espera, con el reloj real, a que se cumpla [condition]. No lanza al agotarse el tiempo: deja que la aserción diga
 * qué salió mal.
 */
internal suspend fun awaitUiState(timeoutMillis: Long = AWAIT_TIMEOUT_MS, condition: () -> Boolean) {
    withContext(Dispatchers.Default) {
        val deadline = TimeSource.Monotonic.markNow() + timeoutMillis.milliseconds
        while (!condition() && deadline.hasNotPassedNow()) delay(5)
    }
}

/** Espera, con el reloj real, a que el ViewModel no tenga intents en curso. */
internal suspend fun awaitIdle(owner: PendingWorkOwner, timeoutMillis: Long = AWAIT_TIMEOUT_MS) {
    withContext(Dispatchers.Default) {
        withTimeoutOrNull(timeoutMillis) { owner.pendingWork.awaitIdle() }
    }
}

private const val AWAIT_TIMEOUT_MS = 10_000L
