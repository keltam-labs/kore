package com.keltam.kore.sample.notes

import com.keltam.kore.Description
import com.keltam.kore.Length
import com.keltam.kore.NotBlank
import com.keltam.kore.ResourceState
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.UiSubstate
import com.keltam.kore.noneResource
import com.keltam.kore.sample.notes.domain.Note
import com.keltam.kore.transform
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class NotesUiState(
    @Serializable(with = NotesResourceSerializer::class)
    val notes: ResourceState<List<Note>> = noneResource(),
    @Description(value = "Texto de la nota que se está editando")
    val draft: String = "",
    val filter: String = "",
    val appliedFilter: String = "",
) : UiState {
    /** Las notas que pasan el filtro: se derivan del estado, no se guardan. */
    val visibleNotes: ResourceState<List<Note>>
        get() = notes.transform { list ->
            list.filter {
                it.text.contains(
                    other = appliedFilter,
                    ignoreCase = true,
                )
            }
        }
}

@Serializable
sealed interface NotesUiIntent : UiIntent {
    @Serializable
    @Description(value = "Carga las notas al abrir la pantalla")
    data object Initialization : NotesUiIntent

    @Serializable
    @Description(value = "Vuelve a cargar las notas")
    data object Reload : NotesUiIntent

    @Serializable
    @SerialName(value = "update-draft")
    @Description(value = "Cambia el borrador de la nota")
    data class UpdateDraft(
        @Description(value = "Texto de la nueva nota")
        @NotBlank
        @Length(max = 500)
        val text: String,
    ) : NotesUiIntent

    @Serializable
    @Description(value = "Añade una nota")
    data class Add(
        @Description(value = "Texto que se guardará")
        @NotBlank
        @Length(max = 500)
        val text: String,
    ) : NotesUiIntent

    @Serializable
    @Description(value = "Cambia el texto de búsqueda")
    data class UpdateFilter(
        val text: String,
    ) : NotesUiIntent

    @Serializable
    @Description(value = "Abre el detalle de la nota")
    data class ShowDetail(
        val note: Note,
    ) : NotesUiIntent

    @Serializable
    @Description(value = "Pide confirmación para borrar la nota")
    data class RequestDelete(
        val note: Note,
    ) : NotesUiIntent

    @Serializable
    @Description(value = "Borra la nota confirmada")
    data class ConfirmDelete(
        val note: Note,
    ) : NotesUiIntent

    @Serializable
    @Description(value = "Abre la guía de notas")
    data object OpenHelp : NotesUiIntent

    @Serializable
    @Description(value = "Abre la pantalla Acerca de")
    data object OpenAbout : NotesUiIntent
}

sealed interface NotesUiSubstate : UiSubstate {
    data class ConfirmDelete(
        val note: Note,
    ) : NotesUiSubstate

    data class NoteDetail(
        val note: Note,
    ) : NotesUiSubstate

    data class NoteAdded(
        val text: String,
    ) : NotesUiSubstate

    data class LoadFailed(
        val message: String,
    ) : NotesUiSubstate
}
