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
        startCounterKoin(model = viewModel)
        setContent {
            Stateful<CounterViewModel> {
                val state by uiState()
                Text(
                    text = "count=${state.count}",
                    modifier = Modifier.clickable { execUiIntent(intent = CounterUiIntent.Increment) },
                )
            }
        }

        onNodeWithText(text = "count=0").performClick()
        onNodeWithText(text = "count=1").performClick()

        onNodeWithText(text = "count=2").assertExists()
    }

    @Test
    fun givenOnUiEffect_whenViewModelSendsEffects_thenReceivesEachOnceInOrder() = runComposeUiTest {
        val viewModel = CounterViewModel()
        val received = mutableStateListOf<CounterUiEffect>()
        startCounterKoin(model = viewModel)
        setContent {
            Stateful<CounterViewModel> {
                OnUiEffect { received += it }
            }
        }
        waitForIdle()

        viewModel.execUiIntent(intent = CounterUiIntent.Notify)
        viewModel.execUiIntent(intent = CounterUiIntent.Increment)
        viewModel.execUiIntent(intent = CounterUiIntent.Notify)
        waitForIdle()

        assertEquals(
            expected = listOf(CounterUiEffect.Notified(count = 0), CounterUiEffect.Notified(count = 1)),
            actual = received.toList(),
        )
    }

    @Test
    fun givenOnInit_whenScreenLeavesAndComesBack_thenRunsOncePerViewModel() = runComposeUiTest {
        val viewModel = CounterViewModel()
        var shown by mutableStateOf(value = true)
        startCounterKoin(model = viewModel)
        setContent {
            if (shown) {
                Stateful<CounterViewModel> {
                    OnInit { execUiIntent(intent = CounterUiIntent.Load) }
                }
            }
        }
        waitForIdle()
        shown = false
        waitForIdle()
        shown = true
        waitForIdle()

        assertEquals(
            expected = 1,
            actual = viewModel.loads,
        )
    }

    @Test
    fun givenLoader_whenViewModelStartsAndStopsLoading_thenScreenFollows() = runComposeUiTest {
        val viewModel = CounterViewModel()
        startCounterKoin(model = viewModel)
        setContent {
            Stateful<CounterViewModel> {
                val loading by isLoading()
                Text(text = if (loading) "cargando" else "listo")
            }
        }
        onNodeWithText(text = "listo").assertExists()

        viewModel.isLoading = true
        onNodeWithText(text = "cargando").assertExists()

        viewModel.isLoading = false
        onNodeWithText(text = "listo").assertExists()
    }

    @Test
    fun givenSubstateInteractors_whenScreenEnablesAndDisables_thenViewModelAndScreenAgree() = runComposeUiTest {
        val viewModel = CounterViewModel()
        startCounterKoin(model = viewModel)
        setContent {
            Stateful<CounterViewModel> {
                val enabled by uiSubstateIsEnabled<Confirm>()
                Column {
                    Text(text = if (enabled) "abierto" else "cerrado")
                    UiSubstateIsEnabled<Confirm> { Text(text = "texto=${it.text}") }
                    Text(
                        text = "abrir",
                        modifier = Modifier.clickable { enableUiSubstate(value = Confirm(text = "hola")) },
                    )
                    Text(
                        text = "cerrar",
                        modifier = Modifier.clickable { disableUiSubstate<Confirm>() },
                    )
                }
            }
        }

        onNodeWithText(text = "abrir").performClick()
        onNodeWithText(text = "abierto").assertExists()
        onNodeWithText(text = "texto=hola").assertExists()
        assertEquals(
            expected = Confirm(text = "hola"),
            actual = viewModel.getUiSubstate(kClass = Confirm::class),
        )

        onNodeWithText(text = "cerrar").performClick()
        onNodeWithText(text = "cerrado").assertExists()
        onNodeWithText(text = "texto=hola").assertDoesNotExist()

        viewModel.enableUiSubstate(value = Confirm(text = "desde el ViewModel"))
        onNodeWithText(text = "texto=desde el ViewModel").assertExists()
    }

    @Test
    fun givenEntryWithoutKoin_whenComposing_thenUsesSameInstance() = runComposeUiTest {
        val model = CounterViewModel()
        setContent {
            TestEntry(
                route = "Contador",
                model = model,
            ) {
                Stateful<CounterViewModel> {
                    assertSame(
                        expected = model,
                        actual = handler,
                    )
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun givenEntry_whenNestingAnotherStateful_thenPanelUsesKoin() = runComposeUiTest {
        val screen = CounterViewModel()
        val panel = OtherViewModel()
        startKoin { modules(modules = module { viewModel { panel } }) }
        setContent {
            TestEntry(
                route = "Contador",
                model = screen,
            ) {
                Stateful<CounterViewModel> {
                    assertSame(
                        expected = screen,
                        actual = handler,
                    )
                    Stateful<OtherViewModel> {
                        assertSame(
                            expected = panel,
                            actual = handler,
                        )
                        Stateful<CounterViewModel> {
                            assertSame(
                                expected = screen,
                                actual = handler,
                            )
                        }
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
        startKoin { modules(modules = module { viewModel { panel } }) }
        var revision by mutableStateOf(value = 0)
        var showPanel by mutableStateOf(value = true)
        setContent {
            TestEntry(
                route = "Contador",
                model = screen,
            ) {
                Stateful<CounterViewModel> {
                    assertSame(
                        expected = screen,
                        actual = handler,
                    )
                    Text(text = "Pantalla $revision")
                }
                if (showPanel) {
                    Stateful<OtherViewModel> {
                        assertSame(
                            expected = panel,
                            actual = handler,
                        )
                        Text(text = "Panel $revision")
                    }
                }
            }
        }
        onNodeWithText(text = "Pantalla 0").assertExists()
        onNodeWithText(text = "Panel 0").assertExists()
        runOnIdle { revision++ }
        onNodeWithText(text = "Pantalla 1").assertExists()
        onNodeWithText(text = "Panel 1").assertExists()
        runOnIdle {
            showPanel = false
            revision++
        }
        onNodeWithText(text = "Pantalla 2").assertExists()
        onNodeWithText(text = "Panel 1").assertDoesNotExist()
        onNodeWithText(text = "Panel 2").assertDoesNotExist()
    }

    @Test
    fun givenDerivedEntryModel_whenPanelAsksForBaseClass_thenPanelUsesKoin() = runComposeUiTest {
        val screen = DerivedViewModel()
        val panel = BaseViewModel()
        startKoin { modules(modules = module { viewModel { panel } }) }
        setContent {
            TestEntry(
                route = "Derivada",
                model = screen,
            ) {
                Stateful<DerivedViewModel> {
                    assertSame(
                        expected = screen,
                        actual = handler,
                    )
                }
                Stateful<BaseViewModel> {
                    assertSame(
                        expected = panel,
                        actual = handler,
                    )
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun givenPreviewInsideEntry_whenComposing_thenIgnoresEntryAndKoin() = runComposeUiTest {
        val model = OtherViewModel()
        setContent {
            TestEntry(
                route = "Otra",
                model = model,
            ) {
                ScreenPreview(uiState = CounterUiState(count = 7)) {
                    Stateful<CounterViewModel> { Text(text = "count=${uiState().value.count}") }
                }
            }
        }
        onNodeWithText(text = "count=7").assertExists()
    }

    private class OtherViewModel : ViewModel()

    private open class BaseViewModel : ViewModel()

    private class DerivedViewModel : BaseViewModel()
}

internal fun startCounterKoin(model: CounterViewModel) {
    startKoin { modules(modules = module { viewModel { model } }) }
}

@Composable
internal fun TestEntry(
    route: String,
    model: ViewModel,
    content: @Composable () -> Unit,
) {
    val owner = checkNotNull(value = LocalViewModelStoreOwner.current)
    CompositionLocalProvider(
        value = LocalEntryViewModel provides EntryViewModel(
            route = route,
            model = model,
            owner = owner,
        ),
        content = content,
    )
}
