package com.keltam.kore.compose

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.keltam.kore.DispatcherProvider
import com.keltam.kore.KoreDispatchers
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.handler.enableUiSubstate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.koin.core.context.stopKoin
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** Los componentes que dibujan cada substate: diálogo, bottom sheet, modal flexible, snackbars y globales. */
@OptIn(ExperimentalTestApi::class, KoreInternalApi::class)
class SubstateComponentsTest {
    private val previous = KoreDispatchers.provider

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
    fun givenReplacedHandler_whenDismissingDialog_thenOnlyCurrentSubstateCloses() = checkReplacedHandler(sheet = false)

    @Test
    fun givenReplacedHandler_whenDismissingBottomSheet_thenOnlyCurrentSubstateCloses() =
        checkReplacedHandler(sheet = true)

    private fun checkReplacedHandler(sheet: Boolean) = runComposeUiTest {
        val first = CounterViewModel().apply { enableUiSubstate(value = Confirm(text = "primero")) }
        val second = CounterViewModel().apply { enableUiSubstate(value = Confirm(text = "segundo")) }
        val current = mutableStateOf(value = first)
        setContent {
            TestEntry(
                route = "Contador",
                model = current.value,
            ) {
                Stateful<CounterViewModel> {
                    if (sheet) {
                        BottomSheetUiSubstate<Confirm> {
                            Text(
                                text = it.text,
                                modifier = Modifier.clickable { dismiss() },
                            )
                        }
                    } else {
                        DialogUiSubstate<Confirm> {
                            Text(
                                text = it.text,
                                modifier = Modifier.clickable { dismiss() },
                            )
                        }
                    }
                }
            }
        }
        onNodeWithText(text = "primero").assertExists()
        runOnIdle { current.value = second }
        onNodeWithText(text = "segundo").performClick()
        waitUntil { second.getUiSubstate(kClass = Confirm::class) == null }
        assertEquals(
            expected = Confirm(text = "primero"),
            actual = first.getUiSubstate(kClass = Confirm::class),
        )
    }

    @Test
    fun givenHidingSheet_whenHandlerChanges_thenPendingDismissalIsCancelled() = runComposeUiTest {
        val first = CounterViewModel().apply { enableUiSubstate(value = Confirm(text = "primero")) }
        val second = CounterViewModel().apply { enableUiSubstate(value = Confirm(text = "segundo")) }
        val current = mutableStateOf(value = first)
        lateinit var close: () -> Unit
        setContent {
            TestEntry(
                route = "Contador",
                model = current.value,
            ) {
                Stateful<CounterViewModel> {
                    BottomSheetUiSubstate<Confirm> {
                        close = ::dismiss
                        Text(text = it.text)
                    }
                }
            }
        }
        assertAtBottom(text = "primero")
        mainClock.autoAdvance = false
        runOnIdle { close() }
        mainClock.advanceTimeByFrame()
        current.value = second
        mainClock.advanceTimeByFrame()
        mainClock.autoAdvance = true
        waitForIdle()
        assertAtBottom(text = "segundo")
        assertEquals(
            expected = Confirm(text = "primero"),
            actual = first.getUiSubstate(kClass = Confirm::class),
        )
        assertEquals(
            expected = Confirm(text = "segundo"),
            actual = second.getUiSubstate(kClass = Confirm::class),
        )
    }

    @Test
    fun givenOpenModal_whenReplacedByDisabledHandler_thenDoesNotReportDismissal() = runComposeUiTest {
        val current =
            mutableStateOf(value = CounterViewModel().apply { enableUiSubstate(value = Confirm(text = "abierto")) })
        var dismissals = 0
        setContent {
            TestEntry(
                route = "Contador",
                model = current.value,
            ) {
                Stateful<CounterViewModel> {
                    ModalUiSubstate<Confirm>(onDismiss = { dismissals++ }) { Text(text = it.text) }
                }
            }
        }
        onNodeWithText(text = "abierto").assertExists()
        runOnIdle { current.value = CounterViewModel() }
        onNodeWithText(text = "abierto").assertDoesNotExist()
        assertEquals(
            expected = 0,
            actual = dismissals,
        )
    }

