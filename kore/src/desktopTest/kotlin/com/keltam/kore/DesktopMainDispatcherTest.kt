package com.keltam.kore

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * On desktop the platform dispatchers run view model intents on the Swing event thread without `Dispatchers.setMain`
 * or a custom [DispatcherProvider]. Missing `Dispatchers.Main` on the classpath would break dispatch and leave the
 * screen unresponsive.
 */
class DesktopMainDispatcherTest {
    private val errors: MutableList<Throwable> = Collections.synchronizedList(mutableListOf())
    private val previous = KoreDispatchers.provider
    private var viewModel: PingViewModel? = null

    @AfterTest fun tearDown() {
        viewModel?.viewModelScope?.cancel()
        UncaughtIntentErrors.uninstall()
        KoreDispatchers.provider = previous
    }

    @Test
    fun givenPlatformDispatchers_whenIntentExecuted_thenStateChangesOnSwingEventThread() = runBlocking {
        // Install it here independently of provider restoration by other tests in the same JVM.
        KoreDispatchers.provider = PlatformDispatchers
        UncaughtIntentErrors.install { errors += it }
        val viewModel = PingViewModel().also { viewModel = it }
        viewModel.bindKoreIntents { viewModel.ping() }

        viewModel.execUiIntent(intent = PingIntent)
        val state = withTimeoutOrNull(timeMillis = TIMEOUT_MS) {
            while (viewModel.uiState.pings == 0) delay(timeMillis = 5)
            viewModel.uiState
        }

        assertNotNull(
            actual = state,
            message = "the intent did not change state within $TIMEOUT_MS ms. Errors: $errors",
        )
        assertEquals(
            expected = 1,
            actual = state.pings,
        )
        assertTrue(
            actual = state.onSwingEventThread,
            message = "the intent did not run on the Swing event thread",
        )
    }

    private data class PingState(
        val pings: Int = 0,
        val onSwingEventThread: Boolean = false,
    ) : UiState

    private data object PingIntent : UiIntent

    private sealed interface PingEffect : UiEffect

    private class PingViewModel :
        KoreViewModel<PingState, PingIntent, PingEffect>(
            savedStateHandle = SavedStateHandle(),
            defaultUiState = { PingState() },
        ) {
        fun ping() {
            val onSwingEventThread = SwingUtilities.isEventDispatchThread()
            setUiState {
                copy(
                    pings = pings + 1,
                    onSwingEventThread = onSwingEventThread,
                )
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
    }
}
