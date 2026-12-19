package com.keltam.kore

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicIntegerArray
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull

/**
 * [AppSignal] se usa desde cualquier hilo: los oyentes que se suscriben a la vez a una clave nueva, cada uno desde su
 * hilo, comparten su flow, así que una señal llega a todos. Es de escritorio porque en JS y Wasm no hay hilos.
 */
class AppSignalThreadsTest {
    @AfterTest fun tearDown() {
        AppSignal.reset()
    }

    @Test
    fun givenListenersSubscribingToNewKeyFromSeveralThreadsAtOnce_whenSignalSent_thenAllReceiveIt() = runBlocking {
        repeat(times = ROUNDS) { round ->
            val key = "hilos-$round"
            val received = AtomicIntegerArray(LISTENERS)
            val start = CompletableDeferred<Unit>()
            val listeners = List(size = LISTENERS) { index ->
                launch(context = Dispatchers.Default) {
                    start.await()
                    AppSignal.receive<Unit>(key = key) { received.set(index, 1) }
                }
            }

            start.complete(value = Unit)
            // Se envía hasta que lleguen todos: no hay forma de saber desde fuera cuándo terminó cada suscripción.
            val allReceived = withTimeoutOrNull(timeMillis = TIMEOUT_MS) {
                while ((0 until LISTENERS).any { received.get(it) == 0 }) {
                    AppSignal.send(key = key)
                    delay(timeMillis = 1)
                }
            }
            listeners.forEach { it.cancelAndJoin() }

            assertNotNull(
                actual = allReceived,
                message = "en la vuelta $round algún oyente no recibió la señal: $received",
            )
        }
    }

    private companion object {
        const val LISTENERS = 8
        const val ROUNDS = 200
        const val TIMEOUT_MS = 2_000L
    }
}
