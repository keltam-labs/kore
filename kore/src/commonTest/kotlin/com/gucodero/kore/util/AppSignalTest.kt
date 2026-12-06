package com.gucodero.kore.util

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gucodero.kore.KoreDispatchers
import com.gucodero.kore.MainDispatcherEnvironment
import com.gucodero.kore.awaitUiState
import com.gucodero.kore.handler.UncaughtIntentErrors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * [AppSignal] es una difusión: cada señal llega a todos los oyentes suscritos al enviarla, una señal sin oyentes se
 * descarta, un error del listener no corta la escucha y el ViewModel deja de escuchar al limpiarse. Cada test usa su
 * propia clave, y el bus se limpia al terminar.
 */
class AppSignalTest {

    private val main = MainDispatcherEnvironment()
    private val stores = mutableListOf<ViewModelStore>()

    @BeforeTest fun setUp() = main.install()

    @AfterTest fun tearDown() {
        stores.forEach { it.clear() }
        AppSignal.reset()
        UncaughtIntentErrors.uninstall()
        main.uninstall()
    }

    @Test
    fun givenTwoListenersOnSameKey_whenSignalSent_thenBothReceiveIt() = runTest {
        val first = listener("dos-oyentes")
        val second = listener("dos-oyentes")

        AppSignal.send("dos-oyentes", "guardado")

        awaitUiState { first.received.isNotEmpty() && second.received.isNotEmpty() }
        assertEquals(listOf("guardado"), first.received)
        assertEquals(listOf("guardado"), second.received)
    }

    @Test
    fun givenSignalSentWithoutListeners_whenListenerSubscribesLater_thenItIsNotDelivered() = runTest {
        AppSignal.send("sin-oyentes", "viejo")
        val late = listener("sin-oyentes")

        AppSignal.send("sin-oyentes", "nuevo")

        awaitUiState { late.received.isNotEmpty() }
        assertEquals(listOf("nuevo"), late.received)
    }

    @Test
    fun givenListenerThatThrows_whenNextSignalSent_thenErrorReachesUncaughtIntentErrorsAndListenerKeepsListening() =
        runTest {
            val recorded = mutableListOf<Throwable>()
            UncaughtIntentErrors.install { recorded += it }
            val listener = listener("error") { if (it == "falla") error("falló") }

            AppSignal.send("error", "falla")
            AppSignal.send("error", "sigue")

            awaitUiState { "sigue" in listener.received }
            assertIs<IllegalStateException>(recorded.single())
            assertEquals(listOf("falla", "sigue"), listener.received)
        }

    @Test
    fun givenListeningViewModel_whenCleared_thenStopsListening() = runTest {
        val store = ViewModelStore()
        val cleared = listener("limpiar", store)
        val control = listener("limpiar")

        store.clear()
        AppSignal.send("limpiar", "después")

        awaitUiState { control.received.isNotEmpty() }
        assertEquals(listOf("después"), control.received)
        assertEquals(emptyList(), cleared.received)
    }

    /** Un ViewModel que escucha [key] desde que se crea, guardado en [store] como lo haría una pantalla. */
    private fun listener(
        key: String,
        store: ViewModelStore = ViewModelStore().also { stores += it },
        onReceive: (String) -> Unit = {},
    ): ListenerViewModel {
        val factory = viewModelFactory { initializer { ListenerViewModel(key, onReceive) } }
        return ViewModelProvider.create(store, factory)[ListenerViewModel::class]
    }

    /**
     * Su `viewModelScope` corre en el `main` de [KoreDispatchers.provider], como el de un `KoreViewModel`: el entorno
     * de test no instala `Dispatchers.Main`, y así cada oyente queda suscrito apenas se crea.
     */
    private class ListenerViewModel(key: String, onReceive: (String) -> Unit) :
        ViewModel(CoroutineScope(SupervisorJob() + KoreDispatchers.provider.main)) {
        val received = mutableListOf<String>()

        init {
            onSignal<String>(key) { data ->
                received += data
                onReceive(data)
            }
        }
    }
}
