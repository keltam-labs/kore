package com.gucodero.kore

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.handler.UiEffect
import com.gucodero.kore.handler.UiIntent
import com.gucodero.kore.handler.UiState
import com.gucodero.kore.handler.UiSubstate
import com.gucodero.kore.test.runKoreTest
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
 * La forma de manejar substates dentro de un [KoreViewModel]: `enable()`, `enableOrReplace()` y `disable()` sobre el
 * valor. Cada una usa el slot del tipo del receptor, el mismo que leen `getUiSubstate` y `observeUiSubstate`.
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
        viewModel.open(message = "Guardado", duration = 3.seconds)

        advanceTimeBy(2_000)

        assertEquals(Dialog(message = "Guardado"), viewModel.getUiSubstate(Dialog::class))
    }

    @Test
    fun givenSubstateEnabledInsideWithTime_whenTimePasses_thenDisabled() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.open(message = "Guardado", duration = 3.seconds)

        advanceTimeBy(3_001)

        assertFalse(viewModel.isUiSubstateEnabled(Dialog::class))
    }

    private data class Dialog(val message: String) : UiSubstate

    private data object Panel : UiSubstate

    private data object SheetState : UiState

    private sealed interface SheetIntent : UiIntent

    private sealed interface SheetEffect : UiEffect

    private class SheetViewModel : KoreViewModel<SheetState, SheetIntent, SheetEffect>(SavedStateHandle(), { SheetState }) {
        fun open(message: String, duration: Duration? = null) = Dialog(message).enable(duration)
        fun show(message: String) = Dialog(message).enableOrReplace()
        fun close() = Dialog(message = "").disable()
        fun openPanel() = Panel.enable()
    }
}
