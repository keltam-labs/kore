package com.keltam.kore.sample.notes

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreViewModel
import com.keltam.kore.ResourceState
import com.keltam.kore.UiEffect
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
 * Las notas: las carga del servidor, agrega, filtra y borra. Cada intent lo atiende una `@Action`, y el despacho y el
 * registro en Koin los genera Kore.
 */
@KoreModel
class NotesViewModel(
    savedStateHandle: SavedStateHandle,
    private val addNote: AddNoteUC,
    private val repository: NotesRepository,
) : KoreViewModel<UiState, UiIntent, UiEffect>(
    savedStateHandle = savedStateHandle,
    defaultUiState = { UiState() },
) {
    private val applyFilter = singleJobHandler()
    private var latestLoad = 0L

    init {
        // Un substate que solo refleja el estado: el aviso de error de carga está abierto mientras el recurso falló.
        deriveUiSubstate(kClass = UiSubstate.LoadFailed::class) { state ->
            (state.notes as? ResourceState.Error)?.let { UiSubstate.LoadFailed(message = it.error) }
        }
        // Otra pantalla cambió las notas (la de «Acerca de» las reinicia): se vuelven a cargar.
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
                        error = "No se pudieron cargar las notas",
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
                            error = "No se pudieron cargar las notas",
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
                        // Mientras se guarda, el usuario puede empezar otra nota.
                        setUiState {
                            copy(
                                draft = if (draft == text) "" else draft,
                                notes = notes.transform { it + result.note },
                            )
                        }
                        UiSubstate.NoteAdded(text = result.note.text).enable()
                    }
                    is AddNoteResult.Duplicate -> ErrorNotice(message = "Ya hay una nota «${result.text}»").enable()
                }
                is Output.Failure -> ErrorNotice(message = "No se pudo agregar la nota").enable()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ErrorNotice(message = "No se pudo agregar la nota").enable()
        }
    }

    /** El filtro se escribe al instante, pero se aplica cuando el usuario deja de teclear. */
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
            is Output.Failure -> ErrorNotice(message = "No se pudo borrar la nota").enable()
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
