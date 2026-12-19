package com.keltam.kore

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.test.runKoreTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * El `SavedStateHandle` del ViewModel solo le da a `defaultUiState` los argumentos de la navegación: el estado y la
 * marca de inicializado viven en memoria, así que un ViewModel nuevo con el mismo handle empieza de cero.
 */
class SavedStateHandleTest {
    @Test
    fun givenNavigationArgument_whenViewModelCreated_thenDefaultUiStateReadsIt() = runKoreTest {
        val viewModel = DetailViewModel(
            savedStateHandle = SavedStateHandle(
                initialState = mapOf(
                    pair =
                        ID_ARGUMENT to "42",
                ),
            ),
        )

        assertEquals(
            expected = DetailState(id = "42"),
            actual = viewModel.uiState,
        )
        assertFalse(actual = viewModel.isInitialized)
    }

    @Test
    fun givenChangedState_whenNewViewModelWithSameHandle_thenStartsWithDefaultStateAndNotInitialized() = runKoreTest {
        val handle = SavedStateHandle(initialState = mapOf(pair = ID_ARGUMENT to "42"))
        val previous = DetailViewModel(savedStateHandle = handle)
        previous.markInitialized()
        previous.setUiState(
            uiState = DetailState(
                id = "42",
                title = "Cargado",
            ),
        )
        assertTrue(actual = previous.isInitialized)

        val recreated = DetailViewModel(savedStateHandle = handle)

        assertEquals(
            expected = DetailState(id = "42"),
            actual = recreated.uiState,
        )
        assertFalse(actual = recreated.isInitialized)
    }

    @Test
    fun givenMarkInitializedAndStateChange_whenDone_thenNothingIsWrittenToHandle() = runKoreTest {
        val handle = SavedStateHandle(initialState = mapOf(pair = ID_ARGUMENT to "42"))
        val viewModel = DetailViewModel(savedStateHandle = handle)

        viewModel.markInitialized()
        viewModel.setUiState(
            uiState = DetailState(
                id = "42",
                title = "Cargado",
            ),
        )

        assertEquals(
            expected = setOf(element = ID_ARGUMENT),
            actual = handle.keys(),
        )
    }

    @OptIn(KoreInternalApi::class)
    @Test
    fun givenSubclassWithPrivateSavedStateHandle_whenCreated_thenKoreUsesTheSameHandle() = runKoreTest {
        val handle = SavedStateHandle()
        val viewModel = DetailViewModel(savedStateHandle = handle)

        assertSame(
            expected = handle,
            actual = viewModel.koreSavedStateHandle,
        )
        assertSame(
            expected = handle,
            actual = viewModel.handleForTest(),
        )
    }

    private data class DetailState(
        val id: String?,
        val title: String? = null,
    ) : UiState

    private sealed interface DetailIntent : UiIntent

    private sealed interface DetailEffect : UiEffect

    private class DetailViewModel(
        private val savedStateHandle: SavedStateHandle,
    ) : KoreViewModel<DetailState, DetailIntent, DetailEffect>(
        savedStateHandle = savedStateHandle,
        defaultUiState = { DetailState(id = get<String>(key = ID_ARGUMENT)) },
    ) {
        init {
            bindKoreIntents { }
        }

        fun handleForTest(): SavedStateHandle = savedStateHandle
    }

    private companion object {
        const val ID_ARGUMENT = "id"
    }
}
