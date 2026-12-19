package com.keltam.kore.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.keltam.kore.DispatcherProvider
import com.keltam.kore.KoreDispatchers
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.handler.enableUiSubstate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** Los interactores de [StatefulScope] con un `KoreViewModel` real. */
@OptIn(ExperimentalTestApi::class, KoreInternalApi::class)
class StatefulTest {
    private val previous = KoreDispatchers.provider

    // Sin confinar, cada intent corre dentro de execUiIntent: el estado ya cambió cuando la UI espera estar ociosa.
    @BeforeTest fun setUp() {
        KoreDispatchers.provider = object : DispatcherProvider {
            override val main: CoroutineDispatcher = Dispatchers.Unconfined
        }
    }

    @AfterTest fun tearDown() {
        stopKoin()
        KoreDispatchers.provider = previous
    }

    @Test
    fun givenStateful_whenIntentChangesState_thenScreenShowsNewState() = runComposeUiTest {
        val viewModel = CounterViewModel()
        startCounterKoin(viewModel)
        setContent {
            Stateful<CounterViewModel> {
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
        startCounterKoin(viewModel)
        setContent {
            Stateful<CounterViewModel> {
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
        startCounterKoin(viewModel)
        setContent {
            if (shown) {
                Stateful<CounterViewModel> {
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
        startCounterKoin(viewModel)
        setContent {
            Stateful<CounterViewModel> {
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
        startCounterKoin(viewModel)
        setContent {
            Stateful<CounterViewModel> {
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

    @Test
    fun givenEntryWithoutKoin_whenComposing_thenUsesSameInstance() = runComposeUiTest {
        val model = CounterViewModel()
        setContent {
            TestEntry("Contador", model) {
                Stateful<CounterViewModel> { assertSame(model, handler) }
            }
        }
        waitForIdle()
    }

    @Test
    fun givenEntry_whenNestingAnotherStateful_thenPanelUsesKoin() = runComposeUiTest {
        val screen = CounterViewModel()
        val panel = OtherViewModel()
        startKoin { modules(module { viewModel { panel } }) }
        setContent {
            TestEntry("Contador", screen) {
                Stateful<CounterViewModel> {
                    assertSame(screen, handler)
                    Stateful<OtherViewModel> {
                        assertSame(panel, handler)
                        Stateful<CounterViewModel> { assertSame(screen, handler) }
                    }
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun givenSiblingStatefuls_whenRecomposingAndRemovingPanel_thenEachUsesItsOwnModel() = runComposeUiTest {
        val screen = CounterViewModel()
        val panel = OtherViewModel()
        startKoin { modules(module { viewModel { panel } }) }
        var revision by mutableStateOf(0)
        var showPanel by mutableStateOf(true)
        setContent {
            TestEntry("Contador", screen) {
                Stateful<CounterViewModel> {
                    assertSame(screen, handler)
                    Text("Pantalla $revision")
                }
                if (showPanel) {
                    Stateful<OtherViewModel> {
                        assertSame(panel, handler)
                        Text("Panel $revision")
                    }
                }
            }
        }
        onNodeWithText("Pantalla 0").assertExists()
        onNodeWithText("Panel 0").assertExists()
        runOnIdle { revision++ }
        onNodeWithText("Pantalla 1").assertExists()
        onNodeWithText("Panel 1").assertExists()
        runOnIdle {
            showPanel = false
            revision++
        }
        onNodeWithText("Pantalla 2").assertExists()
        onNodeWithText("Panel 1").assertDoesNotExist()
        onNodeWithText("Panel 2").assertDoesNotExist()
    }

    @Test
    fun givenDerivedEntryModel_whenPanelAsksForBaseClass_thenPanelUsesKoin() = runComposeUiTest {
        val screen = DerivedViewModel()
        val panel = BaseViewModel()
        startKoin { modules(module { viewModel { panel } }) }
        setContent {
            TestEntry("Derivada", screen) {
                Stateful<DerivedViewModel> { assertSame(screen, handler) }
                Stateful<BaseViewModel> { assertSame(panel, handler) }
            }
        }
        waitForIdle()
    }

    @Test
    fun givenPreviewInsideEntry_whenComposing_thenIgnoresEntryAndKoin() = runComposeUiTest {
        val model = OtherViewModel()
        setContent {
            TestEntry("Otra", model) {
                ScreenPreview(CounterUiState(count = 7)) {
                    Stateful<CounterViewModel> { Text("count=${uiState().value.count}") }
                }
            }
        }
        onNodeWithText("count=7").assertExists()
    }

    private class OtherViewModel : ViewModel()

    private open class BaseViewModel : ViewModel()

    private class DerivedViewModel : BaseViewModel()
}

internal fun startCounterKoin(model: CounterViewModel) {
    startKoin { modules(module { viewModel { model } }) }
}

@Composable
internal fun TestEntry(
    route: String,
    model: ViewModel,
    content: @Composable () -> Unit,
) {
    val owner = checkNotNull(LocalViewModelStoreOwner.current)
    CompositionLocalProvider(
        LocalEntryViewModel provides EntryViewModel(route, model, owner),
        content = content,
    )
}
