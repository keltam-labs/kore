package com.gucodero.kore.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.gucodero.kore.DispatcherProvider
import com.gucodero.kore.KoreDispatchers
import com.gucodero.kore.handler.enableUiSubstate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Los interactores de [StatefulScope] con un `KoreViewModel` real. */
@OptIn(ExperimentalTestApi::class)
class StatefulTest {

    private val previous = KoreDispatchers.provider

    // Sin confinar, cada intent corre dentro de execUiIntent: el estado ya cambió cuando la UI espera estar ociosa.
    @BeforeTest fun setUp() {
        KoreDispatchers.provider = object : DispatcherProvider {
            override val main: CoroutineDispatcher = Dispatchers.Unconfined
        }
    }

    @AfterTest fun tearDown() {
        KoreDispatchers.provider = previous
    }

    @Test
    fun givenStateful_whenIntentChangesState_thenScreenShowsNewState() = runComposeUiTest {
        val viewModel = CounterViewModel()
        setContent {
            Stateful(handlerFactory = { viewModel }) {
                val state by uiState()
                Text("count=${state.count}", Modifier.clickable { execUiIntent(CounterUiIntent.Increment) })
            }
        }

        onNodeWithText("count=0").performClick()
        onNodeWithText("count=1").performClick()

        onNodeWithText("count=2").assertExists()
    }

    @Test
    fun givenOnUiEffect_whenViewModelSendsEffects_thenReceivesEachOnceInOrder() = runComposeUiTest {
        val viewModel = CounterViewModel()
        val received = mutableStateListOf<CounterUiEffect>()
        setContent {
            Stateful(handlerFactory = { viewModel }) {
                OnUiEffect { received += it }
            }
        }
        waitForIdle()

        viewModel.execUiIntent(CounterUiIntent.Notify)
        viewModel.execUiIntent(CounterUiIntent.Increment)
        viewModel.execUiIntent(CounterUiIntent.Notify)
        waitForIdle()

        assertEquals(listOf(CounterUiEffect.Notified(0), CounterUiEffect.Notified(1)), received.toList())
    }

    @Test
    fun givenOnInit_whenScreenLeavesAndComesBack_thenRunsOncePerViewModel() = runComposeUiTest {
        val viewModel = CounterViewModel()
        var shown by mutableStateOf(true)
        setContent {
            if (shown) {
                Stateful(handlerFactory = { viewModel }) {
                    OnInit { execUiIntent(CounterUiIntent.Load) }
                }
            }
        }
        waitForIdle()
        shown = false
        waitForIdle()
        shown = true
        waitForIdle()

        assertEquals(1, viewModel.loads)
    }

    @Test
    fun givenLoader_whenViewModelStartsAndStopsLoading_thenScreenFollows() = runComposeUiTest {
        val viewModel = CounterViewModel()
        setContent {
            Stateful(handlerFactory = { viewModel }) {
                val loading by isLoading()
                Text(if (loading) "cargando" else "listo")
            }
        }
        onNodeWithText("listo").assertExists()

        viewModel.isLoading = true
        onNodeWithText("cargando").assertExists()

        viewModel.isLoading = false
        onNodeWithText("listo").assertExists()
    }

    @Test
    fun givenSubstateInteractors_whenScreenEnablesAndDisables_thenViewModelAndScreenAgree() = runComposeUiTest {
        val viewModel = CounterViewModel()
        setContent {
            Stateful(handlerFactory = { viewModel }) {
                val enabled by uiSubstateIsEnabled<Confirm>()
                Column {
                    Text(if (enabled) "abierto" else "cerrado")
                    UiSubstateIsEnabled<Confirm> { Text("texto=${it.text}") }
                    Text("abrir", Modifier.clickable { enableUiSubstate(Confirm("hola")) })
                    Text("cerrar", Modifier.clickable { disableUiSubstate<Confirm>() })
                }
            }
        }

        onNodeWithText("abrir").performClick()
        onNodeWithText("abierto").assertExists()
        onNodeWithText("texto=hola").assertExists()
        assertEquals(Confirm("hola"), viewModel.getUiSubstate(Confirm::class))

        onNodeWithText("cerrar").performClick()
        onNodeWithText("cerrado").assertExists()
        onNodeWithText("texto=hola").assertDoesNotExist()

        viewModel.enableUiSubstate(Confirm("desde el ViewModel"))
        onNodeWithText("texto=desde el ViewModel").assertExists()
    }
}
