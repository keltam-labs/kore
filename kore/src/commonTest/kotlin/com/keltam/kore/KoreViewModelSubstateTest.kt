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

        assertEquals(
            expected = Dialog(message = "Hola"),
            actual = viewModel.getUiSubstate(kClass = Dialog::class),
        )
    }

    @Test
    fun givenSubstateEnabledInside_whenEnabledAgainWithAnotherValue_thenKeepsTheFirst() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.open(message = "Primero")

        viewModel.open(message = "Segundo")

        assertEquals(
            expected = Dialog(message = "Primero"),
            actual = viewModel.getUiSubstate(kClass = Dialog::class),
        )
    }

    @Test
    fun givenSubstateEnabledInside_whenEnabledOrReplaced_thenTakesNewValueWithoutBeingDisabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.show(message = "Catálogo")
        val seen = mutableListOf<Dialog?>()
        backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
            viewModel.observeUiSubstate(kClass = Dialog::class).collect { value -> seen += value }
        }

        viewModel.show(message = "Configuración")

        assertEquals<List<Dialog?>>(
            expected = listOf(Dialog(message = "Catálogo"), Dialog(message = "Configuración")),
            actual = seen,
        )
    }

    @Test
    fun givenSubstateDisabled_whenEnabledOrReplacedInside_thenEnabledWithThatValue() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.show(message = "Hola")

        assertEquals(
            expected = Dialog(message = "Hola"),
            actual = viewModel.getUiSubstate(kClass = Dialog::class),
        )
    }

    @Test
    fun givenSubstateEnabledInside_whenDisabledInside_thenDisabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.open(message = "Hola")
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
            message = "Guardado",
            duration = 3.seconds,
        )

        advanceTimeBy(delayTimeMillis = 2_000)

        assertEquals(
            expected = Dialog(message = "Guardado"),
            actual = viewModel.getUiSubstate(kClass = Dialog::class),
        )
    }

    @Test
    fun givenSubstateEnabledInsideWithTime_whenTimePasses_thenDisabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.open(
            message = "Guardado",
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
