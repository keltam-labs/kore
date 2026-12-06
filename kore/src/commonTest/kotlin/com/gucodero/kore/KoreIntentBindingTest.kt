package com.gucodero.kore

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.handler.UiEffect
import com.gucodero.kore.handler.UiIntent
import com.gucodero.kore.handler.UiState
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * El enganche de Kore en [KoreViewModel]: el módulo de Koin generado llama a `bindKoreIntents` con el `when` de las
 * `@Action`, y desde ahí cada intent llega a su función. Aquí el `when` se escribe a mano, como el que genera Kore.
 */
class KoreIntentBindingTest {

    private val main = MainDispatcherEnvironment()

    @BeforeTest fun setUp() = main.install()

    @AfterTest fun tearDown() = main.uninstall()

    @Test
    fun givenIntentsBound_whenExecuted_thenEachReachesItsAction() = runTest {
        val viewModel = EchoViewModel().also { it.bindKoreIntents { intent -> dispatch(it, intent) } }

        viewModel.execUiIntent(EchoIntent.Ping)
        viewModel.execUiIntent(EchoIntent.Echo("hola"))

        awaitUiState { viewModel.uiState.log.size == 2 }
        assertEquals(setOf("ping", "hola"), viewModel.uiState.log.toSet())
    }

    @Test
    fun givenIntentSentBeforeBinding_whenBound_thenReachesItsAction() = runTest {
        val viewModel = EchoViewModel()
        viewModel.execUiIntent(EchoIntent.Echo("temprano"))

        viewModel.bindKoreIntents { intent -> dispatch(viewModel, intent) }

        awaitUiState { viewModel.uiState.log.isNotEmpty() }
        assertEquals(listOf("temprano"), viewModel.uiState.log)
    }

    @Test
    fun givenIntentsBound_whenBoundAgain_thenFails() {
        val viewModel = EchoViewModel().also { it.bindKoreIntents { intent -> dispatch(it, intent) } }

        assertFailsWith<IllegalStateException> { viewModel.bindKoreIntents { } }
    }

    @Test
    fun givenViewModel_whenIntentReaderInitializedAgain_thenFailsAndIntentsKeepReachingTheirAction() = runTest {
        val viewModel = EchoViewModel().also { it.bindKoreIntents { intent -> dispatch(it, intent) } }
        val stolen = mutableListOf<EchoIntent>()

        assertFailsWith<IllegalStateException> { viewModel.initialize(backgroundScope) { stolen += it } }
        viewModel.execUiIntent(EchoIntent.Echo("sigue"))

        awaitUiState { viewModel.uiState.log.isNotEmpty() }
        assertEquals(listOf("sigue"), viewModel.uiState.log)
        assertEquals(emptyList(), stolen)
    }

    private suspend fun dispatch(viewModel: EchoViewModel, intent: EchoIntent) {
        when (intent) {
            is EchoIntent.Ping -> viewModel.ping()
            is EchoIntent.Echo -> viewModel.echo(intent)
        }
    }

    private sealed interface EchoIntent : UiIntent {
        data object Ping : EchoIntent
        data class Echo(val text: String) : EchoIntent
    }

    private data class EchoState(val log: List<String> = emptyList()) : UiState

    private sealed interface EchoEffect : UiEffect

    private class EchoViewModel : KoreViewModel<EchoState, EchoIntent, EchoEffect>(SavedStateHandle(), { EchoState() }) {
        fun ping() = setUiState { copy(log = log + "ping") }
        fun echo(intent: EchoIntent.Echo) = setUiState { copy(log = log + intent.text) }
    }
}
