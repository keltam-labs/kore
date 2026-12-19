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
 * [AppSignal] es una difusión: cada señal llega a todos los oyentes suscritos al enviarla, una señal sin oyentes se
 * descarta, un error del listener no corta la escucha y el ViewModel deja de escuchar al limpiarse. Cada test usa su
 * propia clave, y el bus se limpia al terminar.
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
        val first = listener(key = "dos-oyentes")
        val second = listener(key = "dos-oyentes")

        AppSignal.send(
            key = "dos-oyentes",
            data = "guardado",
        )

        awaitCondition { first.received.isNotEmpty() && second.received.isNotEmpty() }
        assertEquals(
            expected = listOf(element = "guardado"),
            actual = first.received,
        )
        assertEquals(
            expected = listOf(element = "guardado"),
            actual = second.received,
        )
    }

    @Test
    fun givenSignalSentWithoutListeners_whenListenerSubscribesLater_thenItIsNotDelivered() = runKoreTest {
        AppSignal.send(
            key = "sin-oyentes",
            data = "viejo",
        )
        val late = listener(key = "sin-oyentes")

        AppSignal.send(
            key = "sin-oyentes",
            data = "nuevo",
        )

        awaitCondition { late.received.isNotEmpty() }
        assertEquals(
            expected = listOf(element = "nuevo"),
            actual = late.received,
        )
    }

    @Test
    fun givenListenerThatThrows_whenNextSignalSent_thenErrorReachesUncaughtIntentErrorsAndListenerKeepsListening() =
        runKoreTest {
            val recorded = mutableListOf<Throwable>()
            UncaughtIntentErrors.install { recorded += it }
            val listener = listener(key = "error") {
                if (it == "falla") {
                    error(message = "falló")
                }
            }

            AppSignal.send(
                key = "error",
                data = "falla",
            )
            AppSignal.send(
                key = "error",
                data = "sigue",
            )

            awaitCondition { "sigue" in listener.received }
            assertIs<IllegalStateException>(value = recorded.single())
            assertEquals(
                expected = listOf("falla", "sigue"),
                actual = listener.received,
            )
        }

    @Test
    fun givenWithTimeoutExpiringInListener_whenNextSignalSent_thenErrorReachesUncaughtIntentErrorsAndKeepsListening() =
        runKoreTest {
            val recorded = mutableListOf<Throwable>()
            UncaughtIntentErrors.install { recorded += it }
            val listener = listener(key = "timeout") {
                if (it == "vence") {
                    withTimeout(timeMillis = 10) { awaitCancellation() }
                }
            }

            AppSignal.send(
                key = "timeout",
                data = "vence",
            )
            AppSignal.send(
                key = "timeout",
                data = "sigue",
            )

            awaitCondition { "sigue" in listener.received }
            assertIs<TimeoutCancellationException>(value = recorded.single())
            assertEquals(
                expected = listOf("vence", "sigue"),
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
            key = "limpiar-en-curso",
            store = store,
        ) {
            try {
                awaitCancellation()
            } finally {
                finished.complete(value = Unit)
            }
        }
        AppSignal.send(
            key = "limpiar-en-curso",
            data = "espera",
        )
        awaitCondition { listener.received.isNotEmpty() }

        store.clear()

        finished.await()
        assertTrue(
            actual = recorded.isEmpty(),
            message = "Registrado: $recorded",
        )
    }

    @Test
    fun givenListeningViewModel_whenCleared_thenStopsListening() = runKoreTest {
        val store = ViewModelStore()
        val cleared = listener(
            key = "limpiar",
            store = store,
        )
        val control = listener(key = "limpiar")

        store.clear()
        AppSignal.send(
            key = "limpiar",
            data = "después",
        )

        awaitCondition { control.received.isNotEmpty() }
        assertEquals(
            expected = listOf(element = "después"),
            actual = control.received,
        )
        assertEquals(
            expected = emptyList(),
            actual = cleared.received,
        )
    }

    /** Un ViewModel que escucha [key] desde que se crea, guardado en [store] como lo haría una pantalla. */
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
     * Su `viewModelScope` corre en el `main` de [KoreDispatchers.provider], como el de un `KoreViewModel`: `runKoreTest`
     * no instala `Dispatchers.Main`, y así cada oyente queda suscrito apenas se crea.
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
