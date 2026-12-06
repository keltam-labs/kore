package com.gucodero.kore.util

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
        repeat(ROUNDS) { round ->
            val key = "hilos-$round"
            val received = AtomicIntegerArray(LISTENERS)
            val start = CompletableDeferred<Unit>()
            val listeners = List(LISTENERS) { index ->
                launch(Dispatchers.Default) {
                    start.await()
                    AppSignal.receive<Unit>(key) { received.set(index, 1) }
                }
            }

            start.complete(Unit)
            // Se envía hasta que lleguen todos: no hay forma de saber desde fuera cuándo terminó cada suscripción.
            val allReceived = withTimeoutOrNull(TIMEOUT_MS) {
                while ((0 until LISTENERS).any { received.get(it) == 0 }) {
                    AppSignal.send(key)
                    delay(1)
                }
            }
            listeners.forEach { it.cancelAndJoin() }

            assertNotNull(allReceived, "en la vuelta $round algún oyente no recibió la señal: $received")
        }
    }

    private companion object {
        const val LISTENERS = 8
        const val ROUNDS = 200
        const val TIMEOUT_MS = 2_000L
    }
}
