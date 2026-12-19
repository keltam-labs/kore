package com.keltam.kore

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.test.awaitCondition
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * El enganche de Kore en [KoreViewModel]: el módulo de Koin generado llama a `bindKoreIntents` con el `when` de las
 * `@Action`, y desde ahí cada intent llega a su función. Aquí el `when` se escribe a mano, como el que genera Kore.
 * Si nadie lo conecta, Kore avisa una vez en [UncaughtIntentErrors] a los 5 segundos del primer intent.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KoreIntentBindingTest {
    @AfterTest fun tearDown() = UncaughtIntentErrors.uninstall()

    @Test
    fun givenIntentsBound_whenExecuted_thenEachReachesItsAction() = runKoreTest {
        val viewModel = EchoViewModel().also { it.bindKoreIntents { intent -> dispatch(it, intent) } }

        viewModel.execUiIntent(EchoIntent.Ping)
        viewModel.execUiIntent(EchoIntent.Echo("hola"))

        awaitCondition { viewModel.uiState.log.size == 2 }
        assertEquals(setOf("ping", "hola"), viewModel.uiState.log.toSet())
    }

    @Test
    fun givenIntentsBound_whenSentWithExec_thenReachesItsAction() = runKoreTest {
        val viewModel = EchoViewModel().also { it.bindKoreIntents { intent -> dispatch(it, intent) } }

        with(viewModel) { EchoIntent.Echo("exec").exec() }

        awaitIdle(viewModel)
        assertEquals(listOf("exec"), viewModel.uiState.log)
    }

    @Test
    fun givenSerializedIntentSentBeforeBinding_whenBound_thenSharesTheTypedDispatchPath() = runKoreTest {
        val viewModel: KoreViewModel<*, *, *> = EchoViewModel().also {
            it.dispatch("echo", """{"text":"serializado"}""")
            it.bindKoreIntents(EchoDecoder) { intent -> dispatch(it, intent) }
            with(it) { EchoIntent.Echo("exec").exec() }
            it.execUiIntent(EchoIntent.Echo("tipado"))
        }

        awaitIdle(viewModel)
        assertEquals(listOf("serializado", "exec", "tipado"), assertIs<EchoState>(viewModel.uiState).log)
    }

    @Test
    fun givenInvalidSerializedIntents_whenDispatched_thenReportsTypedErrorsAndContinues() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = EchoViewModel().also { it.bindKoreIntents(EchoDecoder) { intent -> dispatch(it, intent) } }

        viewModel.dispatch("desconocido", "{}")
        viewModel.dispatch("echo", "{")
        viewModel.execUiIntent(EchoIntent.Ping)

        awaitIdle(viewModel)
        val errors = recorded.map { assertIs<KoreIntentDecodingException>(it) }
        assertEquals(listOf("desconocido", "echo"), errors.map { it.type })
        errors.forEach { assertIs<IllegalArgumentException>(it.cause) }
        assertEquals(listOf("ping"), viewModel.uiState.log)
    }

    @Test
    fun givenBindingWithoutDecoder_whenSerializedIntentDispatched_thenReportsTypedError() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = EchoViewModel().also { it.bindKoreIntents { intent -> dispatch(it, intent) } }

        viewModel.dispatch("ping", "{}")
        viewModel.execUiIntent(EchoIntent.Ping)

        awaitIdle(viewModel)
        assertEquals("ping", assertIs<KoreIntentDecodingException>(recorded.single()).type)
        assertEquals(listOf("ping"), viewModel.uiState.log)
    }

    private object EchoDecoder : KoreIntentDecoder<EchoIntent> {
        override fun decode(
            type: String,
            json: String,
        ): EchoIntent {
            require(type == "echo")
            require(json == """{"text":"serializado"}""")
            return EchoIntent.Echo("serializado")
        }
    }

    @Test
    fun givenIntentSentBeforeBinding_whenBound_thenReachesItsAction() = runKoreTest {
        val viewModel = EchoViewModel()
        viewModel.execUiIntent(EchoIntent.Echo("temprano"))

        viewModel.bindKoreIntents { intent -> dispatch(viewModel, intent) }

        awaitCondition { viewModel.uiState.log.isNotEmpty() }
        assertEquals(listOf("temprano"), viewModel.uiState.log)
    }

    @Test
    fun givenIntentsBound_whenBoundAgain_thenFails() = runKoreTest {
        val viewModel = EchoViewModel().also { it.bindKoreIntents { intent -> dispatch(it, intent) } }

        assertFailsWith<IllegalStateException> { viewModel.bindKoreIntents { } }
    }

    @Test
    fun givenViewModel_whenIntentReaderInitializedAgain_thenFailsAndIntentsKeepReachingTheirAction() = runKoreTest {
        val viewModel = EchoViewModel().also { it.bindKoreIntents { intent -> dispatch(it, intent) } }
        val stolen = mutableListOf<EchoIntent>()

        assertFailsWith<IllegalStateException> { viewModel.initialize(backgroundScope) { stolen += it } }
        viewModel.execUiIntent(EchoIntent.Echo("sigue"))

        awaitCondition { viewModel.uiState.log.isNotEmpty() }
        assertEquals(listOf("sigue"), viewModel.uiState.log)
        assertEquals(emptyList(), stolen)
    }

    @Test
    fun givenIntentsNeverBound_whenWarningDelayPasses_thenWarnsOnceInUncaughtIntentErrors() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = EchoViewModel()
        viewModel.execUiIntent(EchoIntent.Ping)
        viewModel.execUiIntent(EchoIntent.Echo("perdido"))

        advanceTimeBy(5_001)
        viewModel.execUiIntent(EchoIntent.Ping)
        advanceTimeBy(10_000)

        val warning = assertIs<IllegalStateException>(recorded.single())
        assertTrue("bindKoreIntents" in warning.message.orEmpty())
        assertEquals(emptyList(), viewModel.uiState.log)
    }

    @Test
    fun givenIntentSentBeforeBinding_whenBoundBeforeWarningDelay_thenDoesNotWarn() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = EchoViewModel()
        viewModel.execUiIntent(EchoIntent.Echo("a tiempo"))

        advanceTimeBy(4_000)
        viewModel.bindKoreIntents { intent -> dispatch(viewModel, intent) }
        advanceTimeBy(10_000)

        assertEquals(emptyList(), recorded)
        assertEquals(listOf("a tiempo"), viewModel.uiState.log)
    }

    private suspend fun dispatch(
        viewModel: EchoViewModel,
        intent: EchoIntent,
    ) {
        when (intent) {
            is EchoIntent.Ping -> viewModel.ping()
            is EchoIntent.Echo -> viewModel.echo(intent)
        }
    }

    private sealed interface EchoIntent : UiIntent {
        data object Ping : EchoIntent

        data class Echo(
            val text: String,
        ) : EchoIntent
    }

    private data class EchoState(
        val log: List<String> = emptyList(),
    ) : UiState

    private sealed interface EchoEffect : UiEffect

    private class EchoViewModel :
        KoreViewModel<EchoState, EchoIntent, EchoEffect>(SavedStateHandle(), { EchoState() }) {
        fun ping() = setUiState { copy(log = log + "ping") }

        fun echo(intent: EchoIntent.Echo) = setUiState { copy(log = log + intent.text) }
    }
}
