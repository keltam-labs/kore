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
        val viewModel = DetailViewModel(SavedStateHandle(mapOf(ID_ARGUMENT to "42")))

        assertEquals(DetailState(id = "42"), viewModel.uiState)
        assertFalse(viewModel.isInitialized)
    }

    @Test
    fun givenChangedState_whenNewViewModelWithSameHandle_thenStartsWithDefaultStateAndNotInitialized() = runKoreTest {
        val handle = SavedStateHandle(mapOf(ID_ARGUMENT to "42"))
        val previous = DetailViewModel(handle)
        previous.markInitialized()
        previous.setUiState(
            DetailState(
                id = "42",
                title = "Cargado",
            ),
        )
        assertTrue(previous.isInitialized)

        val recreated = DetailViewModel(handle)

        assertEquals(DetailState(id = "42"), recreated.uiState)
        assertFalse(recreated.isInitialized)
    }

    @Test
    fun givenMarkInitializedAndStateChange_whenDone_thenNothingIsWrittenToHandle() = runKoreTest {
        val handle = SavedStateHandle(mapOf(ID_ARGUMENT to "42"))
        val viewModel = DetailViewModel(handle)

        viewModel.markInitialized()
        viewModel.setUiState(
            DetailState(
                id = "42",
                title = "Cargado",
            ),
        )

        assertEquals(setOf(ID_ARGUMENT), handle.keys())
    }

    @OptIn(KoreInternalApi::class)
    @Test
    fun givenSubclassWithPrivateSavedStateHandle_whenCreated_thenKoreUsesTheSameHandle() = runKoreTest {
        val handle = SavedStateHandle()
        val viewModel = DetailViewModel(handle)

        assertSame(handle, viewModel.koreSavedStateHandle)
        assertSame(handle, viewModel.handleForTest())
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
        defaultUiState = { DetailState(id = get<String>(ID_ARGUMENT)) },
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
