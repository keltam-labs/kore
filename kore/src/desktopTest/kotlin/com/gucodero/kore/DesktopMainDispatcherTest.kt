package com.gucodero.kore

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.gucodero.kore.handler.UiEffect
import com.gucodero.kore.handler.UiIntent
import com.gucodero.kore.handler.UiState
import com.gucodero.kore.handler.UncaughtIntentErrors
import java.util.Collections
import javax.swing.SwingUtilities
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * En escritorio, un ViewModel con los dispatchers de la plataforma (sin `Dispatchers.setMain` ni otro
 * [DispatcherProvider]) atiende sus intents en el hilo de eventos de Swing. Sin un `Dispatchers.Main` en el classpath,
 * el intent fallaría al despacharse y la pantalla no respondería.
 */
class DesktopMainDispatcherTest {

    private val errors: MutableList<Throwable> = Collections.synchronizedList(mutableListOf())
    private var viewModel: PingViewModel? = null

    @AfterTest fun tearDown() {
        viewModel?.viewModelScope?.cancel()
        UncaughtIntentErrors.uninstall()
    }

    @Test
    fun givenPlatformDispatchers_whenIntentExecuted_thenStateChangesOnSwingEventThread() = runBlocking {
        assertSame(PlatformDispatchers, KoreDispatchers.provider)
        UncaughtIntentErrors.install { errors += it }
        val viewModel = PingViewModel().also { viewModel = it }
        viewModel.bindKoreIntents { viewModel.ping() }

        viewModel.execUiIntent(PingIntent)
        val state = withTimeoutOrNull(TIMEOUT_MS) {
            while (viewModel.uiState.pings == 0) delay(5)
            viewModel.uiState
        }

        assertNotNull(state, "el intent no cambió el estado; errores: $errors")
        assertEquals(1, state.pings)
        assertTrue(state.onSwingEventThread)
    }

    private data class PingState(val pings: Int = 0, val onSwingEventThread: Boolean = false) : UiState

    private data object PingIntent : UiIntent

    private sealed interface PingEffect : UiEffect

    private class PingViewModel : KoreViewModel<PingState, PingIntent, PingEffect>(SavedStateHandle(), { PingState() }) {
        fun ping() {
            val onSwingEventThread = SwingUtilities.isEventDispatchThread()
            setUiState { copy(pings = pings + 1, onSwingEventThread = onSwingEventThread) }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 2_000L
    }
}
