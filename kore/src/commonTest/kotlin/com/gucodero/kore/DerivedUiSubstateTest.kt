package com.gucodero.kore

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.handler.UiEffect
import com.gucodero.kore.handler.UiIntent
import com.gucodero.kore.handler.UiState
import com.gucodero.kore.handler.UiSubstate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Los substates derivados del estado (`deriveUiSubstate`): siguen al estado con cada `setUiState`, toman el valor
 * nuevo estando habilitados y se vuelven a evaluar a pedido si leen algo fuera del estado.
 */
class DerivedUiSubstateTest {

    private val main = MainDispatcherEnvironment()

    @BeforeTest fun setUp() = main.install()

    @AfterTest fun tearDown() = main.uninstall()

    @Test
    fun givenDerivedSubstate_whenStateSelectsSomething_thenEnabledWithIt() {
        val viewModel = SheetViewModel()

        viewModel.select(key = "a")

        assertEquals(Sheet(key = "a"), viewModel.getUiSubstate(Sheet::class))
    }

    @Test
    fun givenSheetOpen_whenStateSelectsAnother_thenSheetTakesTheNewValue() {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")

        viewModel.select(key = "b")

        assertEquals(Sheet(key = "b"), viewModel.getUiSubstate(Sheet::class))
    }

    @Test
    fun givenSheetOpen_whenStateDropsSelection_thenSheetCloses() {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")

        viewModel.select(key = null)

        assertNull(viewModel.getUiSubstate(Sheet::class))
    }

    @Test
    fun givenSubstateReadingFlagOutsideState_whenFlagChangesAndRederived_thenSheetFollows() {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")

        viewModel.hold(held = true)
        val whileHeld = viewModel.getUiSubstate(Sheet::class)
        viewModel.hold(held = false)

        assertNull(whileHeld)
        assertEquals(Sheet(key = "a"), viewModel.getUiSubstate(Sheet::class))
    }

    private data class Sheet(val key: String) : UiSubstate

    private data class SheetState(val selected: String? = null) : UiState

    private sealed interface SheetIntent : UiIntent

    private sealed interface SheetEffect : UiEffect

    private class SheetViewModel : KoreViewModel<SheetState, SheetIntent, SheetEffect>(SavedStateHandle(), { SheetState() }) {

        /** Algo que no es del estado y que la derivación lee (como otro substate abierto). */
        private var held = false

        init {
            bindKoreIntents { }
            deriveUiSubstate(Sheet::class) { state -> state.selected?.takeUnless { held }?.let { Sheet(key = it) } }
        }

        fun select(key: String?) = setUiState { copy(selected = key) }

        fun hold(held: Boolean) {
            this.held = held
            deriveUiSubstates()
        }
    }
}
