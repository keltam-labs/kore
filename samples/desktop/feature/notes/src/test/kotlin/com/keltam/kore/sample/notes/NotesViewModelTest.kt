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
    private fun viewModel(repository: NotesRepository) = NotesViewModel(
        savedStateHandle = SavedStateHandle(),
        addNote = AddNoteUC(
            repository = repository,
            lock = NoteAddLock(),
        ),
        repository = repository,
    ).also {
        viewModel ->
        viewModel.bindKoreIntents { intent ->
            dispatchNotesViewModelIntent(
                viewModel = viewModel,
                intent = intent,
            )
        }
    }

    @Test
    fun givenRepositoryWithNotes_whenInitialization_thenLoadsThem() = runKoreTest {
        val viewModel = viewModel(repository = FakeNotesRepository())

        viewModel.execUiIntent(intent = NotesUiIntent.Initialization)
        awaitIdle(owner = viewModel)

        assertEquals(
            expected = successResource(
                data = listOf(
                    Note(
                        id = 1,
                        text = "Comprar pan",
                    ),
                    Note(
                        id = 2,
                        text = "Llamar a Ana",
                    ),
                ),
            ),
            actual = viewModel.uiState.notes,
        )
        assertEquals(
            expected = false,
            actual = viewModel.isLoading,
        )
    }

    @Test
    fun givenRepositoryFailing_whenInitialization_thenStateFailsAndDerivesLoadFailed() = runKoreTest {
        val viewModel = viewModel(repository = FakeNotesRepository().apply { failLoad = true })

        viewModel.execUiIntent(intent = NotesUiIntent.Initialization)
        awaitIdle(owner = viewModel)

        assertTrue(actual = viewModel.uiState.notes.isError())
        assertEquals(
            expected = NotesUiSubstate.LoadFailed(message = "No se pudieron cargar las notas"),
            actual = viewModel.getUiSubstate<NotesUiSubstate.LoadFailed>(),
        )
    }

    @Test
    fun givenOverlappingLoads_whenCompletedInEitherOrder_thenOnlyLatestUpdatesStateAndLoading() = runKoreTest {
        val oldNotes = listOf(
            element = Note(
                id = 1,
                text = "Nota anterior",
            ),
        )
        val newNotes = listOf(
            element = Note(
                id = 2,
                text = "Nota nueva",
            ),
        )

        for (newerFinishesFirst in listOf(true, false)) {
            val older = CompletableDeferred<List<Note>>()
            val newer = CompletableDeferred<List<Note>>()
            val requests = listOf(older, newer).iterator()
            val repository = object : NotesRepository by FakeNotesRepository() {
                override suspend fun notes(): Output<List<Note>, NotesError> = Output.Success(
                    data = requests.next().await(),
                )
            }
            val viewModel = viewModel(repository = repository)

            viewModel.execUiIntent(intent = NotesUiIntent.Initialization)
            runCurrent()
            viewModel.execUiIntent(intent = NotesUiIntent.Reload)
            runCurrent()
            assertTrue(actual = viewModel.isLoading)

            if (newerFinishesFirst) {
                newer.complete(value = newNotes)
                runCurrent()
                assertEquals(
                    expected = successResource(data = newNotes),
                    actual = viewModel.uiState.notes,
                )
                assertEquals(
                    expected = false,
                    actual = viewModel.isLoading,
                )
                older.complete(value = oldNotes)
            } else {
                older.complete(value = oldNotes)
                runCurrent()
                assertTrue(actual = viewModel.uiState.notes is ResourceState.Loading)
                assertTrue(actual = viewModel.isLoading)
                newer.complete(value = newNotes)
            }

            awaitIdle(owner = viewModel)
            assertEquals(
                expected = successResource(data = newNotes),
                actual = viewModel.uiState.notes,
            )
            assertEquals(
                expected = false,
                actual = viewModel.isLoading,
            )
        }
    }

    @Test
    fun givenLoadTimeout_whenRetried_thenClosesLoadFailedAndLoadsNotes() = runKoreTest {
        val notes = listOf(
            element = Note(
                id = 1,
                text = "Nota recuperada",
            ),
        )
        val retry = CompletableDeferred<List<Note>>()
        val repository = object : NotesRepository by FakeNotesRepository() {
            private var firstLoad = true

            override suspend fun notes(): Output<List<Note>, NotesError> {
                if (firstLoad) {
                    firstLoad = false
                    withTimeout(timeout = 100.milliseconds) { awaitCancellation() }
                }
                return Output.Success(data = retry.await())
            }
        }
        val viewModel = viewModel(repository = repository)

        viewModel.execUiIntent(intent = NotesUiIntent.Initialization)
        advanceTimeBy(delayTime = 100.milliseconds)
        runCurrent()
        awaitIdle(owner = viewModel)

        val failed = viewModel.uiState.notes
        assertTrue(actual = failed is ResourceState.Error && failed.cause is TimeoutCancellationException)
        assertEquals(
            expected = NotesUiSubstate.LoadFailed(message = "No se pudieron cargar las notas"),
            actual = viewModel.getUiSubstate<NotesUiSubstate.LoadFailed>(),
        )
        assertEquals(
            expected = false,
            actual = viewModel.isLoading,
        )

        viewModel.execUiIntent(intent = NotesUiIntent.Reload)
        runCurrent()
        assertNull(actual = viewModel.getUiSubstate<NotesUiSubstate.LoadFailed>())
        assertTrue(actual = viewModel.isLoading)

        retry.complete(value = notes)
        awaitIdle(owner = viewModel)
        assertEquals(
            expected = successResource(data = notes),
            actual = viewModel.uiState.notes,
        )
        assertNull(actual = viewModel.getUiSubstate<NotesUiSubstate.LoadFailed>())
        assertEquals(
            expected = false,
            actual = viewModel.isLoading,
        )
    }

    @Test
    fun givenDraft_whenAdd_thenAppendsNoteClearsDraftAndShowsSnackbar() = runKoreTest {
        val viewModel = viewModel(repository = FakeNotesRepository())
        viewModel.execUiIntent(intent = NotesUiIntent.Initialization)
        awaitIdle(owner = viewModel)
        viewModel.execUiIntent(intent = NotesUiIntent.UpdateDraft(text = " Regar las plantas "))

        viewModel.execUiIntent(intent = NotesUiIntent.Add(text = viewModel.uiState.draft))
        awaitIdle(owner = viewModel)

        assertEquals(
            expected = Note(
                id = 3,
                text = " Regar las plantas ",
            ),
            actual = (viewModel.uiState.notes as ResourceState.Success).data.last(),
        )
        assertEquals(
            expected = "",
            actual = viewModel.uiState.draft,
        )
        assertEquals(
            expected = NotesUiSubstate.NoteAdded(text = " Regar las plantas "),
            actual = viewModel.getUiSubstate<NotesUiSubstate.NoteAdded>(),
        )
    }

    @Test
    fun givenDraftEditedWhileSaving_whenSaveFinishes_thenKeepsTheNewDraft() = runKoreTest {
        val repository = FakeNotesRepository().apply { addDelay = 1.seconds }
        val viewModel = viewModel(repository = repository)
        viewModel.execUiIntent(intent = NotesUiIntent.Initialization)
        awaitIdle(owner = viewModel)
        viewModel.execUiIntent(intent = NotesUiIntent.UpdateDraft(text = "Regar las plantas"))
        viewModel.execUiIntent(intent = NotesUiIntent.Add(text = viewModel.uiState.draft))
        advanceTimeBy(delayTime = 500.milliseconds)

        viewModel.execUiIntent(intent = NotesUiIntent.UpdateDraft(text = "Pasear al perro"))
        awaitIdle(owner = viewModel)

        assertEquals(
            expected = Note(
                id = 3,
                text = "Regar las plantas",
            ),
            actual = (viewModel.uiState.notes as ResourceState.Success).data.last(),
        )
        assertEquals(
            expected = "Pasear al perro",
            actual = viewModel.uiState.draft,
        )
    }

    @Test
    fun givenDuplicateDraft_whenAdd_thenShowsErrorAndKeepsDraft() = runKoreTest {
        val repository = FakeNotesRepository()
        val viewModel = viewModel(repository = repository)
        val draft = "  comprar PAN  "
        viewModel.execUiIntent(intent = NotesUiIntent.Initialization)
        awaitIdle(owner = viewModel)

        viewModel.execUiIntent(intent = NotesUiIntent.UpdateDraft(text = draft))
        viewModel.execUiIntent(intent = NotesUiIntent.Add(text = viewModel.uiState.draft))
        awaitIdle(owner = viewModel)

        assertEquals(
            expected = ErrorNotice(message = "Ya hay una nota «comprar PAN»"),
            actual = viewModel.getUiSubstate<ErrorNotice>(),
        )
        assertEquals(
            expected = draft,
            actual = viewModel.uiState.draft,
        )
        assertEquals(
            expected = successResource(data = repository.items),
            actual = viewModel.uiState.notes,
        )
        assertEquals(
            expected = 0,
            actual = repository.addCalls,
        )
        assertNull(actual = viewModel.getUiSubstate<NotesUiSubstate.NoteAdded>())
    }

    @Test
    fun givenFilter_whenTyping_thenAppliesItOnlyAfterTheDebounce() = runKoreTest {
        val viewModel = viewModel(repository = FakeNotesRepository())
        viewModel.execUiIntent(intent = NotesUiIntent.Initialization)
        awaitIdle(owner = viewModel)

        viewModel.execUiIntent(intent = NotesUiIntent.UpdateFilter(text = "ana"))
        runCurrent()
        assertEquals(
            expected = 2,
            actual = (viewModel.uiState.visibleNotes as ResourceState.Success).data.size,
        )

        advanceTimeBy(delayTimeMillis = 400)
        assertEquals(
            expected = listOf(
                element = Note(
                    id = 2,
                    text = "Llamar a Ana",
                ),
            ),
            actual = (viewModel.uiState.visibleNotes as ResourceState.Success).data,
        )
    }

    @Test
    fun givenConfirmDelete_whenConfirmed_thenRemovesNoteAndClosesDialog() = runKoreTest {
        val viewModel = viewModel(repository = FakeNotesRepository())
        viewModel.execUiIntent(intent = NotesUiIntent.Initialization)
        viewModel.execUiIntent(
            intent = NotesUiIntent.RequestDelete(
                note = Note(
                    id = 1,
                    text = "Comprar pan",
                ),
            ),
        )
        awaitIdle(owner = viewModel)
        assertEquals(
            expected = NotesUiSubstate.ConfirmDelete(
                note = Note(
                    id = 1,
                    text = "Comprar pan",
                ),
            ),
            actual = viewModel.getUiSubstate<NotesUiSubstate.ConfirmDelete>(),
        )

        viewModel.execUiIntent(
            intent = NotesUiIntent.ConfirmDelete(
                note = Note(
                    id = 1,
                    text = "Comprar pan",
                ),
            ),
        )
        awaitIdle(owner = viewModel)

        assertNull(actual = viewModel.getUiSubstate<NotesUiSubstate.ConfirmDelete>())
        assertEquals(
            expected = successResource(
                data = listOf(
                    element = Note(
                        id = 2,
                        text = "Llamar a Ana",
                    ),
                ),
            ),
            actual = viewModel.uiState.notes,
        )
    }

    @Test
    fun givenNotesChangedSignal_whenSent_thenReloads() = runKoreTest {
        val repository = FakeNotesRepository()
        val viewModel = viewModel(repository = repository)
        viewModel.execUiIntent(intent = NotesUiIntent.Initialization)
        awaitIdle(owner = viewModel)

        repository.items = listOf(
            element = Note(
                id = 9,
                text = "Nota nueva",
            ),
        )
        AppSignal.send(key = NOTES_CHANGED)
        awaitIdle(owner = viewModel)

        assertEquals(
            expected = successResource(
                data = listOf(
                    element = Note(
                        id = 9,
                        text = "Nota nueva",
                    ),
                ),
            ),
            actual = viewModel.uiState.notes,
        )
    }

    @Test
    fun `abre Acerca de con una orden de navegación`() = runKoreTest {
        val viewModel = viewModel(repository = FakeNotesRepository())
        val navigation = collectNavigation(viewModel = viewModel)

        viewModel.execUiIntent(intent = NotesUiIntent.OpenAbout)
        awaitIdle(owner = viewModel)

        navigation.assertNavigated(route = AboutRoute)
        navigation.assertNoNavigation()
    }
}
