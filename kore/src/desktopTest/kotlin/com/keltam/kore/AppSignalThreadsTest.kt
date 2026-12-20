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
 * Concurrent [AppSignal] subscriptions to a new key share one flow across threads so all receive the signal. Desktop
 * only because JS and Wasm lack threads here.
 */
class AppSignalThreadsTest {
    @AfterTest fun tearDown() {
        AppSignal.reset()
    }

    @Test
    fun givenListenersSubscribingToNewKeyFromSeveralThreadsAtOnce_whenSignalSent_thenAllReceiveIt() = runBlocking {
        repeat(times = ROUNDS) { round ->
            val key = "threads-$round"
            val received = AtomicIntegerArray(LISTENERS)
            val start = CompletableDeferred<Unit>()
            val listeners = List(size = LISTENERS) { index ->
                launch(context = Dispatchers.Default) {
                    start.await()
                    AppSignal.receive<Unit>(key = key) { received.set(index, 1) }
                }
            }

            start.complete(value = Unit)
            // Keep sending until everyone receives a signal because subscription completion is unobservable externally.
            val allReceived = withTimeoutOrNull(timeMillis = TIMEOUT_MS) {
                while ((0 until LISTENERS).any { received.get(it) == 0 }) {
                    AppSignal.send(key = key)
                    delay(timeMillis = 1)
                }
            }
            listeners.forEach { it.cancelAndJoin() }

            assertNotNull(
                actual = allReceived,
                message = "a listener missed the signal in round $round: $received",
            )
        }
    }

    private companion object {
        const val LISTENERS = 8
        const val ROUNDS = 200
        const val TIMEOUT_MS = 2_000L
    }
}
