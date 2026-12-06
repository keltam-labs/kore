@file:OptIn(KoreInternalApi::class)

package com.gucodero.kore.sample.notes

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.AppSignal
import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.ResourceState
import com.gucodero.kore.handler.getUiSubstate
import com.gucodero.kore.isError
import com.gucodero.kore.successResource
import com.gucodero.kore.test.awaitIdle
import com.gucodero.kore.test.collectUiEffects
import com.gucodero.kore.test.runKoreTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent

/** El ViewModel de notas con `kore-test`, sin Koin ni red: una `NotesApi` falsa y el despacho que genera Kore. */
class NotesViewModelTest {

    private class FakeNotesApi(var lines: List<String> = listOf("1|Comprar pan", "2|Llamar a Ana")) : NotesApi {
        var failLoad = false
        var nextId = 3

        override suspend fun notes(): String {
            if (failLoad) error("sin conexión")
            return lines.joinToString("\n")
        }

        override suspend fun add(text: String): String = "${nextId++}|$text".also { lines = lines + it }

        override suspend fun delete(id: Int): String {
            lines = lines.filterNot { it.startsWith("$id|") }
            return ""
        }
    }

    private fun viewModel(api: NotesApi) = NotesViewModel(SavedStateHandle(), api).also { viewModel ->
        viewModel.bindKoreIntents { intent -> dispatchNotesViewModelIntent(viewModel, intent) }
    }

    @Test
    fun givenServerWithNotes_whenInitialization_thenLoadsThem() = runKoreTest {
        val viewModel = viewModel(FakeNotesApi())

        viewModel.execUiIntent(NotesUiIntent.Initialization)
        awaitIdle(viewModel)

        assertEquals(successResource(listOf(Note(1, "Comprar pan"), Note(2, "Llamar a Ana"))), viewModel.uiState.notes)
        assertEquals(false, viewModel.isLoading)
    }

    @Test
    fun givenServerFailing_whenInitialization_thenStateFailsAndDerivesLoadFailed() = runKoreTest {
        val viewModel = viewModel(FakeNotesApi().apply { failLoad = true })

        viewModel.execUiIntent(NotesUiIntent.Initialization)
        awaitIdle(viewModel)

        assertTrue(viewModel.uiState.notes.isError())
        assertEquals(NotesUiSubstate.LoadFailed("No se pudieron cargar las notas"), viewModel.getUiSubstate<NotesUiSubstate.LoadFailed>())
    }

    @Test
    fun givenDraft_whenAdd_thenAppendsNoteClearsDraftAndShowsSnackbar() = runKoreTest {
        val viewModel = viewModel(FakeNotesApi())
        viewModel.execUiIntent(NotesUiIntent.Initialization)
        viewModel.execUiIntent(NotesUiIntent.UpdateDraft(" Regar las plantas "))

        viewModel.execUiIntent(NotesUiIntent.Add)
        awaitIdle(viewModel)

        assertEquals(Note(3, "Regar las plantas"), (viewModel.uiState.notes as ResourceState.Success).data.last())
        assertEquals("", viewModel.uiState.draft)
        assertEquals(NotesUiSubstate.NoteAdded("Regar las plantas"), viewModel.getUiSubstate<NotesUiSubstate.NoteAdded>())
    }

    @Test
    fun givenFilter_whenTyping_thenAppliesItOnlyAfterTheDebounce() = runKoreTest {
        val viewModel = viewModel(FakeNotesApi())
        viewModel.execUiIntent(NotesUiIntent.Initialization)
        awaitIdle(viewModel)

        viewModel.execUiIntent(NotesUiIntent.UpdateFilter("ana"))
        runCurrent()
        assertEquals(2, (viewModel.uiState.visibleNotes as ResourceState.Success).data.size)

        advanceTimeBy(400)
        assertEquals(listOf(Note(2, "Llamar a Ana")), (viewModel.uiState.visibleNotes as ResourceState.Success).data)
    }

    @Test
    fun givenConfirmDelete_whenConfirmed_thenRemovesNoteAndClosesDialog() = runKoreTest {
        val viewModel = viewModel(FakeNotesApi())
        viewModel.execUiIntent(NotesUiIntent.Initialization)
        viewModel.execUiIntent(NotesUiIntent.RequestDelete(Note(1, "Comprar pan")))
        awaitIdle(viewModel)
        assertEquals(NotesUiSubstate.ConfirmDelete(Note(1, "Comprar pan")), viewModel.getUiSubstate<NotesUiSubstate.ConfirmDelete>())

        viewModel.execUiIntent(NotesUiIntent.ConfirmDelete(Note(1, "Comprar pan")))
        awaitIdle(viewModel)

        assertNull(viewModel.getUiSubstate<NotesUiSubstate.ConfirmDelete>())
        assertEquals(successResource(listOf(Note(2, "Llamar a Ana"))), viewModel.uiState.notes)
    }

    @Test
    fun givenNotesChangedSignal_whenSent_thenReloads() = runKoreTest {
        val api = FakeNotesApi()
        val viewModel = viewModel(api)
        viewModel.execUiIntent(NotesUiIntent.Initialization)
        awaitIdle(viewModel)

        api.lines = listOf("9|Nota nueva")
        AppSignal.send(NOTES_CHANGED)
        awaitIdle(viewModel)

        assertEquals(successResource(listOf(Note(9, "Nota nueva"))), viewModel.uiState.notes)
    }

    @Test
    fun givenOpenAbout_whenRequested_thenSendsTheNavigationEffect() = runKoreTest {
        val viewModel = viewModel(FakeNotesApi())
        val effects = collectUiEffects(viewModel)

        viewModel.execUiIntent(NotesUiIntent.OpenAbout)
        awaitIdle(viewModel)

        assertEquals(listOf<NotesUiEffect>(NotesUiEffect.OpenAbout), effects)
    }
}
