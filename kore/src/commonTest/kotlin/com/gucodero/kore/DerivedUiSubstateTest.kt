package com.gucodero.kore

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.handler.UiEffect
import com.gucodero.kore.handler.UiIntent
import com.gucodero.kore.handler.UiState
import com.gucodero.kore.handler.UiSubstate
import com.gucodero.kore.test.runKoreTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Los substates derivados del estado (`deriveUiSubstate`): siguen al estado por cada entrada que lo cambia
 * (`setUiState(valor)`, `compareAndSetUiState`, `updateUiState { }` y `setUiState { }`), solo se vuelven a evaluar
 * si el estado cambió, toman el valor nuevo estando habilitados, se vuelven a evaluar a pedido si leen algo fuera del
 * estado y siguen como los pide el estado después de cerrar todos los substates.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DerivedUiSubstateTest {

    @Test
    fun givenDerivedSubstate_whenSetUiStateWithReducer_thenEnabledWithIt() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.select(key = "a")

        assertEquals(Sheet(key = "a"), viewModel.getUiSubstate(Sheet::class))
    }

    @Test
    fun givenDerivedSubstate_whenSetUiStateWithValue_thenEnabledWithIt() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.setUiState(SheetState(selected = "a"))

        assertEquals(Sheet(key = "a"), viewModel.getUiSubstate(Sheet::class))
    }

    @Test
    fun givenDerivedSubstate_whenCompareAndSetUiState_thenEnabledWithIt() = runKoreTest {
        val viewModel = SheetViewModel()

        val changed = viewModel.compareAndSetUiState(viewModel.uiState, SheetState(selected = "a"))

        assertTrue(changed)
        assertEquals(Sheet(key = "a"), viewModel.getUiSubstate(Sheet::class))
    }

    @Test
    fun givenDerivedSubstate_whenUpdateUiState_thenEnabledWithIt() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.updateUiState { copy(selected = "a") }

        assertEquals(Sheet(key = "a"), viewModel.getUiSubstate(Sheet::class))
    }

    @Test
    fun givenStaleExpect_whenCompareAndSetUiState_thenNeitherStateNorSubstateChange() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")

        val changed = viewModel.compareAndSetUiState(SheetState(), SheetState(selected = "b"))

        assertFalse(changed)
        assertEquals(SheetState(selected = "a"), viewModel.uiState)
        assertEquals(Sheet(key = "a"), viewModel.getUiSubstate(Sheet::class))
    }

    @Test
    fun givenSameState_whenSetUiStateWithValue_thenNotRederived() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")
        val derivations = viewModel.derivations

        viewModel.setUiState(SheetState(selected = "a"))

        assertEquals(derivations, viewModel.derivations)
    }

    @Test
    fun givenEqualState_whenCompareAndSetUiState_thenNotRederived() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")
        val derivations = viewModel.derivations

        val changed = viewModel.compareAndSetUiState(viewModel.uiState, viewModel.uiState.copy())

        assertTrue(changed)
        assertEquals(derivations, viewModel.derivations)
    }

    @Test
    fun givenSameState_whenUpdateUiState_thenNotRederived() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")
        val derivations = viewModel.derivations

        viewModel.updateUiState { copy(selected = "a") }

        assertEquals(derivations, viewModel.derivations)
    }

    @Test
    fun givenCollectorOfUiStateFlow_whenStateChangesByEachEntry_thenSubstateAlreadyFollowsEachState() = runKoreTest {
        val viewModel = SheetViewModel()
        val seen = mutableListOf<Pair<String?, Sheet?>>()
        backgroundScope.launch(StandardTestDispatcher(testScheduler)) {
            viewModel.uiStateFlow.collect { state -> seen += state.selected to viewModel.getUiSubstate(Sheet::class) }
        }
        runCurrent()

        viewModel.setUiState(SheetState(selected = "a"))
        runCurrent()
        viewModel.compareAndSetUiState(viewModel.uiState, SheetState(selected = "b"))
        runCurrent()
        viewModel.updateUiState { copy(selected = "c") }
        runCurrent()
        viewModel.select(key = null)
        runCurrent()

        assertEquals(
            listOf(
                null to null,
                "a" to Sheet(key = "a"),
                "b" to Sheet(key = "b"),
                "c" to Sheet(key = "c"),
                null to null,
            ),
            seen,
        )
    }

    @Test
    fun givenSheetOpen_whenStateSelectsAnother_thenSheetTakesTheNewValue() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")

        viewModel.select(key = "b")

        assertEquals(Sheet(key = "b"), viewModel.getUiSubstate(Sheet::class))
    }

    @Test
    fun givenSheetOpen_whenStateDropsSelection_thenSheetCloses() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")

        viewModel.select(key = null)

        assertNull(viewModel.getUiSubstate(Sheet::class))
    }

    @Test
    fun givenSubstateReadingFlagOutsideState_whenFlagChangesAndRederived_thenSheetFollows() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")

        viewModel.hold(held = true)
        val whileHeld = viewModel.getUiSubstate(Sheet::class)
        viewModel.hold(held = false)

        assertNull(whileHeld)
        assertEquals(Sheet(key = "a"), viewModel.getUiSubstate(Sheet::class))
    }

    @Test
    fun givenDerivedSheetOpen_whenDeactivateAllUiSubstates_thenSheetStaysWithSameValue() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")

        viewModel.deactivateAllUiSubstates()

        assertEquals(Sheet(key = "a"), viewModel.getUiSubstate(Sheet::class))
    }

    @Test
    fun givenDerivedAndManualSubstatesOpen_whenDeactivateAllUiSubstates_thenOnlyManualCloses() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")
        viewModel.enableUiSubstate(Dialog::class, Dialog)

        viewModel.deactivateAllUiSubstates()

        assertNull(viewModel.getUiSubstate(Dialog::class))
        assertEquals(Sheet(key = "a"), viewModel.getUiSubstate(Sheet::class))
    }

    @Test
    fun givenNoSelection_whenDeactivateAllUiSubstates_thenDerivedSheetStaysClosed() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.deactivateAllUiSubstates()

        assertNull(viewModel.getUiSubstate(Sheet::class))
    }

    private data class Sheet(val key: String) : UiSubstate

    /** Un substate que se habilita a mano, no derivado del estado. */
    private data object Dialog : UiSubstate

    private data class SheetState(val selected: String? = null) : UiState

    private sealed interface SheetIntent : UiIntent

    private sealed interface SheetEffect : UiEffect

    private class SheetViewModel : KoreViewModel<SheetState, SheetIntent, SheetEffect>(SavedStateHandle(), { SheetState() }) {

        /** Algo que no es del estado y que la derivación lee (como otro substate abierto). */
        private var held = false

        /** Cuántas veces se evaluó la derivación, contando la de su declaración. */
        var derivations = 0
            private set

        init {
            bindKoreIntents { }
            deriveUiSubstate(Sheet::class) { state ->
                derivations++
                state.selected?.takeUnless { held }?.let { Sheet(key = it) }
            }
        }

        fun select(key: String?) = setUiState { copy(selected = key) }

        fun hold(held: Boolean) {
            this.held = held
            deriveUiSubstates()
        }
    }
}
