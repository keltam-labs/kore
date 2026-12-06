package com.gucodero.kore.compose

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.gucodero.kore.DispatcherProvider
import com.gucodero.kore.KoreDispatchers
import com.gucodero.kore.handler.enableUiSubstate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** Los componentes que dibujan cada substate: diálogo, bottom sheet, modal flexible, snackbars y globales. */
@OptIn(ExperimentalTestApi::class)
class SubstateComponentsTest {

    private val previous = KoreDispatchers.provider

    @BeforeTest fun setUp() {
        KoreDispatchers.provider = object : DispatcherProvider {
            override val main: CoroutineDispatcher = Dispatchers.Unconfined
        }
    }

    @AfterTest fun tearDown() {
        KoreDispatchers.provider = previous
    }

    @Test
    fun givenDialogUiSubstate_whenEnabledAndDismissed_thenOpensAndCloses() = runComposeUiTest {
        val viewModel = CounterViewModel()
        var dismissals = 0
        setContent {
            Stateful(handlerFactory = { viewModel }) {
                DialogUiSubstate<Confirm>(onDismiss = { dismissals++ }) { confirm ->
                    Text("diálogo ${confirm.text}", Modifier.clickable { dismiss() })
                }
            }
        }
        onAllNodes(isDialog()).assertCountEquals(0)

        viewModel.enableUiSubstate(Confirm("a"))
        onNode(isDialog()).assertExists()
        onNodeWithText("diálogo a").performClick()

        onAllNodes(isDialog()).assertCountEquals(0)
        assertNull(viewModel.getUiSubstate(Confirm::class))
        assertEquals(1, dismissals)
    }

    @Test
    fun givenBottomSheetUiSubstate_whenEnabledAndDismissed_thenOpensAndClosesAfterHiding() = runComposeUiTest {
        val viewModel = CounterViewModel()
        setContent {
            Stateful(handlerFactory = { viewModel }) {
                BottomSheetUiSubstate<Confirm> { confirm ->
                    Text("hoja ${confirm.text}", Modifier.clickable { dismiss() })
                }
            }
        }

        viewModel.enableUiSubstate(Confirm("b"))
        assertAtBottom("hoja b")
        onNodeWithText("hoja b").performClick()

        waitUntil { viewModel.getUiSubstate(Confirm::class) == null }
        onNodeWithText("hoja b").assertDoesNotExist()
    }

    @Test
    fun givenNotCancelableBottomSheet_whenContentDismisses_thenCloses() = runComposeUiTest {
        val viewModel = CounterViewModel()
        setContent {
            Stateful(handlerFactory = { viewModel }) {
                BottomSheetUiSubstate<Confirm>(isCancelable = false) { confirm ->
                    Text("hoja ${confirm.text}", Modifier.clickable { dismiss() })
                }
            }
        }

        viewModel.enableUiSubstate(Confirm("fija"))
        onNodeWithText("hoja fija").performClick()

        waitUntil { viewModel.getUiSubstate(Confirm::class) == null }
        onNodeWithText("hoja fija").assertDoesNotExist()
    }

    @Test
    fun givenWideWindow_whenFlexModalOpens_thenIsDialog() = runComposeUiTest {
        val viewModel = CounterViewModel()
        setContent {
            Stateful(handlerFactory = { viewModel }) {
                FlexModalUiSubstate<Confirm>(dialogMinWidth = 0.dp) { Text("flex ${it.text}") }
            }
        }

        viewModel.enableUiSubstate(Confirm("c"))

        assertCentered("flex c")
    }

    @Test
    fun givenNarrowWindow_whenFlexModalOpens_thenIsBottomSheet() = runComposeUiTest {
        val viewModel = CounterViewModel()
        setContent {
            Stateful(handlerFactory = { viewModel }) {
                FlexModalUiSubstate<Confirm>(dialogMinWidth = 100_000.dp) { Text("flex ${it.text}") }
            }
        }

        viewModel.enableUiSubstate(Confirm("d"))

        assertAtBottom("flex d")
    }

    @Test
    fun givenSnackbarHost_whenTwoSubstatesArrive_thenShowsThemOneAfterTheOther() = runComposeUiTest {
        val viewModel = CounterViewModel()
        setContent {
            Stateful(handlerFactory = { viewModel }) {
                // El tiempo de cada snackbar corre con el reloj real, no con el del test: uno corto.
                SnackbarHostUiSubstate(defaultDuration = 1.seconds) {
                    SnackbarUiSubstate<Toast> { toast -> Text("snackbar ${toast.text}") }
                }
            }
        }
        waitForIdle()

        viewModel.enableUiSubstate(Toast("1"))
        waitForIdle()
        // El substate se deshabilita al entrar en la cola: el ViewModel puede encolar otro enseguida.
        assertNull(viewModel.getUiSubstate(Toast::class))
        viewModel.enableUiSubstate(Toast("2"))
        waitForIdle()
        onNodeWithText("snackbar 1").assertExists()
        onNodeWithText("snackbar 2").assertDoesNotExist()

        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("snackbar 2").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("snackbar 1").assertDoesNotExist()
    }

    /** Un bottom sheet deja su contenido abajo de la ventana (768 px de alto en el test). */
    private fun ComposeUiTest.assertAtBottom(text: String) {
        val bounds = onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.bottom > 700f, "$text debería estar abajo, como en un bottom sheet: $bounds")
    }

    /** Un diálogo deja su contenido al centro de la ventana. */
    private fun ComposeUiTest.assertCentered(text: String) {
        val bounds = onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.top in 300f..450f, "$text debería estar al centro, como en un diálogo: $bounds")
    }

    @Test
    fun givenGlobalUiSubstate_whenScreenViewModelEnablesIt_thenScreenDrawsIt() = runComposeUiTest {
        val viewModel = CounterViewModel()
        setContent {
            GlobalUiSubstate(substates = { DialogUiSubstate<Confirm> { Text("global ${it.text}") } }) {
                Stateful(handlerFactory = { viewModel }) { Text("pantalla") }
            }
        }
        onNodeWithText("pantalla").assertExists()

        viewModel.enableUiSubstate(Confirm("e"))

        onNodeWithText("global e").assertExists()
    }
}
