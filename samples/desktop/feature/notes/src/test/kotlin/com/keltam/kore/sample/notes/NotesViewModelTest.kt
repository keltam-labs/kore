@file:OptIn(KoreInternalApi::class)

package com.keltam.kore.sample.notes

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.AppSignal
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.ResourceState
import com.keltam.kore.handler.getUiSubstate
import com.keltam.kore.isError
import com.keltam.kore.output.Output
import com.keltam.kore.sample.network.NOTES_CHANGED
import com.keltam.kore.sample.notes.domain.AddNoteUC
import com.keltam.kore.sample.notes.domain.Note
import com.keltam.kore.sample.notes.domain.NoteAddLock
import com.keltam.kore.sample.notes.domain.NotesRepository
import com.keltam.kore.sample.notes.domain.error.NotesError
import com.keltam.kore.successResource
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.collectNavigation
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** El ViewModel con `kore-test`, un repositorio en memoria y el despacho que genera Kore. */
class NotesViewModelTest {
    private fun viewModel(repository: NotesRepository) =
        NotesViewModel(SavedStateHandle(), AddNoteUC(repository, NoteAddLock()), repository).also { viewModel ->
            viewModel.bindKoreIntents { intent -> dispatchNotesViewModelIntent(viewModel, intent) }
        }

    @Test
    fun givenRepositoryWithNotes_whenInitialization_thenLoadsThem() = runKoreTest {
        val viewModel = viewModel(FakeNotesRepository())

        viewModel.execUiIntent(NotesUiIntent.Initialization)
        awaitIdle(viewModel)

        assertEquals(successResource(listOf(Note(1, "Comprar pan"), Note(2, "Llamar a Ana"))), viewModel.uiState.notes)
        assertEquals(false, viewModel.isLoading)
    }

    @Test
    fun givenRepositoryFailing_whenInitialization_thenStateFailsAndDerivesLoadFailed() = runKoreTest {
        val viewModel = viewModel(FakeNotesRepository().apply { failLoad = true })

        viewModel.execUiIntent(NotesUiIntent.Initialization)
        awaitIdle(viewModel)

        assertTrue(viewModel.uiState.notes.isError())
        assertEquals(
            NotesUiSubstate.LoadFailed("No se pudieron cargar las notas"),
            viewModel.getUiSubstate<NotesUiSubstate.LoadFailed>(),
        )
    }

    @Test
    fun givenOverlappingLoads_whenCompletedInEitherOrder_thenOnlyLatestUpdatesStateAndLoading() = runKoreTest {
        val oldNotes = listOf(Note(1, "Nota anterior"))
        val newNotes = listOf(Note(2, "Nota nueva"))

        for (newerFinishesFirst in listOf(true, false)) {
            val older = CompletableDeferred<List<Note>>()
            val newer = CompletableDeferred<List<Note>>()
            val requests = listOf(older, newer).iterator()
            val repository = object : NotesRepository by FakeNotesRepository() {
                override suspend fun notes(): Output<List<Note>, NotesError> = Output.Success(requests.next().await())
            }
            val viewModel = viewModel(repository)

            viewModel.execUiIntent(NotesUiIntent.Initialization)
            runCurrent()
            viewModel.execUiIntent(NotesUiIntent.Reload)
            runCurrent()
            assertTrue(viewModel.isLoading)

            if (newerFinishesFirst) {
                newer.complete(newNotes)
                runCurrent()
                assertEquals(successResource(newNotes), viewModel.uiState.notes)
                assertEquals(false, viewModel.isLoading)
                older.complete(oldNotes)
            } else {
                older.complete(oldNotes)
                runCurrent()
                assertTrue(viewModel.uiState.notes is ResourceState.Loading)
                assertTrue(viewModel.isLoading)
                newer.complete(newNotes)
            }

            awaitIdle(viewModel)
            assertEquals(successResource(newNotes), viewModel.uiState.notes)
            assertEquals(false, viewModel.isLoading)
        }
    }

    @Test
    fun givenLoadTimeout_whenRetried_thenClosesLoadFailedAndLoadsNotes() = runKoreTest {
        val notes = listOf(Note(1, "Nota recuperada"))
        val retry = CompletableDeferred<List<Note>>()
        val repository = object : NotesRepository by FakeNotesRepository() {
            private var firstLoad = true

            override suspend fun notes(): Output<List<Note>, NotesError> {
                if (firstLoad) {
                    firstLoad = false
                    withTimeout(100.milliseconds) { awaitCancellation() }
                }
                return Output.Success(retry.await())
            }
        }
        val viewModel = viewModel(repository)

        viewModel.execUiIntent(NotesUiIntent.Initialization)
        advanceTimeBy(100.milliseconds)
        runCurrent()
        awaitIdle(viewModel)

        val failed = viewModel.uiState.notes
        assertTrue(failed is ResourceState.Error && failed.cause is TimeoutCancellationException)
        assertEquals(
            NotesUiSubstate.LoadFailed("No se pudieron cargar las notas"),
            viewModel.getUiSubstate<NotesUiSubstate.LoadFailed>(),
        )
        assertEquals(false, viewModel.isLoading)

        viewModel.execUiIntent(NotesUiIntent.Reload)
        runCurrent()
        assertNull(viewModel.getUiSubstate<NotesUiSubstate.LoadFailed>())
        assertTrue(viewModel.isLoading)

        retry.complete(notes)
        awaitIdle(viewModel)
        assertEquals(successResource(notes), viewModel.uiState.notes)
        assertNull(viewModel.getUiSubstate<NotesUiSubstate.LoadFailed>())
        assertEquals(false, viewModel.isLoading)
    }

