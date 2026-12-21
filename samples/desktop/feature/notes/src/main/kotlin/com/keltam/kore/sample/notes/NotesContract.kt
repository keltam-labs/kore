package com.keltam.kore.sample.notes

import com.keltam.kore.Description
import com.keltam.kore.Length
import com.keltam.kore.NotBlank
import com.keltam.kore.ResourceState
import com.keltam.kore.UiEffect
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
    @Description(value = "Text of the note being edited")
    val draft: String = "",
    val filter: String = "",
    val appliedFilter: String = "",
) : UiState {
    /** Computes matching notes from the current state without storing a separate list. */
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
sealed interface NotesUiEffect : UiEffect {
    @Serializable
    data class ScrollToNote(
        val index: Int,
    ) : NotesUiEffect
}

@Serializable
sealed interface NotesUiIntent : UiIntent {
    @Serializable
    @Description(value = "Load notes when the screen opens")
    data object Initialization : NotesUiIntent

    @Serializable
    @Description(value = "Reload notes")
    data object Reload : NotesUiIntent

    @Serializable
    @SerialName(value = "update-draft")
    @Description(value = "Update the note draft")
    data class UpdateDraft(
        @Description(value = "New note text")
        @NotBlank
        @Length(max = 500)
        val text: String,
    ) : NotesUiIntent

    @Serializable
    @Description(value = "Add a note")
    data class Add(
        @Description(value = "Text to save")
        @NotBlank
        @Length(max = 500)
        val text: String,
    ) : NotesUiIntent

    @Serializable
    @Description(value = "Update the search text")
    data class UpdateFilter(
        val text: String,
    ) : NotesUiIntent

    @Serializable
    @Description(value = "Show note details")
    data class ShowDetail(
        val note: Note,
    ) : NotesUiIntent

    @Serializable
    @Description(value = "Ask for confirmation before deleting the note")
    data class RequestDelete(
        val note: Note,
    ) : NotesUiIntent

    @Serializable
    @Description(value = "Delete the confirmed note")
    data class ConfirmDelete(
        val note: Note,
    ) : NotesUiIntent

    @Serializable
    @Description(value = "Open Notes help")
    data object OpenHelp : NotesUiIntent

    @Serializable
    @Description(value = "Open the About screen")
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
