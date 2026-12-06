package com.gucodero.kore

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * El entorno de un test de ViewModel: [KoreDispatchers.provider] con un mismo `UnconfinedTestDispatcher` en `main` y en
 * `default`. Así cada intent empieza a correr dentro de `execUiIntent`, sin avanzar el reloj, hasta su primera
 * suspensión. No fija un hilo: tras suspender, la corrutina sigue en el hilo que la reanuda (después de un
 * `withContext(Dispatchers.Default)`, en uno de `Default`), y no distingue `main` de `default`. Para comprobar en qué
 * dispatcher corre algo hacen falta dos dispatchers distintos, como en `UiIntentHandlerTest`. No instala
 * `Dispatchers.Main`: Kore no lo usa. Se instala antes de construir el ViewModel y se quita al terminar.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MainDispatcherEnvironment {
    private val dispatcher: TestDispatcher = UnconfinedTestDispatcher()
    private var previous: DispatcherProvider? = null

    fun install() {
        previous = KoreDispatchers.provider
        KoreDispatchers.provider = TestDispatchers(dispatcher)
    }

    fun uninstall() {
        previous?.let { KoreDispatchers.provider = it }
        previous = null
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
