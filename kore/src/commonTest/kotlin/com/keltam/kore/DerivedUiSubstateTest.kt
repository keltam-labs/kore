package com.keltam.kore

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.test.runKoreTest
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
 * Derived substates (`deriveUiSubstate`) track actual changes through `setUiState(value)`, `compareAndSetUiState`,
 * `updateUiState { }` and `setUiState { }`. They update in place, support explicit reevaluation for external inputs
 * and reflect state after closing all substates.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DerivedUiSubstateTest {
    @Test
    fun givenDerivedSubstate_whenSetUiStateWithReducer_thenEnabledWithIt() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.select(key = "a")

        assertEquals(
            expected = Sheet(key = "a"),
            actual = viewModel.getUiSubstate(kClass = Sheet::class),
        )
    }

    @Test
    fun givenDerivedSubstate_whenSetUiStateWithValue_thenEnabledWithIt() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.setUiState(uiState = SheetState(selected = "a"))

        assertEquals(
            expected = Sheet(key = "a"),
            actual = viewModel.getUiSubstate(kClass = Sheet::class),
        )
    }

    @Test
    fun givenDerivedSubstate_whenCompareAndSetUiState_thenEnabledWithIt() = runKoreTest {
        val viewModel = SheetViewModel()

        val changed = viewModel.compareAndSetUiState(
            expect = viewModel.uiState,
            update = SheetState(selected = "a"),
        )

        assertTrue(actual = changed)
        assertEquals(
            expected = Sheet(key = "a"),
            actual = viewModel.getUiSubstate(kClass = Sheet::class),
        )
    }

    @Test
    fun givenDerivedSubstate_whenUpdateUiState_thenEnabledWithIt() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.updateUiState { copy(selected = "a") }

        assertEquals(
            expected = Sheet(key = "a"),
            actual = viewModel.getUiSubstate(kClass = Sheet::class),
        )
    }

    @Test
    fun givenStaleExpect_whenCompareAndSetUiState_thenNeitherStateNorSubstateChange() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")

        val changed = viewModel.compareAndSetUiState(
            expect = SheetState(),
            update = SheetState(selected = "b"),
        )

        assertFalse(actual = changed)
        assertEquals(
            expected = SheetState(selected = "a"),
            actual = viewModel.uiState,
        )
        assertEquals(
            expected = Sheet(key = "a"),
            actual = viewModel.getUiSubstate(kClass = Sheet::class),
        )
    }

    @Test
    fun givenSameState_whenSetUiStateWithValue_thenNotRederived() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")
        val derivations = viewModel.derivations

        viewModel.setUiState(uiState = SheetState(selected = "a"))

        assertEquals(
            expected = derivations,
            actual = viewModel.derivations,
        )
    }

    @Test
    fun givenEqualState_whenCompareAndSetUiState_thenNotRederived() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")
        val derivations = viewModel.derivations

        val changed = viewModel.compareAndSetUiState(
            expect = viewModel.uiState,
            update = viewModel.uiState.copy(),
        )

        assertTrue(actual = changed)
        assertEquals(
            expected = derivations,
            actual = viewModel.derivations,
        )
    }

    @Test
    fun givenSameState_whenUpdateUiState_thenNotRederived() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")
        val derivations = viewModel.derivations

        viewModel.updateUiState { copy(selected = "a") }

        assertEquals(
            expected = derivations,
            actual = viewModel.derivations,
        )
    }

    @Test
    fun givenCollectorOfUiStateFlow_whenStateChangesByEachEntry_thenSubstateAlreadyFollowsEachState() = runKoreTest {
        val viewModel = SheetViewModel()
        val seen = mutableListOf<Pair<String?, Sheet?>>()
        backgroundScope.launch(context = StandardTestDispatcher(scheduler = testScheduler)) {
            viewModel.uiStateFlow.collect { state ->
                seen += state.selected to viewModel.getUiSubstate(kClass = Sheet::class)
            }
        }
        runCurrent()

        viewModel.setUiState(uiState = SheetState(selected = "a"))
        runCurrent()
        viewModel.compareAndSetUiState(
            expect = viewModel.uiState,
            update = SheetState(selected = "b"),
        )
        runCurrent()
        viewModel.updateUiState { copy(selected = "c") }
        runCurrent()
        viewModel.select(key = null)
        runCurrent()

        assertEquals(
            expected = listOf(
                null to null,
                "a" to Sheet(key = "a"),
                "b" to Sheet(key = "b"),
                "c" to Sheet(key = "c"),
                null to null,
            ),
            actual = seen,
        )
    }

    @Test
    fun givenSheetOpen_whenStateSelectsAnother_thenSheetTakesTheNewValue() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")

        viewModel.select(key = "b")

        assertEquals(
            expected = Sheet(key = "b"),
            actual = viewModel.getUiSubstate(kClass = Sheet::class),
        )
    }

    @Test
    fun givenSheetOpen_whenStateDropsSelection_thenSheetCloses() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")

        viewModel.select(key = null)

        assertNull(actual = viewModel.getUiSubstate(kClass = Sheet::class))
    }

    @Test
    fun givenSubstateReadingFlagOutsideState_whenFlagChangesAndRederived_thenSheetFollows() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")

        viewModel.hold(held = true)
        val whileHeld = viewModel.getUiSubstate(kClass = Sheet::class)
        viewModel.hold(held = false)

        assertNull(actual = whileHeld)
        assertEquals(
            expected = Sheet(key = "a"),
            actual = viewModel.getUiSubstate(kClass = Sheet::class),
        )
    }

    @Test
    fun givenDerivedSheetOpen_whenDisableAllUiSubstates_thenSheetStaysWithSameValue() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")

        viewModel.disableAllUiSubstates()

        assertEquals(
            expected = Sheet(key = "a"),
            actual = viewModel.getUiSubstate(kClass = Sheet::class),
        )
    }

    @Test
    fun givenDerivedAndManualSubstatesOpen_whenDisableAllUiSubstates_thenOnlyManualCloses() = runKoreTest {
        val viewModel = SheetViewModel()
        viewModel.select(key = "a")
        viewModel.enableUiSubstate(
            kClass = Dialog::class,
            value = Dialog,
        )

        viewModel.disableAllUiSubstates()

        assertNull(actual = viewModel.getUiSubstate(kClass = Dialog::class))
        assertEquals(
            expected = Sheet(key = "a"),
            actual = viewModel.getUiSubstate(kClass = Sheet::class),
        )
    }

    @Test
    fun givenNoSelection_whenDisableAllUiSubstates_thenDerivedSheetStaysClosed() = runKoreTest {
        val viewModel = SheetViewModel()

        viewModel.disableAllUiSubstates()

        assertNull(actual = viewModel.getUiSubstate(kClass = Sheet::class))
    }

    private data class Sheet(
        val key: String,
    ) : UiSubstate

    /** Manually enabled substate independent of state derivation. */
    private data object Dialog : UiSubstate

    private data class SheetState(
        val selected: String? = null,
    ) : UiState

    private sealed interface SheetIntent : UiIntent

    private sealed interface SheetEffect : UiEffect

    private class SheetViewModel :
        KoreViewModel<SheetState, SheetIntent, SheetEffect>(
            savedStateHandle = SavedStateHandle(),
            defaultUiState = {
                SheetState()
            },
        ) {
        /** External input read during derivation, such as another open substate. */
        private var held = false

        /** Derivation count including initial registration. */
        var derivations = 0
            private set

        init {
            bindKoreIntents { }
            deriveUiSubstate(kClass = Sheet::class) { state ->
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
