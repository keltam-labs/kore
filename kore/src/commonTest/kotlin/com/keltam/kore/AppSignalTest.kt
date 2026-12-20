package com.keltam.kore

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.keltam.kore.test.awaitCondition
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * [AppSignal] broadcasts to current subscribers and drops signals without listeners. Listener errors allow continued
 * collection and clearing the view model ends collection. Each test uses a separate key and clears the bus
 * afterward.
 */
class AppSignalTest {
    private val stores = mutableListOf<ViewModelStore>()

    @AfterTest fun tearDown() {
        stores.forEach { it.clear() }
        AppSignal.reset()
        UncaughtIntentErrors.uninstall()
    }

    @Test
    fun givenTwoListenersOnSameKey_whenSignalSent_thenBothReceiveIt() = runKoreTest {
        val first = listener(key = "two-listeners")
        val second = listener(key = "two-listeners")

        AppSignal.send(
            key = "two-listeners",
            data = "saved",
        )

        awaitCondition { first.received.isNotEmpty() && second.received.isNotEmpty() }
        assertEquals(
            expected = listOf(element = "saved"),
            actual = first.received,
        )
        assertEquals(
            expected = listOf(element = "saved"),
            actual = second.received,
        )
    }

    @Test
    fun givenSignalSentWithoutListeners_whenListenerSubscribesLater_thenItIsNotDelivered() = runKoreTest {
        AppSignal.send(
            key = "no-listeners",
            data = "old",
        )
        val late = listener(key = "no-listeners")

        AppSignal.send(
            key = "no-listeners",
            data = "new",
        )

        awaitCondition { late.received.isNotEmpty() }
        assertEquals(
            expected = listOf(element = "new"),
            actual = late.received,
        )
    }

    @Test
    fun givenListenerThatThrows_whenNextSignalSent_thenErrorReachesUncaughtIntentErrorsAndListenerKeepsListening() =
        runKoreTest {
            val recorded = mutableListOf<Throwable>()
            UncaughtIntentErrors.install { recorded += it }
            val listener = listener(key = "error") {
                if (it == "fail") {
                    error(message = "failed")
                }
            }

            AppSignal.send(
                key = "error",
                data = "fail",
            )
            AppSignal.send(
                key = "error",
                data = "continue",
            )

            awaitCondition { "continue" in listener.received }
            assertIs<IllegalStateException>(value = recorded.single())
            assertEquals(
                expected = listOf("fail", "continue"),
                actual = listener.received,
            )
        }

    @Test
    fun givenWithTimeoutExpiringInListener_whenNextSignalSent_thenErrorReachesUncaughtIntentErrorsAndKeepsListening() =
        runKoreTest {
            val recorded = mutableListOf<Throwable>()
            UncaughtIntentErrors.install { recorded += it }
            val listener = listener(key = "timeout") {
                if (it == "expire") {
                    withTimeout(timeMillis = 10) { awaitCancellation() }
                }
            }

            AppSignal.send(
                key = "timeout",
                data = "expire",
            )
            AppSignal.send(
                key = "timeout",
                data = "continue",
            )

            awaitCondition { "continue" in listener.received }
            assertIs<TimeoutCancellationException>(value = recorded.single())
            assertEquals(
                expected = listOf("expire", "continue"),
                actual = listener.received,
            )
        }

    @Test
    fun givenListenerInProgress_whenViewModelCleared_thenNothingReachesUncaughtIntentErrors() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val finished = CompletableDeferred<Unit>()
        val store = ViewModelStore()
        val listener = listener(
            key = "clear-in-progress",
            store = store,
        ) {
            try {
                awaitCancellation()
            } finally {
                finished.complete(value = Unit)
            }
        }
        AppSignal.send(
            key = "clear-in-progress",
            data = "wait",
        )
        awaitCondition { listener.received.isNotEmpty() }

        store.clear()

        finished.await()
        assertTrue(
            actual = recorded.isEmpty(),
            message = "Recorded: $recorded",
        )
    }

    @Test
    fun givenListeningViewModel_whenCleared_thenStopsListening() = runKoreTest {
        val store = ViewModelStore()
        val cleared = listener(
            key = "clear",
            store = store,
        )
        val control = listener(key = "clear")

        store.clear()
        AppSignal.send(
            key = "clear",
            data = "after",
        )

        awaitCondition { control.received.isNotEmpty() }
        assertEquals(
            expected = listOf(element = "after"),
            actual = control.received,
        )
        assertEquals(
            expected = emptyList(),
            actual = cleared.received,
        )
    }

    /** View model listening to [key] from construction and retained in [store] as a screen would retain it. */
    private fun listener(
        key: String,
        store: ViewModelStore = ViewModelStore().also { stores += it },
        onReceive: suspend (String) -> Unit = {},
    ): ListenerViewModel {
        val factory = viewModelFactory {
            initializer {
                ListenerViewModel(
                    key = key,
                    onReceive = onReceive,
                )
            }
        }
        return ViewModelProvider.create(
            store = store,
            factory = factory,
        )[ListenerViewModel::class]
    }

    /**
     * Like `KoreViewModel`, its `viewModelScope` uses `main` from [KoreDispatchers.provider]. This subscribes each
     * listener immediately even though `runKoreTest` skips `Dispatchers.Main` setup.
     */
    private class ListenerViewModel(
        key: String,
        onReceive: suspend (String) -> Unit,
    ) : ViewModel(viewModelScope = CoroutineScope(context = SupervisorJob() + KoreDispatchers.provider.main)) {
        val received = mutableListOf<String>()

        init {
            onSignal<String>(key = key) { data ->
                received += data
                onReceive(data)
            }
        }
    }
}