    @Test
    fun givenDraft_whenAdd_thenAppendsNoteClearsDraftAndShowsSnackbar() = runKoreTest {
        val viewModel = viewModel(FakeNotesRepository())
        viewModel.execUiIntent(NotesUiIntent.Initialization)
        awaitIdle(viewModel)
        viewModel.execUiIntent(NotesUiIntent.UpdateDraft(" Regar las plantas "))

        viewModel.execUiIntent(NotesUiIntent.Add(viewModel.uiState.draft))
        awaitIdle(viewModel)

        assertEquals(Note(3, " Regar las plantas "), (viewModel.uiState.notes as ResourceState.Success).data.last())
        assertEquals("", viewModel.uiState.draft)
        assertEquals(
            NotesUiSubstate.NoteAdded(" Regar las plantas "),
            viewModel.getUiSubstate<NotesUiSubstate.NoteAdded>(),
        )
    }

    @Test
    fun givenDraftEditedWhileSaving_whenSaveFinishes_thenKeepsTheNewDraft() = runKoreTest {
        val repository = FakeNotesRepository().apply { addDelay = 1.seconds }
        val viewModel = viewModel(repository)
        viewModel.execUiIntent(NotesUiIntent.Initialization)
        awaitIdle(viewModel)
        viewModel.execUiIntent(NotesUiIntent.UpdateDraft("Regar las plantas"))
        viewModel.execUiIntent(NotesUiIntent.Add(viewModel.uiState.draft))
        advanceTimeBy(500.milliseconds)

        viewModel.execUiIntent(NotesUiIntent.UpdateDraft("Pasear al perro"))
        awaitIdle(viewModel)

        assertEquals(Note(3, "Regar las plantas"), (viewModel.uiState.notes as ResourceState.Success).data.last())
        assertEquals("Pasear al perro", viewModel.uiState.draft)
    }

    @Test
    fun givenDuplicateDraft_whenAdd_thenShowsErrorAndKeepsDraft() = runKoreTest {
        val repository = FakeNotesRepository()
        val viewModel = viewModel(repository)
        val draft = "  comprar PAN  "
        viewModel.execUiIntent(NotesUiIntent.Initialization)
        awaitIdle(viewModel)

        viewModel.execUiIntent(NotesUiIntent.UpdateDraft(draft))
        viewModel.execUiIntent(NotesUiIntent.Add(viewModel.uiState.draft))
        awaitIdle(viewModel)

        assertEquals(ErrorNotice("Ya hay una nota «comprar PAN»"), viewModel.getUiSubstate<ErrorNotice>())
        assertEquals(draft, viewModel.uiState.draft)
        assertEquals(successResource(repository.items), viewModel.uiState.notes)
        assertEquals(0, repository.addCalls)
        assertNull(viewModel.getUiSubstate<NotesUiSubstate.NoteAdded>())
    }

    @Test
    fun givenFilter_whenTyping_thenAppliesItOnlyAfterTheDebounce() = runKoreTest {
        val viewModel = viewModel(FakeNotesRepository())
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
        val viewModel = viewModel(FakeNotesRepository())
        viewModel.execUiIntent(NotesUiIntent.Initialization)
        viewModel.execUiIntent(NotesUiIntent.RequestDelete(Note(1, "Comprar pan")))
        awaitIdle(viewModel)
        assertEquals(
            NotesUiSubstate.ConfirmDelete(Note(1, "Comprar pan")),
            viewModel.getUiSubstate<NotesUiSubstate.ConfirmDelete>(),
        )

        viewModel.execUiIntent(NotesUiIntent.ConfirmDelete(Note(1, "Comprar pan")))
        awaitIdle(viewModel)

        assertNull(viewModel.getUiSubstate<NotesUiSubstate.ConfirmDelete>())
        assertEquals(successResource(listOf(Note(2, "Llamar a Ana"))), viewModel.uiState.notes)
    }

    @Test
    fun givenNotesChangedSignal_whenSent_thenReloads() = runKoreTest {
        val repository = FakeNotesRepository()
        val viewModel = viewModel(repository)
        viewModel.execUiIntent(NotesUiIntent.Initialization)
        awaitIdle(viewModel)

        repository.items = listOf(Note(9, "Nota nueva"))
        AppSignal.send(NOTES_CHANGED)
        awaitIdle(viewModel)

        assertEquals(successResource(listOf(Note(9, "Nota nueva"))), viewModel.uiState.notes)
    }

    @Test
    fun `abre Acerca de con una orden de navegación`() = runKoreTest {
        val viewModel = viewModel(FakeNotesRepository())
        val navigation = collectNavigation(viewModel)

        viewModel.execUiIntent(NotesUiIntent.OpenAbout)
        awaitIdle(viewModel)

        navigation.assertNavigated(AboutRoute)
        navigation.assertNoNavigation()
    }
}
