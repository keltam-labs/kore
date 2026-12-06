package com.gucodero.kore

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.handler.UiEffect
import com.gucodero.kore.handler.UiIntent
import com.gucodero.kore.handler.UiState
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * El `SavedStateHandle` del ViewModel solo le da a `defaultUiState` los argumentos de la navegación: el estado y la
 * marca de inicializado viven en memoria, así que un ViewModel nuevo con el mismo handle empieza de cero.
 */
class SavedStateHandleTest {

    private val main = MainDispatcherEnvironment()

    @BeforeTest fun setUp() = main.install()

    @AfterTest fun tearDown() = main.uninstall()

    @Test
    fun givenNavigationArgument_whenViewModelCreated_thenDefaultUiStateReadsIt() {
        val viewModel = DetailViewModel(SavedStateHandle(mapOf(ID_ARGUMENT to "42")))

        assertEquals(DetailState(id = "42"), viewModel.uiState)
        assertFalse(viewModel.isInitialized)
    }

    @Test
    fun givenInitializedViewModelWithChangedState_whenNewViewModelWithSameHandle_thenStartsWithDefaultStateAndNotInitialized() {
        val handle = SavedStateHandle(mapOf(ID_ARGUMENT to "42"))
        val previous = DetailViewModel(handle)
        previous.init()
        previous.setUiState(DetailState(id = "42", title = "Cargado"))
        assertTrue(previous.isInitialized)

        val recreated = DetailViewModel(handle)

        assertEquals(DetailState(id = "42"), recreated.uiState)
        assertFalse(recreated.isInitialized)
    }

    @Test
    fun givenInitAndStateChange_whenDone_thenNothingIsWrittenToHandle() {
        val handle = SavedStateHandle(mapOf(ID_ARGUMENT to "42"))
        val viewModel = DetailViewModel(handle)

        viewModel.init()
        viewModel.setUiState(DetailState(id = "42", title = "Cargado"))

        assertEquals(setOf(ID_ARGUMENT), handle.keys())
    }

    private data class DetailState(val id: String?, val title: String? = null) : UiState

    private sealed interface DetailIntent : UiIntent

    private sealed interface DetailEffect : UiEffect

    private class DetailViewModel(
        savedStateHandle: SavedStateHandle,
    ) : KoreViewModel<DetailState, DetailIntent, DetailEffect>(
        savedStateHandle = savedStateHandle,
        defaultUiState = { DetailState(id = get<String>(ID_ARGUMENT)) },
    ) {
        init {
            bindKoreIntents { }
        }
    }

    private companion object {
        const val ID_ARGUMENT = "id"
    }
}
