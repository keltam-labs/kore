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

/** Substate components for dialogs, bottom sheets, adaptive modals, snackbars and global substates. */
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
        val first = CounterViewModel().apply { enableUiSubstate(value = Confirm(text = "first")) }
        val second = CounterViewModel().apply { enableUiSubstate(value = Confirm(text = "second")) }
        val current = mutableStateOf(value = first)
        setContent {
            TestEntry(
                route = "Counter",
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
        onNodeWithText(text = "first").assertExists()
        runOnIdle { current.value = second }
        onNodeWithText(text = "second").performClick()
        waitUntil { second.getUiSubstate(kClass = Confirm::class) == null }
        assertEquals(
            expected = Confirm(text = "first"),
            actual = first.getUiSubstate(kClass = Confirm::class),
        )
    }

    @Test
    fun givenHidingSheet_whenHandlerChanges_thenPendingDismissalIsCancelled() = runComposeUiTest {
        val first = CounterViewModel().apply { enableUiSubstate(value = Confirm(text = "first")) }
        val second = CounterViewModel().apply { enableUiSubstate(value = Confirm(text = "second")) }
        val current = mutableStateOf(value = first)
        lateinit var close: () -> Unit
        setContent {
            TestEntry(
                route = "Counter",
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
        assertAtBottom(text = "first")
        mainClock.autoAdvance = false
        runOnIdle { close() }
        mainClock.advanceTimeByFrame()
        current.value = second
        mainClock.advanceTimeByFrame()
        mainClock.autoAdvance = true
        waitForIdle()
        assertAtBottom(text = "second")
        assertEquals(
            expected = Confirm(text = "first"),
            actual = first.getUiSubstate(kClass = Confirm::class),
        )
        assertEquals(
            expected = Confirm(text = "second"),
            actual = second.getUiSubstate(kClass = Confirm::class),
        )
    }

    @Test
    fun givenOpenModal_whenReplacedByDisabledHandler_thenDoesNotReportDismissal() = runComposeUiTest {
        val current =
            mutableStateOf(value = CounterViewModel().apply { enableUiSubstate(value = Confirm(text = "open")) })
        var dismissals = 0
        setContent {
            TestEntry(
                route = "Counter",
                model = current.value,
            ) {
                Stateful<CounterViewModel> {
                    ModalUiSubstate<Confirm>(onDismiss = { dismissals++ }) { Text(text = it.text) }
                }
            }
        }
        onNodeWithText(text = "open").assertExists()
        runOnIdle { current.value = CounterViewModel() }
        onNodeWithText(text = "open").assertDoesNotExist()
        assertEquals(
            expected = 0,
            actual = dismissals,
        )
    }

    @Test
    fun givenOpenModal_whenSubstateClassChanges_thenDoesNotReportPreviousDismissal() = runComposeUiTest {
        val viewModel = CounterViewModel().apply { enableUiSubstate(value = Confirm(text = "open")) }
        val showConfirm = mutableStateOf(value = true)
        var dismissals = 0
        startCounterKoin(model = viewModel)
        setContent {
            Stateful<CounterViewModel> {
                val type = if (showConfirm.value) Confirm::class else Toast::class
                ModalUiSubstate(
                    kClass = type,
                    onDismiss = { dismissals++ },
                ) { Text(text = "open") }
            }
        }
        onNodeWithText(text = "open").assertExists()
        runOnIdle { showConfirm.value = false }
        onNodeWithText(text = "open").assertDoesNotExist()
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
                    SnackbarUiSubstate<Toast>(duration = duration.value) {
                        Text(
                            text = it.text,
                            modifier = Modifier.clickable { dismiss() },
                        )
                    }
                }
            }
        }
        viewModel.enableUiSubstate(value = Toast(text = "first"))
        onNodeWithText(text = "first").performClick()
        mainClock.autoAdvance = false
        duration.value = 1.seconds
        mainClock.advanceTimeByFrame()
        mainClock.autoAdvance = true
        waitForIdle()
        viewModel.enableUiSubstate(value = Toast(text = "next"))
        onNodeWithText(text = "next").assertExists()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text = "next").fetchSemanticsNodes().isEmpty() }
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
                        text = "dialog ${confirm.text}",
                        modifier = Modifier.clickable { dismiss() },
                    )
                }
            }
        }
        onAllNodes(matcher = isDialog()).assertCountEquals(expectedSize = 0)

        viewModel.enableUiSubstate(value = Confirm(text = "a"))
        onNode(matcher = isDialog()).assertExists()
        onNodeWithText(text = "dialog a").performClick()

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
                        text = "sheet ${confirm.text}",
                        modifier = Modifier.clickable { dismiss() },
                    )
                }
            }
        }

        viewModel.enableUiSubstate(value = Confirm(text = "b"))
        assertAtBottom(text = "sheet b")
        onNodeWithText(text = "sheet b").performClick()

        waitUntil { viewModel.getUiSubstate(kClass = Confirm::class) == null }
        onNodeWithText(text = "sheet b").assertDoesNotExist()
    }

    @Test
    fun givenNotCancelableBottomSheet_whenContentDismisses_thenCloses() = runComposeUiTest {
        val viewModel = CounterViewModel()
        startCounterKoin(model = viewModel)
        setContent {
            Stateful<CounterViewModel> {
                BottomSheetUiSubstate<Confirm>(isCancelable = false) { confirm ->
                    Text(
                        text = "sheet ${confirm.text}",
                        modifier = Modifier.clickable { dismiss() },
                    )
                }
            }
        }

        viewModel.enableUiSubstate(value = Confirm(text = "fixed"))
        onNodeWithText(text = "sheet fixed").performClick()

        waitUntil { viewModel.getUiSubstate(kClass = Confirm::class) == null }
        onNodeWithText(text = "sheet fixed").assertDoesNotExist()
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
                // Snackbars use real time, so keep the duration short.
                SnackbarHostUiSubstate(defaultDuration = 1.seconds) {
                    SnackbarUiSubstate<Toast> { toast -> Text(text = "snackbar ${toast.text}") }
                }
            }
        }
        waitForIdle()

        viewModel.enableUiSubstate(value = Toast(text = "1"))
        waitForIdle()
        // Enqueueing disables the substate so the view model can immediately queue another.
        assertNull(actual = viewModel.getUiSubstate(kClass = Toast::class))
        viewModel.enableUiSubstate(value = Toast(text = "2"))
        waitForIdle()
        onNodeWithText(text = "snackbar 1").assertExists()
        onNodeWithText(text = "snackbar 2").assertDoesNotExist()

        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text = "snackbar 2").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(text = "snackbar 1").assertDoesNotExist()
    }

    /** A bottom sheet places content at the bottom of the window (768 px tall in this test). */
    private fun ComposeUiTest.assertAtBottom(text: String) {
        val bounds = onNodeWithText(text = text).fetchSemanticsNode().boundsInRoot
        assertTrue(
            actual = bounds.bottom > 700f,
            message = "$text should be at the bottom of the window like a bottom sheet: $bounds",
        )
    }

    /** A dialog centers its content in the window. */
    private fun ComposeUiTest.assertCentered(text: String) {
        val bounds = onNodeWithText(text = text).fetchSemanticsNode().boundsInRoot
        assertTrue(
            actual = bounds.top in 300f..450f,
            message = "$text should be centered like a dialog: $bounds",
        )
    }

    @Test
    fun givenGlobalUiSubstate_whenScreenViewModelEnablesIt_thenScreenDrawsIt() = runComposeUiTest {
        val viewModel = CounterViewModel()
        startCounterKoin(model = viewModel)
        setContent {
            GlobalUiSubstate(substates = { DialogUiSubstate<Confirm> { Text(text = "global ${it.text}") } }) {
                Stateful<CounterViewModel> { Text(text = "screen") }
            }
        }
        onNodeWithText(text = "screen").assertExists()

        viewModel.enableUiSubstate(value = Confirm(text = "e"))

        onNodeWithText(text = "global e").assertExists()
    }
}
