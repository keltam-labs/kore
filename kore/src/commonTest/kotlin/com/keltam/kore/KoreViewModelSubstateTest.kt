package com.keltam.kore

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.handler.disableUiSubstate
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * [KoreViewModel] opens substates through `enable()` and `enableOrReplace()` and closes them with
 * `disableUiSubstate<T>()`. Both opening methods use the runtime class slot even for values declared as a supertype.
 * This matches `getUiSubstate` and `observeUiSubstate` for that class.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KoreViewModelSubstateTest {
    @Test
    fun givenViewModel_whenSubstateEnabledInside_thenReadableByItsType() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.open(message = "Hello")

        assertEquals(
            expected = Dialog(message = "Hello"),
            actual = viewModel.getUiSubstate(kClass = Dialog::class),
        )
    }

    @Test
    fun givenSubstateEnabledInside_whenEnabledAgainWithAnotherValue_thenKeepsTheFirst() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.open(message = "First")

        viewModel.open(message = "Second")

        assertEquals(
            expected = Dialog(message = "First"),
            actual = viewModel.getUiSubstate(kClass = Dialog::class),
        )
    }

    @Test
    fun givenSubstateEnabledInside_whenEnabledOrReplaced_thenTakesNewValueWithoutBeingDisabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.show(message = "Catalog")
        val seen = mutableListOf<Dialog?>()
        backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
            viewModel.observeUiSubstate(kClass = Dialog::class).collect { value -> seen += value }
        }

        viewModel.show(message = "Settings")

        assertEquals<List<Dialog?>>(
            expected = listOf(Dialog(message = "Catalog"), Dialog(message = "Settings")),
            actual = seen,
        )
    }

    @Test
    fun givenSubstateDisabled_whenEnabledOrReplacedInside_thenEnabledWithThatValue() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.show(message = "Hello")

        assertEquals(
            expected = Dialog(message = "Hello"),
            actual = viewModel.getUiSubstate(kClass = Dialog::class),
        )
    }

    @Test
    fun givenSubstateEnabledInside_whenDisabledInside_thenDisabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.open(message = "Hello")
        viewModel.openPanel()

        viewModel.close()

        assertNull(actual = viewModel.getUiSubstate(kClass = Dialog::class))
        assertEquals(
            expected = Panel,
            actual = viewModel.getUiSubstate(kClass = Panel::class),
        )
    }

    @Test
    fun givenSubstateEnabledInsideWithTime_whenTimeHasNotPassed_thenStillEnabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.open(
            message = "Saved",
            duration = 3.seconds,
        )

        advanceTimeBy(delayTimeMillis = 2_000)

        assertEquals(
            expected = Dialog(message = "Saved"),
            actual = viewModel.getUiSubstate(kClass = Dialog::class),
        )
    }

    @Test
    fun givenSubstateEnabledInsideWithTime_whenTimePasses_thenDisabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.open(
            message = "Saved",
            duration = 3.seconds,
        )

        advanceTimeBy(delayTimeMillis = 3_001)

        assertFalse(actual = viewModel.isUiSubstateEnabled(kClass = Dialog::class))
    }

    @Test
    fun givenValueDeclaredWithSealedSupertype_whenEnabledInside_thenReadableByItsClass() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.openSheet(sheet = Sheet.Confirm)

        assertEquals(
            expected = Sheet.Confirm,
            actual = viewModel.getUiSubstate(kClass = Sheet.Confirm::class),
        )
        assertNull(actual = viewModel.getUiSubstate(kClass = Sheet::class))
    }

    @Test
    fun givenValueDeclaredWithSealedSupertype_whenEnabledOrReplacedInside_thenReadableByItsClass() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.showSheet(sheet = Sheet.Progress(percent = 10))

        viewModel.showSheet(sheet = Sheet.Progress(percent = 60))

        assertEquals(
            expected = Sheet.Progress(percent = 60),
            actual = viewModel.getUiSubstate(kClass = Sheet.Progress::class),
        )
        assertNull(actual = viewModel.getUiSubstate(kClass = Sheet::class))
    }

    @Test
    fun givenValuesOfTwoSubtypesDeclaredWithSupertype_whenEnabledInside_thenEachInItsOwnSlot() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.openSheet(sheet = Sheet.Confirm)
        viewModel.openSheet(sheet = Sheet.Progress(percent = 30))

        assertEquals(
            expected = Sheet.Confirm,
            actual = viewModel.getUiSubstate(kClass = Sheet.Confirm::class),
        )
        assertEquals(
            expected = Sheet.Progress(percent = 30),
            actual = viewModel.getUiSubstate(kClass = Sheet.Progress::class),
        )
    }

    @Test
    fun givenValueDeclaredWithSealedSupertypeAndTime_whenTimePasses_thenItsClassDisabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.openSheet(
            sheet = Sheet.Confirm,
            duration = 3.seconds,
        )

        advanceTimeBy(delayTimeMillis = 3_001)

        assertFalse(actual = viewModel.isUiSubstateEnabled(kClass = Sheet.Confirm::class))
    }

    @Test
    fun givenValueDeclaredWithSealedSupertypeEnabled_whenItsClassDisabledInside_thenDisabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.openSheet(sheet = Sheet.Confirm)

        viewModel.closeConfirm()

        assertFalse(actual = viewModel.isUiSubstateEnabled(kClass = Sheet.Confirm::class))
    }

    private data class Dialog(
        val message: String,
    ) : UiSubstate

    private sealed interface Sheet : UiSubstate {
        data object Confirm : Sheet

        data class Progress(
            val percent: Int,
        ) : Sheet
    }

    private data object Panel : UiSubstate

    private data object SheetState : UiState

    private sealed interface SheetIntent : UiIntent

    private sealed interface SheetEffect : UiEffect

    private class SheetViewModel :
        KoreViewModel<SheetState, SheetIntent, SheetEffect>(
            savedStateHandle = SavedStateHandle(),
            defaultUiState = { SheetState },
        ) {
        fun open(
            message: String,
            duration: Duration? = null,
        ) = Dialog(message = message).enable(duration = duration)

        fun show(message: String) = Dialog(message = message).enableOrReplace()

        fun close() = disableUiSubstate<Dialog>()

        fun openPanel() = Panel.enable()

        fun openSheet(
            sheet: Sheet,
            duration: Duration? = null,
        ) = sheet.enable(duration = duration)

        fun showSheet(sheet: Sheet) = sheet.enableOrReplace()

        fun closeConfirm() = disableUiSubstate<Sheet.Confirm>()
    }
}
