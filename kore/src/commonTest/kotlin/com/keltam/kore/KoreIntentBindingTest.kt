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
        val viewModel = EchoViewModel().also {
            it.bindKoreIntents {
                intent ->
                dispatch(
                    viewModel = it,
                    intent = intent,
                )
            }
        }

        viewModel.execUiIntent(intent = EchoIntent.Ping)
        viewModel.execUiIntent(intent = EchoIntent.Echo(text = "hola"))

        awaitCondition { viewModel.uiState.log.size == 2 }
        assertEquals(
            expected = setOf("ping", "hola"),
            actual = viewModel.uiState.log.toSet(),
        )
    }

    @Test
    fun givenIntentsBound_whenSentWithExec_thenReachesItsAction() = runKoreTest {
        val viewModel = EchoViewModel().also {
            it.bindKoreIntents {
                intent ->
                dispatch(
                    viewModel = it,
                    intent = intent,
                )
            }
        }

        with(receiver = viewModel) { EchoIntent.Echo(text = "exec").exec() }

        awaitIdle(owner = viewModel)
        assertEquals(
            expected = listOf(element = "exec"),
            actual = viewModel.uiState.log,
        )
    }

    @Test
    fun givenSerializedIntentSentBeforeBinding_whenBound_thenSharesTheTypedDispatchPath() = runKoreTest {
        val viewModel: KoreViewModel<*, *, *> = EchoViewModel().also {
            it.dispatch(
                type = "echo",
                json = """{"text":"serializado"}""",
            )
            it.bindKoreIntents(decoder = EchoDecoder) { intent ->
                dispatch(
                    viewModel = it,
                    intent = intent,
                )
            }
            with(receiver = it) { EchoIntent.Echo(text = "exec").exec() }
            it.execUiIntent(intent = EchoIntent.Echo(text = "tipado"))
        }

        awaitIdle(owner = viewModel)
        assertEquals(
            expected = listOf("serializado", "exec", "tipado"),
            actual = assertIs<EchoState>(value = viewModel.uiState).log,
        )
    }

    @Test
    fun givenInvalidSerializedIntents_whenDispatched_thenReportsTypedErrorsAndContinues() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = EchoViewModel().also {
            it.bindKoreIntents(
                decoder = EchoDecoder,
            ) { intent ->
                dispatch(
                    viewModel = it,
                    intent = intent,
                )
            }
        }

        viewModel.dispatch(
            type = "desconocido",
            json = "{}",
        )
        viewModel.dispatch(
            type = "echo",
            json = "{",
        )
        viewModel.execUiIntent(intent = EchoIntent.Ping)

        awaitIdle(owner = viewModel)
        val errors = recorded.map { assertIs<KoreIntentDecodingException>(value = it) }
        assertEquals(
            expected = listOf("desconocido", "echo"),
            actual = errors.map { it.type },
        )
        errors.forEach { assertIs<IllegalArgumentException>(value = it.cause) }
        assertEquals(
            expected = listOf(element = "ping"),
            actual = viewModel.uiState.log,
        )
    }

    @Test
    fun givenBindingWithoutDecoder_whenSerializedIntentDispatched_thenReportsTypedError() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = EchoViewModel().also {
            it.bindKoreIntents {
                intent ->
                dispatch(
                    viewModel = it,
                    intent = intent,
                )
            }
        }

        viewModel.dispatch(
            type = "ping",
            json = "{}",
        )
        viewModel.execUiIntent(intent = EchoIntent.Ping)

        awaitIdle(owner = viewModel)
        assertEquals(
            expected = "ping",
            actual = assertIs<KoreIntentDecodingException>(value = recorded.single()).type,
        )
        assertEquals(
            expected = listOf(element = "ping"),
            actual = viewModel.uiState.log,
        )
    }

    private object EchoDecoder : KoreIntentDecoder<EchoIntent> {
        override fun decode(
            type: String,
            json: String,
        ): EchoIntent {
            require(value = type == "echo")
            require(value = json == """{"text":"serializado"}""")
            return EchoIntent.Echo(text = "serializado")
        }
    }

    @Test
    fun givenIntentSentBeforeBinding_whenBound_thenReachesItsAction() = runKoreTest {
        val viewModel = EchoViewModel()
        viewModel.execUiIntent(intent = EchoIntent.Echo(text = "temprano"))

        viewModel.bindKoreIntents { intent ->
            dispatch(
                viewModel = viewModel,
                intent = intent,
            )
        }

        awaitCondition { viewModel.uiState.log.isNotEmpty() }
        assertEquals(
            expected = listOf(element = "temprano"),
            actual = viewModel.uiState.log,
        )
    }

    @Test
    fun givenIntentsBound_whenBoundAgain_thenFails() = runKoreTest {
        val viewModel = EchoViewModel().also {
            it.bindKoreIntents {
                intent ->
                dispatch(
                    viewModel = it,
                    intent = intent,
                )
            }
        }

        assertFailsWith<IllegalStateException> { viewModel.bindKoreIntents { } }
    }

    @Test
    fun givenViewModel_whenIntentReaderInitializedAgain_thenFailsAndIntentsKeepReachingTheirAction() = runKoreTest {
        val viewModel = EchoViewModel().also {
            it.bindKoreIntents {
                intent ->
                dispatch(
                    viewModel = it,
                    intent = intent,
                )
            }
        }
        val stolen = mutableListOf<EchoIntent>()

        assertFailsWith<IllegalStateException> { viewModel.initialize(scope = backgroundScope) { stolen += it } }
        viewModel.execUiIntent(intent = EchoIntent.Echo(text = "sigue"))

        awaitCondition { viewModel.uiState.log.isNotEmpty() }
        assertEquals(
            expected = listOf(element = "sigue"),
            actual = viewModel.uiState.log,
        )
        assertEquals(
            expected = emptyList(),
            actual = stolen,
        )
    }

    @Test
    fun givenIntentsNeverBound_whenWarningDelayPasses_thenWarnsOnceInUncaughtIntentErrors() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = EchoViewModel()
        viewModel.execUiIntent(intent = EchoIntent.Ping)
        viewModel.execUiIntent(intent = EchoIntent.Echo(text = "perdido"))

        advanceTimeBy(delayTimeMillis = 5_001)
        viewModel.execUiIntent(intent = EchoIntent.Ping)
        advanceTimeBy(delayTimeMillis = 10_000)

        val warning = assertIs<IllegalStateException>(value = recorded.single())
        assertTrue(actual = "bindKoreIntents" in warning.message.orEmpty())
        assertEquals(
            expected = emptyList(),
            actual = viewModel.uiState.log,
        )
    }

    @Test
    fun givenIntentSentBeforeBinding_whenBoundBeforeWarningDelay_thenDoesNotWarn() = runKoreTest {
        val recorded = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { recorded += it }
        val viewModel = EchoViewModel()
        viewModel.execUiIntent(intent = EchoIntent.Echo(text = "a tiempo"))

        advanceTimeBy(delayTimeMillis = 4_000)
        viewModel.bindKoreIntents { intent ->
            dispatch(
                viewModel = viewModel,
                intent = intent,
            )
        }
        advanceTimeBy(delayTimeMillis = 10_000)

        assertEquals(
            expected = emptyList(),
            actual = recorded,
        )
        assertEquals(
            expected = listOf(element = "a tiempo"),
            actual = viewModel.uiState.log,
        )
    }

    private suspend fun dispatch(
        viewModel: EchoViewModel,
        intent: EchoIntent,
    ) {
        when (intent) {
            is EchoIntent.Ping -> viewModel.ping()
            is EchoIntent.Echo -> viewModel.echo(intent = intent)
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
        KoreViewModel<EchoState, EchoIntent, EchoEffect>(
            savedStateHandle = SavedStateHandle(),
            defaultUiState = { EchoState() },
        ) {
        fun ping() = setUiState { copy(log = log + "ping") }

        fun echo(intent: EchoIntent.Echo) = setUiState { copy(log = log + intent.text) }
    }
}
