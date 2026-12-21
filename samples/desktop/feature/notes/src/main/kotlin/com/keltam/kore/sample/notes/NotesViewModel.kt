package com.keltam.kore.sample.notes

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreViewModel
import com.keltam.kore.ResourceState
import com.keltam.kore.errorResource
import com.keltam.kore.handler.disableUiSubstate
import com.keltam.kore.handler.singleJobHandler
import com.keltam.kore.navigation.Navigator
import com.keltam.kore.onSignal
import com.keltam.kore.output.Output
import com.keltam.kore.sample.network.NOTES_CHANGED
import com.keltam.kore.sample.notes.NotesUiIntent as UiIntent
import com.keltam.kore.sample.notes.NotesUiState as UiState
import com.keltam.kore.sample.notes.NotesUiSubstate as UiSubstate
import com.keltam.kore.sample.notes.domain.AddNoteParams
import com.keltam.kore.sample.notes.domain.AddNoteResult
import com.keltam.kore.sample.notes.domain.AddNoteUC
import com.keltam.kore.sample.notes.domain.NotesRepository
import com.keltam.kore.successResource
import com.keltam.kore.toLoadMoreOrLoading
import com.keltam.kore.transform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Loads notes from the server, adds, filters and deletes them. Each `@Action` handles an intent.
 * Kore generates intent dispatch and Koin registration.
 */
@KoreModel
class NotesViewModel(
    savedStateHandle: SavedStateHandle,
    private val addNote: AddNoteUC,
    private val repository: NotesRepository,
) : KoreViewModel<UiState, UiIntent, NotesUiEffect>(
    savedStateHandle = savedStateHandle,
    defaultUiState = { UiState() },
) {
    private val applyFilter = singleJobHandler()
    private var latestLoad = 0L

    init {
        // This substate keeps the warning open while the resource is in the error state.
        deriveUiSubstate(kClass = UiSubstate.LoadFailed::class) { state ->
            (state.notes as? ResourceState.Error)?.let { UiSubstate.LoadFailed(message = it.error) }
        }
        // Reload when another screen changes the notes, such as when About resets them.
        onSignal(key = NOTES_CHANGED) { UiIntent.Reload.exec() }
    }

    @Action(UiIntent.Initialization::class, UiIntent.Reload::class)
    suspend fun load() {
        val loadId = ++latestLoad
        setUiState { copy(notes = notes.toLoadMoreOrLoading()) }
        isLoading = true
        try {
            val loaded = repository.notes()
            currentCoroutineContext().ensureActive()
            if (loadId == latestLoad) {
                val loadedNotes = when (loaded) {
                    is Output.Success -> successResource(data = loaded.data)
                    is Output.Failure -> errorResource(
                        error = "Could not load notes",
                        cause = loaded.error.cause,
                    )
                }
                setUiState { copy(notes = loadedNotes) }
            }
        } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) {
                throw e
            }
            currentCoroutineContext().ensureActive()
            if (loadId == latestLoad) {
                setUiState {
                    copy(
                        notes = errorResource(
                            error = "Could not load notes",
                            cause = e,
                        ),
                    )
                }
            }
        } finally {
            if (loadId == latestLoad) {
                isLoading = false
            }
        }
    }

    @Action(UiIntent.UpdateDraft::class)
    fun updateDraft(intent: UiIntent.UpdateDraft) {
        setUiState { copy(draft = intent.text) }
    }

    @Action(UiIntent.Add::class)
    suspend fun add(intent: UiIntent.Add) {
        val text = intent.text
        if (text.isBlank()) {
            return
        }
        try {
            when (val output = addNote(params = AddNoteParams(text = text))) {
                is Output.Success -> when (val result = output.data) {
                    is AddNoteResult.Added -> {
                        // The user can start a new note while this one is being saved.
                        setUiState {
                            copy(
                                draft = if (draft == text) "" else draft,
                                notes = notes.transform { it + result.note },
                            )
                        }
                        UiSubstate.NoteAdded(text = result.note.text).enable()
                        val visible = uiState.visibleNotes
                        if (visible is ResourceState.Success) {
                            val index = visible.data.indexOfFirst { it.id == result.note.id }
                            if (index >= 0) {
                                NotesUiEffect.ScrollToNote(index = index).send()
                            }
                        }
                    }
                    is AddNoteResult.Duplicate -> ErrorNotice(message = "A note already says “${result.text}”").enable()
                }
                is Output.Failure -> ErrorNotice(message = "Could not add the note").enable()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ErrorNotice(message = "Could not add the note").enable()
        }
    }

    /** Updates the filter text immediately and applies it when the user stops typing. */
    @Action(UiIntent.UpdateFilter::class)
    fun updateFilter(intent: UiIntent.UpdateFilter) {
        setUiState { copy(filter = intent.text) }
        applyFilter { setUiState { copy(appliedFilter = filter.trim()) } }
    }

    @Action(UiIntent.ShowDetail::class)
    fun showDetail(intent: UiIntent.ShowDetail) {
        UiSubstate.NoteDetail(note = intent.note).enable()
    }

    @Action(UiIntent.RequestDelete::class)
    fun requestDelete(intent: UiIntent.RequestDelete) {
        UiSubstate.ConfirmDelete(note = intent.note).enable()
    }

    @Action(UiIntent.ConfirmDelete::class)
    suspend fun confirmDelete(intent: UiIntent.ConfirmDelete) {
        disableUiSubstate<UiSubstate.ConfirmDelete>()
        when (repository.delete(id = intent.note.id)) {
            is Output.Success -> setUiState {
                copy(notes = notes.transform { list -> list.filterNot { it.id == intent.note.id } })
            }
            is Output.Failure -> ErrorNotice(message = "Could not delete the note").enable()
        }
    }

    @Action(
        UiIntent.OpenHelp::class,
        navigatesTo = [NotesHelpRoute::class],
    )
    fun openHelp(nav: Navigator) {
        nav.navigate(route = NotesHelpRoute)
    }

    @Action(
        UiIntent.OpenAbout::class,
        navigatesTo = [AboutRoute::class],
    )
    fun openAbout(nav: Navigator) {
        nav.navigate(route = AboutRoute)
    }
}
