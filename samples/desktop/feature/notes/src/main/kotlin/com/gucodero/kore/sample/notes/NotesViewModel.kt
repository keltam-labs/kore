package com.gucodero.kore.sample.notes

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.Action
import com.gucodero.kore.Description
import com.gucodero.kore.KoreModel
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.Length
import com.gucodero.kore.NotBlank
import com.gucodero.kore.ResourceState
import com.gucodero.kore.UiEffect
import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState
import com.gucodero.kore.UiSubstate
import com.gucodero.kore.errorResource
import com.gucodero.kore.handler.disableUiSubstate
import com.gucodero.kore.handler.singleJobHandler
import com.gucodero.kore.navigation.Navigator
import com.gucodero.kore.noneResource
import com.gucodero.kore.output.Output
import com.gucodero.kore.onSignal
import com.gucodero.kore.sample.network.NOTES_CHANGED
import com.gucodero.kore.sample.notes.domain.AddNoteParams
import com.gucodero.kore.sample.notes.domain.AddNoteResult
import com.gucodero.kore.sample.notes.domain.AddNoteUC
import com.gucodero.kore.sample.notes.domain.Note
import com.gucodero.kore.sample.notes.domain.NotesRepository
import com.gucodero.kore.successResource
import com.gucodero.kore.toLoadMoreOrLoading
import com.gucodero.kore.transform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Las notas: las carga del servidor, agrega, filtra y borra. Cada intent lo atiende una `@Action`, y el despacho y el
 * registro en Koin los genera Kore.
 */