    @Test
    fun givenOpenModal_whenSubstateClassChanges_thenDoesNotReportPreviousDismissal() = runComposeUiTest {
        val viewModel = CounterViewModel().apply { enableUiSubstate(value = Confirm(text = "abierto")) }
        val showConfirm = mutableStateOf(value = true)
        var dismissals = 0
        startCounterKoin(model = viewModel)
        setContent {
            Stateful<CounterViewModel> {
                val type = if (showConfirm.value) Confirm::class else Toast::class
                ModalUiSubstate(
                    kClass = type,
                    onDismiss = { dismissals++ },
                ) { Text(text = "abierto") }
            }
        }
        onNodeWithText(text = "abierto").assertExists()
        runOnIdle { showConfirm.value = false }
        onNodeWithText(text = "abierto").assertDoesNotExist()
        assertEquals(
            expected = 0,
            actual = dismissals,
        )
    }

    @Test
    fun givenUpdatedDuration_whenNextSnackbarArrives_thenUsesLatestDuration() = runComposeUiTest {
        val viewModel = CounterViewModel()
        val duration = mutableStateOf(value = 60.seconds)
        startCounterKoin(model = viewModel)
        setContent {
            Stateful<CounterViewModel> {
                SnackbarHostUiSubstate {
                    SnackbarUiSubstate<Toast>(
                        duration = duration.value,
                    ) {
                        Text(
                            text = it.text,
                            modifier = Modifier.clickable { dismiss() },
                        )
                    }
                }
            }
        }
        viewModel.enableUiSubstate(value = Toast(text = "primero"))
        onNodeWithText(text = "primero").performClick()
        mainClock.autoAdvance = false
        duration.value = 1.seconds
        mainClock.advanceTimeByFrame()
        mainClock.autoAdvance = true
        waitForIdle()
        viewModel.enableUiSubstate(value = Toast(text = "siguiente"))
        onNodeWithText(text = "siguiente").assertExists()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text = "siguiente").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun givenDialogUiSubstate_whenEnabledAndDismissed_thenOpensAndCloses() = runComposeUiTest {
        val viewModel = CounterViewModel()
        var dismissals = 0
        startCounterKoin(model = viewModel)
        setContent {
            Stateful<CounterViewModel> {
                DialogUiSubstate<Confirm>(onDismiss = { dismissals++ }) { confirm ->
                    Text(
                        text = "diálogo ${confirm.text}",
                        modifier = Modifier.clickable { dismiss() },
                    )
                }
            }
        }
        onAllNodes(matcher = isDialog()).assertCountEquals(expectedSize = 0)

        viewModel.enableUiSubstate(value = Confirm(text = "a"))
        onNode(matcher = isDialog()).assertExists()
        onNodeWithText(text = "diálogo a").performClick()

        onAllNodes(matcher = isDialog()).assertCountEquals(expectedSize = 0)
        assertNull(actual = viewModel.getUiSubstate(kClass = Confirm::class))
        assertEquals(
            expected = 1,
            actual = dismissals,
        )
    }

    @Test
    fun givenBottomSheetUiSubstate_whenEnabledAndDismissed_thenOpensAndClosesAfterHiding() = runComposeUiTest {
        val viewModel = CounterViewModel()
        startCounterKoin(model = viewModel)
        setContent {
            Stateful<CounterViewModel> {
                BottomSheetUiSubstate<Confirm> { confirm ->
                    Text(
                        text = "hoja ${confirm.text}",
                        modifier = Modifier.clickable { dismiss() },
                    )
                }
            }
        }

        viewModel.enableUiSubstate(value = Confirm(text = "b"))
        assertAtBottom(text = "hoja b")
        onNodeWithText(text = "hoja b").performClick()

        waitUntil { viewModel.getUiSubstate(kClass = Confirm::class) == null }
        onNodeWithText(text = "hoja b").assertDoesNotExist()
    }

