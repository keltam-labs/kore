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
        val first = listener("dos-oyentes")
        val second = listener("dos-oyentes")

        AppSignal.send("dos-oyentes", "guardado")

        awaitCondition { first.received.isNotEmpty() && second.received.isNotEmpty() }
        assertEquals(listOf("guardado"), first.received)
        assertEquals(listOf("guardado"), second.received)
    }

    @Test
    fun givenSignalSentWithoutListeners_whenListenerSubscribesLater_thenItIsNotDelivered() = runKoreTest {
        AppSignal.send("sin-oyentes", "viejo")
        val late = listener("sin-oyentes")

        AppSignal.send("sin-oyentes", "nuevo")

        awaitCondition { late.received.isNotEmpty() }
        assertEquals(listOf("nuevo"), late.received)
    }

    @Test
    fun givenListenerThatThrows_whenNextSignalSent_thenErrorReachesUncaughtIntentErrorsAndListenerKeepsListening() =
        runKoreTest {
            val recorded = mutableListOf<Throwable>()
            UncaughtIntentErrors.install { recorded += it }
            val listener = listener("error") {
                if (it == "falla") {
                    error("falló")
                }
            }

            AppSignal.send("error", "falla")
            AppSignal.send("error", "sigue")

            awaitCondition { "sigue" in listener.received }
            assertIs<IllegalStateException>(recorded.single())
            assertEquals(listOf("falla", "sigue"), listener.received)
        }

    @Test
    fun givenWithTimeoutExpiringInListener_whenNextSignalSent_thenErrorReachesUncaughtIntentErrorsAndKeepsListening() =
        runKoreTest {
            val recorded = mutableListOf<Throwable>()
            UncaughtIntentErrors.install { recorded += it }
            val listener = listener("timeout") {
                if (it == "vence") {
                    withTimeout(10) { awaitCancellation() }
                }
            }

            AppSignal.send("timeout", "vence")
            AppSignal.send("timeout", "sigue")

            awaitCondition { "sigue" in listener.received }
            assertIs<TimeoutCancellationException>(recorded.single())
            assertEquals(listOf("vence", "sigue"), listener.received)
        }

    @Test
    fun givenListenerInProgress_whenViewModelCleared_thenNothingReachesUncaughtIntentErrors() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val finished = CompletableDeferred<Unit>()
        val store = ViewModelStore()
        val listener = listener("limpiar-en-curso", store) {
            try {
                awaitCancellation()
            } finally {
                finished.complete(Unit)
            }
        }
        AppSignal.send("limpiar-en-curso", "espera")
        awaitCondition { listener.received.isNotEmpty() }

        store.clear()

        finished.await()
        assertTrue(recorded.isEmpty(), "Registrado: $recorded")
    }

    @Test
    fun givenListeningViewModel_whenCleared_thenStopsListening() = runKoreTest {
        val store = ViewModelStore()
        val cleared = listener("limpiar", store)
        val control = listener("limpiar")

        store.clear()
        AppSignal.send("limpiar", "después")

        awaitCondition { control.received.isNotEmpty() }
        assertEquals(listOf("después"), control.received)
        assertEquals(emptyList(), cleared.received)
    }

    /** Un ViewModel que escucha [key] desde que se crea, guardado en [store] como lo haría una pantalla. */
    private fun listener(
        key: String,
        store: ViewModelStore = ViewModelStore().also { stores += it },
        onReceive: suspend (String) -> Unit = {},
    ): ListenerViewModel {
        val factory = viewModelFactory { initializer { ListenerViewModel(key, onReceive) } }
        return ViewModelProvider.create(store, factory)[ListenerViewModel::class]
    }

    /**
     * Su `viewModelScope` corre en el `main` de [KoreDispatchers.provider], como el de un `KoreViewModel`: `runKoreTest`
     * no instala `Dispatchers.Main`, y así cada oyente queda suscrito apenas se crea.
     */
    private class ListenerViewModel(
        key: String,
        onReceive: suspend (String) -> Unit,
    ) : ViewModel(CoroutineScope(SupervisorJob() + KoreDispatchers.provider.main)) {
        val received = mutableListOf<String>()

        init {
            onSignal<String>(key) { data ->
                received += data
                onReceive(data)
            }
        }
    }
}
