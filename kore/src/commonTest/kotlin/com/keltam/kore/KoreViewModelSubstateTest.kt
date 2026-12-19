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
 * La forma de manejar substates dentro de un [KoreViewModel]: `enable()` y `enableOrReplace()` sobre el valor, y
 * `disableUiSubstate<T>()` para cerrarlo. Las dos primeras usan el slot de la clase del valor, aunque se haya declarado
 * con su supertipo: el mismo que leen `getUiSubstate` y `observeUiSubstate` con esa clase.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KoreViewModelSubstateTest {
    @Test
    fun givenViewModel_whenSubstateEnabledInside_thenReadableByItsType() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.open(message = "Hola")

        assertEquals(Dialog(message = "Hola"), viewModel.getUiSubstate(Dialog::class))
    }

    @Test
    fun givenSubstateEnabledInside_whenEnabledAgainWithAnotherValue_thenKeepsTheFirst() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.open(message = "Primero")

        viewModel.open(message = "Segundo")

        assertEquals(Dialog(message = "Primero"), viewModel.getUiSubstate(Dialog::class))
    }

    @Test
    fun givenSubstateEnabledInside_whenEnabledOrReplaced_thenTakesNewValueWithoutBeingDisabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.show(message = "Catálogo")
        val seen = mutableListOf<Dialog?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.observeUiSubstate(Dialog::class).collect { value -> seen += value }
        }

        viewModel.show(message = "Configuración")

        assertEquals<List<Dialog?>>(listOf(Dialog(message = "Catálogo"), Dialog(message = "Configuración")), seen)
    }

    @Test
    fun givenSubstateDisabled_whenEnabledOrReplacedInside_thenEnabledWithThatValue() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.show(message = "Hola")

        assertEquals(Dialog(message = "Hola"), viewModel.getUiSubstate(Dialog::class))
    }

    @Test
    fun givenSubstateEnabledInside_whenDisabledInside_thenDisabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.open(message = "Hola")
        viewModel.openPanel()

        viewModel.close()

        assertNull(viewModel.getUiSubstate(Dialog::class))
        assertEquals(Panel, viewModel.getUiSubstate(Panel::class))
    }

    @Test
    fun givenSubstateEnabledInsideWithTime_whenTimeHasNotPassed_thenStillEnabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.open(
            message = "Guardado",
            duration = 3.seconds,
        )

        advanceTimeBy(2_000)

        assertEquals(Dialog(message = "Guardado"), viewModel.getUiSubstate(Dialog::class))
    }

    @Test
    fun givenSubstateEnabledInsideWithTime_whenTimePasses_thenDisabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.open(
            message = "Guardado",
            duration = 3.seconds,
        )

        advanceTimeBy(3_001)

        assertFalse(viewModel.isUiSubstateEnabled(Dialog::class))
    }

    @Test
    fun givenValueDeclaredWithSealedSupertype_whenEnabledInside_thenReadableByItsClass() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.openSheet(Sheet.Confirm)

        assertEquals(Sheet.Confirm, viewModel.getUiSubstate(Sheet.Confirm::class))
        assertNull(viewModel.getUiSubstate(Sheet::class))
    }

    @Test
    fun givenValueDeclaredWithSealedSupertype_whenEnabledOrReplacedInside_thenReadableByItsClass() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.showSheet(Sheet.Progress(percent = 10))

        viewModel.showSheet(Sheet.Progress(percent = 60))

        assertEquals(Sheet.Progress(percent = 60), viewModel.getUiSubstate(Sheet.Progress::class))
        assertNull(viewModel.getUiSubstate(Sheet::class))
    }

    @Test
    fun givenValuesOfTwoSubtypesDeclaredWithSupertype_whenEnabledInside_thenEachInItsOwnSlot() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.openSheet(Sheet.Confirm)
        viewModel.openSheet(Sheet.Progress(percent = 30))

        assertEquals(Sheet.Confirm, viewModel.getUiSubstate(Sheet.Confirm::class))
        assertEquals(Sheet.Progress(percent = 30), viewModel.getUiSubstate(Sheet.Progress::class))
    }

    @Test
    fun givenValueDeclaredWithSealedSupertypeAndTime_whenTimePasses_thenItsClassDisabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.openSheet(
            Sheet.Confirm,
            duration = 3.seconds,
        )

        advanceTimeBy(3_001)

        assertFalse(viewModel.isUiSubstateEnabled(Sheet.Confirm::class))
    }

    @Test
    fun givenValueDeclaredWithSealedSupertypeEnabled_whenItsClassDisabledInside_thenDisabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.openSheet(Sheet.Confirm)

        viewModel.closeConfirm()

        assertFalse(viewModel.isUiSubstateEnabled(Sheet.Confirm::class))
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
        KoreViewModel<SheetState, SheetIntent, SheetEffect>(SavedStateHandle(), { SheetState }) {
        fun open(
            message: String,
            duration: Duration? = null,
        ) = Dialog(message).enable(duration)

        fun show(message: String) = Dialog(message).enableOrReplace()

        fun close() = disableUiSubstate<Dialog>()

        fun openPanel() = Panel.enable()

        fun openSheet(
            sheet: Sheet,
            duration: Duration? = null,
        ) = sheet.enable(duration)

        fun showSheet(sheet: Sheet) = sheet.enableOrReplace()

        fun closeConfirm() = disableUiSubstate<Sheet.Confirm>()
    }
}