    @Test
    fun givenNotCancelableBottomSheet_whenContentDismisses_thenCloses() = runComposeUiTest {
        val viewModel = CounterViewModel()
        startCounterKoin(model = viewModel)
        setContent {
            Stateful<CounterViewModel> {
                BottomSheetUiSubstate<Confirm>(isCancelable = false) { confirm ->
                    Text(
                        text = "hoja ${confirm.text}",
                        modifier = Modifier.clickable { dismiss() },
                    )
                }
            }
        }

        viewModel.enableUiSubstate(value = Confirm(text = "fija"))
        onNodeWithText(text = "hoja fija").performClick()

        waitUntil { viewModel.getUiSubstate(kClass = Confirm::class) == null }
        onNodeWithText(text = "hoja fija").assertDoesNotExist()
    }

    @Test
    fun givenWideWindow_whenFlexModalOpens_thenIsDialog() = runComposeUiTest {
        val viewModel = CounterViewModel()
        startCounterKoin(model = viewModel)
        setContent {
            Stateful<CounterViewModel> {
                FlexModalUiSubstate<Confirm>(dialogMinWidth = 0.dp) { Text(text = "flex ${it.text}") }
            }
        }

        viewModel.enableUiSubstate(value = Confirm(text = "c"))

        assertCentered(text = "flex c")
    }

    @Test
    fun givenNarrowWindow_whenFlexModalOpens_thenIsBottomSheet() = runComposeUiTest {
        val viewModel = CounterViewModel()
        startCounterKoin(model = viewModel)
        setContent {
            Stateful<CounterViewModel> {
                FlexModalUiSubstate<Confirm>(dialogMinWidth = 100_000.dp) { Text(text = "flex ${it.text}") }
            }
        }

        viewModel.enableUiSubstate(value = Confirm(text = "d"))

        assertAtBottom(text = "flex d")
    }

    @Test
    fun givenSnackbarHost_whenTwoSubstatesArrive_thenShowsThemOneAfterTheOther() = runComposeUiTest {
        val viewModel = CounterViewModel()
        startCounterKoin(model = viewModel)
        setContent {
            Stateful<CounterViewModel> {
                // El tiempo de cada snackbar corre con el reloj real, no con el del test: uno corto.
                SnackbarHostUiSubstate(defaultDuration = 1.seconds) {
                    SnackbarUiSubstate<Toast> { toast -> Text(text = "snackbar ${toast.text}") }
                }
            }
        }
        waitForIdle()

        viewModel.enableUiSubstate(value = Toast(text = "1"))
        waitForIdle()
        // El substate se deshabilita al entrar en la cola: el ViewModel puede encolar otro enseguida.
        assertNull(actual = viewModel.getUiSubstate(kClass = Toast::class))
        viewModel.enableUiSubstate(value = Toast(text = "2"))
        waitForIdle()
        onNodeWithText(text = "snackbar 1").assertExists()
        onNodeWithText(text = "snackbar 2").assertDoesNotExist()

        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text = "snackbar 2").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(text = "snackbar 1").assertDoesNotExist()
    }

    /** Un bottom sheet deja su contenido abajo de la ventana (768 px de alto en el test). */
    private fun ComposeUiTest.assertAtBottom(text: String) {
        val bounds = onNodeWithText(text = text).fetchSemanticsNode().boundsInRoot
        assertTrue(
            actual = bounds.bottom > 700f,
            message = "$text debería estar abajo, como en un bottom sheet: $bounds",
        )
    }

    /** Un diálogo deja su contenido al centro de la ventana. */
    private fun ComposeUiTest.assertCentered(text: String) {
        val bounds = onNodeWithText(text = text).fetchSemanticsNode().boundsInRoot
        assertTrue(
            actual = bounds.top in 300f..450f,
            message = "$text debería estar al centro, como en un diálogo: $bounds",
        )
    }

    @Test
    fun givenGlobalUiSubstate_whenScreenViewModelEnablesIt_thenScreenDrawsIt() = runComposeUiTest {
        val viewModel = CounterViewModel()
        startCounterKoin(model = viewModel)
        setContent {
            GlobalUiSubstate(substates = { DialogUiSubstate<Confirm> { Text(text = "global ${it.text}") } }) {
                Stateful<CounterViewModel> { Text(text = "pantalla") }
            }
        }
        onNodeWithText(text = "pantalla").assertExists()

        viewModel.enableUiSubstate(value = Confirm(text = "e"))

        onNodeWithText(text = "global e").assertExists()
    }
}