@KoreModel
class NotesViewModel(
    savedStateHandle: SavedStateHandle,
    private val addNote: AddNoteUC,
    private val repository: NotesRepository,
) : KoreViewModel<NotesUiState, NotesUiIntent, UiEffect>(
    savedStateHandle = savedStateHandle,
    defaultUiState = { NotesUiState() },
) {
    private val applyFilter = singleJobHandler()
    private var latestLoad = 0L

    init {
        // Un substate que solo refleja el estado: el aviso de error de carga está abierto mientras el recurso falló.
        deriveUiSubstate(NotesUiSubstate.LoadFailed::class) { state ->
            (state.notes as? ResourceState.Error)?.let { NotesUiSubstate.LoadFailed(it.error) }
        }
        // Otra pantalla cambió las notas (la de «Acerca de» las reinicia): se vuelven a cargar.
        onSignal(NOTES_CHANGED) { NotesUiIntent.Reload.exec() }
    }

    @Action(NotesUiIntent.Initialization::class, NotesUiIntent.Reload::class)
    suspend fun load() {
        val loadId = ++latestLoad
        setUiState { copy(notes = notes.toLoadMoreOrLoading()) }
        isLoading = true
        try {
            val loaded = repository.notes()
            currentCoroutineContext().ensureActive()
            if (loadId == latestLoad) {
                setUiState {
                    copy(notes = when (loaded) {
                        is Output.Success -> successResource(loaded.data)
                        is Output.Failure -> errorResource(
                            error = "No se pudieron cargar las notas",
                            cause = loaded.error.cause,
                        )
                    })
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            currentCoroutineContext().ensureActive()
            if (loadId == latestLoad) {
                setUiState { copy(notes = errorResource(error = "No se pudieron cargar las notas", cause = e)) }
            }
        } finally {
            if (loadId == latestLoad) isLoading = false
        }
    }

    @Action(NotesUiIntent.UpdateDraft::class)
    fun updateDraft(intent: NotesUiIntent.UpdateDraft) {
        setUiState { copy(draft = intent.text) }
    }

    @Action(NotesUiIntent.Add::class)
    suspend fun add(intent: NotesUiIntent.Add) {
        val text = intent.text
        if (text.isBlank()) return
        try {
            when (val output = addNote(AddNoteParams(text))) {
                is Output.Success -> when (val result = output.data) {
                    is AddNoteResult.Added -> {
                        // Mientras se guarda, el usuario puede empezar otra nota.
                        setUiState {
                            copy(draft = if (draft == text) "" else draft, notes = notes.transform { it + result.note })
                        }
                        NotesUiSubstate.NoteAdded(result.note.text).enable()
                    }
                    is AddNoteResult.Duplicate -> ErrorNotice("Ya hay una nota «${result.text}»").enable()
                }
                is Output.Failure -> ErrorNotice("No se pudo agregar la nota").enable()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ErrorNotice("No se pudo agregar la nota").enable()
        }
    }

    /** El filtro se escribe al instante, pero se aplica cuando el usuario deja de teclear. */
    @Action(NotesUiIntent.UpdateFilter::class)
    fun updateFilter(intent: NotesUiIntent.UpdateFilter) {
        setUiState { copy(filter = intent.text) }
        applyFilter { setUiState { copy(appliedFilter = filter.trim()) } }
    }

    @Action(NotesUiIntent.ShowDetail::class)
    fun showDetail(intent: NotesUiIntent.ShowDetail) {
        NotesUiSubstate.NoteDetail(intent.note).enable()
    }

    @Action(NotesUiIntent.RequestDelete::class)
    fun requestDelete(intent: NotesUiIntent.RequestDelete) {
        NotesUiSubstate.ConfirmDelete(intent.note).enable()
    }

    @Action(NotesUiIntent.ConfirmDelete::class)
    suspend fun confirmDelete(intent: NotesUiIntent.ConfirmDelete) {
        disableUiSubstate<NotesUiSubstate.ConfirmDelete>()
        when (repository.delete(intent.note.id)) {
            is Output.Success -> setUiState {
                copy(notes = notes.transform { list -> list.filterNot { it.id == intent.note.id } })
            }
            is Output.Failure -> ErrorNotice("No se pudo borrar la nota").enable()
        }
    }

    @Action(NotesUiIntent.OpenHelp::class, navigatesTo = [NotesHelpRoute::class])
    fun openHelp(nav: Navigator) {
        nav.navigate(NotesHelpRoute)
    }

    @Action(NotesUiIntent.Back::class)
    fun back(nav: Navigator) {
        nav.back()
    }

    @Action(NotesUiIntent.OpenAbout::class, navigatesTo = [AboutRoute::class])
    public fun openAbout(nav: Navigator): Unit {
        nav.navigate(AboutRoute)
    }
}

@Serializable
data class NotesUiState(
    @Serializable(with = NotesResourceSerializer::class)
    val notes: ResourceState<List<Note>> = noneResource(),
    @Description("Texto de la nota que se está editando")
    val draft: String = "",
    val filter: String = "",
    val appliedFilter: String = "",
) : UiState {
    /** Las notas que pasan el filtro: se derivan del estado, no se guardan. */
    val visibleNotes: ResourceState<List<Note>>
        get() = notes.transform { list -> list.filter { it.text.contains(appliedFilter, ignoreCase = true) } }
}

@Serializable
sealed interface NotesUiIntent : UiIntent {
    @Serializable
    @Description("Carga las notas al abrir la pantalla")
    data object Initialization : NotesUiIntent
    @Serializable
    @Description("Vuelve a cargar las notas")
    data object Reload : NotesUiIntent
    @Serializable
    @SerialName("update-draft")
    @Description("Cambia el borrador de la nota")
    data class UpdateDraft(
        @Description("Texto de la nueva nota") @NotBlank @Length(max = 500) val text: String,
    ) : NotesUiIntent
    @Serializable
    @Description("Añade una nota")
    data class Add(
        @Description("Texto que se guardará") @NotBlank @Length(max = 500) val text: String,
    ) : NotesUiIntent
    @Serializable
    @Description("Cambia el texto de búsqueda")
    data class UpdateFilter(val text: String) : NotesUiIntent
    @Serializable
    @Description("Abre el detalle de la nota")
    data class ShowDetail(val note: Note) : NotesUiIntent
    @Serializable
    @Description("Pide confirmación para borrar la nota")
    data class RequestDelete(val note: Note) : NotesUiIntent
    @Serializable
    @Description("Borra la nota confirmada")
    data class ConfirmDelete(val note: Note) : NotesUiIntent
    @Serializable
    @Description("Abre la guía de notas")
    data object OpenHelp : NotesUiIntent
    @Serializable
    data object Back : NotesUiIntent
    @Serializable
    @Description("Abre la pantalla Acerca de")
    data object OpenAbout : NotesUiIntent
}

sealed interface NotesUiSubstate : UiSubstate {
    data class ConfirmDelete(val note: Note) : NotesUiSubstate
    data class NoteDetail(val note: Note) : NotesUiSubstate
    data class NoteAdded(val text: String) : NotesUiSubstate
    data class LoadFailed(val message: String) : NotesUiSubstate
}
